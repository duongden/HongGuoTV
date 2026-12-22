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
import com.hongguotv.nativeapp.ui.data.TrustedTv
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import kotlinx.coroutines.flow.update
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
        /** 手机发出一起看邀请后暂停本机，等待电视同意期间不得播放。 */
        fun pauseForPartyApproval()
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
    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null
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
    /** 同看播放态差异需连续确认，避免缓冲期反复 PLAY/PAUSE。 */
    private var lastPlayingMismatchAt = 0L
    /** 手机端一起看邀请超时任务（电视未响应时自动撤销并恢复手机播放）。 */
    private var partyInviteTimeout: Runnable? = null
    /** 保护接收文件流的写入与关闭跨线程互斥（读线程写块，主线程收尾/退后台）。 */
    private val fileLock = Any()
    private var currentPeer: LanProtocol.Device? = null
    private var watchPartyState = LanModels.WatchParty()
    private var lastSyncAt = 0L
    private var lastSyncRequestAt = 0L
    /** 手机端发出甩屏后在等的电视回执；收到 ACK 或超时才结算，杜绝「假成功」。 */
    private var pendingHandoff: PendingHandoff? = null
    private data class PendingHandoff(
        val requestId: Long,
        val title: String,
        val peerId: String,
        val sentAt: Long,
        val ackRunnable: Runnable,
    )
    /** 分片同步接收中的缓存（仅在主线程 onMessage 内访问）。 */
    private val incomingSyncs = HashMap<String, IncomingSync>()
    private data class IncomingSync(
        val total: Int,
        val parts: Array<JSONObject?>,
        var bytes: Int,
        var updatedAt: Long,
    )

    /** 手机端已配对并信任的电视列表（按最近连接时间倒序）；删除某台后其 clientToken 轮换，须重新配对。 */
    private var trustedTvs: List<TrustedTv> = readTrustedTvs()
    /** 每台电视独立使用的手机侧 clientToken：仅在删除信任时轮换对应 id，不影响其它已信任电视。 */
    private val tvClientTokens: MutableMap<String, String> = readTvClientTokens()
    /** 本次建连实际发出的 clientToken（connectExecutor 单线程设置，握手线程读取）。 */
    @Volatile private var activeClientToken: String = clientToken

    init {
        LanPrefs.init(app)
        val latest = recentTv()
        stateFlow.value = stateFlow.value.copy(
            role = role,
            deviceId = deviceId,
            deviceName = deviceName,
            trustedDevices = trustedTvs,
            pairedTvId = latest?.id.orEmpty(),
            pairedTvAddress = latest?.address.orEmpty(),
            pairedTvPort = latest?.port ?: 0,
        )
    }

    companion object {
        @Volatile private var instance: LanHub? = null
        fun get(app: Context): LanHub = instance ?: synchronized(this) {
            instance ?: LanHub(app.applicationContext).also { instance = it }
        }
        /** 诊断用版本号：确认真机装的是本轮局域网状态机修复后的包。 */
        private const val APP_LAN_VERSION = "lan-2026-12-23-v8"
        private const val REPORT_INTERVAL_MS = 1_500L
        private const val RECONNECT_INTERVAL_MS = 1_500L
        private const val SYNC_INTERVAL_MS = 60_000L
        /** 同一轮资料同步的最小发送间隔，防止建连与心跳叠加发双份。 */
        private const val SYNC_MIN_INTERVAL_MS = 3_000L
        /** 甩屏回执超时：旧端不回 ACK 时按此兜底，不长时间悬挂。 */
        private const val HANDOFF_ACK_TIMEOUT_MS = 5_000L
        /** 手机发起一起看邀请后，电视端 20 秒内未响应则自动撤销。 */
        private const val PARTY_INVITE_TIMEOUT_MS = 20_000L
        private const val PARTY_TOLERANCE_MS = 3_000L
        /** 同看 Seek 冷却：一次 Seek 后至少间隔这么久才允许再次 Seek，抑制网络抖动。 */
        private const val PARTY_SEEK_COOLDOWN_MS = 2_000L
        /** 播放/暂停态差异需持续这么久才执行，避免缓冲期来回切播放态。 */
        private const val PARTY_PLAY_CONFIRM_MS = 1_600L
        private const val MAX_SYNC_PARTS = 64
        private const val MAX_SYNC_ASSEMBLY_BYTES = 4 * 1024 * 1024
        private const val SYNC_ASSEMBLY_TTL_MS = 30_000L
    }

    private fun defaultName(): String = when (role) {
        LanProtocol.Role.TV -> "红果电视"
        LanProtocol.Role.PHONE -> "红果手机"
    }

    /** 局域网状态机诊断：写入 PlaybackDiagnostics（用户可直接导出），定位「提示已连接但页面未连接」。 */
    private fun logLan(message: String) {
        runCatching { PlaybackDiagnostics.event("LAN", "[${role.wire}] $message") }
    }

    /** 以 LanNode 里真实存活的 TCP 对端为唯一真相，修正页面展示的连接态。仅在主线程调用。 */
    fun reconcile() {
        val alive = node?.connectedPeers?.firstOrNull { it.role != role }
        val cur = stateFlow.value.connected
        if (alive != null) {
            currentPeer = alive
            if (cur?.id != alive.id) {
                val wasNull = cur == null
                update { it.copy(connected = alive, pairMessage = "") }
                logLan("reconcile -> connected id=${alive.id} name=${alive.name} (was=${cur?.id ?: "null"})")
                if (wasNull) hooks?.toast("已连接 ${alive.name}")
            }
        } else if (cur != null) {
            currentPeer = null
            handlePeerLost(notify = true)
            logLan("reconcile -> disconnected (was=${cur.id})")
        }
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
        // 部分手机/电视的 Wi-Fi 芯片默认过滤广播帧，导致同网段互相搜不到；
        // 持有多播/广播锁期间才能稳定收到对端 UDP 心跳（已配对设备与广播接收都依赖它）。
        runCatching {
            val wm = app.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            if (wm != null) {
                val lock = wm.createMulticastLock("hongguotv-lan").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
            }
        }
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
            logLan("started addr=${address.hostAddress} nodePort=${n.tcpPort} version=$APP_LAN_VERSION")
            main.postDelayed(reportTick, REPORT_INTERVAL_MS)
            // 回前台立刻尝试一次已记住电视的免码重连，随后由 reconnectTick 周期兜底。
            main.post(reconnectTick)
            main.postDelayed(syncTick, SYNC_INTERVAL_MS)
        } catch (e: Exception) {
            // 启动失败要允许下次回前台重试，不能把 started 永久卡在 true。
            started = false
            runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
            multicastLock = null
            update { it.copy(available = false, message = "局域网通道启动失败：${e.message ?: "未知错误"}") }
            logLan("start failed: ${e.message}")
        }
    }

    /** App 切后台：停掉广播与心跳省电；进程仍在，回前台可秒恢复。 */
    fun stop() {
        if (started) logLan("stop connected=${stateFlow.value.connected?.id ?: "null"}")
        started = false
        main.removeCallbacks(reportTick)
        main.removeCallbacks(reconnectTick)
        main.removeCallbacks(syncTick)
        clearTransientPeerState()
        runCatching { discovery?.close() }
        runCatching { node?.close() }
        runCatching {
            multicastLock?.takeIf { it.isHeld }?.release()
        }
        multicastLock = null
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
        watchPartyState = LanModels.WatchParty()
        clearPartyInviteTimeout()
        update { it.copy(available = false, connected = null, pin = "", devices = emptyList(), remotePlayback = null, homeResume = null, watchParty = false, watchPartyHost = false, partyPendingApproval = false, partyInvite = null) }
    }

    fun restart() {
        stop()
        start()
    }

    // ---------------------------------------------------------------- 配对

    /** 电视端当前配对码剩余有效毫秒数（供「手机互动」页显示倒计时）。 */
    fun pinRemainingMs(): Long = node?.pinRemainingMs() ?: 0L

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
        // 页面已经打开但通道因前后台切换被停掉时，点连接必须自愈重启，不能静默 return。
        if (!started) start()
        if (node == null) {
            update { it.copy(pairMessage = stateFlow.value.message.ifBlank { "局域网通道尚未就绪，请重试" }, pairingWith = null) }
            logLan("connect aborted: node=null started=$started")
            return
        }
        val cleanPin = pin?.filter { it.isDigit() }?.take(6)?.takeIf { it.length == 6 }
        val token = findTrusted(device)?.takeIf { it.address == device.address }?.token
        logLan("connect request id=${device.id} addr=${device.address}:${device.tcpPort} pin=${cleanPin != null} token=${!token.isNullOrBlank()} cur=${stateFlow.value.connected?.id ?: "null"}")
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
                val ok = runCatching {
                    node?.let { n ->
                        activeClientToken = clientTokenFor(device)
                        n.setSelfToken(activeClientToken)
                        n.connectTo(device, pin = pin, token = token)
                    }
                }.getOrDefault(false) == true
                logLan("connect result ok=$ok target=${device.id}@${device.address}:${device.tcpPort}")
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
        val wasParty = watchPartyState.enabled || stateFlow.value.partyPendingApproval
        node?.disconnect(peer.id)
        if (wasParty) {
            // 主动断开时先通知对端一起看结束，再收口本机状态。
            node?.send(peer.id, LanProtocol.Type.WATCH_PARTY, LanModels.WatchParty(stage = LanModels.WatchParty.STAGE_LEAVE).toJson())
        }
        currentPeer = null
        handlePeerLost(notify = true)
    }

    // ---------------------------------------------------------------- 业务动作

    /** 手机「接过来在手机看」：不推流，直接在本地打开对端正在播的同一剧/集/进度。 */
    fun handoffFromRemote(playback: LanModels.Playback) {
        if (playback.seriesId.isBlank()) return
        // 刚从电视接过来看的剧，自动接力不得再把它推回电视，否则两端来回抢播。
        currentPeer?.let { lastIncomingHandoffKey = "${it.id}|${playback.seriesId}|${playback.episodeIndex}" }
        hooks?.acceptHandoff(playback)
        hooks?.toast("已接过来：《${playback.title}》${playback.episodeLabel}")
    }

    /**
     * 「自动甩屏接力」开关：手机进入第二层播放页起播时，若已连电视且开关开启，
     * 自动把当前进度推给电视接力；静默执行，不弹 toast、不打断手机播放。
     * 仅在手机端生效，且「同一台电视 + 同一剧同一次播放」只自动推一次（避免循环接力/反复争抢）。
     */
    @Volatile private var lastAutoHandoffKey = ""
    /** 手机从电视接过来的剧/集：自动接力跳过，防止两端来回抢播。 */
    @Volatile private var lastIncomingHandoffKey = ""
    fun autoHandoffIfEnabled() {
        // 一起看期间电视是唯一主控，手机不得自动甩屏抢播，否则会把主机拽走、两端来回切换。
        if (watchPartyState.enabled) return
        if (role != LanProtocol.Role.PHONE || !LanPrefs.autoHandoff) return
        val peer = currentPeer ?: return
        val pb = hooks?.currentPlayback() ?: return
        if (pb.seriesId.isBlank() || !pb.playing) return
        val key = "${peer.id}|${pb.seriesId}|${pb.episodeIndex}"
        if (key == lastAutoHandoffKey || key == lastIncomingHandoffKey) return
        lastAutoHandoffKey = key
        val ok = sendHandoffPacket(peer.id, pb, seq.incrementAndGet())
        logLan("autoHandoff ok=$ok series=${pb.seriesId} ep=${pb.episodeIndex} pos=${pb.positionMs}")
    }

    /** 手动断开/配对变化时清空自动接力去重。 */
    fun resetAutoHandoff() {
        lastAutoHandoffKey = ""
        lastIncomingHandoffKey = ""
    }

    /**
     * 甩屏接力：把本机当前播放的同剧同集同秒推给电视，等电视回执才算成功。
     * 手机端弹「电视已接力播放」只在收到 [LanProtocol.Type.HANDOFF_ACK] 后触发。
     */
    fun handoff() {
        // 一起看期间电视是唯一主控，手机手动接力会把电视当前剧/集拽走，直接拦截。
        if (watchPartyState.enabled) {
            hooks?.toast("一起看由电视控制，退出一起看后可再接力")
            return
        }
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备配对连接")
            return
        }
        val playback = hooks?.currentPlayback() ?: run {
            // 手机在连接页时通常没有活跃播放器；给出明确引导，而不是让人以为按钮坏了。
            if (stateFlow.value.remotePlayback?.seriesId?.isNotBlank() == true) {
                hooks?.toast("手机当前未播放，可点上方「接过来在手机看」，或先在播放页打开要接力的剧")
            } else {
                hooks?.toast("请先在手机播放页打开视频，再点「接力」推到电视")
            }
            return
        }
        val reqId = seq.incrementAndGet()
        if (!sendHandoffPacket(peer.id, playback, reqId)) {
            hooks?.toast("发送失败，请检查连接")
            return
        }
        lastAutoHandoffKey = "${peer.id}|${playback.seriesId}|${playback.episodeIndex}"
        pendingHandoff?.let { main.removeCallbacks(it.ackRunnable) }
        val timeout = Runnable {
            val p = pendingHandoff ?: return@Runnable
            if (p.requestId != reqId) return@Runnable
            pendingHandoff = null
            hooks?.toast("已推出《${p.title}》，等待电视端确认…")
        }
        pendingHandoff = PendingHandoff(reqId, playback.title, peer.id, System.currentTimeMillis(), timeout)
        main.postDelayed(timeout, HANDOFF_ACK_TIMEOUT_MS)
    }

    /** 发送甩屏包；分集列表过长超 256KB 帧上限时降级为不带分集，由对端拉详情兜底。 */
    private fun sendHandoffPacket(peerId: String, playback: LanModels.Playback, requestId: Long): Boolean {
        val full = node?.send(peerId, LanProtocol.Type.HANDOFF, LanModels.handoffJson(playback, requestId)) == true
        if (full || playback.episodes.isEmpty()) return full
        logLan("handoff oversized, retry without episodes requestId=$requestId")
        return node?.send(peerId, LanProtocol.Type.HANDOFF, LanModels.handoffJson(playback, requestId, false)) == true
    }

    /** 断开/换对端时清理在途回执与同看/自动接力状态。 */
    private fun clearTransientPeerState() {
        pendingHandoff?.let { main.removeCallbacks(it.ackRunnable) }
        pendingHandoff = null
        clearPartyInviteTimeout()
        lastAutoHandoffKey = ""
        lastIncomingHandoffKey = ""
        lastPartySeekAt = 0L
        lastPlayingMismatchAt = 0L
        lastPlaybackCloseNotifyAt = 0L
    }

    /**
     * 对端连接丢失（网络断联 / 主动断开）时统一收口一起看状态。
     * 与「主动退出播放页」区分：退出播放页会发 STOP 让对端一起退出；
     * 而网络断联多半是切网/锁屏/信号抖动，不应掐停电视端播放，
     * 只解除同步关系并给明确提示，两端各自继续看；重连后需重新发起一起看。
     */
    private fun handlePeerLost(notify: Boolean) {
        val wasParty = watchPartyState.enabled ||
            stateFlow.value.partyPendingApproval ||
            stateFlow.value.partyInvite != null
        val wasWaitingApproval = stateFlow.value.partyPendingApproval
        clearTransientPeerState()
        watchPartyState = LanModels.WatchParty()
        update {
            it.copy(
                connected = null, remotePlayback = null, homeResume = null,
                watchParty = false, watchPartyHost = false,
                partyPendingApproval = false, partyInvite = null,
            )
        }
        if (!notify || !wasParty) return
        if (role == LanProtocol.Role.PHONE) {
            // 手机曾因「等待电视同意」被暂停，邀请作废后恢复可播放，避免卡在暂停态。
            if (wasWaitingApproval) hooks?.applyCommand(LanModels.Command(LanProtocol.Action.PLAY))
            hooks?.toast("已与电视断开，一起看已结束，可继续单独观看")
        } else {
            // 电视是主端，继续播放不暂停，只告知同步已解除。
            hooks?.toast("手机已断开，一起看已结束，电视可继续单独观看")
        }
    }

    /** 一起看进行中，本机用户主动暂停/继续后立即通知对端，不等 1.5s 心跳。 */
    fun notifyPlaybackToggle(playing: Boolean) {
        if (!watchPartyState.enabled) return
        val peer = currentPeer ?: return
        val action = if (playing) LanProtocol.Action.PLAY else LanProtocol.Action.PAUSE
        node?.send(peer.id, LanProtocol.Type.COMMAND, LanModels.Command(action).toJson())
    }

    /** 一起看进行中，本机退出播放页/停止播放时通知对端一起退出。 */
    private var lastPlaybackCloseNotifyAt = 0L
    fun notifyPlaybackClosed() {
        if (!watchPartyState.enabled) return
        val peer = currentPeer ?: return
        // 对端收到 STOP 后退出播放页，本机 onDispose 可能再触发一次，1 秒内去重防回环。
        val now = System.currentTimeMillis()
        if (now - lastPlaybackCloseNotifyAt < 1_000L) return
        lastPlaybackCloseNotifyAt = now
        node?.send(peer.id, LanProtocol.Type.COMMAND, LanModels.Command(LanProtocol.Action.STOP).toJson())
        // 本端已退出播放页，顺手收口一起看状态，避免回连接页仍显示在一起看。
        watchPartyState = LanModels.WatchParty()
        lastPartySeekAt = 0L
        lastPlayingMismatchAt = 0L
        update { it.copy(watchParty = false, watchPartyHost = false) }
    }

    /** 手机副屏/同看发播控指令。 */
    fun sendCommand(
        action: LanProtocol.Action,
        positionMs: Long = 0L,
        deltaMs: Long = 0L,
        episodeIndex: Int = -1,
        volume: Int = -1,
        seriesId: String = "",
    ) {
        val peer = currentPeer ?: return
        // 一起看期间由电视端唯一控制剧/集：手机侧拦截切集/切季/上下集命令，
        // 即使 UI 入口残留也不会把主机拽走，并给出明确提示。
        // 播放/暂停、进度、音量、STOP 仍允许下发。
        if (role == LanProtocol.Role.PHONE && watchPartyState.enabled && action in PARTY_TV_ONLY_ACTIONS) {
            hooks?.toast("一起看由电视控制选集，可在电视上切集/切季")
            return
        }
        val cmd = LanModels.Command(action, positionMs, deltaMs, episodeIndex, volume, seriesId)
        node?.send(peer.id, LanProtocol.Type.COMMAND, cmd.toJson())
        // 仅 host 本机立即执行；guest 发播控时等 host 通过 PLAY_STATE 回带同步，
        // 避免两端各自执行、进度反复拉扯。
        if (watchPartyState.enabled && watchPartyState.isHost) hooks?.applyCommand(cmd)
    }

    /** 一起看期间仅电视端可发起的剧/集切换命令（手机侧副屏播控屏蔽）。 */
    private val PARTY_TV_ONLY_ACTIONS = setOf(
        LanProtocol.Action.EPISODE,
        LanProtocol.Action.SERIES,
        LanProtocol.Action.NEXT,
        LanProtocol.Action.PREV,
    )

    /**
     * 发送一条跨端弹幕。
     * [position] 落点区域 0=随机/1=上部/2=中部/3=下部（区域内随机选行），
     * [repeat] 自定义 ×N（热度值，是否升格焦点由接收端全局焦点弹幕设置决定）；
     * 字号与颜色跟随接收端播放页设置。
     */
    fun sendDanmaku(
        text: String,
        color: Int? = null,
        position: Int = 0,
        repeat: Int = 1,
    ) {
        val clean = LanProtocol.safeText(text, 80).takeIf { it.isNotBlank() } ?: return
        val peer = currentPeer ?: run {
            hooks?.toast("请先连接另一台设备")
            return
        }
        val d = LanModels.Danmaku(
            text = clean,
            color = color,
            sender = deviceName,
            atMs = System.currentTimeMillis(),
            position = LanModels.danmakuPosition(position),
            repeat = LanModels.danmakuRepeat(repeat),
        )
        node?.send(peer.id, LanProtocol.Type.DANMAKU, d.toJson())
        // 本机也立即上屏，发的人自己看得见。
        hooks?.showRemoteDanmaku(d)
        update { it.copy(lastRemoteDanmaku = d, danmakuSeq = it.danmakuSeq + 1) }
    }

    /** UI 统一入口：手机=邀请/取消/退出，电视=退出（同意走 [respondWatchPartyInvite]）。 */
    fun toggleWatchParty() {
        if (role == LanProtocol.Role.TV) {
            if (watchPartyState.enabled) leaveWatchParty()
            return
        }
        when {
            watchPartyState.enabled -> leaveWatchParty()
            stateFlow.value.partyPendingApproval -> cancelWatchPartyInvite()
            else -> requestWatchParty()
        }
    }

    /** 手机发起一起看邀请：本机暂停并进入等待态，只有电视同意后才同步播放。 */
    fun requestWatchParty() {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备连接")
            return
        }
        val phonePlaying = hooks?.currentPlayback()?.takeIf { it.seriesId.isNotBlank() }
        val pb = phonePlaying ?: stateFlow.value.remotePlayback?.takeIf { it.seriesId.isNotBlank() }
        if (pb == null) {
            hooks?.toast("请先开始播放再开启一起看")
            return
        }
        clearPartyInviteTimeout()
        val timeout = Runnable {
            if (stateFlow.value.partyPendingApproval) {
                clearPartyInviteState()
                hooks?.toast("电视暂未响应，已取消一起看邀请")
            }
        }
        partyInviteTimeout = timeout
        main.postDelayed(timeout, PARTY_INVITE_TIMEOUT_MS)
        watchPartyState = LanModels.WatchParty()
        lastPartySeekAt = 0L
        lastPlayingMismatchAt = 0L
        update { it.copy(partyPendingApproval = true, partyInvite = null, watchParty = false, watchPartyHost = false) }
        hooks?.pauseForPartyApproval()
        val invite = LanModels.WatchParty(
            enabled = true,
            seriesId = pb.seriesId, title = pb.title,
            episodeId = pb.episodeId, episodeIndex = pb.episodeIndex, episodeLabel = pb.episodeLabel,
            positionMs = pb.positionMs, playing = pb.playing, hostId = deviceId,
            isHost = false, stage = LanModels.WatchParty.STAGE_INVITE,
        )
        node?.send(peer.id, LanProtocol.Type.WATCH_PARTY, invite.toJson())
        hooks?.toast(
            if (phonePlaying != null) "已邀请 ${peer.name} 一起看，等待电视同意…"
            else "已申请加入《${pb.title}》一起看，等待电视同意…",
        )
    }

    /** 手机取消尚未被电视同意的一起看邀请。 */
    fun cancelWatchPartyInvite() {
        if (!stateFlow.value.partyPendingApproval) return
        val peer = currentPeer
        clearPartyInviteTimeout()
        clearPartyInviteState()
        peer?.let {
            node?.send(it.id, LanProtocol.Type.WATCH_PARTY, LanModels.WatchParty(stage = LanModels.WatchParty.STAGE_LEAVE).toJson())
        }
        hooks?.toast("已取消一起看邀请")
    }

    /** 电视端响应手机的一起看邀请；同意后电视成为唯一 host。 */
    fun respondWatchPartyInvite(accept: Boolean) {
        if (role != LanProtocol.Role.TV) return
        val invite = stateFlow.value.partyInvite ?: return
        val peer = currentPeer ?: run { update { it.copy(partyInvite = null) }; return }
        update { it.copy(partyInvite = null) }
        if (!accept) {
            node?.send(peer.id, LanProtocol.Type.WATCH_PARTY, LanModels.WatchParty(stage = LanModels.WatchParty.STAGE_REJECT).toJson())
            hooks?.toast("已拒绝一起看邀请")
            return
        }
        // 电视同意后成为唯一 host：已在播同一剧同集时不重建播放器，避免来回切屏。
        val local = hooks?.currentPlayback()
        val same = local != null && local.seriesId == invite.seriesId && local.episodeIndex == invite.episodeIndex
        if (!same) hooks?.acceptHandoff(invite)
        else if (!local.playing) hooks?.applyCommand(LanModels.Command(LanProtocol.Action.PLAY))
        watchPartyState = LanModels.WatchParty(
            enabled = true,
            seriesId = local?.seriesId ?: invite.seriesId,
            title = local?.title ?: invite.title,
            episodeId = local?.episodeId ?: invite.episodeId,
            episodeIndex = local?.episodeIndex ?: invite.episodeIndex,
            episodeLabel = local?.episodeLabel ?: invite.episodeLabel,
            positionMs = local?.positionMs ?: invite.positionMs,
            playing = true,
            hostId = deviceId,
            isHost = true,
            stage = LanModels.WatchParty.STAGE_ACCEPT,
        )
        lastPartySeekAt = 0L
        lastPlayingMismatchAt = 0L
        node?.send(peer.id, LanProtocol.Type.WATCH_PARTY, watchPartyState.toJson())
        update { it.copy(watchParty = true, watchPartyHost = true, partyPendingApproval = false, partyInvite = null) }
        hooks?.toast("已同意一起看，手机将跟随电视")
    }

    /** 任一方退出一起看。 */
    fun leaveWatchParty() {
        val peer = currentPeer
        val wasActive = watchPartyState.enabled || stateFlow.value.partyPendingApproval
        clearPartyInviteTimeout()
        clearPartyInviteState()
        watchPartyState = LanModels.WatchParty()
        lastPartySeekAt = 0L
        lastPlayingMismatchAt = 0L
        peer?.let {
            node?.send(it.id, LanProtocol.Type.WATCH_PARTY, LanModels.WatchParty(stage = LanModels.WatchParty.STAGE_LEAVE).toJson())
        }
        if (wasActive) hooks?.toast("已退出一起看")
    }

    private fun clearPartyInviteTimeout() {
        partyInviteTimeout?.let { main.removeCallbacks(it) }
        partyInviteTimeout = null
    }

    private fun clearPartyInviteState() {
        update { it.copy(partyPendingApproval = false, partyInvite = null, watchParty = false, watchPartyHost = false) }
    }

    /** 立即发起一次局域网资料双向同步（3 秒内不重复发，避免建连与心跳叠加双发）。 */
    fun syncNow() {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备连接")
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastSyncRequestAt < SYNC_MIN_INTERVAL_MS) return
        lastSyncRequestAt = now
        val payload = hooks?.buildSyncPayload() ?: return
        // 单帧上限 256KB；收藏/历史/观看流水较多的设备整包会超限，必须按条目分片，
        // 否则连接成功后首次自动同步就会失败（旧实现还会把会话直接关掉）。
        val parts = com.hongguotv.core.LanSyncChunker.split(payload)
        val syncId = UUID.randomUUID().toString()
        var failed = false
        if (parts.size == 1) {
            failed = node?.send(peer.id, LanProtocol.Type.SYNC_DATA, parts[0]) != true
        } else {
            parts.forEachIndexed { index, part ->
                val wrapper = JSONObject()
                    .put("syncId", syncId)
                    .put("seq", index)
                    .put("total", parts.size)
                    .put("part", part)
                if (node?.send(peer.id, LanProtocol.Type.SYNC_DATA, wrapper) != true) failed = true
            }
        }
        if (parts.size > 1) {
            android.util.Log.i("LanHub", "sync split into ${parts.size} chunks")
        }
        if (failed) {
            android.util.Log.w("LanHub", "sync send failed (peer=${peer.name}, chunks=${parts.size})")
            update { it.copy(syncStatus = "同步发送失败，请检查连接") }
        }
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
                        if (role == LanProtocol.Role.PHONE && pb.seriesId.isNotBlank()) {
                            lastIncomingHandoffKey = "${peer.id}|${pb.seriesId}|${pb.episodeIndex}"
                        }
                        followHost(pb)
                    }
                }
                LanProtocol.Type.COMMAND -> {
                    val cmd = LanModels.Command.fromJson(data) ?: return@post
                    val partyStop = cmd.action == LanProtocol.Action.STOP && watchPartyState.enabled
                    // 先让本端执行 STOP（一起看中会触发退出播放页），再清同看状态并提示，
                    // 避免退出后 LanState.watchParty 残留、回首页仍显示在一起看。
                    hooks?.applyCommand(cmd)
                    if (partyStop) {
                        hooks?.toast("${peer.name} 已退出一起看")
                        watchPartyState = LanModels.WatchParty()
                        lastPartySeekAt = 0L
                        lastPlayingMismatchAt = 0L
                        update { it.copy(watchParty = false, watchPartyHost = false) }
                    }
                }
                LanProtocol.Type.HANDOFF -> {
                    val pb = LanModels.Playback.fromJson(data)
                    val requestId = data.optLong("requestId")
                    if (pb.seriesId.isBlank()) {
                        node?.send(
                            peer.id, LanProtocol.Type.HANDOFF_ACK,
                            LanModels.HandoffAck(requestId, false, pb.title, "内容信息不完整").toJson(),
                        )
                        return@post
                    }
                    if (role == LanProtocol.Role.PHONE) {
                        lastIncomingHandoffKey = "${peer.id}|${pb.seriesId}|${pb.episodeIndex}"
                    }
                    hooks?.acceptHandoff(pb)
                    hooks?.toast("已接住 ${pb.senderName} 投来的《${pb.title}》")
                    node?.send(peer.id, LanProtocol.Type.HANDOFF_ACK, LanModels.HandoffAck(requestId, true, pb.title).toJson())
                    // NOTICE 兼容旧端：旧版手机不识别 HANDOFF_ACK，仍靠这条提示。
                    node?.send(peer.id, LanProtocol.Type.NOTICE, JSONObject().put("text", "已开始播放《${pb.title}》"))
                }
                LanProtocol.Type.HANDOFF_ACK -> {
                    val ack = LanModels.HandoffAck.fromJson(data)
                    val p = pendingHandoff ?: return@post
                    if (p.requestId != ack.requestId) return@post
                    main.removeCallbacks(p.ackRunnable)
                    pendingHandoff = null
                    val text = when {
                        ack.ok -> "电视已接力播放《${ack.title.ifBlank { p.title }}》"
                        ack.reason.isNotBlank() -> "电视接力失败：${ack.reason}"
                        else -> "电视接力失败，请检查电视端"
                    }
                    hooks?.toast(text)
                }
                LanProtocol.Type.DANMAKU -> {
                    val d = LanModels.Danmaku.fromJson(data) ?: return@post
                    hooks?.showRemoteDanmaku(d)
                    update { it.copy(lastRemoteDanmaku = d, danmakuSeq = it.danmakuSeq + 1) }
                }
                LanProtocol.Type.WATCH_PARTY -> {
                    val party = LanModels.WatchParty.fromJson(data)
                    when (party.stage) {
                        LanModels.WatchParty.STAGE_INVITE -> {
                            if (role != LanProtocol.Role.TV) return@post
                            if (watchPartyState.enabled) {
                                node?.send(
                                    peer.id, LanProtocol.Type.WATCH_PARTY,
                                    LanModels.WatchParty(stage = LanModels.WatchParty.STAGE_REJECT).toJson(),
                                )
                                return@post
                            }
                            val summary = LanModels.Playback(
                                seriesId = party.seriesId, title = party.title,
                                episodeIndex = party.episodeIndex, episodeLabel = party.episodeLabel,
                                positionMs = party.positionMs, senderName = peer.name,
                            )
                            update { it.copy(partyInvite = summary) }
                            hooks?.toast("${peer.name} 邀请你一起看，请同意或拒绝")
                        }
                        LanModels.WatchParty.STAGE_ACCEPT -> {
                            if (role != LanProtocol.Role.PHONE) return@post
                            clearPartyInviteTimeout()
                            lastPartySeekAt = 0L
                            lastPlayingMismatchAt = 0L
                            watchPartyState = party.copy(enabled = true, isHost = false)
                            update { it.copy(partyPendingApproval = false, partyInvite = null, watchParty = true, watchPartyHost = false) }
                            // 仅同意瞬间对齐一次剧/集/进度，之后完全交给 PLAY_STATE 跟随，绝不反复切剧。
                            hooks?.applyWatchParty(party)
                            hooks?.toast("电视已同意一起看，进度将跟随电视")
                        }
                        LanModels.WatchParty.STAGE_REJECT -> {
                            if (role != LanProtocol.Role.PHONE) return@post
                            clearPartyInviteTimeout()
                            clearPartyInviteState()
                            hooks?.applyCommand(LanModels.Command(LanProtocol.Action.PLAY))
                            hooks?.toast("${peer.name} 拒绝了一起看邀请")
                        }
                        LanModels.WatchParty.STAGE_LEAVE -> {
                            val wasActive = watchPartyState.enabled || stateFlow.value.partyPendingApproval
                            clearPartyInviteTimeout()
                            clearPartyInviteState()
                            watchPartyState = LanModels.WatchParty()
                            lastPartySeekAt = 0L
                            lastPlayingMismatchAt = 0L
                            if (wasActive) hooks?.toast("${peer.name} 已退出一起看")
                        }
                        else -> {
                            // 兼容旧端：无 stage 的 WATCH_PARTY 仍按旧版「邀请/退出」语义处理。
                            if (!party.enabled) {
                                clearPartyInviteTimeout()
                                clearPartyInviteState()
                                watchPartyState = LanModels.WatchParty()
                                hooks?.toast("${peer.name} 已退出一起看")
                            } else if (role == LanProtocol.Role.TV && !watchPartyState.enabled) {
                                update {
                                    it.copy(
                                        partyInvite = LanModels.Playback(
                                            seriesId = party.seriesId, title = party.title,
                                            episodeIndex = party.episodeIndex, episodeLabel = party.episodeLabel,
                                            positionMs = party.positionMs, senderName = peer.name,
                                        ),
                                    )
                                }
                                hooks?.toast("${peer.name} 邀请你一起看，请同意或拒绝")
                            } else if (role == LanProtocol.Role.PHONE) {
                                // 旧电视主动发起同看：电视即为主端，手机直接跟随。
                                clearPartyInviteTimeout()
                                watchPartyState = party.copy(enabled = true, isHost = false)
                                update { it.copy(partyPendingApproval = false, watchParty = true, watchPartyHost = false) }
                                hooks?.applyWatchParty(party)
                                hooks?.toast("${peer.name} 邀请你一起看，进度将跟随电视")
                            }
                        }
                    }
                }
                LanProtocol.Type.SYNC_DATA -> {
                    handleIncomingSync(data, peer.id)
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
                    if (sizeOk && shaOk && incomingDir != null) {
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

    private fun handleIncomingSync(data: JSONObject, peerId: String) {
        val wrapped = data.optJSONObject("part")
        if (wrapped == null) {
            // 旧端或小负载：整包直接应用。
            applyRemoteSync(data)
            return
        }
        val syncId = data.optString("syncId").take(64)
        val total = data.optInt("total", -1)
        val seq = data.optInt("seq", -1)
        if (syncId.isBlank() || total !in 1..MAX_SYNC_PARTS || seq !in 0 until total) return
        val size = wrapped.toString().toByteArray(Charsets.UTF_8).size
        if (size > LanProtocol.MAX_JSON_BYTES) return
        val now = System.currentTimeMillis()
        incomingSyncs.entries.removeAll { now - it.value.updatedAt > SYNC_ASSEMBLY_TTL_MS }
        val key = "$peerId|$syncId"
        val entry = incomingSyncs[key]?.takeIf { it.total == total }
            ?: IncomingSync(total, arrayOfNulls(total), 0, now).also { incomingSyncs[key] = it }
        if (entry.parts[seq] == null) entry.bytes += size
        if (entry.bytes > MAX_SYNC_ASSEMBLY_BYTES) {
            incomingSyncs.remove(key)
            return
        }
        entry.parts[seq] = wrapped
        entry.updatedAt = now
        if (entry.parts.all { it != null }) {
            incomingSyncs.remove(key)
            applyRemoteSync(com.hongguotv.core.LanSyncChunker.merge(entry.parts.filterNotNull()))
        }
    }

    private fun applyRemoteSync(data: JSONObject) {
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
        // host 退出播放页时上报的空状态不能当「暂停」执行，否则会把 guest 误暂停。
        if (pb.seriesId.isBlank()) return
        val local = hooks?.currentPlayback() ?: return
        if (local.seriesId != pb.seriesId) {
            hooks?.acceptHandoff(pb)
            return
        }
        val now = System.currentTimeMillis()
        if (pb.episodeIndex >= 0 && local.episodeIndex != pb.episodeIndex) {
            lastPartySeekAt = 0L
            lastPlayingMismatchAt = 0L
            hooks?.applyCommand(LanModels.Command(LanProtocol.Action.EPISODE, episodeIndex = pb.episodeIndex))
        }
        // 播放态差异需连续确认：起播/缓冲瞬间一次不一致就 PLAY/PAUSE 会造成「有时无法播放」。
        if (pb.playing != local.playing) {
            if (lastPlayingMismatchAt == 0L) lastPlayingMismatchAt = now
            else if (now - lastPlayingMismatchAt >= PARTY_PLAY_CONFIRM_MS) {
                lastPlayingMismatchAt = 0L
                hooks?.applyCommand(LanModels.Command(if (pb.playing) LanProtocol.Action.PLAY else LanProtocol.Action.PAUSE))
            }
        } else {
            lastPlayingMismatchAt = 0L
        }
        // 冷却 + 滞回：3 秒阈值触发 Seek，一次 Seek 后至少隔 2s 才允许再次 Seek，
        // 避免网络抖动导致 host 上报位置来回波动时 guest 频繁 Seek 卡顿。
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
            logLan("onPairResult ok=$ok peer=${peer?.id ?: "null"} info=${if (ok) "token(len=${info.length})" else info}")
            if (ok && peer != null) {
                if (role == LanProtocol.Role.TV) {
                    // 身份凭证由 onPairBound 绑定并持久化（trustedTokens）；trusted id 集合仅留作兼容记录。
                    prefs.edit().putStringSet("trusted", trustedIds() + peer.id).apply()
                    update { it.copy(pairMessage = "已与 ${peer.name} 配对", pin = "") }
                } else {
                    val entry = TrustedTv(peer.id, peer.name, peer.address, peer.tcpPort, info, activeClientToken, System.currentTimeMillis())
                    trustedTvs = (trustedTvs.filter { it.id != peer.id && !(it.address == peer.address && it.port == peer.tcpPort) } + entry)
                        .sortedByDescending { it.lastConnectedAt }
                    saveTrustedTvs(trustedTvs)
                    tvClientTokens[peer.id] = activeClientToken
                    saveTvClientTokens()
                    persistLatestTv()
                    val latest = recentTv()
                    update {
                        it.copy(
                            pairMessage = "已与 ${peer.name} 配对",
                            pairingWith = null,
                            trustedDevices = trustedTvs,
                            pairedTvId = latest?.id.orEmpty(),
                            pairedTvAddress = latest?.address.orEmpty(),
                            pairedTvPort = latest?.port ?: 0,
                        )
                    }
                }
                // 配对成功只落盘身份；connected 与「已连接」提示统一由 onStateChanged(true)
                // 设置/发出——同一次原子状态更新，绝不允许出现「提示已连接、页面未连接」。
            } else {
                update { it.copy(pairMessage = info.ifBlank { "配对失败" }, pairingWith = null) }
            }
        }
    }

    private fun onStateChanged(connected: Boolean, peer: LanProtocol.Device?) {
        main.post {
            val aliveList = node?.connectedPeers?.filter { it.role != role }?.map { it.id } ?: emptyList()
            logLan("onStateChanged connected=$connected peer=${peer?.id ?: "null"} alive=$aliveList stateConn=${stateFlow.value.connected?.id ?: "null"}")
            if (connected && peer != null) {
                val switched = stateFlow.value.connected?.id != peer.id
                if (switched) clearTransientPeerState()
                currentPeer = peer
                val wasConnected = !switched
                update { it.copy(connected = peer, pairMessage = "") }
                if (!wasConnected) hooks?.toast("已连接 ${peer.name}")
                // 首次同步统一由 onStateChanged 触发，避免这里重复发一轮；
                // 「自动同步数据」关闭时仍保持连接，只是不自动发同步包（可手动点同步）。
                if (LanPrefs.autoSync) syncNow()
                // 开启自动接力时，若手机此刻正在第二层播放页，连上电视即补推一次。
                if (role == LanProtocol.Role.PHONE) autoHandoffIfEnabled()
            } else {
                // 以真实会话为准：若回调乱序（旧会话断开晚于新会话建立）导致误报断开，
                // 只要 node 仍有对端存活就保持连接，避免「通知已连接、页面未连接」。
                val alive = node?.connectedPeers?.firstOrNull { it.role != role }
                if (alive != null) {
                    currentPeer = alive
                    update { it.copy(connected = alive, pairMessage = "") }
                    return@post
                }
                handlePeerLost(notify = true)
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

    // ---------------------------------------------------------------- 设备信任列表

    private fun recentTv(): TrustedTv? = trustedTvs.maxByOrNull { it.lastConnectedAt }

    private fun findTrusted(device: LanProtocol.Device): TrustedTv? =
        trustedTvs.firstOrNull { it.id == device.id }
            ?: trustedTvs.firstOrNull { it.address == device.address && it.port == device.tcpPort }

    private fun clientTokenFor(device: LanProtocol.Device): String =
        tvClientTokens[device.id] ?: findTrusted(device)?.clientToken ?: clientToken

    /** 同步「最近一台」到旧字段，兼容旧版读取逻辑。 */
    private fun persistLatestTv() {
        val latest = recentTv()
        if (latest == null) {
            prefs.edit()
                .remove("tvId").remove("tvName").remove("tvAddr").remove("tvPort").remove("tvToken").apply()
        } else {
            prefs.edit()
                .putString("tvId", latest.id).putString("tvName", latest.name)
                .putString("tvAddr", latest.address).putInt("tvPort", latest.port)
                .putString("tvToken", latest.token).apply()
        }
    }

    private fun saveTrustedTvs(list: List<TrustedTv>) {
        val arr = JSONArray()
        list.forEach { t ->
            runCatching {
                arr.put(JSONObject()
                    .put("id", t.id).put("name", t.name)
                    .put("address", t.address).put("port", t.port)
                    .put("token", t.token).put("clientToken", t.clientToken)
                    .put("lastConnectedAt", t.lastConnectedAt))
            }
        }
        prefs.edit().putString("trusted_tvs", arr.toString()).apply()
    }

    private fun readTrustedTvs(): List<TrustedTv> {
        val raw = prefs.getString("trusted_tvs", null)
        if (!raw.isNullOrBlank()) {
            val list = mutableListOf<TrustedTv>()
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id")
                    val addr = o.optString("address")
                    if (id.isNotBlank() && addr.isNotBlank()) {
                        list.add(TrustedTv(
                            id = id,
                            name = o.optString("name").ifBlank { "客厅电视" },
                            address = addr,
                            port = o.optInt("port", LanProtocol.DEFAULT_TCP_PORT),
                            token = o.optString("token"),
                            clientToken = o.optString("clientToken").ifBlank { clientToken },
                            lastConnectedAt = o.optLong("lastConnectedAt", 0L),
                        ))
                    }
                }
            }
            return list.sortedByDescending { it.lastConnectedAt }
        }
        // 迁移旧版单台 rememberedTv，保证升级后已信任电视仍免码。
        val id = prefs.getString("tvId", null) ?: return emptyList()
        val addr = prefs.getString("tvAddr", null) ?: return emptyList()
        val token = prefs.getString("tvToken", null) ?: return emptyList()
        val migrated = listOf(TrustedTv(
            id = id,
            name = prefs.getString("tvName", "客厅电视") ?: "客厅电视",
            address = addr,
            port = prefs.getInt("tvPort", LanProtocol.DEFAULT_TCP_PORT),
            token = token,
            clientToken = clientToken,
            lastConnectedAt = System.currentTimeMillis(),
        ))
        saveTrustedTvs(migrated)
        return migrated
    }

    private fun saveTvClientTokens() {
        val obj = JSONObject()
        tvClientTokens.forEach { (k, v) -> runCatching { obj.put(k, v) } }
        prefs.edit().putString("tv_client_tokens", obj.toString()).apply()
    }

    private fun readTvClientTokens(): MutableMap<String, String> {
        val map = mutableMapOf<String, String>()
        val raw = prefs.getString("tv_client_tokens", null) ?: return map
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { id -> map[id] = obj.optString(id) }
        }
        return map
    }

    /**
     * 删除一台受信任电视：从列表移除并轮换该电视专属的 clientToken，
     * 使电视端保存的旧身份绑定立即失效，下次连接必须重新输 6 位配对码；
     * 其它已信任电视的 clientToken 不变，仍可免码直连。若当前正连着该电视则一并断开。
     */
    fun removeTrustedTv(id: String) {
        val target = trustedTvs.firstOrNull { it.id == id } ?: return
        trustedTvs = trustedTvs.filter { it.id != id }
        saveTrustedTvs(trustedTvs)
        tvClientTokens[id] = randomHex(16)
        saveTvClientTokens()
        persistLatestTv()
        val latest = recentTv()
        if (currentPeer?.id == id) {
            node?.disconnect(id)
            currentPeer = null
            watchPartyState = LanModels.WatchParty()
            clearPartyInviteTimeout()
            update { it.copy(connected = null, remotePlayback = null, homeResume = null, watchParty = false, watchPartyHost = false, partyPendingApproval = false, partyInvite = null) }
        }
        resetAutoHandoff()
        update {
            it.copy(
                trustedDevices = trustedTvs,
                pairedTvId = latest?.id.orEmpty(),
                pairedTvAddress = latest?.address.orEmpty(),
                pairedTvPort = latest?.port ?: 0,
                pairMessage = "",
                pairingWith = null,
            )
        }
        logLan("removeTrustedTv id=$id name=${target.name} addr=${target.address} remaining=${trustedTvs.size}")
        hooks?.toast("已移除信任：${target.name}，下次需重新配对")
    }

    private fun maybeAutoReconnect(devices: List<LanProtocol.Device>) {
        if (role != LanProtocol.Role.PHONE || currentPeer != null) return
        val target = recentTv() ?: return
        val found = devices.firstOrNull { it.id == target.id && it.address == target.address } ?: return
        scheduleConnect(found.copy(tcpPort = target.port), token = target.token)
    }

    private val reportTick = object : Runnable {
        override fun run() {
            if (!started) return
            // 每次心跳顺便以真实 TCP 对端校准连接态：任何回调丢失/乱序都能在 1.5s 内自愈。
            reconcile()
            // 电视端配对码 60 秒过期后自动换新：屏幕上始终显示有效码，
            // 手机端不会输到过期码而被迫让电视手动刷新。
            if (role == LanProtocol.Role.TV && currentPeer == null && node?.pinExpired() == true) {
                refreshPin()
            }
            val peer = currentPeer
            if (peer != null) {
                val pb = hooks?.currentPlayback()?.takeIf { it.seriesId.isNotBlank() }
                if (pb != null) {
                    // 同看只需 host 上报 PLAY_STATE：guest 跟随，绝不再每 1.5s 重发 WATCH_PARTY
                    // 触发对端打开剧/重建播放页（那是「电视来回切屏」的根因）。
                    node?.send(peer.id, LanProtocol.Type.PLAY_STATE, pb.toJson())
                }
            }
            main.postDelayed(this, REPORT_INTERVAL_MS)
        }
    }

    private val reconnectTick = object : Runnable {
        override fun run() {
            if (!started) return
            reconcile()
            // 「自动连接电视」关闭时不做免码重连：仍可手动在连接页输码/点已配对电视连接。
            if (role == LanProtocol.Role.PHONE && currentPeer == null && LanPrefs.autoConnect) {
                val target = recentTv()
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
            if (LanPrefs.autoSync && currentPeer != null && System.currentTimeMillis() - lastSyncAt >= SYNC_INTERVAL_MS) syncNow()
            main.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    private fun update(transform: (LanState) -> LanState) {
        // 发现线程（devices 刷新）、socket 读线程（弹幕/同看/播控）与主线程都会更新快照：
        // 必须用原子 CAS 更新，否则后写的旧快照会把刚写入的 connected/pin 覆盖回 null。
        stateFlow.update(transform)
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
