// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.Series
import com.hongguotv.core.StreamInfo
import com.hongguotv.nativeapp.playbackStreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** 单集下载状态。 */
enum class DownloadState { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }

/** 下载封装格式。端上取流产出明文 MP4，其它格式仅作为设置项保留（占位）。 */
enum class DownloadFormat(val label: String, val ext: String) {
    MP4("MP4（推荐）", "mp4"),
    MOV("MOV（占位）", "mov"),
    MKV("MKV（占位）", "mkv"),
    ;
    companion object {
        fun fromStored(v: String?): DownloadFormat = entries.firstOrNull { it.name == v } ?: MP4
    }
}

/** 下载设置。所有项都持久化；涉及下载引擎的项即时生效，占位的格式/目录仅记录选择。 */
data class DownloadSettings(
    val wifiOnly: Boolean = true,
    val maxConcurrent: Int = 2,
    val defaultQuality: Int = PlaybackQuality.AUTO_HIGH,
    val format: DownloadFormat = DownloadFormat.MP4,
    /** 保存目录显示名；端上固定写入 app 私有目录，外部目录为展示占位。 */
    val directoryName: String = DEFAULT_FOLDER,
    val directoryExternal: Boolean = false,
) {
    companion object {
        const val DEFAULT_FOLDER = "Download/Hongguo"
    }
}

/** 一条下载任务：某剧的某一集。 */
data class DownloadItem(
    val id: String,
    val seriesId: String,
    val seriesTitle: String,
    val cover: String,
    /** 该集在 Detail.episodes 里的 vid（取流用的 episodeId）。 */
    val videoId: String,
    val episodeIndex: Int,
    val episodeCount: Int,
    val state: DownloadState,
    val progress: Float = 0f,
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
    val path: String? = null,
    val error: String? = null,
    val quality: Int = PlaybackQuality.AUTO_HIGH,
    val createdAt: Long = System.currentTimeMillis(),
    /** 实时下载速度（字节/秒），仅在 DOWNLOADING 时有意义。 */
    val speedBytesPerSec: Long = 0L,
    /** 阶段文案（解析片源 / 解密处理 / 下载中），对齐参考端。 */
    val stage: String = "",
) {
    val episodeLabel: String get() = "第 ${episodeIndex + 1} 集"
}

/** 下载汇总，供缓存页顶部与「我的」页角标使用。 */
data class DownloadSummary(
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val completedCount: Int = 0,
    val completedBytes: Long = 0L,
    val totalSpeedBytesPerSec: Long = 0L,
    val waitingForWifi: Boolean = false,
) {
    val inProgressCount: Int get() = activeCount + queuedCount
}

/**
 * 手机端离线缓存管理器。
 *
 * 取流复用端上唯一通道 [playbackStreamSource]：对每集拿 [StreamInfo]，再用
 * [RemoteVideo.prepare] 解析 MP4、[RemoteVideo.readInto] 逐块读出「解密 + 改写头」后的
 * 明文，直接写成 mp4 文件。离线播放时播放器只需用 FileDataSource 读该文件，无需再解密。
 *
 * 状态变更在单线程 dispatcher 上串行执行（原子持久化、无竞态），传输并发 1..3 路在 IO 上跑。
 */
class MobileDownloadManager private constructor(private val app: Context) {
    private val http = ContentRepository().http
    private val root = File(app.applicationContext.filesDir, "downloads")
    private val indexFile = File(root, "index.json")
    private val settingsFile = File(root, "settings.json")
    private val workDir = File(root, "files")

    private val stateDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + stateDispatcher)
    private val queue = Channel<DownloadItem>(Channel.UNLIMITED)

    private val mutableSettings = MutableStateFlow(loadSettings())
    val settings = mutableSettings.asStateFlow()

    private val mutableItems = MutableStateFlow(loadItems())
    val items = mutableItems.asStateFlow()

    private val mutableSummary = MutableStateFlow(DownloadSummary())
    val summary = mutableSummary.asStateFlow()

    @Volatile
    private var workersStarted = false
    private val activeJobs = mutableMapOf<String, Job>()
    /** 「流量继续」：本次会话允许一次移动网络下载，用过即清。 */
    @Volatile
    private var cellularAllowedOnce = false
    /** 错误提示（如无法访问目录），供缓存页顶部横幅展示。 */
    private val mutableErrorNotice = MutableStateFlow<String?>(null)
    val errorNotice = mutableErrorNotice.asStateFlow()
    fun clearErrorNotice() { mutableErrorNotice.value = null }

    init {
        root.mkdirs()
        workDir.mkdirs()
        // 恢复上次未完成的队列任务（下载的完成态保留，中断的进行中重新入队）。
        val resumed = mutableItems.value.filter { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING }
        resumed.forEach { queue.trySend(it.copy(state = DownloadState.QUEUED, progress = 0f)) }
        recomputeSummary()
        if (resumed.isNotEmpty()) ensureWorkers()
    }

    companion object {
        @Volatile
        private var INSTANCE: MobileDownloadManager? = null
        fun get(context: Context): MobileDownloadManager =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: MobileDownloadManager(context.applicationContext).also { INSTANCE = it }
            }
    }

    // ---- 设置 ----

    fun setWifiOnly(value: Boolean) { updateSettings { it.copy(wifiOnly = value) } }
    fun setMaxConcurrent(value: Int) { updateSettings { it.copy(maxConcurrent = value.coerceIn(1, 3)) } }
    fun setDefaultQuality(value: Int) { updateSettings { it.copy(defaultQuality = PlaybackQuality.normalize(value)) } }
    fun setFormat(value: DownloadFormat) { updateSettings { it.copy(format = value) } }
    fun setDirectory(external: Boolean) { updateSettings { it.copy(directoryExternal = external) } }

    private fun updateSettings(block: (DownloadSettings) -> DownloadSettings) {
        val next = block(mutableSettings.value)
        mutableSettings.value = next
        scope.launch { settingsFile.writeText(settingsToJson(next).toString()) }
        // 并发数变化后补齐 worker；WiFi 门控状态需要同步刷新给缓存页横幅。
        ensureWorkers()
        recomputeSummary()
    }

    // ---- 任务操作 ----

    /**
     * 把一组剧集加入缓存队列。相同 seriesId+videoId 已在队列/完成的不重复加入。
     * [startIndex] 为这段 vid 在全剧中的起始集号（0 基），范围缓存时保证集号正确。
     */
    fun enqueue(
        series: Series,
        videoIds: List<String>,
        episodeCount: Int,
        startIndex: Int = 0,
        /** 逐项指定真实集号（0 基）；页内选集勾选离散集时使用。长度须与 videoIds 一致。 */
        indexes: List<Int>? = null,
    ): Int {
        val existing = mutableItems.value.map { it.seriesId to it.videoId }.toSet()
        val quality = mutableSettings.value.defaultQuality
        val format = mutableSettings.value.format
        val added = mutableListOf<DownloadItem>()
        videoIds.forEachIndexed { index, vid ->
            if ((series.id to vid) in existing) return@forEachIndexed
            added += DownloadItem(
                id = UUID.randomUUID().toString(),
                seriesId = series.id,
                seriesTitle = series.title,
                cover = series.cover,
                videoId = vid,
                episodeIndex = indexes?.getOrNull(index) ?: (startIndex + index),
                episodeCount = episodeCount,
                state = DownloadState.QUEUED,
                quality = quality,
            )
        }
        if (added.isEmpty()) return 0
        mutableItems.value = added + mutableItems.value
        added.forEach { queue.trySend(it) }
        scope.launch { persistItems() }
        recomputeSummary()
        ensureWorkers()
        return added.size
    }

    fun pause(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        patch(id) { it.copy(state = DownloadState.PAUSED) }
    }

    fun resume(id: String) {
        val item = mutableItems.value.firstOrNull { it.id == id } ?: return
        if (item.state != DownloadState.PAUSED) return
        requeue(item)
    }

    /**
     * 重试失败项。与 [resume] 分开：入口状态是 FAILED / CANCELLED，而不是 PAUSED。
     * 旧实现 `retry = resume`，而 resume 只认 PAUSED，导致所有失败项点了没反应。
     */
    fun retry(id: String) {
        val item = mutableItems.value.firstOrNull { it.id == id } ?: return
        if (item.state != DownloadState.FAILED && item.state != DownloadState.CANCELLED) return
        requeue(item)
    }

    /** 清空错误与进度后重新入队，供 resume / retry 共用。 */
    private fun requeue(item: DownloadItem) {
        val next = item.copy(
            state = DownloadState.QUEUED, error = null, progress = 0f,
            bytes = 0L, totalBytes = 0L, speedBytesPerSec = 0L, stage = "",
        )
        patch(item.id) { next }
        queue.trySend(next)
        ensureWorkers()
    }

    fun cancel(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        patch(id) { it.copy(state = DownloadState.CANCELLED) }
    }

    /** 按本地文件路径移除记录（本地文件损坏时回落联网用）。 */
    fun removeByPath(path: String, deleteFile: Boolean = true) {
        val item = mutableItems.value.firstOrNull { it.path == path } ?: return
        remove(item.id, deleteFile)
    }

    /** 移除一条记录；deleteFile=true 时连本地缓存文件一起删。 */
    fun remove(id: String, deleteFile: Boolean = true) {
        val item = mutableItems.value.firstOrNull { it.id == id } ?: return
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        if (deleteFile) item.path?.let { runCatching { File(it).delete() } }
        mutableItems.value = mutableItems.value.filter { it.id != id }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    /** 删除某剧的整组缓存。 */
    fun removeSeries(seriesId: String, deleteFile: Boolean = true) {
        val group = mutableItems.value.filter { it.seriesId == seriesId }
        group.forEach { item ->
            activeJobs[item.id]?.cancel()
            activeJobs.remove(item.id)
            if (deleteFile) item.path?.let { runCatching { File(it).delete() } }
        }
        mutableItems.value = mutableItems.value.filter { it.seriesId != seriesId }
        runCatching { File(workDir, seriesId).deleteRecursively() }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    fun removeCompleted(deleteFile: Boolean = true) {
        val done = mutableItems.value.filter { it.state == DownloadState.COMPLETED }
        done.forEach { if (deleteFile) it.path?.let { p -> runCatching { File(p).delete() } } }
        mutableItems.value = mutableItems.value.filter { it.state != DownloadState.COMPLETED }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    /** 批量删除：按 id 集合移除（含本地文件），用于编辑模式全选删除。 */
    fun deleteMany(ids: Collection<String>, deleteFile: Boolean = true) {
        if (ids.isEmpty()) return
        val set = ids.toSet()
        val group = mutableItems.value.filter { it.id in set }
        group.forEach { item ->
            activeJobs[item.id]?.cancel()
            activeJobs.remove(item.id)
            if (deleteFile) item.path?.let { runCatching { File(it).delete() } }
        }
        mutableItems.value = mutableItems.value.filter { it.id !in set }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    /** 暂停全部进行中（下载中 + 排队）。 */
    fun pauseAll() {
        val targets = mutableItems.value.filter {
            it.state == DownloadState.DOWNLOADING || it.state == DownloadState.QUEUED
        }
        targets.forEach { pause(it.id) }
    }

    /** 继续全部已暂停。 */
    fun resumeAll() {
        val targets = mutableItems.value.filter { it.state == DownloadState.PAUSED }
        targets.forEach { resume(it.id) }
    }

    /** 重试全部失败项；传 seriesId 时只重试该剧。 */
    fun retryAllFailed(seriesId: String? = null) {
        val targets = mutableItems.value.filter {
            it.state == DownloadState.FAILED && (seriesId == null || it.seriesId == seriesId)
        }
        targets.forEach { retry(it.id) }
    }

    /** 暂停某剧全部进行中任务。 */
    fun pauseSeries(seriesId: String) {
        mutableItems.value.filter {
            it.seriesId == seriesId &&
                (it.state == DownloadState.DOWNLOADING || it.state == DownloadState.QUEUED)
        }.forEach { pause(it.id) }
    }

    /** 继续某剧全部已暂停任务。 */
    fun resumeSeries(seriesId: String) {
        mutableItems.value.filter {
            it.seriesId == seriesId && it.state == DownloadState.PAUSED
        }.forEach { resume(it.id) }
    }

    /** 本次会话允许在移动网络下继续下载（缓存页 Wi-Fi 门控横幅的「流量继续」）。 */
    fun allowCellularOnce() {
        cellularAllowedOnce = true
        ensureWorkers()
        // 唤醒可能正在 Wi-Fi 等待循环里的 worker：把排队项重新投递一次。
        mutableItems.value.filter { it.state == DownloadState.QUEUED }.forEach { queue.trySend(it) }
    }

    /** 已完成的本地缓存文件绝对路径（供播放器判断是否走离线）。 */
    fun localPath(seriesId: String, videoId: String): String? =
        mutableItems.value.firstOrNull {
            it.seriesId == seriesId && it.videoId == videoId && it.state == DownloadState.COMPLETED && it.path != null
        }?.path

    /** 当前已下载文件占用字节。 */
    fun cachedBytes(): Long = mutableItems.value.sumOf { it.bytes }

    private fun patch(id: String, block: (DownloadItem) -> DownloadItem) {
        mutableItems.value = mutableItems.value.map { if (it.id == id) block(it) else it }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    // ---- 下载 worker ----

    private fun ensureWorkers() {
        if (workersStarted) return
        workersStarted = true
        repeat(3) { scope.launch { workerLoop() } }
    }

    private suspend fun workerLoop() {
        while (scope.isActive) {
            val item = queue.receive()
            if (item.state != DownloadState.QUEUED) continue
            // 队列里是入队时的快照：pause/remove 只改 StateFlow，残留的 QUEUED 消息仍在 channel。
            // 取出后回查当前真实状态，已被暂停/删除的任务不再启动下载（修复排队中暂停失效）。
            if (mutableItems.value.firstOrNull { it.id == item.id }?.state != DownloadState.QUEUED) continue
            // 并发数门控。
            while (activeJobs.size >= mutableSettings.value.maxConcurrent) {
                kotlinx.coroutines.delay(200)
            }
            // Wi-Fi 门控：仅 WiFi 且当前是移动网络时，退回队列等待；
            // 「流量继续」本次会话放行一次后清除。
            if (mutableSettings.value.wifiOnly && isCellularOnly() && !cellularAllowedOnce) {
                patch(item.id) { it.copy(state = DownloadState.QUEUED) }
                queue.trySend(item)
                kotlinx.coroutines.delay(2000)
                continue
            }
            val job = scope.launch { runDownload(item) }
            activeJobs[item.id] = job
            job.invokeOnCompletion { activeJobs.remove(item.id) }
        }
    }

    private suspend fun runDownload(item: DownloadItem) {
        patch(item.id) {
            it.copy(state = DownloadState.DOWNLOADING, error = null, progress = 0f, stage = "解析片源", speedBytesPerSec = 0L)
        }
        // 取流产出的始终是明文 MP4；格式设置是占位，落盘固定 .mp4 保证可解析/可播。
        val dir = File(workDir, item.seriesId).also { it.mkdirs() }
        val out = File(dir, "${item.videoId}.mp4")
        // 本任务所在 job 的上下文：pause/cancel 取消的正是这个 job。
        // 原实现用 scope.isActive（scope 从不取消，恒为 true），导致下载中的任务暂停不掉。
        val jobContext = currentCoroutineContext()
        try {
            val source = app.playbackStreamSource(http)
            val info: StreamInfo = withContext(Dispatchers.IO) {
                source.stream("${item.seriesId}:${item.videoId}", item.quality, null)
            }
            val video = RemoteVideo(http, info)
            video.prepare()
            patch(item.id) { it.copy(stage = "解密处理") }
            val total = video.total
            val chunk = 512 * 1024
            var written = 0L
            var lastBytes = 0L
            var lastSampleMs = System.currentTimeMillis()
            out.outputStream().use { os ->
                val buf = ByteArray(chunk)
                while (jobContext.isActive) {
                    val n = video.readInto(buf, 0, written, chunk)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    written += n
                    val progress = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    val now = System.currentTimeMillis()
                    // 每 ~500ms 采样一次瞬时速度，避免每块都刷新导致跳变。
                    var speed = 0L
                    if (now - lastSampleMs >= 500) {
                        speed = ((written - lastBytes) * 1000L) / (now - lastSampleMs).coerceAtLeast(1L)
                        lastBytes = written
                        lastSampleMs = now
                    }
                    patch(item.id) {
                        it.copy(
                            progress = progress, bytes = written, totalBytes = total,
                            state = DownloadState.DOWNLOADING, stage = "下载中",
                            speedBytesPerSec = if (speed > 0) speed else it.speedBytesPerSec,
                        )
                    }
                }
            }
            video.close()
            // 循环是因取消而退出时不能标完成：否则写了一半的文件会被当成完整缓存。
            if (!jobContext.isActive) throw CancellationException()
            if (!out.exists() || out.length() <= 0L) throw IOException("下载文件为空")
            patch(item.id) {
                it.copy(
                    state = DownloadState.COMPLETED, progress = 1f,
                    bytes = out.length(), path = out.absolutePath,
                    stage = "已完成", speedBytesPerSec = 0L,
                )
            }
        } catch (e: CancellationException) {
            // pause()/cancel() 会先取消 job 再写终态；catch 是异步的，不能覆盖用户已设的终态。
            patch(item.id) {
                if (it.state == DownloadState.CANCELLED) it.copy(stage = "", speedBytesPerSec = 0L)
                else it.copy(state = DownloadState.PAUSED, stage = "", speedBytesPerSec = 0L)
            }
            runCatching { out.delete() }
        } catch (e: Throwable) {
            patch(item.id) {
                // 已暂停/已取消的项不被网络异常反向改成 FAILED。
                if (it.state == DownloadState.PAUSED || it.state == DownloadState.CANCELLED) {
                    it.copy(stage = "", speedBytesPerSec = 0L)
                } else {
                    it.copy(state = DownloadState.FAILED, error = e.message ?: "下载失败，请重试", stage = "", speedBytesPerSec = 0L)
                }
            }
            runCatching { out.delete() }
        }
    }

    private fun isCellularOnly(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return !wifi && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    // ---- 持久化 ----

    private fun loadSettings(): DownloadSettings = runCatching {
        val o = JSONObject(settingsFile.readText())
        DownloadSettings(
            wifiOnly = o.optBoolean("wifiOnly", true),
            maxConcurrent = o.optInt("maxConcurrent", 2).coerceIn(1, 3),
            defaultQuality = PlaybackQuality.normalize(o.optInt("defaultQuality", PlaybackQuality.AUTO_HIGH)),
            format = DownloadFormat.fromStored(o.optString("format")),
            directoryName = o.optString("directoryName", DownloadSettings.DEFAULT_FOLDER),
            directoryExternal = o.optBoolean("directoryExternal", false),
        )
    }.getOrDefault(DownloadSettings())

    private fun settingsToJson(s: DownloadSettings) = JSONObject()
        .put("wifiOnly", s.wifiOnly)
        .put("maxConcurrent", s.maxConcurrent)
        .put("defaultQuality", s.defaultQuality)
        .put("format", s.format.name)
        .put("directoryName", s.directoryName)
        .put("directoryExternal", s.directoryExternal)

    private fun loadItems(): List<DownloadItem> = runCatching {
        val arr = JSONArray(indexFile.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            DownloadItem(
                id = o.optString("id"),
                seriesId = o.optString("seriesId"),
                seriesTitle = o.optString("seriesTitle"),
                cover = o.optString("cover"),
                videoId = o.optString("videoId"),
                episodeIndex = o.optInt("episodeIndex"),
                episodeCount = o.optInt("episodeCount"),
                state = runCatching { DownloadState.valueOf(o.optString("state")) }.getOrDefault(DownloadState.FAILED),
                progress = o.optDouble("progress", 0.0).toFloat(),
                bytes = o.optLong("bytes"),
                totalBytes = o.optLong("totalBytes"),
                path = o.optString("path").takeIf { it.isNotBlank() },
                error = o.optString("error").takeIf { it.isNotBlank() },
                quality = PlaybackQuality.normalize(o.optInt("quality", PlaybackQuality.AUTO_HIGH)),
                createdAt = o.optLong("createdAt"),
                speedBytesPerSec = o.optLong("speedBytesPerSec"),
                stage = o.optString("stage"),
            )
        }
    }.getOrDefault(emptyList())

    private suspend fun persistItems() = withContext(stateDispatcher) {
        val arr = JSONArray()
        mutableItems.value.forEach { it ->
            arr.put(JSONObject()
                .put("id", it.id).put("seriesId", it.seriesId).put("seriesTitle", it.seriesTitle)
                .put("cover", it.cover).put("videoId", it.videoId)
                .put("episodeIndex", it.episodeIndex).put("episodeCount", it.episodeCount)
                .put("state", it.state.name).put("progress", it.progress.toDouble())
                .put("bytes", it.bytes).put("totalBytes", it.totalBytes)
                .put("path", it.path ?: "").put("error", it.error ?: "")
                .put("quality", it.quality).put("createdAt", it.createdAt)
                .put("speedBytesPerSec", it.speedBytesPerSec).put("stage", it.stage))
        }
        indexFile.writeText(arr.toString())
    }

    private fun recomputeSummary() {
        val list = mutableItems.value
        val queued = list.count { it.state == DownloadState.QUEUED }
        mutableSummary.value = DownloadSummary(
            activeCount = list.count { it.state == DownloadState.DOWNLOADING },
            queuedCount = queued,
            pausedCount = list.count { it.state == DownloadState.PAUSED },
            failedCount = list.count { it.state == DownloadState.FAILED },
            completedCount = list.count { it.state == DownloadState.COMPLETED },
            completedBytes = list.filter { it.state == DownloadState.COMPLETED }.sumOf { it.bytes },
            totalSpeedBytesPerSec = list.filter { it.state == DownloadState.DOWNLOADING }
                .sumOf { it.speedBytesPerSec },
            waitingForWifi = queued > 0 && mutableSettings.value.wifiOnly && isCellularOnly() && !cellularAllowedOnce,
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val idx = minOf((Math.log(bytes.toDouble()) / Math.log(1024.0)).toInt(), units.lastIndex)
        val value = bytes / Math.pow(1024.0, idx.toDouble())
        return String.format(Locale.US, "%.1f %s", value, units[idx])
    }
}
