// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 局域网双向长连接节点：一端监听、一端主动连入，建连后双向收发 JSON 消息与文件块。
 *
 * 连接策略（避免双端同时互连产生重复会话）：
 * - 两端都开 [ServerSocket]（端口写在发现广播里），但固定由 [LanProtocol.Role.PHONE]
 *   主动连 [LanProtocol.Role.TV]；TV 永远只接受入站连接，消息通过同一条连接双向流动。
 * - 握手（双向认证）：
 *   首次配对手机发 HELLO（含 6 位码与随机 nonceC），电视用 PBKDF2(码, nonceC) 加密
 *   HELLO_ACK 下发 32 字节长期共享密钥 [secret]；免密重连手机发 HMAC([secret], nonceC)，
 *   电视校验持有同一密钥后才回加密 HELLO_ACK（含自身 HMAC 证明），手机同样校验回执。
 *   任何一方的身份凭证都不再明文传输；角色也严格校验（电视只收手机入站）。
 * - 会话帧：握手后所有 JSON 与文件块均以 AES-256-GCM 加密，AAD 绑定帧类型，
 *   每方向独立密钥与递增 nonce 防重放。
 * - 心跳：周期 PING/PONG，超时自动断开，手机侧按退避重连。
 *
 * 仅接受 IPv4 站点本地地址（测试可开 allowLoopback），不建立任何公网连接。
 */
class LanNode(
    private val address: Inet4Address,
    private val self: LanProtocol.Device,
    private val role: LanProtocol.Role,
    private val onMessage: (LanProtocol.Type, JSONObject, LanProtocol.Device) -> Unit,
    private val onPeersChanged: (List<LanProtocol.Device>) -> Unit = {},
    private val onPairResult: (Boolean, LanProtocol.Device?, String) -> Unit = { _, _, _ -> },
    private val onFileChunk: (LanProtocol.FileChunk, LanProtocol.Device) -> Unit = { _, _ -> },
    private val onStateChanged: (Boolean, LanProtocol.Device?) -> Unit = { _, _ -> },
    private val allowLoopback: Boolean = false,
    @Deprecated("仅凭 deviceId 不可信，改用 trustedTokens；保留参数仅为兼容旧调用")
    private val trustedDeviceIds: Set<String> = emptySet(),
    private val port: Int = LanProtocol.DEFAULT_TCP_PORT,
    /** 手机端按目标电视持有的长期共享密钥 secret（32B hex）；电视端留空。 */
    private var selfToken: String = "",
    /** 电视端已配对设备的长期共享密钥（deviceId → secret），免码重连时以 HMAC 校验。 */
    private val trustedTokens: Map<String, String> = emptyMap(),
    /** 电视端首次配对成功时回调（deviceId → secret），由上层持久化。 */
    private val onPairBound: (String, String) -> Unit = { _, _ -> },
) : Closeable {
    private val stopped = AtomicBoolean(false)
    private val peers = ConcurrentHashMap<String, Session>()
    /** 运行时首次配对绑定/更新的共享密钥（deviceId → secret），无需重启即可免码重连。 */
    private val runtimeTrustedTokens = ConcurrentHashMap<String, String>()
    private val listener: ServerSocket
    /** 当前有效的 6 位配对码（电视端生成并在界面展示；手机端为空）。 */
    @Volatile private var currentPin: String? = null
    @Volatile private var pinExpiresAt = 0L
    private val seq = AtomicLong(0L)
    private val acceptThread: Thread
    private val tickThread: Thread
    /**
     * 统一写线程：Android 禁止主线程做网络 IO（BlockGuard 抛 NetworkOnMainThreadException）。
     * 状态回调/播控/同步都在主线程触发，直接写 socket 会抛异常并被 send 当作网络错误关掉会话，
     * 表现为刚提示「已连接」就秒断。所有写帧投递到本线程串行执行，调用方不阻塞。
     */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "hongguotv-lan-write").apply { isDaemon = true }
    }

    val tcpPort: Int get() = listener.localPort
    val connectedPeers: List<LanProtocol.Device> get() = peers.values.mapNotNull { it.peer }

    /**
     * PONG 超时可按前后台动态调整：前台保持 15s 快速发现真断联，
     * 手机切后台时放宽到 45s，避免短暂系统调度/网络抖动被误判为掉线。
     */
    @Volatile private var pongTimeoutMs: Long = LanProtocol.PONG_TIMEOUT_MS
    fun setPongTimeoutMs(timeoutMs: Long) {
        pongTimeoutMs = timeoutMs.coerceAtLeast(LanProtocol.PONG_TIMEOUT_MS)
    }

    init {
        require(LanProtocol.isLanAddress(address, allowLoopback)) { "局域网节点必须绑定局域网 IPv4" }
        // 通配监听：多网卡（Wi-Fi / 网线）时广播可能从任意网卡发出，手机会连广播包里的真实源 IP；
        // 只绑定 primaryLanAddress 会导致连到其它网卡 IP 时无人监听。来源地址仍由 acceptLoop 校验。
        listener = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port), 8)
                soTimeout = 400
            }
        }.recoverCatching { error ->
            if (error is java.net.BindException && port != 0) {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(0), 8)
                    soTimeout = 400
                }
            } else throw error
        }.getOrThrow()
        acceptThread = Thread({ acceptLoop() }, "hongguotv-lan-accept").apply { isDaemon = true; start() }
        tickThread = Thread({ tickLoop() }, "hongguotv-lan-tick").apply { isDaemon = true; start() }
    }

    /** 手机端按目标电视设置本次握手使用的共享密钥（每电视独立，删除信任后可单独失效）。 */
    fun setSelfToken(secret: String) {
        if (role == LanProtocol.Role.PHONE && secret.isNotBlank()) selfToken = secret
    }

    /** 配对成功后登记设备与共享密钥，使本次会话内掉线重连免码；无密钥不登记。 */
    fun trustDevice(id: String, secret: String = "") {
        if (id.isNotBlank() && secret.isNotBlank()) runtimeTrustedTokens[id] = secret
    }

    /** 电视端生成并显示 6 位配对码；有效期内手机可用它完成首次配对。 */
    fun issuePin(digits: Int = 6): String {
        val random = SecureRandom()
        val pin = buildString { repeat(digits) { append(random.nextInt(10)) } }
        currentPin = pin
        pinExpiresAt = System.currentTimeMillis() + LanProtocol.PIN_TTL_MS
        return pin
    }

    fun clearPin() {
        currentPin = null
        pinExpiresAt = 0L
    }

    /** 配对码是否已失效（无码或超过有效期）。电视端据此自动换新码，避免手机输到过期码。 */
    fun pinExpired(): Boolean = currentPin == null || System.currentTimeMillis() >= pinExpiresAt

    /** 配对码剩余有效毫秒数（电视端用于展示倒计时）。 */
    fun pinRemainingMs(): Long = (pinExpiresAt - System.currentTimeMillis()).coerceAtLeast(0L)

    /** 手机主动连接电视；pin 非空走首次配对，已配对设备用共享密钥 secret 免密认证。 */
    fun connectTo(device: LanProtocol.Device, pin: String? = null, token: String? = null): Boolean {
        if (role != LanProtocol.Role.PHONE || device.role != LanProtocol.Role.TV) return false
        if (device.id == self.id || peers.containsKey(device.id)) return true
        return runCatching {
            // 建连前严格校验目标为站点本地 IPv4 字面量，绝不触发 DNS（防域名指向公网）。
            val target = LanProtocol.parseLanIpv4(device.address, allowLoopback) ?: return false
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.soTimeout = LanProtocol.CONNECT_TIMEOUT_MS.toInt()
            socket.connect(InetSocketAddress(target, device.tcpPort), LanProtocol.CONNECT_TIMEOUT_MS.toInt())
            if (!LanProtocol.isLanAddress(socket.inetAddress, allowLoopback)) {
                socket.close()
                return false
            }
            // 握手阶段用较短超时：电视不在线/不回应时最多卡 CONNECT_TIMEOUT_MS，
            // 不能拿长连接的 SOCKET_TIMEOUT_MS(20s) 等握手帧。
            socket.soTimeout = LanProtocol.CONNECT_TIMEOUT_MS.toInt()
            val freshPair = !pin.isNullOrBlank()
            val secret = (token?.takeIf { it.isNotBlank() } ?: selfToken.takeIf { it.isNotBlank() })
                ?.takeIf { !freshPair }
            val nonceC = LanCrypto.randomHex(16)
            val hello = JSONObject()
                .put("id", self.id).put("name", self.name).put("role", self.role.wire)
                .put("port", tcpPort).put("addr", address.hostAddress)
                .put("vcode", self.appVersionCode).put("ver", self.appVersionName)
                .put("nc", nonceC)
            if (freshPair) {
                hello.put("pin", pin)
            } else if (secret != null) {
                // HMAC 挑战应答：secret 与 token 都不明文上线，nonceC 保证每次挑战唯一。
                hello.put("authC", LanCrypto.hmacHex(secret, "hello-c|$nonceC|${self.id}"))
            }
            val out = socket.getOutputStream()
            LanProtocol.sendPlainJson(out, LanProtocol.Type.HELLO, hello)
            val (flags, payload) = LanProtocol.readFrame(socket.getInputStream())
            val baseFlags = flags and LanProtocol.FLAG_ENCRYPTED.inv()
            val encryptedAck = (flags and LanProtocol.FLAG_ENCRYPTED) != 0
            // 拒绝时仍为明文 HELLO_REJECT，取出具体原因反馈用户。
            if (baseFlags == LanProtocol.FLAG_JSON && !encryptedAck) {
                val (type, data) = LanProtocol.decodeEnvelope(payload) ?: run { socket.close(); return false }
                if (type != LanProtocol.Type.HELLO_ACK) {
                    val reason = data.optString("reason").ifBlank { "电视拒绝了配对" }
                    socket.close()
                    onPairResult(false, device, reason)
                    return false
                }
            }
            if (baseFlags != LanProtocol.FLAG_JSON || !encryptedAck) {
                socket.close()
                onPairResult(false, device, "电视身份校验失败：未返回加密握手回执")
                return false
            }
            // 配对密钥：首次用 6 位码 + nonceC 派生，仅此一次用于解密下发的长期共享密钥；
            // 免密重连直接用已保存的 secret 解密 HELLO_ACK，从而验明电视身份。
            val ackKey = if (secret != null) {
                LanCrypto.unhex(secret) ?: throw IOException("共享密钥格式非法")
            } else {
                LanCrypto.derivePairKey(pin.orEmpty(), nonceC)
            }
            val ackBytes = LanCrypto.open(ackKey, payload, LanCrypto.ackAad(nonceC))
            val (ackType, data) = LanProtocol.decodeEnvelope(ackBytes) ?: run { socket.close(); return false }
            if (ackType != LanProtocol.Type.HELLO_ACK) {
                val reason = data.optString("reason").ifBlank { "电视拒绝了配对" }
                socket.close()
                onPairResult(false, device, reason)
                return false
            }
            val agreedSecret = if (secret != null) secret else data.optString("secret")
            val nonceS = data.optString("ns")
            val authS = data.optString("authS")
            if (agreedSecret.isBlank() || nonceS.length != 32 || LanCrypto.hmacHex(agreedSecret, "hello-s|$nonceC|$nonceS") != authS) {
                socket.close()
                onPairResult(false, device, "电视身份校验失败：回执签名不匹配")
                return false
            }
            // 握手通过后才切回长连接超时；此后由 PING/PONG 心跳保活。
            socket.soTimeout = LanProtocol.SOCKET_TIMEOUT_MS.toInt()
            val peer = LanProtocol.Device(
                id = data.optString("id").ifBlank { device.id },
                name = data.optString("name").ifBlank { device.name },
                role = LanProtocol.Role.TV,
                tcpPort = data.optInt("port", device.tcpPort),
                address = device.address,
                lastSeenMs = System.currentTimeMillis(),
                appVersionCode = data.optLong("vcode").takeIf { it > 0L } ?: device.appVersionCode,
                appVersionName = data.optString("ver").ifBlank { device.appVersionName },
            )
            val (c2s, s2c) = LanCrypto.deriveSessionKeys(agreedSecret, nonceC, nonceS)
            val session = Session(socket, peer)
            session.cipher = LanFrameCipher(
                sendKey = c2s, recvKey = s2c,
                sendPrefix = LanCrypto.unhex(nonceC)!!.copyOf(4),
                recvPrefix = LanCrypto.unhex(nonceS)!!.copyOf(4),
            )
            peers[peer.id] = session
            onPairResult(true, peer, agreedSecret)
            onPeersChanged(connectedPeers)
            onStateChanged(true, peer)
            startPeerReadLoop(session)
            true
        }.getOrElse {
            onPairResult(false, device, it.message ?: "无法连接电视")
            false
        }
    }

    /** 向指定对端发送 JSON 控制消息。 */
    fun send(peerId: String, type: LanProtocol.Type, data: JSONObject = JSONObject()): Boolean =
        peers[peerId]?.send(type, data) ?: false

    /** 向所有已连接对端广播 JSON 消息。 */
    fun broadcast(type: LanProtocol.Type, data: JSONObject = JSONObject()) {
        peers.values.forEach { it.send(type, data) }
    }

    /** 发送文件块（离线片源互传）。 */
    fun sendChunk(peerId: String, chunk: LanProtocol.FileChunk): Boolean =
        peers[peerId]?.sendChunk(chunk) ?: false

    fun disconnect(peerId: String) {
        peers.remove(peerId)?.close()
        onPeersChanged(connectedPeers)
        onStateChanged(false, null)
    }

    override fun close() {
        stopped.set(true)
        runCatching { writer.shutdownNow() }
        runCatching { listener.close() }
        peers.values.forEach { it.close() }
        peers.clear()
    }

    /** 把一次写帧投递到节点写线程；已关闭/队列拒绝返回 false，写失败交给 onFailure。 */
    private fun enqueueWrite(onFailure: () -> Unit, block: () -> Unit): Boolean = runCatching {
        writer.execute {
            runCatching(block).onFailure { onFailure() }
        }
        true
    }.getOrDefault(false)

    private fun acceptLoop() {
        try {
            while (!stopped.get()) {
                val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
                if (!LanProtocol.isLanAddress(socket.inetAddress, allowLoopback)) {
                    socket.close()
                    continue
                }
                socket.tcpNoDelay = true
                socket.soTimeout = LanProtocol.SOCKET_TIMEOUT_MS.toInt()
                val session = Session(socket, null)
                // 握手在独立读线程里完成，避免卡住 accept。
                Thread({
                    if (handshake(session)) {
                        val peer = session.peer ?: return@Thread
                        val existing = peers.put(peer.id, session)
                        existing?.close()
                        onPeersChanged(connectedPeers)
                        onStateChanged(true, peer)
                        startPeerReadLoop(session)
                    } else session.close()
                }, "hongguotv-lan-peer").apply { isDaemon = true; start() }
            }
        } catch (_: Exception) {
            // 关闭监听 socket 时正常退出。
        }
    }

    /** 电视端校验入站 HELLO；双向认证通过并回加密 HELLO_ACK 后返回 true。 */
    private fun handshake(session: Session): Boolean {
        return try {
            val (flags, payload) = LanProtocol.readFrame(session.input)
            if (flags != LanProtocol.FLAG_JSON) return false
            val (type, data) = LanProtocol.decodeEnvelope(payload) ?: return false
            if (type != LanProtocol.Type.HELLO) return false
            val id = data.optString("id").takeIf { it.isNotBlank() } ?: return false
            val remoteRole = LanProtocol.Role.from(data.optString("role")) ?: return false
            // 角色严格校验：电视只接受手机入站，手机只接受电视应答，杜绝角色混淆。
            if (remoteRole == role) return false
            if (role == LanProtocol.Role.TV && remoteRole != LanProtocol.Role.PHONE) return false
            if (role == LanProtocol.Role.PHONE && remoteRole != LanProtocol.Role.TV) return false
            val remotePort = data.optInt("port")
            if (remotePort <= 0 || remotePort > 65535) return false
            val nonceC = data.optString("nc")
            if (nonceC.length != 32) return false
            val peer = LanProtocol.Device(
                id = id,
                name = LanProtocol.safeText(data.optString("name"), 40).ifBlank { "红果手机" },
                role = remoteRole,
                tcpPort = remotePort,
                address = data.optString("addr").ifBlank { session.socket.inetAddress.hostAddress },
                lastSeenMs = System.currentTimeMillis(),
                appVersionCode = data.optLong("vcode"),
                appVersionName = LanProtocol.safeText(data.optString("ver"), 32),
            )
            // 免密重连：手机必须证明持有该 id 绑定的长期共享密钥（HMAC 挑战应答），
            // 仅凭可伪造的 deviceId 或明文 token 一律拒绝。
            val boundSecret = runtimeTrustedTokens[id] ?: trustedTokens[id]
            val expectedAuthC = boundSecret?.takeIf { it.isNotBlank() }
                ?.let { LanCrypto.hmacHex(it, "hello-c|$nonceC|$id") }
            val tokenOk = expectedAuthC != null && expectedAuthC == data.optString("authC")
            val pin = currentPin.takeIf { !data.optString("pin").isNullOrBlank() }
            val pinOk = pin != null && pin.isNotBlank() && System.currentTimeMillis() < pinExpiresAt && pin == data.optString("pin")
            if (!tokenOk && !pinOk) {
                val reason = if (boundSecret.isNullOrBlank()) "配对码不正确或已过期，请在电视上重新获取"
                else "设备身份校验失败，请在电视上重新获取配对码"
                LanProtocol.sendPlainJson(
                    session.output,
                    LanProtocol.Type.HELLO_REJECT,
                    JSONObject().put("reason", reason),
                )
                onPairResult(false, peer, reason)
                return false
            }
            session.peer = peer
            val secret = boundSecret?.takeIf { tokenOk } ?: LanCrypto.randomHex(LanCrypto.KEY_BYTES)
            val nonceS = LanCrypto.randomHex(16)
            val ack = JSONObject()
                .put("id", self.id).put("name", self.name).put("role", self.role.wire)
                .put("port", tcpPort).put("addr", address.hostAddress)
                .put("vcode", self.appVersionCode).put("ver", self.appVersionName)
                .put("ns", nonceS)
                .put("authS", LanCrypto.hmacHex(secret, "hello-s|$nonceC|$nonceS"))
            // 首次配对用 6 位码派生的临时密钥加密下发长期共享密钥；
            // 免密重连直接用该 secret 加密回执，手机能解开即证明电视持有同一密钥。
            val ackKey = if (tokenOk) {
                LanCrypto.unhex(secret) ?: return false
            } else {
                LanCrypto.derivePairKey(pin!!, nonceC)
            }
            if (!tokenOk) ack.put("secret", secret)
            val sealed = LanCrypto.seal(
                ackKey, LanCrypto.ackNonce(nonceC),
                LanProtocol.envelope(LanProtocol.Type.HELLO_ACK, ack).toString().toByteArray(Charsets.UTF_8),
                LanCrypto.ackAad(nonceC),
            )
            LanProtocol.writeFrame(session.output, LanProtocol.FLAG_ENCRYPTED or LanProtocol.FLAG_JSON, sealed)
            val (c2s, s2c) = LanCrypto.deriveSessionKeys(secret, nonceC, nonceS)
            session.cipher = LanFrameCipher(
                sendKey = s2c, recvKey = c2s,
                sendPrefix = LanCrypto.unhex(nonceS)!!.copyOf(4),
                recvPrefix = LanCrypto.unhex(nonceC)!!.copyOf(4),
            )
            if (!tokenOk) {
                // 首次配对：把新生成的共享密钥绑定到该 id 并通知上层持久化。
                runtimeTrustedTokens[id] = secret
                onPairBound(id, secret)
                clearPin()
                onPairResult(true, peer, secret)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 已在握手阶段完成读第一条帧，这里从第二条帧继续读并负责超时清理。 */
    private fun startPeerReadLoop(session: Session) {
        Thread({
            session.readLoop()
            val peer = session.peer
            if (peer != null && peers.remove(peer.id, session)) {
                onPeersChanged(connectedPeers)
                onStateChanged(false, null)
            } else session.close()
        }, "hongguotv-lan-read").apply { isDaemon = true; start() }
    }

    private fun tickLoop() {
        while (!stopped.get()) {
            Thread.sleep(LanProtocol.PING_INTERVAL_MS)
            val now = System.currentTimeMillis()
            peers.values.forEach { session ->
                if (now - session.lastPongAt > pongTimeoutMs) {
                    session.close()
                    val peer = session.peer
                    if (peer != null && peers.remove(peer.id, session)) {
                        onPeersChanged(connectedPeers)
                        onStateChanged(false, null)
                    }
                } else {
                    session.send(LanProtocol.Type.PING, JSONObject().put("n", seq.incrementAndGet()))
                }
            }
        }
    }

    private inner class Session(val socket: Socket, var peer: LanProtocol.Device?) : Closeable {
        // 握手阶段已用 socket 原始流读过第一帧，这里必须用同一个原始流，不能套 buffered
        // （否则缓冲预读会把后续帧吞进缓冲区，readLoop 永远读不到）。
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        @Volatile var lastPongAt = System.currentTimeMillis()
        /** 握手完成后建立，负责本会话全部业务帧的 AES-256-GCM 加解密。 */
        @Volatile var cipher: LanFrameCipher? = null
        private val closed = AtomicBoolean(false)

        fun send(type: LanProtocol.Type, data: JSONObject): Boolean {
            if (closed.get()) return false
            val frameCipher = cipher ?: return false
            // 先编码再查上限：超限只丢弃这一条消息并返回 false，绝不关闭整条会话。
            // 之前 writeFrame 抛「帧过大」被 runCatching 当成网络异常直接 close()，
            // 连接成功后的首包同步一旦超单帧上限，就会把刚建立的连接瞬间掐断。
            val payload = runCatching {
                LanProtocol.envelope(type, data).toString().toByteArray(Charsets.UTF_8)
            }.getOrNull() ?: return false
            if (payload.isEmpty() || payload.size > LanProtocol.MAX_JSON_BYTES) return false
            val sealed = runCatching { frameCipher.seal(LanProtocol.FLAG_JSON, payload) }.getOrNull() ?: return false
            // 异步写：绝不把 socket 写放在调用线程（主线程写会触发 NetworkOnMainThreadException 并误关会话）。
            return enqueueWrite(onFailure = { close() }) {
                LanProtocol.writeFrame(output, LanProtocol.FLAG_ENCRYPTED or LanProtocol.FLAG_JSON, sealed)
            }
        }

        fun sendChunk(chunk: LanProtocol.FileChunk): Boolean {
            if (closed.get()) return false
            val frameCipher = cipher ?: return false
            val payload = runCatching {
                LanProtocol.chunkPayload(chunk.transferId, chunk.seq, chunk.data)
            }.getOrNull() ?: return false
            if (payload.isEmpty() || payload.size > LanProtocol.MAX_CHUNK_BYTES) return false
            val sealed = runCatching { frameCipher.seal(LanProtocol.FLAG_FILE_CHUNK, payload) }.getOrNull() ?: return false
            return enqueueWrite(onFailure = { close() }) {
                LanProtocol.writeFrame(output, LanProtocol.FLAG_ENCRYPTED or LanProtocol.FLAG_FILE_CHUNK, sealed)
            }
        }

        fun readLoop() {
            try {
                while (!stopped.get() && !closed.get()) {
                    val (flags, payload) = LanProtocol.readFrame(input)
                    val frameCipher = cipher ?: break
                    val baseFlags = flags and LanProtocol.FLAG_ENCRYPTED.inv()
                    if ((flags and LanProtocol.FLAG_ENCRYPTED) == 0) break
                    // GCM 验签失败 / 重放帧直接终止会话，绝不把未验真的 payload 交给业务层。
                    val plain = frameCipher.open(baseFlags, payload)
                    val current = peer ?: break
                    if (baseFlags == LanProtocol.FLAG_FILE_CHUNK) {
                        val chunk = LanProtocol.FileChunk.parse(plain)
                        if (chunk != null) runCatching { onFileChunk(chunk, current) }
                        continue
                    }
                    val (type, data) = LanProtocol.decodeEnvelope(plain) ?: continue
                    if (type == LanProtocol.Type.PING) {
                        send(LanProtocol.Type.PONG, JSONObject().put("n", data.optLong("n")))
                        continue
                    }
                    if (type == LanProtocol.Type.PONG) {
                        lastPongAt = System.currentTimeMillis()
                        continue
                    }
                    runCatching { onMessage(type, data, current) }
                }
            } catch (_: Exception) {
                // EOF / 超时 / 连接重置 / 密文校验失败：由外层清理会话。
            } finally {
                close()
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) runCatching { socket.close() }
        }
    }
}
