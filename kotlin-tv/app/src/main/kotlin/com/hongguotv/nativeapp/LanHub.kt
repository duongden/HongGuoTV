// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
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
        /** 仅第二层主动播放页非空；首页第一层视频流（feed 预览）不算「用户正在看这部剧」。 */
        fun explicitPlayback(): LanModels.Playback? = null
        /** 打开 App 前历史记录里最近观看的一条；用于「自动流转最近观看」，不受首页 feed 写历史污染。 */
        fun recentPlayback(): LanModels.Playback? = null
        fun applyCommand(command: LanModels.Command)
        fun acceptHandoff(playback: LanModels.Playback)
        fun showRemoteDanmaku(danmaku: LanModels.Danmaku)
        /** 本地资料库是否已异步加载完成；未就绪时不可读写收藏/历史。 */
        fun isLibraryReady(): Boolean = true
        /** 库就绪后执行（已就绪则立即执行，加载中则排队到加载完成回调）。 */
        fun runWhenLibraryReady(block: () -> Unit) = block()
        /** 构建本机同步包；库未就绪时返回 null，由 [LanHub] 等就绪后补发。 */
        fun buildSyncPayload(): JSONObject?
        fun applySyncPayload(data: JSONObject): String
        /** 接收过程中的临时落盘目录（应用私有 cache），校验通过后由 [publishIncomingFile] 发布到公共下载目录。 */
        fun incomingTempDir(): File
        /** 把校验完成的临时文件发布到公共 Download/红果TV；返回展示路径，失败返回 null。 */
        fun publishIncomingFile(name: String, temp: File): String?
        /** 收到 APK 且成功落盘后回调，由上层申请安装权限并拉起系统安装器。 */
        fun onIncomingApk(path: String) = Unit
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
     * 手机侧本地设备标识（首次安装生成），不再作为认证凭证；
     * 真正的免密认证使用首次配对时电视下发并按电视保存的 32B 共享密钥 [TrustedTv.token]。
     */
    private val clientToken: String = prefs.getString("clientToken", null) ?: randomHex(16).also {
        prefs.edit().putString("clientToken", it).apply()
    }
    /** 电视端保存的已配对设备共享密钥（deviceId → secret），免码重连时以 HMAC 校验。 */
    private val trustedTokens = ConcurrentHashMap<String, String>().also { putAllTrustedTokens(it) }

    private var discovery: LanDiscovery? = null
    private var node: LanNode? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    /** 有在途文件传输或后台仍连着电视时持有，防止 CPU / Wi-Fi 休眠打断心跳与文件流。 */
    private val transferLock = Any()
    private var transferWakeLock: PowerManager.WakeLock? = null
    private var transferWifiLock: WifiManager.WifiLock? = null
    /** App 是否在后台：驱动锁、心跳超时与 LAN 前台保活服务。 */
    @Volatile private var backgroundIdle = false
    /** 切后台瞬间的自动重连保护窗口：即使当时无连接，也让前台服务维持短时存活完成重连。 */
    @Volatile private var backgroundReconnectUntil = 0L
    @Volatile private var lastFallbackReconnectAt = 0L
    /** 传输终态提示的自动收起任务，避免「文件传输完成」常驻页面。 */
    @Volatile private var clearTransferStatusRunnable: Runnable? = null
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
    /** 保护接收文件流的写入与关闭跨线程互斥（读线程写块，主线程收尾/退后台）。 */
    private val fileLock = Any()
    @Volatile private var currentPeer: LanProtocol.Device? = null
    private var lastSyncAt = 0L
    private var lastSyncRequestAt = 0L
    /** 手机侧最近一次收到电视 PLAY_STATE 的时刻，用于心跳偶发丢失时主动拉取。 */
    private var lastRemotePlayStateAt = 0L
    /** 仅约束后台自动同步：频繁断连重连不反复全量同步；手动点同步不受此限制。 */
    @Volatile private var lastAutoSyncAt = 0L
    /** 同步发送失败后的静默重试任务，避免首包撞上握手窗口就长期挂「发送失败」。 */
    @Volatile private var syncRetryRunnable: Runnable? = null
    private var syncRetryAttempts = 0
    /** 配对/连接状态提示的自动收起任务：换 Wi-Fi 或连接失败后不能让提示条永久挂在页面下方。 */
    @Volatile private var clearPairMessageRunnable: Runnable? = null
    /** 手机端发出视频流转后在等的电视回执；收到 ACK 或超时才结算，杜绝「假成功」。 */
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
    /** 本次连接使用的目标电视共享密钥（首次配对成功后由电视下发）。 */
    @Volatile private var activeSecret: String = ""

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
        private const val APP_LAN_VERSION = "lan-2026-12-24-v12"
        /** 已确认在同一子网仍连不上时的统一文案：底层 socket 异常只写日志，不进 UI。 */
        private const val LAN_CONNECT_FAILED_TEXT = "连不上这台电视，请确认电视已打开「互联」"
        /** 目标 IP 与本机当前 Wi-Fi 不同子网时的明确提示，不再发起无意义的 TCP 连接。 */
        private const val LAN_DIFFERENT_SUBNET_TEXT = "手机与电视不在同一 Wi-Fi，请先切换到电视所在网络后再连接"
        private const val REPORT_INTERVAL_MS = 1_500L
        private const val RECONNECT_INTERVAL_MS = 1_500L
        /** 手机切后台时的心跳容忍窗口；配合前台保活服务，避免短暂调度抖动被误判掉线。 */
        private const val BACKGROUND_PONG_TIMEOUT_MS = 45_000L
        /** 后台广播丢失导致设备表为空时，用已信任电视地址直连兜底的最小间隔。 */
        private const val FALLBACK_RECONNECT_INTERVAL_MS = 3_000L
        /** 切后台时无连接但已配对电视时的短时前台保活窗口，避免进程在重连前被冻结。 */
        private const val BACKGROUND_RECONNECT_WINDOW_MS = 20_000L
        private const val SYNC_INTERVAL_MS = 60_000L
        /** 同一轮资料同步的最小发送间隔，防止建连与心跳叠加发双份。 */
        private const val SYNC_MIN_INTERVAL_MS = 3_000L
        /** 后台自动触发的全量同步最小间隔；手动点「同步」永远放行。 */
        private const val AUTO_SYNC_MIN_INTERVAL_MS = 30_000L
        /** 自动流转最近观看：同一台电视同一剧同一集在此时间窗内不因进度变化重复推；手动流转永远放行。 */
        private const val AUTO_FLOW_RECENT_COOLDOWN_MS = 10 * 60_000L
        /** 视频流转回执超时：旧端不回 ACK 时按此兜底，不长时间悬挂。 */
        private const val HANDOFF_ACK_TIMEOUT_MS = 5_000L
        private const val MAX_SYNC_PARTS = 128
        private const val MAX_SYNC_ASSEMBLY_BYTES = 8 * 1024 * 1024
        private const val SYNC_ASSEMBLY_TTL_MS = 30_000L
        /** 「自动流转最近观看」上次流转的签名与时间戳（`签名|时间戳`），跨后台断联与进程重启去重。 */
        private const val KEY_AUTO_FLOW_RECENT_LAST = "auto_flow_recent_last"
        /** 连上后等电视第一条心跳的最长时间；超时按「电视未播放」处理。 */
        private const val AUTO_FLOW_RECENT_SETTLE_MS = 1_800L
        private const val SYNC_SEND_FAILED = "同步发送失败，请检查连接"
        private const val SYNC_RETRY_MAX = 2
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
                update { st ->
                    st.copy(
                        connected = alive,
                        pairMessage = "",
                        syncStatus = if (st.syncStatus == SYNC_SEND_FAILED) "" else st.syncStatus,
                    )
                }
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
        try {
            val self = LanProtocol.Device(
                id = deviceId,
                name = deviceName,
                role = role,
                tcpPort = LanProtocol.DEFAULT_TCP_PORT,
                address = address.hostAddress.orEmpty(),
                appVersionCode = localVersionCode(),
                appVersionName = localVersionName(),
            )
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
            n.setPongTimeoutMs(if (backgroundIdle) BACKGROUND_PONG_TIMEOUT_MS else LanProtocol.PONG_TIMEOUT_MS)
            node = n
            discovery = d
            cancelPairMessageTask()
            update {
                it.copy(
                    available = true,
                    selfAddress = address.hostAddress.orEmpty(),
                    message = if (role == LanProtocol.Role.TV) "打开了投播与互动通道" else "正在寻找同一 Wi-Fi 下的电视…",
                    pin = if (role == LanProtocol.Role.TV) n.issuePin() else "",
                    connected = null,
                    pairMessage = "",
                    devices = d.devices().filter { it.role != role },
                )
            }
            logLan("started addr=${address.hostAddress} nodePort=${n.tcpPort} version=$APP_LAN_VERSION")
            syncTransferLocks()
            main.postDelayed(reportTick, REPORT_INTERVAL_MS)
            // 回前台立刻尝试一次已记住电视的免码重连，随后由 reconnectTick 周期兜底。
            main.post(reconnectTick)
            main.postDelayed(syncTick, SYNC_INTERVAL_MS)
        } catch (e: Exception) {
            // 启动失败要允许下次回前台重试，不能把 started 永久卡在 true。
            started = false
            runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
            multicastLock = null
            update { it.copy(available = false, message = "局域网通道启动失败，请确认已连接 Wi-Fi") }
            logLan("start failed: ${e.message}")
        }
    }

    private fun backgroundReconnectWindowActive(): Boolean =
        backgroundIdle && role == LanProtocol.Role.PHONE && LanPrefs.autoConnect &&
            recentTv() != null && System.currentTimeMillis() < backgroundReconnectUntil

    /** 当前是否有需要后台保活的活跃连接、在途传输或重连窗口（供前台服务被系统重建时自检）。 */
    fun hasActiveLanLink(): Boolean = started &&
        (currentPeer != null || transfers.isNotEmpty() || backgroundReconnectWindowActive())

    /**
     * App 前后台切换：
     * - 后台有连接或在途传输：启动 LAN 前台服务 + CPU/Wi-Fi/多播锁，放宽心跳超时，保证不断联；
     * - 后台无连接无传输：释放多播锁与前台服务，不阻止 Wi-Fi 休眠。
     */
    fun setBackground(background: Boolean) {
        backgroundIdle = background
        if (background && currentPeer == null && role == LanProtocol.Role.PHONE &&
            LanPrefs.autoConnect && recentTv() != null
        ) {
            // 切后台瞬间恰好断连时，给前台服务一个短时重连窗口，防止进程在自动重连前被冻结。
            backgroundReconnectUntil = System.currentTimeMillis() + BACKGROUND_RECONNECT_WINDOW_MS
        } else if (!background) {
            backgroundReconnectUntil = 0L
        }
        node?.setPongTimeoutMs(if (background) BACKGROUND_PONG_TIMEOUT_MS else LanProtocol.PONG_TIMEOUT_MS)
        syncTransferLocks()
        logLan("setBackground=$background connected=${currentPeer?.id ?: "null"} activeLink=${hasActiveLanLink()}")
        // 回前台立刻以真实 TCP 对端校准连接态，不让后台期间的僵死连接多留一拍。
        if (!background) main.post { reconcile() }
    }

    /**
     * 统一维护锁与前台服务：
     * - 有在途文件传输，或后台仍连着电视时持 CPU/Wi-Fi 锁，防止 Doze / Wi-Fi 休眠掐断心跳与文件流；
     * - 部分手机/电视 Wi-Fi 芯片过滤广播帧，需要 MulticastLock 才能稳定收到 UDP 心跳；
     *   前台、已连接或有传输时持有；后台空闲时释放以免阻止 Wi-Fi 休眠；
     * - 仅「后台 + 有连接/传输」时启动 [LanKeepAliveService]，把进程提到前台优先级，
     *   否则系统冻结主线程 Handler 后再多的锁也救不回 TCP 长连接。
     */
    private fun syncTransferLocks() {
        synchronized(transferLock) {
            val needWakeLocks = started && (transfers.isNotEmpty() || (backgroundIdle && currentPeer != null))
            if (needWakeLocks) {
                if (transferWakeLock == null) {
                    val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    transferWakeLock = runCatching {
                        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hongguotv-lan:transfer")?.apply { acquire() }
                    }.getOrNull()
                }
                if (transferWifiLock == null) {
                    val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    // Android 14 起 HIGH_PERF 已弃用且系统默认映射为 LOW_LATENCY；旧系统仍用 HIGH_PERF 保活。
                    val wifiMode = if (Build.VERSION.SDK_INT >= 34) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    transferWifiLock = runCatching {
                        wm?.createWifiLock(wifiMode, "hongguotv-lan:transfer")?.apply { acquire() }
                    }.getOrNull()
                }
            } else {
                transferWakeLock?.takeIf { it.isHeld }?.let { runCatching { it.release() } }
                transferWifiLock?.takeIf { it.isHeld }?.let { runCatching { it.release() } }
                transferWakeLock = null
                transferWifiLock = null
            }
            val needMulticast = started && (!backgroundIdle || currentPeer != null || transfers.isNotEmpty())
            if (needMulticast) {
                if (multicastLock == null) {
                    multicastLock = runCatching {
                        val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                        wm?.createMulticastLock("hongguotv-lan")?.apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                    }.getOrNull()
                }
            } else {
                runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
                multicastLock = null
            }
        }
        // 只在手机端需要；服务启停不放在 transferLock 内，避免与系统回调互等。
        val needForeground = role == LanProtocol.Role.PHONE &&
            started && backgroundIdle &&
            (currentPeer != null || transfers.isNotEmpty() || backgroundReconnectWindowActive())
        LanKeepAliveService.sync(app, needForeground)
    }

    /** App 切后台：停掉广播与心跳省电；进程仍在，回前台可秒恢复。 */
    fun stop() {
        if (started) logLan("stop connected=${stateFlow.value.connected?.id ?: "null"}")
        started = false
        backgroundReconnectUntil = 0L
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
        syncTransferLocks()
        update { it.copy(available = false, connected = null, pin = "", devices = emptyList(), remotePlayback = null, homeResume = null) }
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
        // 换 Wi-Fi 后旧电视 IP 与本机不在同一子网：直接给出明确原因，不发起 2.5s 超时的 TCP 连接，
        // 更不把底层 socket 异常或其他误导性「连接失败」文案显示到页面底部。
        if (role == LanProtocol.Role.PHONE && !LanProtocol.isTargetInLocalSubnet(device.address)) {
            update { it.copy(pairingWith = null) }
            showPairMessage(LAN_DIFFERENT_SUBNET_TEXT, 6_000L)
            logLan("connect aborted: different subnet target=${device.address} self=${stateFlow.value.selfAddress}")
            return
        }
        if (node == null) {
            update { it.copy(pairingWith = null) }
            showPairMessage(stateFlow.value.message.ifBlank { "局域网通道尚未就绪，请重试" }, 6_000L)
            logLan("connect aborted: node=null started=$started")
            return
        }
        val cleanPin = pin?.filter { it.isDigit() }?.take(6)?.takeIf { it.length == 6 }
        val token = findTrusted(device)?.token
        logLan("connect request id=${device.id} addr=${device.address}:${device.tcpPort} pin=${cleanPin != null} token=${!token.isNullOrBlank()} cur=${stateFlow.value.connected?.id ?: "null"}")
        update { it.copy(pairingWith = device) }
        showPairMessage("正在连接 ${device.name}…", 20_000L)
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
        // 带上端口：电视重启换端口后，旧端口兜底与新端口 BEACON 可各自尝试，互不挡路。
        val key = "${device.id}|${device.address}|${device.tcpPort}"
        if (!connectingTargets.add(key)) return
        connectExecutor.execute {
            try {
                if (!started || node == null) return@execute
                val ok = runCatching {
                    node?.let { n ->
                        activeSecret = clientTokenFor(device)
                        n.setSelfToken(activeSecret)
                        n.connectTo(device, pin = pin, token = token)
                    }
                }.getOrDefault(false) == true
                logLan("connect result ok=$ok target=${device.id}@${device.address}:${device.tcpPort}")
                if (!ok) {
                    main.post {
                        // 只处理当前仍在等待的手动目标：连续点两台电视时，先失败的那一路
                        // 不能清掉后一路的 pairingWith，也不能抢占它的「正在连接」提示。
                        val manual = stateFlow.value.pairingWith
                        val isCurrentManual = manual != null &&
                            (manual.id == device.id || manual.address == device.address)
                        if (isCurrentManual) {
                            val wasConnecting = stateFlow.value.pairMessage.startsWith("正在连接")
                            update { it.copy(pairingWith = null) }
                            if (wasConnecting) showPairMessage(LAN_CONNECT_FAILED_TEXT, 6_000L)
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
        handlePeerLost(notify = true)
    }

    // ---------------------------------------------------------------- 业务动作

    /** 手机「接过来在手机看」：不推流，直接在本地打开对端正在播的同一剧/集/进度。 */
    fun handoffFromRemote(playback: LanModels.Playback) {
        if (playback.seriesId.isBlank()) return
        // 刚从电视接过来看的剧，自动流转不得再把它推回电视，否则两端来回抢播。
        currentPeer?.let { lastIncomingHandoffKey = "${it.id}|${playback.seriesId}|${playback.episodeIndex}" }
        hooks?.acceptHandoff(playback)
        hooks?.toast("已接过来：《${playback.title}》${playback.episodeLabel}")
    }

    /**
     * 「自动流转在看视频」开关：只在第二层主动播放页起播时生效，若已连电视且开关开启，
     * 自动把当前进度推给电视流转；静默执行，不弹 toast、不打断手机播放。
     * 首页第一层视频流归「自动流转最近观看」管，不在此列；
     * 仅手机端生效，且「同一台电视 + 同一剧同一次播放」只自动推一次（避免循环流转/反复争抢）。
     */
    @Volatile private var lastAutoHandoffKey = ""
    /** 手机从电视接过来的剧/集：自动流转跳过，防止两端来回抢播。 */
    @Volatile private var lastIncomingHandoffKey = ""
    fun autoHandoffIfEnabled() {
        if (role != LanProtocol.Role.PHONE || !LanPrefs.autoHandoff) return
        if (hooks?.explicitPlayback() == null) return
        val peer = currentPeer ?: return
        val pb = hooks?.currentPlayback() ?: return
        if (pb.seriesId.isBlank() || !pb.playing) return
        val key = "${peer.id}|${pb.seriesId}|${pb.episodeIndex}"
        if (key == lastAutoHandoffKey || key == lastIncomingHandoffKey) return
        lastAutoHandoffKey = key
        val ok = sendHandoffPacket(peer.id, pb, seq.incrementAndGet())
        logLan("autoHandoff ok=$ok series=${pb.seriesId} ep=${pb.episodeIndex} pos=${pb.positionMs}")
    }

    /** 手动断开/配对变化时清空自动流转去重。 */
    fun resetAutoHandoff() {
        lastAutoHandoffKey = ""
        lastIncomingHandoffKey = ""
    }

    /**
     * 「自动流转最近观看」去重签名与最近一次推送时间（格式 `签名|时间戳`），持久化保存：
     * 手机切后台断联、回前台重连，甚至进程重启后仍生效，不会把电视正在播的进度拉回旧位置。
     * 仅约束后台自动流转；用户手动点「流转」从不查这个签名。
     */
    @Volatile private var lastAutoFlowRecentKey = prefs.getString(KEY_AUTO_FLOW_RECENT_LAST, "").orEmpty()

    private fun autoFlowRecentKey(peerId: String, seriesId: String, episodeIndex: Int, positionMs: Long): String =
        "$peerId|$seriesId|$episodeIndex|$positionMs"

    private fun autoFlowRecentBaseKey(peerId: String, seriesId: String, episodeIndex: Int): String =
        "$peerId|$seriesId|$episodeIndex"

    /** 兼容旧版只存签名的格式；旧格式时间戳按 0 处理。 */
    private fun parseAutoFlowRecentKey(raw: String): Pair<String, Long> {
        val idx = raw.lastIndexOf('|')
        if (idx <= 0) return raw to 0L
        val at = raw.substring(idx + 1).toLongOrNull() ?: return raw to 0L
        return raw.substring(0, idx) to at
    }

    private fun rememberAutoFlowRecent(key: String) {
        val raw = "$key|${System.currentTimeMillis()}"
        lastAutoFlowRecentKey = raw
        prefs.edit().putString(KEY_AUTO_FLOW_RECENT_LAST, raw).apply()
    }
    /** 本次建立连接是否已做过自动流转决策；收到电视心跳或兜底超时只决策一次。 */
    @Volatile private var autoFlowRecentDecided = false
    private var autoFlowRecentFallback: Runnable? = null

    private fun cancelAutoFlowRecentFallback() {
        autoFlowRecentFallback?.let { main.removeCallbacks(it) }
        autoFlowRecentFallback = null
    }

    /**
     * 「自动流转最近观看」开关：连上电视时，若电视没有在播、且用户不是在第二层主动播放页看剧，
     * 就把打开 App 前历史记录里最近观看的一条流转到电视；首页第一层视频流不拦它。
     * 电视正在播时不推、也不自动接回手机——只靠「自动同步数据」把电视进度同步到手机，
     * 想接回手机由用户手动点「接过来在手机看」。
     *
     * 电视心跳可能在建连后 1.5s 才到，因此由 [onStateChanged] 延迟兜底调用一次（pb = null）。
     */
    private fun autoFlowRecentIfEnabled(pb: LanModels.Playback?) {
        if (role != LanProtocol.Role.PHONE || !LanPrefs.autoFlowRecent) return
        val peer = currentPeer ?: return
        if (autoFlowRecentDecided) return
        autoFlowRecentDecided = true
        cancelAutoFlowRecentFallback()
        // 电视正在播（含开机推荐放映）→ 不打断电视，只同步数据；接回手机由用户手动触发。
        if (pb?.playing == true) return
        // 用户已在第二层播放页主动看某部剧时让位给「自动流转在看视频」，避免两个开关推不同内容。
        if (hooks?.explicitPlayback() != null) return
        val rawRecent = hooks?.recentPlayback() ?: return
        if (rawRecent.seriesId.isBlank()) return
        // 最近观看取本机实时历史第一条（播放中每 5 秒落盘、退出/暂停即时落盘）；
        // 若自动同步或电视心跳已把同剧同集推到更新位置，取较大值，避免自动流转把电视拉回旧进度。
        val remote = stateFlow.value.remotePlayback
        val recent = if (remote != null && remote.seriesId == rawRecent.seriesId &&
            remote.episodeIndex == rawRecent.episodeIndex
        ) rawRecent.copy(positionMs = maxOf(rawRecent.positionMs, remote.positionMs)) else rawRecent
        val key = autoFlowRecentKey(peer.id, recent.seriesId, recent.episodeIndex, recent.positionMs)
        val baseKey = autoFlowRecentBaseKey(peer.id, recent.seriesId, recent.episodeIndex)
        val (lastKey, lastAt) = parseAutoFlowRecentKey(lastAutoFlowRecentKey)
        if (key == lastKey) return
        // 频繁断连重连 + 自动同步把电视进度写回手机历史时，签名里的 positionMs 会跟着变；
        // 同一台电视同一剧同一集在冷却窗内不再重复推，避免暂停态被反复拉起。换剧/换集/换电视或超窗仍正常自动流转。
        if (lastKey.startsWith("$baseKey|") && System.currentTimeMillis() - lastAt < AUTO_FLOW_RECENT_COOLDOWN_MS) return
        val ok = sendHandoffPacket(peer.id, recent.copy(playing = false), seq.incrementAndGet())
        if (ok) rememberAutoFlowRecent(key)
        logLan("autoFlowRecent ok=$ok series=${recent.seriesId} ep=${recent.episodeIndex} pos=${recent.positionMs}")
    }

    /**
     * 视频流转：把本机当前播放的同剧同集同秒推给电视，等电视回执才算成功。
     * 手机端弹「电视已流转播放」只在收到 [LanProtocol.Type.HANDOFF_ACK] 后触发。
     *
     * [explicit] 由播放页直接传入本页会话的播放态，绕开全局活跃会话的注册/释放时序；
     * 没有活跃播放器时（如首次流转成功后退回「连接电视」页再次点「视频流转」）
     * 回退到手机最近观看的一条，不再误报「手机当前未在播放」。
     */
    fun handoff(explicit: LanModels.Playback? = null) {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备配对连接")
            return
        }
        val playback = explicit?.takeIf { it.seriesId.isNotBlank() }
            ?: hooks?.currentPlayback()?.takeIf { it.seriesId.isNotBlank() }
            ?: recentHandoffPlayback()
            ?: run {
                // 连历史里都没有可流转的内容时才给出引导。
                if (stateFlow.value.remotePlayback?.seriesId?.isNotBlank() == true) {
                    hooks?.toast("手机当前未在播放，可点上方「视频流转至手机播放」，或先在播放页打开要流转的剧")
                } else {
                    hooks?.toast("请先在手机播放页打开视频，再点「流转」推到电视")
                }
                return
            }
        logLan("handoff series=${playback.seriesId} ep=${playback.episodeIndex} pos=${playback.positionMs} explicit=${explicit != null}")
        val reqId = seq.incrementAndGet()
        if (!sendHandoffPacket(peer.id, playback, reqId)) {
            hooks?.toast("发送失败，请检查连接")
            return
        }
        lastAutoHandoffKey = "${peer.id}|${playback.seriesId}|${playback.episodeIndex}"
        // 手动流转永远放行：不查本节流的任何自动开关/去重键/冷却窗。
        // 只把后台自动流转的签名对齐到本次内容，避免紧接着重连时后台拿旧进度覆盖电视。
        rememberAutoFlowRecent(autoFlowRecentKey(peer.id, playback.seriesId, playback.episodeIndex, playback.positionMs))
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

    /**
     * 手动流转的无活跃播放器兜底：取手机历史里最近观看的一条。
     * 若与电视当前正在播的是同剧同集，进度取两者较大值，避免二次流转把电视进度拉回旧位置。
     */
    private fun recentHandoffPlayback(): LanModels.Playback? {
        val recent = hooks?.recentPlayback()?.takeIf { it.seriesId.isNotBlank() } ?: return null
        val remote = stateFlow.value.remotePlayback
        return if (remote != null && remote.seriesId == recent.seriesId && remote.episodeIndex == recent.episodeIndex) {
            recent.copy(positionMs = maxOf(recent.positionMs, remote.positionMs))
        } else recent
    }

    /** 发送视频流转包；分集列表过长超单帧上限时降级为不带分集，由对端拉详情兜底。 */
    private fun sendHandoffPacket(peerId: String, playback: LanModels.Playback, requestId: Long): Boolean {
        val full = node?.send(peerId, LanProtocol.Type.HANDOFF, LanModels.handoffJson(playback, requestId)) == true
        if (full || playback.episodes.isEmpty()) return full
        logLan("handoff oversized, retry without episodes requestId=$requestId")
        return node?.send(peerId, LanProtocol.Type.HANDOFF, LanModels.handoffJson(playback, requestId, false)) == true
    }

    /**
     * 断开/换对端时只清理在途回执；自动流转去重键故意保留：
     * 手机切后台断联、回前台自动重连属于同一台电视的同一次观看，
     * 若清空去重键会把电视正在播的进度反复拉回手机历史里的旧位置。
     */
    private fun cancelPairMessageTask() {
        clearPairMessageRunnable?.let { main.removeCallbacks(it) }
        clearPairMessageRunnable = null
    }

    /** 设置配对/连接提示，并在 TTL 到点后自动收起（仅收起同一条文案，避免误清新提示）。 */
    private fun showPairMessage(text: String, ttlMs: Long = 0L) {
        cancelPairMessageTask()
        update { it.copy(pairMessage = text) }
        if (text.isBlank() || ttlMs <= 0L) return
        val task = Runnable {
            clearPairMessageRunnable = null
            update { st -> if (st.pairMessage == text) st.copy(pairMessage = "") else st }
        }
        clearPairMessageRunnable = task
        main.postDelayed(task, ttlMs)
    }

    private fun clearTransientPeerState() {
        pendingHandoff?.let { main.removeCallbacks(it.ackRunnable) }
        pendingHandoff = null
        clearTransferStatusRunnable?.let { main.removeCallbacks(it) }
        clearTransferStatusRunnable = null
        syncRetryRunnable?.let { main.removeCallbacks(it) }
        syncRetryRunnable = null
        syncRetryAttempts = 0
        cancelPairMessageTask()
        update { st ->
            var next = st
            if (st.transferStatus.isNotBlank()) next = next.copy(transferStatus = "")
            if (st.syncStatus == SYNC_SEND_FAILED) next = next.copy(syncStatus = "")
            if (st.pairMessage.isNotBlank()) next = next.copy(pairMessage = "")
            next
        }
        cancelAutoFlowRecentFallback()
        lastRemotePlayStateAt = 0L
    }

    /** 对端连接丢失（网络断联 / 主动断开）时清理连接态并给手机端明确提示。 */
    private fun handlePeerLost(notify: Boolean) {
        clearTransientPeerState()
        update { it.copy(connected = null, remotePlayback = null, homeResume = null) }
        syncTransferLocks()
        if (notify && role == LanProtocol.Role.PHONE) hooks?.toast("已与电视断开")
        // 断连后立刻复位直连兜底节流并补一次自动重连，不必等下一轮 tick 或手动点扫描。
        // 后台断连时开短时前台保活窗口，避免服务刚停、进程被冻结而重连任务根本没机会跑。
        if (role == LanProtocol.Role.PHONE && LanPrefs.autoConnect) {
            lastFallbackReconnectAt = 0L
            if (backgroundIdle && recentTv() != null) {
                backgroundReconnectUntil = System.currentTimeMillis() + BACKGROUND_RECONNECT_WINDOW_MS
                syncTransferLocks()
            }
            main.postDelayed({ tryAutoReconnectNow() }, 400L)
        }
    }

    /** 手机副屏发播控指令。 */
    fun sendCommand(
        action: LanProtocol.Action,
        positionMs: Long = 0L,
        deltaMs: Long = 0L,
        episodeIndex: Int = -1,
        volume: Int = -1,
        seriesId: String = "",
        keyCode: Int = 0,
    ) {
        val peer = currentPeer ?: return
        val cmd = LanModels.Command(action, positionMs, deltaMs, episodeIndex, volume, seriesId, keyCode)
        node?.send(peer.id, LanProtocol.Type.COMMAND, cmd.toJson())
    }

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

    /**
     * 发起一次局域网资料双向同步。
     * [manual] 为 true（用户主动点「同步」）时永远放行，不受自动节流限制；
     * 自动触发仍保留 3 秒防双发 + 30 秒重连去抖。
     */
    fun syncNow(manual: Boolean = false) {
        val peer = currentPeer ?: run {
            hooks?.toast("请先与另一台设备连接")
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && now - lastSyncRequestAt < SYNC_MIN_INTERVAL_MS) return
        lastSyncRequestAt = now
        if (manual) lastAutoSyncAt = now
        syncRetryAttempts = 0
        sendSync(peer, manual)
    }

    /** 同步发送成功后清掉旧的失败提示，避免错误文案长期挂在连接面板。 */
    private fun clearSyncSendFailure() {
        update { st -> if (st.syncStatus == SYNC_SEND_FAILED) st.copy(syncStatus = "") else st }
    }

    private fun scheduleSyncRetry(peer: LanProtocol.Device, manual: Boolean, askReply: Boolean = manual) {
        if (syncRetryAttempts >= SYNC_RETRY_MAX || (!LanPrefs.autoSync && !manual)) return
        syncRetryRunnable?.let { main.removeCallbacks(it) }
        syncRetryAttempts++
        val runnable = Runnable {
            syncRetryRunnable = null
            if (started && currentPeer?.id == peer.id && node?.hasReadyPeer(peer.id) == true) {
                sendSync(peer, manual, askReply)
            }
        }
        syncRetryRunnable = runnable
        main.postDelayed(runnable, 1_500L * syncRetryAttempts)
    }

    private fun sendSync(peer: LanProtocol.Device, manual: Boolean, askReply: Boolean = manual) {
        // 会话尚未完成加密握手或刚关闭时静默跳过，由重试/下一轮 tick 补发，
        // 不再把建连瞬间误判成「同步发送失败，请检查连接」。
        if (node?.hasReadyPeer(peer.id) != true) {
            scheduleSyncRetry(peer, manual, askReply)
            return
        }
        // Library 是异步加载的：冷启动期间连上电视时 index 可能为 null，
        // 此时直接构建同步包会抛 "Load the local library before accessing it" 杀主线程。
        // 库就绪后自动补发，既不崩溃也不丢首次同步。
        val payload = runCatching { hooks?.buildSyncPayload() }.getOrNull()
        if (payload == null) {
            hooks?.runWhenLibraryReady {
                if (started && currentPeer?.id == peer.id && node?.hasReadyPeer(peer.id) == true) {
                    sendSync(peer, manual, askReply)
                }
            }
            return
        }
        // 单帧上限 512KB；收藏/历史/观看流水较多的设备整包会超限，必须按条目分片，
        // 否则连接成功后首次自动同步就会失败（旧实现还会把会话直接关掉）。
        val parts = com.hongguotv.core.LanSyncChunker.split(payload)
        val syncId = UUID.randomUUID().toString()
        var failed = false
        var oversized = false
        if (parts.size == 1) {
            failed = node?.send(peer.id, LanProtocol.Type.SYNC_DATA, parts[0]) != true
        } else {
            parts.forEachIndexed { index, part ->
                val wrapper = JSONObject()
                    .put("syncId", syncId)
                    .put("seq", index)
                    .put("total", parts.size)
                    .put("part", part)
                if (wrapper.toString().toByteArray(Charsets.UTF_8).size > LanProtocol.MAX_JSON_BYTES) {
                    oversized = true
                    return@forEachIndexed
                }
                if (node?.send(peer.id, LanProtocol.Type.SYNC_DATA, wrapper) != true) failed = true
            }
        }
        if (parts.size > 1) {
            android.util.Log.i("LanHub", "sync split into ${parts.size} chunks")
        }
        if (oversized) {
            android.util.Log.w("LanHub", "sync chunk oversized, skip (peer=${peer.name})")
            return
        }
        if (failed) {
            android.util.Log.w("LanHub", "sync send failed (peer=${peer.name}, chunks=${parts.size})")
            update { it.copy(syncStatus = SYNC_SEND_FAILED) }
            scheduleSyncRetry(peer, manual, askReply)
        } else {
            clearSyncSendFailure()
            // 手动点同步顺带请对端回发一份：否则只有本机 → 对端单向，
            // 对端刚播的历史要等它自己也点一次或下一轮自动同步才回来。
            if (askReply) node?.send(peer.id, LanProtocol.Type.SYNC_REQUEST, JSONObject())
        }
    }

    /** 后台自动同步统一入口：频繁断联重连时不反复全量同步；用户手动点同步不走这里。 */
    private fun autoSyncIfDue() {
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncAt < AUTO_SYNC_MIN_INTERVAL_MS) return
        lastAutoSyncAt = now
        syncNow(manual = false)
    }

    /** 是否有在途文件传输（用于「更新电视红果TV」避免重复推同一个包）。 */
    fun hasActiveTransfer(): Boolean = synchronized(transferLock) { transfers.isNotEmpty() }

    /** 发起手机向电视传送文件（离线片源/备份）。 */
    fun sendFile(file: File, kind: String = "MEDIA") {
        val peer = currentPeer ?: run { hooks?.toast("请先连接另一台设备"); return }
        if (!file.isFile || file.length() <= 0L) {
            hooks?.toast("文件不存在或为空")
            return
        }
        val id = seq.incrementAndGet()
        transfers[id] = Transfer(id, file, kind, outgoing = true, received = 0L, stream = null)
        syncTransferLocks()
        val offer = LanModels.FileOffer(id, file.name, file.length(), kind, deviceName)
        val ok = node?.send(peer.id, LanProtocol.Type.FILE_OFFER, offer.toJson()) == true
        if (!ok) {
            transfers.remove(id)
            syncTransferLocks()
            hooks?.toast("发送失败，请检查连接")
        } else {
            setTransferStatus("等待 ${peer.name} 接收 ${file.name}…")
        }
    }

    // ---------------------------------------------------------------- 消息路由

    private fun onMessage(type: LanProtocol.Type, data: JSONObject, peer: LanProtocol.Device) {
        main.post {
            when (type) {
                LanProtocol.Type.PLAY_STATE -> {
                    val pb = LanModels.Playback.fromJson(data)
                    lastRemotePlayStateAt = System.currentTimeMillis()
                    update { it.copy(remotePlayback = pb, homeResume = if (role == LanProtocol.Role.PHONE) pb else it.homeResume) }
                    if (role == LanProtocol.Role.PHONE) autoFlowRecentIfEnabled(pb)
                }
                LanProtocol.Type.STATE_REQUEST -> {
                    // 手机刚连上主动索取：电视立刻回一条当前播放态，不必等 1.5s 心跳。
                    if (role == LanProtocol.Role.TV) reportPlayState(peer)
                }
                LanProtocol.Type.COMMAND -> {
                    val cmd = LanModels.Command.fromJson(data) ?: return@post
                    hooks?.applyCommand(cmd)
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
                        ack.ok -> "电视已流转播放《${ack.title.ifBlank { p.title }}》"
                        ack.reason.isNotBlank() -> "电视流转失败：${ack.reason}"
                        else -> "电视流转失败，请检查电视端"
                    }
                    hooks?.toast(text)
                }
                LanProtocol.Type.DANMAKU -> {
                    val d = LanModels.Danmaku.fromJson(data) ?: return@post
                    hooks?.showRemoteDanmaku(d)
                    update { it.copy(lastRemoteDanmaku = d, danmakuSeq = it.danmakuSeq + 1) }
                }
                LanProtocol.Type.SYNC_DATA -> {
                    handleIncomingSync(data, peer.id)
                }
                LanProtocol.Type.SYNC_REQUEST -> {
                    // 对端点了「同步」：回发本机资料，但不再请求回发，避免来回打乒乓。
                    // 即使本机 autoSync 关闭也响应，因为这是对端显式发起的一次同步。
                    sendSync(peer, manual = true, askReply = false)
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
                                main.post { setTransferStatus("已发送 $fileName，等待对方校验…") }
                            } else {
                                // 循环中断/字节数不符：发 FILE_ERROR，绝不发 FILE_DONE，也绝不显示发送成功。
                                node?.send(
                                    targetId, LanProtocol.Type.FILE_ERROR,
                                    JSONObject().put("transferId", id).put("reason", "传输中断，文件不完整"),
                                )
                                main.post { setTransferStatus("发送失败：传输中断", autoClear = true) }
                            }
                        }.onFailure {
                            runCatching {
                                node?.send(
                                    targetId, LanProtocol.Type.FILE_ERROR,
                                    JSONObject().put("transferId", id).put("reason", it.message ?: "未知错误"),
                                )
                            }
                            main.post { setTransferStatus("发送失败：${it.message ?: "未知错误"}", autoClear = true) }
                        }
                        transfers.remove(id)
                        syncTransferLocks()
                    }, "hongguotv-lan-send-file").apply { isDaemon = true; start() }
                }
                LanProtocol.Type.FILE_REJECT -> {
                    val id = data.optLong("transferId")
                    transfers.remove(id)
                    syncTransferLocks()
                    val reason = data.optString("reason").ifBlank { "对方拒绝了文件" }
                    setTransferStatus("对方未接收文件：$reason", autoClear = true)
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
                    // 协议 v2 强制 SHA-256：缺摘要一律拒收，不再退化为仅校验长度。
                    val shaOk = declaredSha != null && temp != null && LanProtocol.sha256Hex(temp).equals(declaredSha, true)
                    val readyFile = temp?.takeIf { sizeOk && shaOk }
                    if (readyFile != null) {
                        val published = runCatching { hooks?.publishIncomingFile(t.name, readyFile) }.getOrNull()
                        if (published != null) {
                            setTransferStatus("已收到 ${t.name}", autoClear = true)
                            hooks?.toast("已收到文件：${t.name} · $published")
                            node?.send(peer.id, LanProtocol.Type.FILE_ACK, JSONObject().put("transferId", id).put("ok", true))
                            if (t.name.endsWith(".apk", ignoreCase = true)) hooks?.onIncomingApk(published)
                        } else {
                            readyFile.delete()
                            node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", id).put("reason", "保存文件失败（请检查存储权限）"))
                            setTransferStatus("文件接收失败：保存失败，请检查存储权限", autoClear = true)
                        }
                    } else {
                        temp?.delete()
                        val reason = if (!sizeOk) "文件大小或字节数不符"
                        else if (declaredSha == null) "缺少 SHA-256 摘要，拒绝接收"
                        else "SHA-256 校验失败"
                        node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", id).put("reason", reason))
                        setTransferStatus("文件接收失败：$reason", autoClear = true)
                    }
                    transfers.remove(id)
                    syncTransferLocks()
                }
                LanProtocol.Type.FILE_ACK -> {
                    val ok = data.optBoolean("ok", true)
                    setTransferStatus(if (ok) "文件传输完成" else "文件传输失败", autoClear = true)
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
                        syncTransferLocks()
                    }
                    val reason = data.optString("reason").ifBlank { "未知错误" }
                    setTransferStatus("文件传输失败：$reason", autoClear = true)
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
        // 公共 Download/红果TV 在 Android 9 及以下需要运行时存储权限；没权限就直接拒绝，
        // 避免白传一场再报保存失败。Android 10+ 走 MediaStore，不需要权限。
        if (!LanIncomingFiles.canWrite(app)) {
            node?.send(
                peer.id, LanProtocol.Type.FILE_REJECT,
                JSONObject().put("transferId", offer.transferId).put("reason", "对方设备未授予存储权限"),
            )
            hooks?.toast("未授予存储权限，无法保存到 ${LanIncomingFiles.DISPLAY_DIR}，请先允许权限")
            setTransferStatus("接收失败：未授予存储权限", autoClear = true)
            return
        }
        val dir = hooks?.incomingTempDir() ?: return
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
        syncTransferLocks()
        node?.send(peer.id, LanProtocol.Type.FILE_ACCEPT, JSONObject().put("transferId", offer.transferId))
        setTransferStatus("正在接收 ${safeName}…")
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
        val run = {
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
        // 库未加载时用空本地库合并会在加载完成后被磁盘快照覆盖，导致远端数据丢失；
        // 等库就绪后再合并。
        if (hooks?.isLibraryReady() == true) {
            run()
        } else {
            main.post {
                hooks?.runWhenLibraryReady { if (started) run() }
            }
        }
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
                syncTransferLocks()
                node?.send(peer.id, LanProtocol.Type.FILE_ERROR, JSONObject().put("transferId", chunk.transferId))
                setTransferStatus("文件接收失败", autoClear = true)
            }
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
                    update { it.copy(pin = "") }
                    showPairMessage("已与 ${peer.name} 配对", 4_000L)
                } else {
                    val entry = TrustedTv(peer.id, peer.name, peer.address, peer.tcpPort, info, info, System.currentTimeMillis())
                    trustedTvs = (trustedTvs.filter { it.id != peer.id && !(it.address == peer.address && it.port == peer.tcpPort) } + entry)
                        .sortedByDescending { it.lastConnectedAt }
                    saveTrustedTvs(trustedTvs)
                    tvClientTokens[peer.id] = info
                    saveTvClientTokens()
                    persistLatestTv()
                    val latest = recentTv()
                    update {
                        it.copy(
                            pairingWith = null,
                            trustedDevices = trustedTvs,
                            pairedTvId = latest?.id.orEmpty(),
                            pairedTvAddress = latest?.address.orEmpty(),
                            pairedTvPort = latest?.port ?: 0,
                        )
                    }
                    showPairMessage("已与 ${peer.name} 配对", 4_000L)
                }
                // 配对成功只落盘身份；connected 与「已连接」提示统一由 onStateChanged(true)
                // 设置/发出——同一次原子状态更新，绝不允许出现「提示已连接、页面未连接」。
            } else {
                // 手机端后台自动重连（pairingWith 为空）或已被新点击取代的旧目标失败不弹提示；
                // 只有「用户主动点连接且仍是当前目标」时才给反馈，避免换 Wi-Fi 后底部错误条反复闪烁。
                val manual = stateFlow.value.pairingWith
                val isCurrentManual = manual != null && peer != null &&
                    (manual.id == peer.id || manual.address == peer.address)
                if (isCurrentManual) update { it.copy(pairingWith = null) }
                if (role != LanProtocol.Role.PHONE || isCurrentManual) {
                    // 中文业务错误（配对码错误、电视拒绝等）原样展示；
                    // 底层 socket 异常（如 failed to connect to /192.168.1.3 ... after 2500ms）
                    // 只写日志、不直接透传 UI，统一用稳定中文文案，避免提示条随端口/耗时来回变。
                    val raw = info.ifBlank { "配对失败" }
                    val friendly = if (raw.any { it.code in 0x4E00..0x9FFF }) raw else LAN_CONNECT_FAILED_TEXT
                    if (friendly != LAN_CONNECT_FAILED_TEXT || stateFlow.value.pairMessage != LAN_CONNECT_FAILED_TEXT) {
                        showPairMessage(friendly, 6_000L)
                    }
                }
            }
        }
    }

    private fun onStateChanged(connected: Boolean, peer: LanProtocol.Device?) {
        main.post {
            try {
            val aliveList = node?.connectedPeers?.filter { it.role != role }?.map { it.id } ?: emptyList()
            logLan("onStateChanged connected=$connected peer=${peer?.id ?: "null"} alive=$aliveList stateConn=${stateFlow.value.connected?.id ?: "null"}")
            if (connected && peer != null) {
                val switched = stateFlow.value.connected?.id != peer.id
                if (switched) clearTransientPeerState()
                currentPeer = peer
                syncTransferLocks()
                val wasConnected = !switched
                cancelPairMessageTask()
                update { st ->
                    st.copy(
                        connected = peer,
                        pairMessage = "",
                        syncStatus = if (st.syncStatus == SYNC_SEND_FAILED) "" else st.syncStatus,
                    )
                }
                if (!wasConnected) hooks?.toast("已连接 ${peer.name}")
                // 连接建立瞬间立刻对齐播放状态：此前手机端 remotePlayback 只能等电视端
                // 1.5s 周期心跳单向推送，若此刻电视会话尚未注册或状态包刚好错过，
                // 手机连接页就会显示「电视端尚未开始播放」，即使电视正在播。
                if (role == LanProtocol.Role.TV) {
                    reportPlayState(peer)
                } else {
                    node?.send(peer.id, LanProtocol.Type.STATE_REQUEST)
                }
                // 首次同步统一由 onStateChanged 触发，避免这里重复发一轮；
                // 「自动同步数据」关闭时仍保持连接，只是不自动发同步包（可手动点同步）。
                if (LanPrefs.autoSync) autoSyncIfDue()
                // 连上电视后不立刻推手机历史：先等电视第一条心跳（约 1.5s），
                // 电视在播就不推、不打断（进度同步由「自动同步数据」负责）；电视没播再由「自动流转最近观看」推手机历史。
                if (role == LanProtocol.Role.PHONE) {
                    // 电视的即时 PLAY_STATE 可能先于本回调落地；若已据此决策，
                    // 就不能再重置，否则「电视正在播」会被误判成没播而推手机历史。
                    if (stateFlow.value.remotePlayback?.seriesId?.isNotBlank() == true) {
                        autoFlowRecentDecided = true
                        cancelAutoFlowRecentFallback()
                    } else {
                        autoFlowRecentDecided = false
                        cancelAutoFlowRecentFallback()
                        val fallback = Runnable { autoFlowRecentIfEnabled(null) }
                        autoFlowRecentFallback = fallback
                        main.postDelayed(fallback, AUTO_FLOW_RECENT_SETTLE_MS)
                    }
                    // 手机正在全屏主动看剧时不等待电视心跳，直接由「自动流转在看视频」补推。
                    if (hooks?.explicitPlayback() != null) autoHandoffIfEnabled()
                }
            } else {
                // 以真实会话为准：若回调乱序（旧会话断开晚于新会话建立）导致误报断开，
                // 只要 node 仍有对端存活就保持连接，避免「通知已连接、页面未连接」。
                val alive = node?.connectedPeers?.firstOrNull { it.role != role }
                if (alive != null) {
                    currentPeer = alive
                    syncTransferLocks()
                    cancelPairMessageTask()
                    update { it.copy(connected = alive, pairMessage = "") }
                    return@post
                }
                handlePeerLost(notify = true)
            }
            } catch (t: Throwable) {
                // 业务 hooks（如异步加载中的本地库）偶发异常不得杀掉主线程。
                logLan("onStateChanged error: ${t.javaClass.simpleName}: ${t.message}")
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

    /** 最近一次配对电视的局域网 IP，供 ADB 扫描优先探测。 */
    fun lastKnownTvAddress(): String = recentTv()?.address.orEmpty()

    private fun findTrusted(device: LanProtocol.Device): TrustedTv? =
        trustedTvs.firstOrNull { it.id == device.id }
            ?: trustedTvs.firstOrNull { it.address == device.address && it.port == device.tcpPort }

    /** 取该电视在首次配对时下发的共享密钥；未配对时返回空串，由配对码流程生成新密钥。 */
    private fun clientTokenFor(device: LanProtocol.Device): String =
        findTrusted(device)?.token.orEmpty()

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
            clearTransientPeerState()
            update { it.copy(connected = null, remotePlayback = null, homeResume = null) }
        }
        resetAutoHandoff()
        // 取消信任后重配同一台电视时允许重新自动流转一次。
        if (lastAutoFlowRecentKey.startsWith("${target.id}|")) {
            lastAutoFlowRecentKey = ""
            prefs.edit().remove(KEY_AUTO_FLOW_RECENT_LAST).apply()
        }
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

    /**
     * 自动重连目标：与手动「免码连接」用同一套信任匹配口径。
     * - 端口取 BEACON 实时值（电视重启后 9899 被占用会换随机端口，写死历史 port 必连不上）；
     * - 除 id+address 外，也允许 address+port 命中（电视重装/清数据导致 deviceId 变化时仍可免码重连）。
     */
    private fun findAutoReconnectTarget(devices: List<LanProtocol.Device>): LanProtocol.Device? {
        if (role != LanProtocol.Role.PHONE || !LanPrefs.autoConnect) return null
        val target = recentTv() ?: return null
        return devices.firstOrNull { it.id == target.id && it.address == target.address }
            ?: devices.firstOrNull { it.address == target.address && it.tcpPort == target.port }
    }

    /**
     * 后台 UDP 广播被系统丢弃、设备表暂时为空时的免密重连兜底：
     * 用已信任电视的 IP + 上次端口与默认 9899 直连，3 秒节流避免空转耗电。
     * 电视重启换了端口时仍以 BEACON 实时端口为准，这里负责把恢复时间压到秒级。
     */
    private fun fallbackReconnectTargets(): List<LanProtocol.Device> {
        if (role != LanProtocol.Role.PHONE || !LanPrefs.autoConnect) return emptyList()
        val now = System.currentTimeMillis()
        if (now - lastFallbackReconnectAt < FALLBACK_RECONNECT_INTERVAL_MS) return emptyList()
        val recent = recentTv() ?: return emptyList()
        if (LanProtocol.parseLanIpv4(recent.address) == null) return emptyList()
        // 换 Wi-Fi 后记忆电视的旧 IP 与本机不同网段：直接跳过，不再每 3s 徒劳 TCP 连接 2.5s。
        if (!LanProtocol.isTargetInLocalSubnet(recent.address)) return emptyList()
        lastFallbackReconnectAt = now
        val ports = linkedSetOf<Int>().apply {
            recent.port.takeIf { it in 1..65535 }?.let { add(it) }
            add(LanProtocol.DEFAULT_TCP_PORT)
        }
        return ports.map { port ->
            LanProtocol.Device(
                id = recent.id,
                name = recent.name,
                role = LanProtocol.Role.TV,
                tcpPort = port,
                address = recent.address,
            )
        }
    }

    /** 自动重连统一入口：实时读取发现表，避免用过期快照导致「必须点扫描才连上」。 */
    private fun tryAutoReconnectNow(snapshot: List<LanProtocol.Device>? = null) {
        // 用户主动点连接/直连期间不并发自动重连，避免另一路的失败回调误清 pairingWith 或误弹提示。
        if (!started || role != LanProtocol.Role.PHONE || currentPeer != null ||
            stateFlow.value.pairingWith != null || !LanPrefs.autoConnect
        ) return
        val live = (snapshot ?: discovery?.devices().orEmpty()).filter { it.role != role }
        if (live.isNotEmpty() && live != stateFlow.value.devices) {
            update { it.copy(devices = live) }
        }
        val token = recentTv()?.token
        val found = findAutoReconnectTarget(live)
        if (found != null) {
            scheduleConnect(found, token = token)
            return
        }
        fallbackReconnectTargets().forEach { scheduleConnect(it, token = token) }
    }

    private fun maybeAutoReconnect(devices: List<LanProtocol.Device>) = tryAutoReconnectNow(devices)

    /** 向对端上报本机当前播放态；无活跃播放会话时不发，保持旧端「未播放」语义。 */
    private fun reportPlayState(peer: LanProtocol.Device) {
        val pb = hooks?.currentPlayback()?.takeIf { it.seriesId.isNotBlank() } ?: return
        node?.send(peer.id, LanProtocol.Type.PLAY_STATE, pb.toJson())
    }

    /**
     * 周期任务的调度必须放在 finally 里：任何一次回调异常（toast / 状态更新 / 同步包）
     * 都不能让心跳或自动重连永久停摆——此前表现为进度条冻结、断连后必须手动点扫描。
     */
    private val reportTick = object : Runnable {
        override fun run() {
            if (!started) return
            try {
                // 每次心跳顺便以真实 TCP 对端校准连接态：任何回调丢失/乱序都能在 1.5s 内自愈。
                reconcile()
                // 后台周期幂等复检前台服务与 CPU/Wi-Fi/多播锁：
                // 若服务曾被系统回收或首次拉起被 ROM 拦截，1.5s 内自动补起，避免后台被冻结断联。
                if (backgroundIdle) syncTransferLocks()
                // 电视端配对码 60 秒过期后自动换新：屏幕上始终显示有效码，
                // 手机端不会输到过期码而被迫让电视手动刷新。
                if (role == LanProtocol.Role.TV && currentPeer == null && node?.pinExpired() == true) {
                    refreshPin()
                }
                currentPeer?.let(::reportPlayState)
                // 手机侧播放态心跳超过 3 拍没到（电视在播但偶发丢包/调度停顿），
                // 主动索取一次，避免连接面板进度条冻结在旧锚点。
                val peer = currentPeer
                if (role == LanProtocol.Role.PHONE && peer != null &&
                    lastRemotePlayStateAt > 0L && System.currentTimeMillis() - lastRemotePlayStateAt >= 4_500L
                ) {
                    logLan("playState heartbeat stale ${System.currentTimeMillis() - lastRemotePlayStateAt}ms, request state")
                    node?.send(peer.id, LanProtocol.Type.STATE_REQUEST)
                }
            } catch (t: Throwable) {
                logLan("reportTick error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                if (started) main.postDelayed(this, REPORT_INTERVAL_MS)
            }
        }
    }

    private val reconnectTick = object : Runnable {
        override fun run() {
            if (!started) return
            try {
                reconcile()
                // 「自动连接电视」关闭时不做免码重连：仍可手动在连接页输码/点已配对电视连接。
                if (role == LanProtocol.Role.PHONE && currentPeer == null) tryAutoReconnectNow()
            } catch (t: Throwable) {
                logLan("reconnectTick error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                if (started) main.postDelayed(this, RECONNECT_INTERVAL_MS)
            }
        }
    }

    private val syncTick = object : Runnable {
        override fun run() {
            if (!started) return
            try {
                if (LanPrefs.autoSync && currentPeer != null && System.currentTimeMillis() - lastSyncAt >= SYNC_INTERVAL_MS) autoSyncIfDue()
            } catch (t: Throwable) {
                logLan("syncTick error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                if (started) main.postDelayed(this, SYNC_INTERVAL_MS)
            }
        }
    }

    private fun update(transform: (LanState) -> LanState) {
        // 发现线程（devices 刷新）、socket 读线程（弹幕/播控）与主线程都会更新快照：
        // 必须用原子 CAS 更新，否则后写的旧快照会把刚写入的 connected/pin 覆盖回 null。
        stateFlow.update(transform)
    }

    /**
     * 更新文件传输状态。进行中状态常驻；终态 4 秒后自动收起，
     * 且只清除自己那一条（新传输开始或状态变化时不会误清）。
     */
    private fun setTransferStatus(text: String, autoClear: Boolean = false) {
        clearTransferStatusRunnable?.let { main.removeCallbacks(it) }
        clearTransferStatusRunnable = null
        update { it.copy(transferStatus = text) }
        if (autoClear) {
            val task = Runnable {
                clearTransferStatusRunnable = null
                update { st -> if (st.transferStatus == text) st.copy(transferStatus = "") else st }
            }
            clearTransferStatusRunnable = task
            main.postDelayed(task, 4_000L)
        }
    }

    /** 本机应用版本，供局域网「更新电视红果TV」判断是否比已连电视更新。 */
    private fun localVersionCode(): Long = runCatching {
        androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
            app.packageManager.getPackageInfo(app.packageName, 0)
        )
    }.getOrDefault(0L)

    private fun localVersionName(): String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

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

/**
 * 局域网接收文件的公共落盘：Download/红果TV/。
 * API 29+ 走 MediaStore 免权限；API 28 及以下写公共「下载」目录需要 WRITE_EXTERNAL_STORAGE。
 */
object LanIncomingFiles {
    const val FOLDER = "红果TV"
    const val DISPLAY_DIR = "Download/红果TV"

    fun canWrite(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** 把已通过完整性校验的临时文件发布到公共下载目录；成功返回展示路径，失败清理临时文件并返回 null。 */
    fun publish(context: Context, name: String, temp: File): String? {
        val safeName = File(name).name.takeIf {
            it.isNotBlank() && it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' || c.isISOControl() }
        } ?: run { temp.delete(); return null }
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(safeName.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: run { temp.delete(); return null }
            return try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    temp.inputStream().buffered().use { it.copyTo(out) }
                } ?: throw java.io.IOException("无法写入下载目录")
                context.contentResolver.update(
                    uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null,
                )
                // 同名文件 MediaStore 会自动改名（如 xxx (1).mp4），回读真实 DISPLAY_NAME 再展示。
                val actualName = context.contentResolver.query(
                    uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }?.takeIf { it.isNotBlank() } ?: safeName
                temp.delete()
                "$DISPLAY_DIR/$actualName"
            } catch (e: Throwable) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                temp.delete()
                null
            }
        }
        if (!canWrite(context)) {
            temp.delete()
            return null
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
            .also { it.mkdirs() }
        val base = File(dir, safeName)
        val target = if (!base.exists()) base
        else File(dir, "${base.nameWithoutExtension}-${System.currentTimeMillis()}.${base.extension}")
        return try {
            temp.copyTo(target, overwrite = false)
            temp.delete()
            target.absolutePath
        } catch (e: Throwable) {
            temp.delete()
            null
        }
    }
}
