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
 * - 握手：手机发 HELLO（含本机的持久 [selfToken] 与首次配对用的 6 位码）；电视校验通过回 HELLO_ACK。
 *   电视只信任「deviceId 与已保存的 clientToken 同时匹配」的设备（[trustedTokens]），
 *   仅凭伪造的 deviceId 无法通过，必须持有首次配对时绑定的 token；角色也严格校验（电视只收手机入站）。
 * - 心跳：周期 PING/PONG，超时自动断开，手机侧按退避重连。
 *
 * 仅接受 IPv4 站点本地地址（测试可开 allowLoopback），不建立任何公网连接。
 * 注：局域网明文传输，token 认证防「冒用已配对 id 绕过配对码」，不防同一物理网段的被动嗅探。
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
    /** 手机端持久身份凭证，随 HELLO 以 clientToken 发送；电视端留空。 */
    private var selfToken: String = "",
    /** 电视端已配对设备的 clientToken（deviceId → token），免码重连时严格校验。 */
    private val trustedTokens: Map<String, String> = emptyMap(),
    /** 电视端首次配对成功时回调（deviceId → clientToken），由上层持久化。 */
    private val onPairBound: (String, String) -> Unit = { _, _ -> },
) : Closeable {
    private val stopped = AtomicBoolean(false)
    private val peers = ConcurrentHashMap<String, Session>()
    /** 运行时首次配对绑定/更新的 clientToken（deviceId → token），无需重启即可免码重连。 */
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

    /** 手机端按目标电视设置本次握手使用的 clientToken（每电视独立，删除信任后可单独失效）。 */
    fun setSelfToken(token: String) {
        if (role == LanProtocol.Role.PHONE && token.isNotBlank()) selfToken = token
    }

    /** 配对成功后登记设备与 token，使本次会话内掉线重连免码；无 token 不登记。 */
    fun trustDevice(id: String, clientToken: String = "") {
        if (id.isNotBlank() && clientToken.isNotBlank()) runtimeTrustedTokens[id] = clientToken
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

    /** 手机主动连接电视；pin 仅首次配对需要，已配对设备用 token 即可。 */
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
            val hello = JSONObject()
                .put("id", self.id).put("name", self.name).put("role", self.role.wire)
                .put("port", tcpPort).put("addr", address.hostAddress)
                .put("vcode", self.appVersionCode).put("ver", self.appVersionName)
            if (!pin.isNullOrBlank()) hello.put("pin", pin)
            if (!token.isNullOrBlank()) hello.put("token", token)
            // 手机侧持久身份凭证：电视端据此校验，而非仅凭可伪造的 deviceId。
            if (selfToken.isNotBlank()) hello.put("clientToken", selfToken)
            val out = socket.getOutputStream()
            LanProtocol.sendJson(out, LanProtocol.Type.HELLO, hello)
            val (flags, payload) = LanProtocol.readFrame(socket.getInputStream())
            if (flags != LanProtocol.FLAG_JSON) {
                socket.close()
                return false
            }
            val (type, data) = LanProtocol.decodeEnvelope(payload) ?: run { socket.close(); return false }
            if (type != LanProtocol.Type.HELLO_ACK) {
                val reason = data.optString("reason").ifBlank { "电视拒绝了配对" }
                socket.close()
                onPairResult(false, device, reason)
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
            val session = Session(socket, peer)
            peers[peer.id] = session
            onPairResult(true, peer, data.optString("token"))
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

    /** 电视端校验入站 HELLO；返回 true 表示配对通过并已回 HELLO_ACK。 */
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
            val clientToken = data.optString("clientToken")
            // 真正的认证：必须持有该 id 绑定的 clientToken，或用有效的 6 位配对码首次绑定。
            // 仅凭可伪造的 deviceId 不再放行；旧版只存 trustedDeviceIds 的已配对设备需重新配对一次。
            val boundToken = runtimeTrustedTokens[id] ?: trustedTokens[id]
            val tokenOk = !boundToken.isNullOrBlank() && boundToken == clientToken
            val pin = currentPin
            val pinOk = pin != null && pin.isNotBlank() && System.currentTimeMillis() < pinExpiresAt && pin == data.optString("pin")
            if (!tokenOk && !pinOk) {
                val reason = if (boundToken.isNullOrBlank()) "配对码不正确或已过期，请在电视上重新获取"
                else "设备身份校验失败，请在电视上重新获取配对码"
                LanProtocol.sendJson(
                    session.output,
                    LanProtocol.Type.HELLO_REJECT,
                    JSONObject().put("reason", reason),
                )
                onPairResult(false, peer, reason)
                return false
            }
            session.peer = peer
            val serverToken = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
            LanProtocol.sendJson(
                session.output,
                LanProtocol.Type.HELLO_ACK,
                JSONObject()
                    .put("id", self.id).put("name", self.name).put("role", self.role.wire)
                    .put("port", tcpPort).put("addr", address.hostAddress)
                    .put("vcode", self.appVersionCode).put("ver", self.appVersionName)
                    .put("token", serverToken),
            )
            if (!tokenOk) {
                // 首次配对：把手机的 clientToken 绑定到该 id 并通知上层持久化。
                if (clientToken.isNotBlank()) {
                    runtimeTrustedTokens[id] = clientToken
                    onPairBound(id, clientToken)
                }
                clearPin()
                onPairResult(true, peer, serverToken)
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
        private val closed = AtomicBoolean(false)

        fun send(type: LanProtocol.Type, data: JSONObject): Boolean {
            if (closed.get()) return false
            // 先编码再查上限：超限只丢弃这一条消息并返回 false，绝不关闭整条会话。
            // 之前 writeFrame 抛「帧过大」被 runCatching 当成网络异常直接 close()，
            // 连接成功后的首包同步一旦超单帧上限，就会把刚建立的连接瞬间掐断。
            val payload = runCatching {
                LanProtocol.envelope(type, data).toString().toByteArray(Charsets.UTF_8)
            }.getOrNull() ?: return false
            if (payload.isEmpty() || payload.size > LanProtocol.MAX_JSON_BYTES) return false
            // 异步写：绝不把 socket 写放在调用线程（主线程写会触发 NetworkOnMainThreadException 并误关会话）。
            return enqueueWrite(onFailure = { close() }) {
                LanProtocol.writeFrame(output, LanProtocol.FLAG_JSON, payload)
            }
        }

        fun sendChunk(chunk: LanProtocol.FileChunk): Boolean {
            if (closed.get()) return false
            val payload = runCatching {
                LanProtocol.chunkPayload(chunk.transferId, chunk.seq, chunk.data)
            }.getOrNull() ?: return false
            if (payload.isEmpty() || payload.size > LanProtocol.MAX_CHUNK_BYTES) return false
            return enqueueWrite(onFailure = { close() }) {
                LanProtocol.writeFrame(output, LanProtocol.FLAG_FILE_CHUNK, payload)
            }
        }

        fun readLoop() {
            try {
                while (!stopped.get() && !closed.get()) {
                    val (flags, payload) = LanProtocol.readFrame(input)
                    val current = peer ?: break
                    if (flags == LanProtocol.FLAG_FILE_CHUNK) {
                        val chunk = LanProtocol.FileChunk.parse(payload)
                        if (chunk != null) runCatching { onFileChunk(chunk, current) }
                        continue
                    }
                    val (type, data) = LanProtocol.decodeEnvelope(payload) ?: continue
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
                // EOF / 超时 / 连接重置：由外层清理会话。
            } finally {
                close()
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) runCatching { socket.close() }
        }
    }
}
