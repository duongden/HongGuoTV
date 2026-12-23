// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.net.wifi.WifiManager
import com.flyfishxu.kadb.DelayedAckMode
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.KadbOptions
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
import okio.Source
import okio.Timeout
import okio.source
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32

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
        return out.filter { LanProtocol.parseLanIpv4(it) != null && it != "0.0.0.0" }
    }

    /**
     * 自动扫描同一局域网内开启 ADB 5555 端口的设备 IP：
     * - 覆盖本机所有局域网网卡的 /24 网段，并额外探测上次地址、当前连接地址与 LAN 已配对电视；
     * - 握手接受 CNXN 或 AUTH 回包：未授权过的 adbd 会先回 AUTH 挑战，旧实现只认 CNXN 导致漏扫；
     * - 放宽连接/应答超时到 700/900ms，避免电视省电调度时偶发漏扫。
     * Android 11+ 无线调试端口随机，本扫描覆盖经典 5555，扫不到时仍可手动填端口。
     */
    suspend fun scanHosts(context: Context): List<String> = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        val locals = localIpv4s(context)
        if (locals.isEmpty()) return@withContext emptyList()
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
        val targets = candidates.filter { it !in localSet && LanProtocol.parseLanIpv4(it) != null }.toList()
        val gate = Semaphore(32)
        coroutineScope {
            targets.map { ip ->
                async {
                    gate.withPermit {
                        runCatching {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(ip, 5555), 700)
                                socket.soTimeout = 900
                                // 仅 TCP 可连不代表是 ADB：发 CNXN 握手并校验对端回包，过滤误报。
                                if (looksLikeAdb(socket)) ip else null
                            }
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
                .sortedWith(compareBy<String> { if (it in preferred) 0 else 1 }
                    .thenBy { it.substringAfterLast('.').toIntOrNull() ?: 0 })
        }
    }

    /**
     * 发送 ADB CNXN 握手包并校验对端回包命令；只有真正运行 adbd 的设备才列为候选。
     * 未授权过的 adbd 会回 AUTH（type 1/2/3）而不是 CNXN，两者都必须识别。
     */
    private fun looksLikeAdb(socket: Socket): Boolean = runCatching {
        val payload = "host:1.0.0:hongguotv".toByteArray(Charsets.UTF_8)
        val crc = CRC32().also { it.update(payload) }
        val packet = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x4E584E43) // "CNXN" 小端
            .putInt(0x01000000) // ADB version
            .putInt(262_144)    // maxdata
            .putInt(0)          // 0
            .putInt(payload.size)
            .putInt(crc.value.toInt())
            .put(payload)
        // 不能用 use 关闭输出流：关闭 Socket 输出流会连带关闭整个 socket，读不到回包。
        socket.getOutputStream().apply { write(packet.array()); flush() }
        val head = ByteArray(8)
        java.io.DataInputStream(socket.getInputStream()).readFully(head)
        val cmd = head.copyOfRange(0, 4)
        when {
            cmd.contentEquals("CNXN".toByteArray(Charsets.UTF_8)) -> true
            cmd.contentEquals("AUTH".toByteArray(Charsets.UTF_8)) -> {
                val type = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                type in 1..3
            }
            else -> false
        }
    }.getOrDefault(false)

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
                        message = "连接失败：${e.message ?: "请确认电视已开启 ADB / 无线调试"}",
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
                    publish { it.copy(message = "遥控失败：${e.message}") }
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
                                    message = "安装失败：$reason。APK 已放到 $remoteApk，可本地安装。",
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
                        message = "传输或安装失败：${e.message ?: "未知错误"}",
                    )
                }
            }
        }
    }

    /** 启动电视上已安装的红果TV。 */
    suspend fun launchApp(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val session = runCatching { requireKadb() }.getOrElse { return@withLock Result.failure(it) }
            runCatching {
                val p = pkg()
                val present = session.shell("pm path $p")
                val installed = present.exitCode == 0 && present.output.isNotBlank()
                publish { it.copy(appInstalled = installed) }
                if (!installed) throw IllegalStateException("电视尚未安装红果TV，请先推送安装包")
                // am start 即使解析不到 Activity 也可能返回 exitCode=0，必须同时校验输出。
                val commands = listOf(
                    "am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -p $p",
                    "am start -n $p/.ui.ComposeActivity",
                    "monkey -p $p -c android.intent.category.LEANBACK_LAUNCHER 1",
                )
                var lastError = ""
                for (cmd in commands) {
                    val res = runCatching { session.shell(cmd) }.getOrNull() ?: continue
                    val out = res.output.orEmpty()
                    val failed = res.exitCode != 0 || listOf(
                        "error", "exception", "permission denial", "unable to resolve",
                        "activity not started", "does not exist", "not found",
                    ).any { out.contains(it, ignoreCase = true) }
                    if (!failed) {
                        publish { it.copy(message = "已启动电视上的红果TV") }
                        return@runCatching
                    }
                    lastError = out.ifBlank { "exit=${res.exitCode}" }
                }
                throw IllegalStateException("启动失败：$lastError")
            }.onFailure { e ->
                publish { it.copy(message = e.message ?: "启动失败") }
            }
        }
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
}
