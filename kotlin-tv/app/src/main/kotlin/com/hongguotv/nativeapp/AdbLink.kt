// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.net.wifi.WifiManager
import com.flyfishxu.kadb.DelayedAckMode
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.KadbOptions
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.KadbCertPolicy
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import com.hongguotv.core.AdbProbe
import com.hongguotv.core.LanProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.Source
import okio.Timeout
import okio.source
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * 正式 ADB 直连通道：面向「任意已开启无线调试/ADB 的 Android TV」。
 *
 * 与 [LanHub] 的 9898/9899 红果TV 专属通道互补：设备未安装红果TV 时，
 * 仍可通过本通道遥控、推送 APK 并引导本地安装；装好后可走配对解锁视频流转与数据同步。
 *
 * 所有 Kadb 调用串行化在单把互斥锁内，连接常驻到用户主动断开或进程结束。
 */
object AdbLink {

    data class Status(
        val connected: Boolean = false,
        val host: String = "",
        val port: Int = 5555,
        val deviceModel: String = "",
        val androidVersion: String = "",
        val appInstalled: Boolean = false,
        /** 已推送到电视公共目录的 APK 路径，便于厂商拦截安装时引导本地安装。 */
        val apkPathOnTv: String = "",
        /** 厂商安装校验策略拦截（TCL/雷鸟等），非连接或遥控失败。 */
        val installBlocked: Boolean = false,
        val message: String = "",
        val busy: Boolean = false,
        /** 安装子阶段：""=空闲，"transfer"=传输安装包，"install"=电视端安装。 */
        val phase: String = "",
        /** 传输进度百分比 0..100；-1 表示无进度。 */
        val transferPercent: Int = -1,
        val transferredBytes: Long = 0L,
        val totalBytes: Long = 0L,
        /** 实时传输速率文案，如 "2.4 MB/s"。 */
        val speedText: String = "",
    ) {
        val transferring: Boolean get() = phase == PHASE_TRANSFER
        val installing: Boolean get() = phase == PHASE_INSTALL
    }

    enum class InstallOutcome { INSTALLED, BLOCKED_BY_VENDOR, FAILED, ALREADY_INSTALLED }

    private const val PHASE_TRANSFER = "transfer"
    private const val PHASE_INSTALL = "install"
    private const val REMOTE_DIR = "/sdcard/Download/红果TV"
    /** ADB sync DATA 文件权限 0644，与 Kadb 内部 pmInstall 一致。 */
    private const val REMOTE_FILE_MODE = 420
    private const val PREFS_NAME = "hongguotv_adb"
    private const val KEY_LAST_HOST = "last_host"
    private const val KEY_LAST_PORT = "last_port"

    /** 最近一次扫描的诊断摘要，供空结果时提示用户定位是网络不可达还是握手未通过。 */
    @Volatile var lastScanSummary: String = ""
        private set

    /** Kadb 的 RSA 私钥存储配置每进程只需执行一次。 */
    @Volatile private var certConfigured = false

    private val mutex = Mutex()
    private var kadb: Kadb? = null
    @Volatile private var appContext: Context? = null
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    /** 包名动态取自己，兼容 HONGGUOTV_APPLICATION_ID 覆盖构建。 */
    private fun pkg(): String = appContext?.packageName ?: "com.x.hongguotv"

    private fun publish(transform: (Status) -> Status) {
        _status.value = transform(_status.value)
    }

    private fun requireKadb(): Kadb = kadb ?: throw IllegalStateException("尚未连接电视 ADB")

    /**
     * 把 Kadb 的 ADB RSA 私钥持久化到应用私有目录，跨进程复用同一把钥匙。
     *
     * KadbCert 默认使用 InMemoryPrivateKeyStore：每次 App 进程重启都会生成一把全新 RSA 公钥，
     * 电视端即使点了「一律允许」，记住的也只是上一次的公钥指纹，于是每次冷启动重连
     * 都会再弹一次「允许 USB/ADB 调试」。改为 OkioFilePrivateKeyStore 后指纹稳定，
     * 「一律允许」才真正生效；Kadb.pair 与 Kadb.create 共用 CertUtils.loadKeyPair，
     * 因此一处配置同时覆盖无线调试配对与 5555 直连。
     */
    private fun ensurePersistentAdbKey(context: Context) {
        if (certConfigured) return
        synchronized(this) {
            if (certConfigured) return
            runCatching {
                val keyPath = File(context.applicationContext.filesDir, "adbkey.pem").toOkioPath()
                KadbCert.configure(
                    OkioFilePrivateKeyStore(keyPath, FileSystem.SYSTEM),
                    KadbCertPolicy(),
                    emptyList(),
                )
                certConfigured = true
            }
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String =
        if (bytesPerSec >= 1024L * 1024L) {
            String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
        }

    private fun formatMb(bytes: Long): String =
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    /** 统计 okio.Source 已读字节并节流上报传输进度与速率。 */
    private class ProgressSource(
        private val delegate: Source,
        private val total: Long,
        private val onProgress: (Long, String) -> Unit,
    ) : Source {
        private var transferred = 0L
        private var lastReportAt = System.currentTimeMillis()
        private var lastReportBytes = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (byteCount <= 0L) return 0L
            // Okio 的 Okio.source(File) 底层是 8KB segment：即使请求 64KB，
            // 单次 read 也只返回 8192 字节。Kadb 的 AdbSyncStream 会把每次
            // read 的结果当作一个 DATA 帧并 flush，直接透传就退化成 8KB/帧，
            // 34MB 包要发 4300+ 帧，停等 ACK 下只剩几百 KB/s，且与延迟 ACK 设置无关。
            // 这里把多次 8KB 读累积成 64KB 整帧再交给 Kadb。
            val target = minOf(byteCount, 65536L)
            var readTotal = 0L
            var eof = false
            while (readTotal < target) {
                val n = delegate.read(sink, minOf(target - readTotal, 65536L))
                if (n <= 0L) {
                    eof = true
                    break
                }
                readTotal += n
                transferred += n
            }
            if (readTotal > 0L) {
                val now = System.currentTimeMillis()
                if (now - lastReportAt >= 200L || transferred >= total) {
                    val dt = (now - lastReportAt).coerceAtLeast(100L)
                    val bps = (transferred - lastReportBytes) * 1000L / dt
                    onProgress(transferred, formatSpeed(bps))
                    lastReportAt = now
                    lastReportBytes = transferred
                }
                return readTotal
            }
            return if (eof) -1L else 0L
        }

        override fun timeout(): Timeout = delegate.timeout()
        override fun close() = delegate.close()
    }

    /** 记住上次输入的电视地址与端口，跨页面/进程重启自动回填。 */
    fun rememberTarget(context: Context, host: String, port: Int) {
        val clean = host.trim()
        if (clean.isBlank()) return
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_HOST, clean)
                .putInt(KEY_LAST_PORT, port)
                .apply()
        }
    }

    /** 上次输入的电视地址与端口；无记录时默认 5555。 */
    fun lastTarget(context: Context): Pair<String, Int> {
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return "" to 5555
        val port = prefs.getInt(KEY_LAST_PORT, 5555).takeIf { it in 1..65535 } ?: 5555
        return prefs.getString(KEY_LAST_HOST, "").orEmpty() to port
    }

    /** 严格 IPv4 字面量判断；不依赖 isSiteLocalAddress，兼容非标准私有网段/热点网段。 */
    private fun isIpv4Literal(text: String): Boolean {
        val parts = text.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull() in 0..255 && (p.length == 1 || !p.startsWith('0')) }
    }

    /** 取本机全部局域网 IPv4：Wi-Fi 优先，以太网/热点用网卡兜底。 */
    private fun localIpv4s(context: Context): List<String> {
        val out = LinkedHashSet<String>()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val wifiIp = wm?.connectionInfo?.ipAddress ?: 0
        if (wifiIp != 0) {
            val ip = String.format(
                Locale.US, "%d.%d.%d.%d",
                wifiIp and 0xFF, (wifiIp shr 8) and 0xFF, (wifiIp shr 16) and 0xFF, (wifiIp shr 24) and 0xFF,
            )
            if (ip != "0.0.0.0" && ip != "127.0.0.1") out += ip
        }
        LanProtocol.localLanAddresses().forEach { addr -> addr.hostAddress?.let { out += it } }
        return out.filter { isIpv4Literal(it) && it != "0.0.0.0" && !it.startsWith("127.") }
    }

    /**
     * 自动扫描同一局域网内开启 ADB 5555 端口的设备 IP，两阶段执行避免慢超时叠加：
     * 1. 短超时高并发只做 TCP 连通筛选，迅速把数百个地址压缩到个位数；
     * 2. 仅对连通地址发 CNXN 握手，识别 CNXN / AUTH(1..3) 回包；
     *    TCP 通但暂时无回包（多为主机尚未授权无线调试）保留为低优先级候选，
     *    明确返回非 ADB 数据的服务（如 HTTP）则过滤掉，避免误报。
     */
    suspend fun scanHosts(context: Context): List<String> = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        val startedAt = System.currentTimeMillis()
        val locals = localIpv4s(context)
        if (locals.isEmpty()) {
            lastScanSummary = "未获取到本机局域网 IP"
            return@withContext emptyList()
        }
        val preferred = LinkedHashSet<String>()
        lastTarget(context).first.takeIf { it.isNotBlank() }?.let { preferred += it }
        _status.value.host.takeIf { it.isNotBlank() }?.let { preferred += it }
        runCatching { LanHub.get(context).lastKnownTvAddress() }
            .getOrNull().takeIf { !it.isNullOrBlank() }?.let { preferred += it }
        val candidates = LinkedHashSet<String>(preferred)
        locals.forEach { local ->
            val prefix = local.substringBeforeLast('.')
            if (prefix == local) return@forEach
            for (i in 1..254) candidates += "$prefix.$i"
        }
        val localSet = locals.toSet()
        val targets = candidates.filter { it !in localSet && isIpv4Literal(it) }.toList()

        // 阶段 A：400ms 纯 TCP 筛选，不等待对端回包；连通的 socket 直接复用给阶段 B。
        val gateA = Semaphore(64)
        val alive = coroutineScope {
            targets.map { ip ->
                async {
                    gateA.withPermit {
                        runCatching {
                            val socket = Socket()
                            socket.connect(InetSocketAddress(ip, 5555), 400)
                            socket.soTimeout = 900
                            ip to socket
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }

        // 阶段 B：仅对连通地址做 CNXN 握手，复用同一 socket，避免电视 adbd 二次断连漏扫。
        val gateB = Semaphore(24)
        val replies = try {
            coroutineScope {
                alive.map { (ip, socket) ->
                    async {
                        gateB.withPermit {
                            val reply = try {
                                looksLikeAdb(socket)
                            } catch (_: java.net.SocketTimeoutException) {
                                AdbProbe.Reply.NO_REPLY
                            } catch (_: Exception) {
                                AdbProbe.Reply.NOT_ADB
                            }
                            ip to reply
                        }
                    }
                }.awaitAll()
            }
        } finally {
            alive.forEach { (_, socket) -> runCatching { socket.close() } }
        }
        val confirmed = replies.filter { it.second == AdbProbe.Reply.CONFIRMED }.map { it.first }
        val uncertain = replies.filter { it.second == AdbProbe.Reply.NO_REPLY }.map { it.first }
        val result = (confirmed + uncertain).sortedWith(
            compareBy<String> { if (it in preferred) 0 else 1 }
                .thenBy { it.substringAfterLast('.').toIntOrNull() ?: 0 },
        )
        val cost = (System.currentTimeMillis() - startedAt) / 1000.0
        lastScanSummary = "已扫描 ${targets.size} 个地址，${alive.size} 个开放 5555，" +
            "${confirmed.size} 个确认 ADB，${uncertain.size} 个待授权，耗时 ${"%.1f".format(Locale.US, cost)}s"
        result
    }

    /** 发送 CNXN 握手并交给 [AdbProbe] 判定回包；读超时由调用方归为「待授权」。 */
    private fun looksLikeAdb(socket: Socket): AdbProbe.Reply {
        // 不能用 use 关闭输出流：关闭 Socket 输出流会连带关闭整个 socket，读不到回包。
        socket.getOutputStream().apply { write(AdbProbe.cnxnPacket()); flush() }
        val head = ByteArray(8)
        val input = socket.getInputStream()
        var read = 0
        while (read < head.size) {
            val n = input.read(head, read, head.size - read)
            if (n < 0) break
            read += n
        }
        return AdbProbe.replyOf(head, read)
    }

    /** 连接电视 ADB；Android 11+ 无线调试可先传配对端口与 6 位配对码。 */
    suspend fun connect(
        context: Context,
        host: String,
        port: Int = 5555,
        pairPort: Int = 0,
        pairCode: String = "",
    ): Result<Status> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = runCatching {
                LanProtocol.parseLanIpv4(host.trim())?.hostAddress
                    ?: throw IllegalArgumentException("请输入同一局域网的 IPv4 地址，如 192.168.1.3")
            }.getOrElse { return@withLock Result.failure(it) }
            if (port !in 1..65535) {
                return@withLock Result.failure(IllegalArgumentException("连接端口无效"))
            }
            publish { it.copy(busy = true, message = "正在连接 $target:$port …") }
            runCatching {
                ensurePersistentAdbKey(context)
                kadb?.close()
                kadb = null
                if (pairPort in 1..65535 && pairCode.length == 6) {
                    Kadb.pair(target, pairPort, pairCode)
                }
                // 必须启用 delayed_ack：CNXN 广播该特性后，adbd 才给 sync 流 32MB 发送窗口，
                // 可连续灌 64KB DATA 帧；AOSP_DEFAULT(Android 上=false) 与 DISABLED 等价，
                // 都会让每帧 flush 同步等一个 OKAY，退化成「帧大小 / RTT」停等。
                // 另见 ProgressSource：Okio 文件源单次只读 8KB，需先凑满 64KB 一帧。
                val session = Kadb.create(target, port, 10_000, 0, KadbOptions(DelayedAckMode.ENABLED))
                kadb = session
                appContext = context.applicationContext
                rememberTarget(context, target, port)
                val model = session.shell("getprop ro.product.model").output.trim()
                val version = session.shell("getprop ro.build.version.release").output.trim()
                val installed = session.shell("pm path ${pkg()}").let { it.exitCode == 0 && it.output.isNotBlank() }
                val ready = Status(
                    connected = true,
                    host = target,
                    port = port,
                    deviceModel = model.ifBlank { "Android TV" },
                    androidVersion = version,
                    appInstalled = installed,
                    message = if (installed) "已连接，电视上已安装红果TV" else "已连接，电视上尚未安装红果TV",
                )
                _status.value = ready
                ready
            }.onFailure { e ->
                kadb?.close()
                kadb = null
                appContext = null
                publish {
                    it.copy(
                        connected = false, busy = false, phase = "", transferPercent = -1,
                        message = friendlyAdbError(e, "无法连接电视，请确认电视已开启 ADB / 无线调试"),
                    )
                }
            }.also { publish { it.copy(busy = false) } }
        }
    }

    /** 发送 Android 按键码（方向、确定、返回、主页、音量等）。 */
    suspend fun sendKey(keyCode: Int): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val res = requireKadb().shell("input keyevent $keyCode")
                if (res.exitCode != 0) throw IllegalStateException("遥控指令失败 exit=${res.exitCode}")
            }.onFailure { e ->
                if (e is IllegalStateException && e.message?.contains("尚未连接") != true) {
                    publish { it.copy(message = "遥控失败：${friendlyAdbError(e, "指令未送达，请检查 ADB 连接")}") }
                }
            }
        }
    }

    /**
     * 推送自身 APK 到电视 Download/红果TV/HongGuoTV-版本号.apk 并安装。
     *
     * 关键优化：只经 ADB sync 传输**一遍** APK，随后由电视本地执行 `pm install -r -d`，
     * 避免 Kadb.install(File) 内部再推一遍完整安装包（35MB 包直接翻倍耗时）。
     * 传输阶段按字节上报百分比与实时速率；安装阶段单独提示。
     */
    suspend fun installApp(context: Context): Result<InstallOutcome> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val session = runCatching { requireKadb() }.getOrElse { return@withLock Result.failure(it) }
            val localVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty().ifBlank { "unknown" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val apk = File(context.applicationInfo.sourceDir)
            val apkName = "HongGuoTV-$localVersion.apk"
            val remoteApk = "$REMOTE_DIR/$apkName"
            val p = pkg()
            publish {
                it.copy(
                    busy = true, phase = PHASE_TRANSFER, transferPercent = 0,
                    transferredBytes = 0L, totalBytes = apk.length(), speedText = "",
                    message = "正在传输安装包 $apkName…",
                )
            }
            runCatching {
                session.shell("mkdir -p '$REMOTE_DIR'")
                // 已安装同版本时连传输都省掉，直接提示可启动。
                val installedVersion = session.shell("dumpsys package $p")
                    .output.lineSequence()
                    .firstOrNull { it.contains("versionName=") }
                    ?.substringAfter("versionName=")?.trim().orEmpty()
                if (installedVersion == localVersion && localVersion != "unknown") {
                    publish {
                        it.copy(
                            appInstalled = true, installBlocked = false, busy = false, phase = "",
                            transferPercent = -1, speedText = "",
                            message = "电视已安装相同版本 $localVersion，可直接启动",
                        )
                    }
                    return@runCatching InstallOutcome.ALREADY_INSTALLED
                }
                val counting = ProgressSource(apk.source(), apk.length()) { bytes, speed ->
                    val pct = if (apk.length() > 0L) (bytes * 100L / apk.length()).toInt().coerceIn(0, 100) else 100
                    val done = pct >= 100
                    publish {
                        it.copy(
                            transferredBytes = bytes, totalBytes = apk.length(),
                            // 进度一走到 100% 就立刻切到安装态，不必等 push 收尾，
                            // 界面上「传输安装包」顺着进度条直接过渡到「正在安装」。
                            phase = if (done) PHASE_INSTALL else PHASE_TRANSFER,
                            transferPercent = pct,
                            speedText = if (done) "" else speed,
                            message = if (done) {
                                "传输完成，正在电视上安装 $apkName…"
                            } else {
                                "正在传输安装包 $apkName · $pct% · ${formatMb(bytes)}/${formatMb(apk.length())} · $speed"
                            },
                        )
                    }
                }
                counting.use { src -> session.push(src, remoteApk, REMOTE_FILE_MODE, System.currentTimeMillis()) }
                publish {
                    it.copy(
                        apkPathOnTv = remoteApk, phase = PHASE_INSTALL, transferPercent = 100,
                        speedText = "", message = "传输完成，正在电视上安装 $apkName…",
                    )
                }
                val res = session.shell("pm install -r -d '$remoteApk'")
                val out = res.output.orEmpty()
                val ok = res.exitCode == 0 && out.contains("Success", ignoreCase = true)
                if (ok) {
                    publish {
                        it.copy(
                            appInstalled = true, installBlocked = false, busy = false, phase = "",
                            transferPercent = -1, message = "安装成功，正在启动红果TV…",
                        )
                    }
                    return@runCatching InstallOutcome.INSTALLED
                }
                val reason = out.ifBlank { "exit=${res.exitCode}" }
                when {
                    reason.contains("INSTALL_FAILED_VERIFICATION_FAILURE", ignoreCase = true) -> {
                        publish {
                            it.copy(
                                installBlocked = true, busy = false, phase = "", transferPercent = -1,
                                message = "ADB 安装被电视系统拦截（厂商校验策略）。APK 已放到 $remoteApk，可在电视上本地安装。",
                            )
                        }
                        InstallOutcome.BLOCKED_BY_VENDOR
                    }
                    reason.contains("INSTALL_FAILED_ALREADY_EXISTS", ignoreCase = true) -> {
                        publish {
                            it.copy(
                                appInstalled = true, installBlocked = false, busy = false, phase = "",
                                transferPercent = -1, message = "电视已安装红果TV",
                            )
                        }
                        InstallOutcome.ALREADY_INSTALLED
                    }
                    else -> {
                        // 少数电视不允许从 /sdcard 走 pm install，回退一次 Kadb 流式安装。
                        publish {
                            it.copy(
                                phase = PHASE_TRANSFER, transferPercent = -1,
                                message = "本地路径安装不可用，改用流式安装…",
                            )
                        }
                        val fallbackOk = runCatching { session.install(apk) }.isSuccess
                        if (fallbackOk) {
                            publish {
                                it.copy(
                                    appInstalled = true, installBlocked = false, busy = false, phase = "",
                                    transferPercent = -1, message = "安装成功，正在启动红果TV…",
                                )
                            }
                            InstallOutcome.INSTALLED
                        } else {
                            publish {
                                it.copy(
                                    installBlocked = false, busy = false, phase = "", transferPercent = -1,
                                    message = "安装失败：${friendlyInstallReason(reason)}。APK 已放到 $remoteApk，可本地安装。",
                                )
                            }
                            InstallOutcome.FAILED
                        }
                    }
                }
            }.onFailure { e ->
                publish {
                    it.copy(
                        busy = false, phase = "", transferPercent = -1,
                        message = "传输或安装失败：${friendlyAdbError(e, "请检查电视存储空间与 ADB 连接")}",
                    )
                }
            }
        }
    }

    /** 启动电视上已安装的红果TV。 */
    suspend fun launchApp(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val session = runCatching { requireKadb() }.getOrElse { e ->
                publish { it.copy(message = friendlyAdbError(e, "ADB 未连接，请先连接电视")) }
                return@withLock Result.failure(e)
            }
            runCatching {
                val p = pkg()
                val present = session.shell("pm path $p")
                val installed = present.exitCode == 0 && present.output.isNotBlank()
                publish { it.copy(appInstalled = installed) }
                if (!installed) throw IllegalStateException("电视尚未安装红果TV，请先推送安装包")
                // 先向电视 PackageManager 查询真实 launcher 组件，不依赖硬编码或隐式解析；
                // 用 -W 等待 Activity 真正启动完成，再校验前台包名确认没闪退。
                val resolved = session.shell(
                    "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $p",
                ).output.orEmpty().lineSequence().map { it.trim() }
                    .firstOrNull { it.startsWith("$p/") }
                val component = resolved ?: "$p/.ui.ComposeActivity"
                val commands = listOfNotNull(
                    "am start -W -n $component",
                    "am start -W -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -p $p",
                    "monkey -p $p -c android.intent.category.LEANBACK_LAUNCHER 1".takeIf { resolved == null },
                )
                for (cmd in commands) {
                    val res = runCatching { session.shell(cmd) }.getOrNull() ?: continue
                    val out = listOf(res.output, res.errorOutput).filterNotNull().joinToString("\n").trim()
                    // "Warning: Activity not started, intent has been delivered to currently running top-most instance"
                    // 表示应用已在前台，不能误判成失败；宽泛的 "error" 关键词也会误伤正常输出。
                    val alreadyTop = out.contains("delivered to currently running top-most instance", ignoreCase = true)
                    val explicitFail = listOf(
                        "permission denial", "unable to resolve", "does not exist",
                        "activity class does not exist", "java.lang.exception",
                    ).any { out.contains(it, ignoreCase = true) }
                    if ((res.exitCode == 0 || alreadyTop) && !explicitFail && isPackageForeground(session, p)) {
                        publish { it.copy(message = "已启动电视上的红果TV") }
                        return@runCatching
                    }
                }
                // 启动命令成功但电视端没进前台时，读一次崩溃日志判断是否闪退；命令输出与堆栈不直出界面。
                val crash = session.shell("logcat -d -t 150 AndroidRuntime:E *:S")
                    .output.orEmpty().lineSequence().filter { it.isNotBlank() }.toList().takeLast(4).joinToString(" | ")
                val hint = if (crash.isNotBlank()) "，电视端启动时出现异常" else ""
                throw IllegalStateException("启动失败：电视未能进入前台$hint")
            }.onFailure { e ->
                publish { it.copy(message = friendlyAdbError(e, "启动失败，请确认电视已安装红果TV")) }
            }
        }
    }

    /** 校验电视端当前前台 Activity 是否属于目标包；命令不可用时按「未知」放行，避免误判。 */
    private fun isPackageForeground(session: Kadb, p: String): Boolean {
        val res = runCatching {
            session.shell("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity'")
        }.getOrNull() ?: return true
        val text = listOf(res.output, res.errorOutput).filterNotNull().joinToString("\n").trim()
        if (text.isBlank() || text.contains("permission denial", ignoreCase = true) ||
            text.contains("not found", ignoreCase = true)
        ) return true
        return text.contains(p, ignoreCase = true)
    }

    /** 用户在电视上完成本地安装后刷新安装状态。 */
    suspend fun refresh(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val session = runCatching { requireKadb() }.getOrElse { return@withLock Result.failure(it) }
            runCatching {
                val installed = session.shell("pm path ${pkg()}").let { it.exitCode == 0 && it.output.isNotBlank() }
                publish {
                    it.copy(
                        appInstalled = installed,
                        message = if (installed) "检测到电视已安装红果TV，可启动并走配对" else "电视上仍未检测到红果TV",
                    )
                }
            }
        }
    }

    /** 主动断开 ADB 会话；与其余操作共用互斥锁，避免和进行中的传输/安装竞态。 */
    suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            kadb?.close()
            kadb = null
            appContext = null
            _status.value = Status(message = "已断开 ADB 连接")
        }
    }

    /**
     * 把 ADB / Socket 底层英文异常翻成中文操作提示。
     * 页面底部提示只显示可行动的中文说明，绝不直出 `failed to connect ... after 2500ms` 这类英文堆栈。
     */
    internal fun friendlyAdbError(e: Throwable, fallback: String): String {
        val raw = e.message.orEmpty()
        // 本模块自己抛出的中文提示原样保留；夹带英文底层信息的仍走下面的映射。
        if (raw.any { it.code > 127 } && !raw.contains("failed to", ignoreCase = true) &&
            !raw.contains("exception", ignoreCase = true)
        ) return raw
        val lower = raw.lowercase(Locale.US)
        return when {
            "pair" in lower -> "无线调试配对失败，请核对电视上的配对端口与 6 位配对码"
            "timeout" in lower || "timed out" in lower ->
                "连接电视超时，请确认手机与电视在同一 Wi-Fi，并检查 IP 与端口"
            "econnrefused" in lower || "connection refused" in lower || "failed to connect" in lower ->
                "电视拒绝了 ADB 连接，请确认电视已开启 ADB / 无线调试，且 IP 与端口正确"
            "enetunreach" in lower || "ehostunreach" in lower || "no route to host" in lower ||
                "network is unreachable" in lower ->
                "找不到电视设备，请确认两端连在同一个局域网"
            "econnreset" in lower || "broken pipe" in lower || "connection reset" in lower ->
                "连接被电视中断，请重试或重启电视的无线调试"
            "econnaborted" in lower || "aborted" in lower ->
                "连接被中断，请检查电视 ADB 开关后重试"
            "eacces" in lower || "permission denied" in lower || "unauthorized" in lower ->
                "电视未授权这台手机的 ADB 调试，请在电视上确认授权弹窗"
            "auth" in lower -> "ADB 授权未完成，请在电视上确认允许这台手机调试"
            else -> fallback
        }
    }

    /** 把 `pm install` 的英文返回码翻成中文原因，避免底部提示直出 INSTALL_FAILED_*。 */
    internal fun friendlyInstallReason(reason: String): String = when {
        reason.contains("INSTALL_FAILED_VERIFICATION_FAILURE", ignoreCase = true) -> "电视系统拦截了安装校验"
        reason.contains("INSTALL_FAILED_ALREADY_EXISTS", ignoreCase = true) -> "电视上已安装相同应用"
        reason.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE", ignoreCase = true) -> "电视存储空间不足"
        reason.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) -> "电视上已有签名不同的版本，请先卸载"
        reason.contains("INSTALL_FAILED_NO_MATCHING_ABIS", ignoreCase = true) -> "电视处理器架构与安装包不匹配"
        reason.contains("INSTALL_PARSE_FAILED", ignoreCase = true) -> "安装包解析失败，请重新推送"
        reason.contains("exit=", ignoreCase = true) -> "电视拒绝执行安装"
        else -> "电视未能完成安装"
    }
}
