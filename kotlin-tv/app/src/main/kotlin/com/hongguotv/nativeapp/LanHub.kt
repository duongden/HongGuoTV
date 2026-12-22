// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.hongguotv.core.LanDiscovery
import com.hongguotv.core.LanModels
import com.hongguotv.core.LanNode
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.ui.data.LanState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 局域网互动协调器（进程单例），把 [LanDiscovery] / [LanNode] 与两端业务（播放、资料、弹幕、文件）接起来。
 *
 * 全部动作只走局域网，不经过云端；对播放主链路零侵入——所有业务由 [Hooks] 回调按需触发，
 * 本类不持有任何 PlayerSession 引用，也不阻塞播放器线程。
 */
class LanHub private constructor(private val app: Context) {
    /**
     * 业务回调：由 AppViewModel 注入。除 [applySyncPayload] 运行在后台同步线程
     * （其内部负责把库读写切回主线程）外，其余回调均运行在主线程。
     */
    interface Hooks {
        fun currentPlayback(): LanModels.Playback?
        fun applyCommand(command: LanModels.Command)
        fun acceptHandoff(playback: LanModels.Playback)
        fun applyWatchParty(party: LanModels.WatchParty)
        fun showRemoteDanmaku(danmaku: LanModels.Danmaku)
        fun buildSyncPayload(): JSONObject
        fun applySyncPayload(data: JSONObject): String
        fun incomingDir(): File
        fun toast(message: String)
    }

    @Volatile var hooks: Hooks? = null

    private val prefs: SharedPreferences = app.applicationContext.getSharedPreferences("lan-hub-v1", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val stateFlow = kotlinx.coroutines.flow.MutableStateFlow(LanState())
    val state: kotlinx.coroutines.flow.StateFlow<LanState> get() = stateFlow

    // role 必须早于 deviceName 初始化：deviceName 缺省值调用 defaultName() 读取 role。
    private val role: LanProtocol.Role = if (DeviceFormDetector.detect(app) == DeviceForm.TV) {
        LanProtocol.Role.TV
    } else LanProtocol.Role.PHONE
    private val deviceId: String = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("deviceId", it).apply()
    }
    private var deviceName: String = prefs.getString("deviceName", null) ?: defaultName()
    /**
     * 手机侧持久身份凭证：首次安装生成并落盘，随 HELLO 发给电视；电视据此校验，
     * 而非仅凭可伪造的 deviceId。电视端不使用本字段。
     */
    private val clientToken: String = prefs.getString("clientToken", null) ?: randomHex(16).also {
        prefs.edit().putString("clientToken", it).apply()
    }
    /** 电视端保存的已配对设备身份凭证（deviceId → clientToken）。 */
    private val trustedTokens = ConcurrentHashMap<String, String>().also { putAllTrustedTokens(it) }

    private var discovery: LanDiscovery? = null
    private var node: LanNode? = null
    private var started = false
    private val seq = AtomicLong(0L)
    private val transfers = ConcurrentHashMap<Long, Transfer>()
    /**
     * 主动建连统一放后台单线程串行执行：TCP connect + 握手读帧最坏可达数秒，
     * 曾在主线程（reconnectTick / connect / 发现回调）执行，导致首页周期性卡死
     * 而播放器音频线程独立继续出声。回调（onPairResult 等）由 LanHub 切回主线程。
     */
    private val connectExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hongguotv-lan-connect").apply { isDaemon = true }
    }
    /** 在途建连的目标集合（deviceId|address），避免发现回调与重连定时器对同一电视堆积多个连接任务。 */
    private val connectingTargets = ConcurrentHashMap.newKeySet<String>()
    /** 上次同看 Seek 的墙钟时刻，用于冷却，避免网络波动时反复 Seek。 */
    private var lastPartySeekAt = 0L
    /** 保护接收文件流的写入与关闭跨线程互斥（读线程写块，主线程收尾/退后台）。 */
    private val fileLock = Any()
    private var currentPeer: LanProtocol.Device? = null
    private var watchPartyState = LanModels.WatchParty()
    private var lastSyncAt = 0L

    /** 手机端记住上次配对成功的电视，回前台自动重连，无需重复输码。 */
    private var rememberedTv: RememberedTv? = readRememberedTv()
    private data class RememberedTv(val id: String, val name: String, val address: String, val port: Int, val token: String)

    init {
        stateFlow.value = stateFlow.value.copy(role = role, deviceId = deviceId, deviceName = deviceName)
    }

    companion object {
        @Volatile private var instance: LanHub? = null
        fun get(app: Context): LanHub = instance ?: synchronized(this) {
            instance ?: LanHub(app.applicationContext).also { instance = it }
        }
        private const val REPORT_INTERVAL_MS = 1_500L
        private const val RECONNECT_INTERVAL_MS = 4_000L
        private const val SYNC_INTERVAL_MS = 60_000L
        private const val PARTY_TOLERANCE_MS = 2_000L
        /** 同看 Seek 冷却：一次 Seek 后至少间隔这么久才允许再次 Seek，抑制网络抖动。 */
        private const val PARTY_SEEK_COOLDOWN_MS = 1_500L
    }

    private fun defaultName(): String = when (role) {
        LanProtocol.Role.TV -> "红果电视"
        LanProtocol.Role.PHONE -> "红果手机"
    }

    fun setDeviceName(name: String) {
        val clean = LanProtocol.safeText(name, 32).ifBlank { defaultName() }
        deviceName = clean
        prefs.edit().putString("deviceName", clean).apply()
        update { it.copy(deviceName = clean) }
        if (started) restart()
    }

    /** App 回前台：启动发现与连接。 */
    fun start() {
        if (started) return
        val address = LanProtocol.primaryLanAddress()
        if (address == null) {
            update { it.copy(available = false, message = "未检测到 Wi-Fi / 网线局域网，请连接同一网络") }
            return
        }
        started = true
        try {
            val self = LanProtocol.Device(deviceId, deviceName, role, LanProtocol.DEFAULT_TCP_PORT, address.hostAddress.orEmpty())
            val n = LanNode(
                address = address,
                self = self,
                role = role,
                onMessage = { type, data, peer -> onMessage(type, data, peer) },
                onPeersChanged = { peers -> onPeersChanged(peers) },
                onPairResult = { ok, peer, info -> onPairResult(ok, peer, info) },
                onFileChunk = { chunk, peer -> onFileChunk(chunk, peer) },
                onStateChanged = { connected, peer -> onStateChanged(connected, peer) },
                trustedDeviceIds = trustedIds(),
                selfToken = clientToken,
                trustedTokens = trustedTokens.toMap(),
                onPairBound = { id, token -> bindTrustedToken(id, token) },
            )
            val d = LanDiscovery(address, self.copy(tcpPort = n.tcpPort), { list ->
                val others = list.filter { it.role != role }
                update { it.copy(devices = others) }
                if (role == LanProtocol.Role.PHONE) maybeAutoReconnect(others)
            })
            node = n
            discovery = d
            update {
                it.copy(
                    available = true,
                    selfAddress = address.hostAddress.orEmpty(),
                    message = if (role == LanProtocol.Role.TV) "打开了投播与互动通道" else "正在寻找同一 Wi-Fi 下的电视…",
                    pin = if (role == LanProtocol.Role.TV) n.issuePin() else "",
                    connected = null,
                    devices = d.devices().filter { it.role != role },
                )
            }
            main.postDelayed(reportTick, REPORT_INTERVAL_MS)
            main.postDelayed(reconnectTick, RECONNECT_INTERVAL_MS)
            main.postDelayed(syncTick, SYNC_INTERVAL_MS)
        } catch (e: Exception) {
            // 启动失败要允许下次回前台重试，不能把 started 永久卡在 true。
            started = false
            update { it.copy(available = false, message = "局域网通道启动失败：${e.message ?: "未知错误"}") }
        }
    }

    /** App 切后台：停掉广播与心跳省电；进程仍在，回前台可秒恢复。 */
    fun stop() {
        started = false
        main.removeCallbacks(reportTick)
        main.removeCallbacks(reconnectTick)
        main.removeCallbacks(syncTick)
        runCatching { discovery?.close() }
        runCatching { node?.close() }
        discovery = null
        node = null
        currentPeer = null
        // 在途文件接收流必须关闭并清理临时块，避免反复前后台切换累积文件句柄。
        transfers.values.forEach { t ->
            synchronized(fileLock) {
                runCatching { t.stream?.close() }
                t.tempFile?.delete()
            }
        }
        transfers.clear()
        update { it.copy(available = false, connected = null, pin = "", devices = emptyList(), remotePlayback = null, homeResume = null, watchParty = false) }
    }

    fun restart() {
        stop()
        start()
    }

    // ---------------------------------------------------------------- 配对

    /** 电视端重新生成 6 位配对码。 */
    fun refreshPin(): String {
        // 配对码只在电视端生成与校验，手机端调用无意义。
        if (role != LanProtocol.Role.TV) return ""
        val pin = node?.issuePin().orEmpty()
        update { it.copy(pin = pin, pairMessage = "") }
        return pin
    }

    /** 手机端向指定电视发起配对连接（异步，不阻塞 UI 线程）。 */
    fun connect(device: LanProtocol.Device, pin: String? = null) {
        if (node == null) return
        val cleanPin = pin?.filter { it.isDigit() }?.take(6)?.takeIf { it.length == 6 }
        val token = rememberedTv?.takeIf { it.id == device.id && it.address == device.address }?.token
        update { it.copy(pairMessage = "正在连接 ${device.name}…", pairingWith = device) }
        scheduleConnect(device, pin = cleanPin, token = token)
    }

    /**
     * 手动输入电视 IP 直连（广播发现受限时的兜底）。
     * 支持 "192.168.1.8" 或 "192.168.1.8:9899"；严格校验站点本地 IPv4 字面量，不触发 DNS。
     */
    fun connectManual(host: String, pin: String? = null): Boolean {
        val raw = host.trim().removePrefix("http://").removePrefix("https://")
        val colon = raw.lastIndexOf(':')
        val ip = if (colon >= 0 && raw.indexOf(':') == colon) raw.substring(0, colon) else raw
        val port = if (colon >= 0 && raw.indexOf(':') == colon) raw.substring(colon + 1).toIntOrNull() ?: return false
        else LanProtocol.DEFAULT_TCP_PORT
        if (port !in 1..65535 || LanProtocol.parseLanIpv4(ip) == null) return false
        val device = LanProtocol.Device(
            id = "manual-$ip:$port",
            name = "电视 $ip",
            role = LanProtocol.Role.TV,
            tcpPort = port,
            address = ip,
        )
        connect(device, pin = pin)
        return true
    }

    /**
     * 后台串行建连；失败原因由 LanNode 的 onPairResult 回调统一给出（切主线程）。
     * 对同一目标做在途去重：发现回调与重连定时器可能同帧各投一次，避免堆积重复连接。
     */
    private fun scheduleConnect(device: LanProtocol.Device, pin: String? = null, token: String? = null) {
        if (!started) return
        val key = "${device.id}|${device.address}"
        if (!connectingTargets.add(key)) return
        connectExecutor.execute {
            try {
                if (!started || node == null) return@execute
                val ok = runCatching { node?.connectTo(device, pin = pin, token = token) }.getOrDefault(false) == true
                if (!ok) {
                    main.post {
                        update { st ->
                            if (st.pairMessage.startsWith("正在连接")) {
                                st.copy(pairMessage = "连接失败，请确认电视已打开互动通道且配对码正确", pairingWith = null)
                            } else st.copy(pairingWith = null)
                        }
                    }
                }
            } finally {
                connectingTargets.remove(key)
            }
        }
    }

    fun disconnect() {
        val peer = currentPeer ?: return
        node?.disconnect(peer.id)
        currentPeer = null
        update { it.copy(connected = null, remotePlayback = null, homeResume = null, watchParty = false) }
    }

    // ---------------------------------------------------------------- 业务动作

    /** 手机「接过来在手机看」：不推流，直接在本地打开对端正在播的同一剧/集/进度。 */
    fun handoffFromRemote(playback: LanModels.Playback) {
        if (playback.seriesId.isBlank()) return
        hooks?.acceptHandoff(playback)
        hooks?.toast("已接过来：《${playback.title}》${playback.episodeLabel}")
    }

    /** 甩屏接力：把本机当前播放的同剧同集同秒推给对端。 */
    fun handoff() {
        val playback = hooks?.currentPlayback() ?: run {
            hooks?.toast("当前没有正在播放的内容")
            return
        }
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备配对连接")
            return
        }
        val ok = node?.send(peer.id, LanProtocol.Type.HANDOFF, LanModels.handoffJson(playback, seq.incrementAndGet())) == true
        hooks?.toast(if (ok) "已把《${playback.title}》推给 ${peer.name}" else "发送失败，请检查连接")
    }

    /** 手机副屏/同看发播控指令。 */
    fun sendCommand(action: LanProtocol.Action, positionMs: Long = 0L, deltaMs: Long = 0L, episodeIndex: Int = -1) {
        val peer = currentPeer ?: return
        val cmd = LanModels.Command(action, positionMs, deltaMs, episodeIndex)
        node?.send(peer.id, LanProtocol.Type.COMMAND, cmd.toJson())
        // 本机同看也同步执行：指令发起者不必等回包。
        if (watchPartyState.enabled) hooks?.applyCommand(cmd)
    }

    /** 发送一条跨端弹幕。 */
    fun sendDanmaku(text: String, color: Int? = null) {
        val clean = LanProtocol.safeText(text, 80).takeIf { it.isNotBlank() } ?: return
        val peer = currentPeer ?: run {
            hooks?.toast("请先连接另一台设备")
            return
        }
        val d = LanModels.Danmaku(clean, color, deviceName, System.currentTimeMillis())
        node?.send(peer.id, LanProtocol.Type.DANMAKU, d.toJson())
        // 本机也立即上屏，发的人自己看得见。
        hooks?.showRemoteDanmaku(d)
        update { it.copy(lastRemoteDanmaku = d, danmakuSeq = it.danmakuSeq + 1) }
    }

    /** 开关双屏同看。 */
    fun toggleWatchParty() {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备连接")
            return
        }
        val enabled = !watchPartyState.enabled
        val pb = hooks?.currentPlayback()
        watchPartyState = LanModels.WatchParty(
            enabled = enabled,
            seriesId = pb?.seriesId.orEmpty(),
            episodeId = pb?.episodeId.orEmpty(),
            episodeIndex = pb?.episodeIndex ?: 0,
            positionMs = pb?.positionMs ?: 0L,
            playing = pb?.playing ?: false,
            hostId = deviceId,
            isHost = true,
        )
        node?.send(peer.id, LanProtocol.Type.WATCH_PARTY, watchPartyState.toJson())
        update { it.copy(watchParty = enabled, watchPartyHost = enabled) }
        hooks?.toast(if (enabled) "已开启一起看，进度将实时跟随" else "已退出一起看")
        if (enabled) {
            node?.send(peer.id, LanProtocol.Type.PLAY_STATE, pb?.toJson() ?: JSONObject())
        }
    }

    /** 立即发起一次局域网资料双向同步。 */
    fun syncNow() {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备连接")
            return
        }
        val payload = hooks?.buildSyncPayload() ?: return
        node?.send(peer.id, LanProtocol.Type.SYNC_DATA, payload)
    }

    /** 发起离线片源/备份文件互传。 */
    fun sendFile(file: File, kind: String = "MEDIA") {
        val peer = currentPeer ?: run { hooks?.toast("请先连接另一台设备"); return }
        if (!file.isFile || file.length() <= 0L) {
            hooks?.toast("文件不存在或为空")
            return
        }
        val id = seq.incrementAndGet()
        transfers[id] = Transfer(id, file, kind, outgoing = true, received = 0L, stream = null)
        val offer = LanModels.FileOffer(id, file.name, file.length(), kind, deviceName)
        val ok = node?.send(peer.id, LanProtocol.Type.FILE_OFFER, offer.toJson()) == true
        if (!ok) {
            transfers.remove(id)
            hooks?.toast("发送失败，请检查连接")
        } else {
            update { it.copy(transferStatus = "等待 ${peer.name} 接收 ${file.name}…") }
        }
    }

    // ---------------------------------------------------------------- 消息路由

    private fun onMessage(type: LanProtocol.Type, data: JSONObject, peer: LanProtocol.Device) {
        main.post {
            when (type) {
                LanProtocol.Type.PLAY_STATE -> {
                    val pb = LanModels.Playback.fromJson(data)
                    update { it.copy(remotePlayback = pb, homeResume = if (role == LanProtocol.Role.PHONE) pb else it.homeResume) }
                    // 一起看：guest 跟随 host 的进度（只有 host 上报，避免互相拉扯）。
                    if (watchPartyState.enabled && !watchPartyState.isHost) {
                        followHost(pb)
                    }
                }
                LanProtocol.Type.COMMAND -> {
                    val cmd = LanModels.Command.fromJson(data) ?: return@post
                    hooks?.applyCommand(cmd)
                }
                LanProtocol.Type.HANDOFF -> {
                    val pb = LanModels.Playback.fromJson(data)
                    if (pb.seriesId.isBlank()) return@post
                    hooks?.acceptHandoff(pb)
                    hooks?.toast("已接住 ${pb.senderName} 投来的《${pb.title}》")
                    node?.send(peer.id, LanProtocol.Type.NOTICE, JSONObject().put("text", "已开始播放《${pb.title}》"))
                }
                LanProtocol.Type.DANMAKU -> {
                    val d = LanModels.Danmaku.fromJson(data) ?: return@post
                    hooks?.showRemoteDanmaku(d)
                    update { it.copy(lastRemoteDanmaku = d, danmakuSeq = it.danmakuSeq + 1) }
                }
                LanProtocol.Type.WATCH_PARTY -> {
                    val party = LanModels.WatchParty.fromJson(data)
                    watchPartyState = party.copy(isHost = false)
                    update { it.copy(watchParty = party.enabled, watchPartyHost = false) }
                    hooks?.applyWatchParty(party)
                    hooks?.toast(if (party.enabled) "${peer.name} 邀请你一起看" else "对方已退出一起看")
                }
                LanProtocol.Type.SYNC_DATA -> {
                    // 合并可能涉及数千条收藏/历史/观看时长，放后台线程，避免卡 UI。
                    Thread({
                        val summary = runCatching { hooks?.applySyncPayload(data) }.getOrDefault(null)
                        lastSyncAt = System.currentTimeMillis()
                        if (!summary.isNullOrBlank()) {
                            main.post {
                                update { st -> st.copy(syncStatus = summary.orEmpty()) }
                                hooks?.toast(summary.orEmpty())
                            }
                        }
                    }, "hongguotv-lan-sync").apply { isDaemon = true; start() }
                }
                LanProtocol.Type.FILE_OFFER -> {
                    val offer = LanModels.FileOffer.fromJson(data) ?: return@post
                    acceptFileOffer(offer, peer)
                }
                LanProtocol.Type.FILE_ACCEPT -> {
                    val id = data.optLong("transferId")
                    val t = transfers[id]?.takeIf { it.outgoing } ?: return@post
                    t.accepted = true
                    val targetId = peer.id
                    val fileName = t.file.name
                    val expectedSize = t.file.length()
                    // 文件读取/分块发送放 IO 线程，绝不阻塞主线程（大文件可达数百 MB）。
                    Thread({
                        var sentBytes = 0L
                        var complete = false
                        runCatching {
                            val digest = java.security.MessageDigest.getInstance("SHA-256")
                            t.file.inputStream().buffered().use { input ->
                                val buffer = ByteArray(LanProtocol.MAX_CHUNK_DATA)
                                var seqNo = 0
                                while (started && currentPeer?.id == targetId) {
                                    val read = input.read(buffer)
                                    if (read < 0) {
                                        complete = true
                                        break
                                    }
                                    val chunk = LanProtocol.FileChunk(id, seqNo++, buffer.copyOf(read))
                                    if (node?.sendChunk(targetId, chunk) != true) break
                                    digest.update(buffer, 0, read)
                                    sentBytes += read
                                    t.received = sentBytes
                                }
                            }
                            if (complete && sentBytes == expectedSize) {
                                // 只有真正读到 EOF 且字节数吻合才发 FILE_DONE，携带实际字节数与 SHA-256。
                                val sha = LanProtocol.hex(digest.digest())
                                node?.send(
                                    targetId, LanProtocol.Type.FILE_DONE,
                                    JSONObject().put("transferId", id).put("bytes", sentBytes).put("sha256", sha),
                                )
                                main.post { update { st -> st.copy(transferStatus = "已发送 $fileName，等待对方校验…") } }
                            } else {
                                // 循环中断/字节数不符：发 FILE_ERROR，绝不发 FILE_DONE，也绝不显示发送成功。
                                node?.send(
                                    targetId, LanProtocol.Type.FILE_ERROR,
                                    JSONObject().put("transferId", id).put("reason", "传输中断，文件不完整"),
                                )
                                main.post { update { st -> st.copy(transferStatus = "发送失败：传输中断") } }
                            }
                        }.onFailure {
                            runCatching {
                                node?.send(
                                    targetId, LanProtocol.Type.FILE_ERROR,
                                    JSONObject().put("transferId", id).put("reason", it.message ?: "未知错误"),
                                )
                            }
                            main.post { update { st -> st.copy(transferStatus = "发送失败：${it.message ?: "未知错误"}") } }
                        }
                        transfers.remove(id)
                    }, "hongguotv-lan-send-file").apply { isDaemon = true; start() }
                }
                LanProtocol.Type.FILE_REJECT -> {
                    val id = data.optLong("transferId")
                    transfers.remove(id)
                    update { it.copy(transferStatus = "对方拒绝了文件") }
                }
                LanProtocol.Type.FILE_DONE -> {
                    val id = data.optLong("transferId")
                    val t = transfers[id]?.takeIf { !it.outgoing } ?: return@post
                    synchronized(fileLock) {
                        t.stream?.flush()
                        t.stream?.close()
                    }
                    t.stream = null
                    val temp = t.tempFile
                    val declaredBytes = data.optLong("bytes", -1L)
                    val declaredSha = data.optString("sha256").ifBlank { null }
                    // 完整性校验：实际收块数、临时文件长度、发送端声明字节数、SHA-256 全部一致才算成功。
                    val sizeOk = temp != null && t.received == t.expectedSize &&
                        temp.length() == t.expectedSize && declaredBytes == t.expectedSize
                    val shaOk = declaredSha == null || (temp != null && LanProtocol.sha256Hex(temp).equals(declaredSha, true))
                    val incomingDir = hooks?.incomingDir()
                    if (sizeOk && shaOk && temp != null && incomingDir != null) {
                        val target = File(incomingDir, t.name)
                        val final = if (target.exists()) File(target.parentFile, "${target.nameWithoutExtension}-${System.currentTimeMillis()}.${target.extension}") else target
                        if (temp.renameTo(final)) {
                            update { it.copy(transferStatus = "已收到 ${t.name}") }
                            hooks?.toast("已收到文件：${t.name}")
                            node?.send(peer.id, LanProtocol.Type.FILE_ACK, JSONObject().put("transferId", id).put("ok", true))
                        } else {
                            temp.delete()
                            node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", id).put("reason", "保存文件失败"))
                            update { it.copy(transferStatus = "文件接收失败：保存失败") }
                        }
                    } else {
                        temp?.delete()
                        val reason = if (!sizeOk) "文件大小或字节数不符" else "SHA-256 校验失败"
                        node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", id).put("reason", reason))
                        update { it.copy(transferStatus = "文件接收失败：$reason") }
                    }
                    transfers.remove(id)
                }
                LanProtocol.Type.FILE_ACK -> {
                    val ok = data.optBoolean("ok", true)
                    update { it.copy(transferStatus = if (ok) "文件传输完成" else "文件传输失败") }
                }
                LanProtocol.Type.FILE_ERROR -> {
                    // 发送端中断时，接收端也要清理在途临时文件，避免残留 .part。
                    val id = data.optLong("transferId")
                    val t = transfers[id]?.takeIf { !it.outgoing }
                    if (t != null) {
                        synchronized(fileLock) {
                            runCatching { t.stream?.close() }
                            t.tempFile?.delete()
                        }
                        transfers.remove(id)
                    }
                    val reason = data.optString("reason").ifBlank { "未知错误" }
                    update { it.copy(transferStatus = "文件传输失败：$reason") }
                }
                LanProtocol.Type.NOTICE -> {
                    val text = LanProtocol.safeText(data.optString("text"), 120)
                    if (text.isNotBlank()) hooks?.toast(text)
                }
                else -> Unit
            }
        }
    }

    private fun acceptFileOffer(offer: LanModels.FileOffer, peer: LanProtocol.Device) {
        val dir = hooks?.incomingDir() ?: return
        val safeName = File(offer.name).name.takeIf { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' || c.isISOControl() } }
        if (safeName == null || !dir.isDirectory) {
            node?.send(peer.id, LanProtocol.Type.FILE_REJECT, JSONObject().put("transferId", offer.transferId))
            return
        }
        val temp = File(dir, ".lan-${offer.transferId}-${System.nanoTime()}.part")
        val stream = runCatching { FileOutputStream(temp) }.getOrNull()
        if (stream == null) {
            node?.send(peer.id, LanProtocol.Type.FILE_REJECT, JSONObject().put("transferId", offer.transferId))
            return
        }
        transfers[offer.transferId] = Transfer(
            id = offer.transferId, file = File(dir, safeName), kind = offer.kind, outgoing = false,
            received = 0L, expectedSize = offer.size, stream = stream, tempFile = temp, name = safeName,
        )
        node?.send(peer.id, LanProtocol.Type.FILE_ACCEPT, JSONObject().put("transferId", offer.transferId))
        update { it.copy(transferStatus = "正在接收 ${safeName}…") }
    }

    private fun onFileChunk(chunk: LanProtocol.FileChunk, peer: LanProtocol.Device) {
        val t = transfers[chunk.transferId]?.takeIf { !it.outgoing } ?: return
        val stream = t.stream ?: return
        runCatching {
            synchronized(fileLock) {
                stream.write(chunk.data)
                t.received += chunk.data.size
                if (t.received > t.expectedSize + LanProtocol.MAX_CHUNK_BYTES) throw IllegalStateException("文件超出声明大小")
            }
        }.onFailure {
            // onFileChunk 运行在 socket 读线程，状态更新统一切主线程。
            main.post {
                synchronized(fileLock) {
                    runCatching { stream.close() }
                    t.tempFile?.delete()
                }
                transfers.remove(chunk.transferId)
                node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", chunk.transferId))
                update { it.copy(transferStatus = "文件接收失败") }
            }
        }
    }

    /** 同看 guest 跟随 host：剧/集不同先交接，偏差超阈值才 seek，避免每 1.5 秒抖动。 */
    private fun followHost(pb: LanModels.Playback) {
        val local = hooks?.currentPlayback() ?: return
        if (pb.seriesId.isNotBlank() && local.seriesId != pb.seriesId) {
            hooks?.acceptHandoff(pb)
            return
        }
        if (pb.episodeIndex >= 0 && local.episodeIndex != pb.episodeIndex) {
            hooks?.applyCommand(LanModels.Command(LanProtocol.Action.EPISODE, episodeIndex = pb.episodeIndex))
        }
        if (pb.playing != local.playing) {
            hooks?.applyCommand(LanModels.Command(if (pb.playing) LanProtocol.Action.PLAY else LanProtocol.Action.PAUSE))
        }
        // 冷却 + 滞回：2 秒阈值触发 Seek，但一次 Seek 后至少隔 1.5s 才允许再次 Seek，
        // 避免网络抖动导致 host 上报位置来回波动时 guest 频繁 Seek 卡顿。
        val now = System.currentTimeMillis()
        val drift = if (pb.positionMs > 0L) kotlin.math.abs(pb.positionMs - local.positionMs) else 0L
        if (drift > PARTY_TOLERANCE_MS && now - lastPartySeekAt >= PARTY_SEEK_COOLDOWN_MS) {
            lastPartySeekAt = now
            hooks?.applyCommand(LanModels.Command(LanProtocol.Action.SEEK, positionMs = pb.positionMs))
        }
    }

    private fun onPeersChanged(peers: List<LanProtocol.Device>) {
        val others = peers.filter { it.role != role }
        main.post { update { it.copy(devices = others) } }
    }

    private fun onPairResult(ok: Boolean, peer: LanProtocol.Device?, info: String) {
        // 回调来自 socket 读线程/握手线程，状态与 toast 统一切主线程。
        main.post {
            if (ok && peer != null) {
                if (role == LanProtocol.Role.TV) {
                    // 身份凭证由 onPairBound 绑定并持久化（trustedTokens）；trusted id 集合仅留作兼容记录。
                    prefs.edit().putStringSet("trusted", trustedIds() + peer.id).apply()
                    update { it.copy(pairMessage = "已与 ${peer.name} 配对", pin = "") }
                } else {
                    rememberedTv = RememberedTv(peer.id, peer.name, peer.address, peer.tcpPort, info)
                    prefs.edit()
                        .putString("tvId", peer.id).putString("tvName", peer.name)
                        .putString("tvAddr", peer.address).putInt("tvPort", peer.tcpPort)
                        .putString("tvToken", info).apply()
                    update { it.copy(pairMessage = "已与 ${peer.name} 配对", pairingWith = null) }
                }
                currentPeer = peer
                update { it.copy(connected = peer) }
                hooks?.toast("已连接 ${peer.name}")
                // 首次同步统一由 onStateChanged 触发，避免这里重复发一轮。
            } else {
                update { it.copy(pairMessage = info.ifBlank { "配对失败" }, pairingWith = null) }
            }
        }
    }

    private fun onStateChanged(connected: Boolean, peer: LanProtocol.Device?) {
        main.post {
            if (connected) {
                currentPeer = peer
                update { it.copy(connected = peer, pairMessage = "") }
                syncNow()
            } else {
                currentPeer = null
                watchPartyState = LanModels.WatchParty()
                update { it.copy(connected = null, remotePlayback = null, homeResume = null, watchParty = false, watchPartyHost = false) }
            }
        }
    }

    private fun trustedIds(): Set<String> = prefs.getStringSet("trusted", emptySet())?.toSet().orEmpty()

    private fun randomHex(bytes: Int): String =
        java.security.SecureRandom().let { rnd ->
            ByteArray(bytes).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
        }

    /** 读取电视端已配对设备的身份凭证映射（deviceId → clientToken）。 */
    private fun putAllTrustedTokens(target: ConcurrentHashMap<String, String>) {
        val raw = prefs.getString("trustedTokens", null) ?: return
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { id ->
                val token = obj.optString(id)
                if (id.isNotBlank() && token.isNotBlank()) target[id] = token
            }
        }
    }

    /** 电视端首次配对成功后绑定并持久化该设备的 clientToken（来自握手线程）。 */
    private fun bindTrustedToken(id: String, clientToken: String) {
        if (id.isBlank() || clientToken.isBlank()) return
        trustedTokens[id] = clientToken
        node?.trustDevice(id, clientToken)
        val obj = JSONObject()
        trustedTokens.forEach { (k, v) -> runCatching { obj.put(k, v) } }
        prefs.edit().putString("trustedTokens", obj.toString()).apply()
    }

    private fun readRememberedTv(): RememberedTv? {
        val id = prefs.getString("tvId", null) ?: return null
        val addr = prefs.getString("tvAddr", null) ?: return null
        val token = prefs.getString("tvToken", null) ?: return null
        return RememberedTv(id, prefs.getString("tvName", "客厅电视") ?: "客厅电视", addr, prefs.getInt("tvPort", LanProtocol.DEFAULT_TCP_PORT), token)
    }

    private fun maybeAutoReconnect(devices: List<LanProtocol.Device>) {
        if (role != LanProtocol.Role.PHONE || currentPeer != null) return
        val target = rememberedTv ?: return
        val found = devices.firstOrNull { it.id == target.id && it.address == target.address } ?: return
        scheduleConnect(found.copy(tcpPort = target.port), token = target.token)
    }

    private val reportTick = object : Runnable {
        override fun run() {
            if (!started) return
            val peer = currentPeer
            if (peer != null) {
                val pb = hooks?.currentPlayback()
                if (pb != null) {
                    node?.send(peer.id, LanProtocol.Type.PLAY_STATE, pb.toJson())
                    if (watchPartyState.enabled && watchPartyState.isHost) {
                        node?.send(
                            peer.id, LanProtocol.Type.WATCH_PARTY,
                            watchPartyState.copy(
                                seriesId = pb.seriesId, episodeId = pb.episodeId, episodeIndex = pb.episodeIndex,
                                positionMs = pb.positionMs, playing = pb.playing,
                            ).toJson(),
                        )
                    }
                }
            }
            main.postDelayed(this, REPORT_INTERVAL_MS)
        }
    }

    private val reconnectTick = object : Runnable {
        override fun run() {
            if (!started) return
            if (role == LanProtocol.Role.PHONE && currentPeer == null) {
                val target = rememberedTv
                val found = stateFlow.value.devices.firstOrNull { target != null && it.id == target.id }
                if (found != null && target != null) {
                    scheduleConnect(found.copy(tcpPort = target.port), token = target.token)
                }
            }
            main.postDelayed(this, RECONNECT_INTERVAL_MS)
        }
    }

    private val syncTick = object : Runnable {
        override fun run() {
            if (!started) return
            if (currentPeer != null && System.currentTimeMillis() - lastSyncAt >= SYNC_INTERVAL_MS) syncNow()
            main.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    private fun update(transform: (LanState) -> LanState) {
        stateFlow.value = transform(stateFlow.value)
    }

    private data class Transfer(
        val id: Long,
        val file: File,
        val kind: String,
        val outgoing: Boolean,
        var received: Long,
        var expectedSize: Long = 0L,
        var stream: FileOutputStream? = null,
        var tempFile: File? = null,
        var name: String = "",
        @Volatile var accepted: Boolean = false,
    )
}

/** 供资料同步 JSON 编解码使用的辅助（纯静态，避免各端重复拼字段）。 */
object LanSyncCodec {
    fun favorites(json: JSONObject): List<com.hongguotv.core.Series> =
        json.optJSONArray("favorites")?.let { arr ->
            (0 until arr.length()).mapNotNull { runCatching { com.hongguotv.core.Series.fromJson(arr.getJSONObject(it)) }.getOrNull() }
        }.orEmpty()

    fun history(json: JSONObject): List<com.hongguotv.core.BackupProgress> =
        json.optJSONArray("history")?.let { arr ->
            (0 until arr.length()).mapNotNull { runCatching {
                val o = arr.getJSONObject(it)
                val s = com.hongguotv.core.Series.fromJson(o.getJSONObject("series"))
                com.hongguotv.core.BackupProgress(
                    s, o.optString("episodeId"), o.optInt("episodeIndex"),
                    o.optLong("position"), o.optLong("duration"), o.optBoolean("completed"),
                    o.optLong("updatedAt"), o.optInt("episodeCount"),
                )
            }.getOrNull() }
        }.orEmpty()

    fun favoritesJson(rows: List<com.hongguotv.core.Series>): JSONArray =
        JSONArray(rows.map { it.toJson() })

    fun historyJson(rows: List<com.hongguotv.core.BackupProgress>): JSONArray =
        JSONArray(rows.map { p ->
            JSONObject().put("series", p.series.toJson()).put("episodeId", p.episodeId)
                .put("episodeIndex", p.episodeIndex).put("position", p.position)
                .put("duration", p.duration).put("completed", p.completed)
                .put("updatedAt", p.updatedAt).put("episodeCount", p.episodeCount)
        })
}
