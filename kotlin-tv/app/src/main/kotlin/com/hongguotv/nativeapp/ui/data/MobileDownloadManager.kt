// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.DanmakuAssWriter
import com.hongguotv.core.DanmakuCacheWarmup
import com.hongguotv.core.FileMergeSource
import com.hongguotv.core.MergeCancelledException
import com.hongguotv.core.MergeInput
import com.hongguotv.core.MergeRandomSource
import com.hongguotv.core.Mp4EpisodeInfo
import com.hongguotv.core.Mp4Merge
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.Series
import com.hongguotv.core.StreamInfo
import com.hongguotv.nativeapp.DanmakuCache
import com.hongguotv.nativeapp.playbackStreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 单集下载状态。 */
enum class DownloadState { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }

/** 离线播放列表里未缓存集的占位 ID 前缀：保持列表下标与真实集号一致。 */
const val OFFLINE_MISSING_PREFIX = "__offline_missing_"

/** 一部剧合并时允许的最大画质分组数；超过则跳过合并，避免碎片化产物与外部播放器累积音画误差。 */
internal const val MAX_MERGE_GROUPS = 5

/**
 * 分组数是否超过阈值、需要跳过合并。提取为纯函数便于单元测试。
 * 边界：恰好等于 [MAX_MERGE_GROUPS] 时仍合并，只有严格大于才跳过。
 */
internal fun shouldSkipMergeForGroups(groupCount: Int): Boolean = groupCount > MAX_MERGE_GROUPS

/** 分组过多时的提示文案。[groupCount] 为实际切出的组数。 */
internal fun mergeGroupLimitMessage(groupCount: Int): String =
    "这部剧画质切换太频繁，被分成 $groupCount 段（超过 $MAX_MERGE_GROUPS 段），" +
        "分段过多已跳过合并，原分集已保留，可正常选集播放"

/** 下载设置。所有项都持久化；涉及下载引擎的项即时生效，占位的目录仅记录选择。 */
data class DownloadSettings(
    val wifiOnly: Boolean = true,
    val maxConcurrent: Int = 2,
    val defaultQuality: Int = PlaybackQuality.AUTO_HIGH,
    /**
     * 保存目录。默认 true：API 29+ 经 MediaStore 写入公共「Download/红果TV/<剧名>/」，
     * 旧系统经 WRITE_EXTERNAL_STORAGE 写入同一路径；false 时写入应用私有目录。
     */
    val directoryName: String = DEFAULT_FOLDER,
    val directoryExternal: Boolean = true,
    /** 整部剧缓存完成后自动合并为一个 MP4（按画质参数分组，默认关闭）。 */
    val autoMerge: Boolean = false,
    /**
     * 合并完成后是否删除已被合并进产物的原分集。
     * 画质不同未参与合并的个集、合并失败的集永远保留不动。
     */
    val mergeDeleteSource: Boolean = false,
) {
    companion object {
        const val DEFAULT_FOLDER = "Download/红果TV"
        /** 公共下载根目录下的应用文件夹名（支持中文，MediaStore RELATIVE_PATH 与旧系统文件路径均可）。 */
        const val PUBLIC_FOLDER = "红果TV"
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

/** 一部剧的一条合并产物（按连续画质段各自一个文件，单集也会生成产物）。 */
data class MergedFile(
    val seriesId: String,
    val seriesTitle: String,
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    /** 该产物包含的集号（0 基），按文件内播放顺序排列。 */
    val episodeIndexes: List<Int>,
    val qualityLabel: String,
    /** 生成该产物时已完成分集的状态指纹，用于自动合并去重（避免重复重拼）。 */
    val sourceStamp: String,
    val createdAt: Long,
    /** 封面与总集数用于原分集已删除时缓存页仍能展示该剧。 */
    val seriesCover: String = "",
    val seriesEpisodeCount: Int = 0,
    /** 与 [episodeIndexes] 对齐的 videoId / 片内起止时间（微秒），供离线分段播放。 */
    val episodeVideoIds: List<String> = emptyList(),
    val episodeStartUs: List<Long> = emptyList(),
    val episodeEndUs: List<Long> = emptyList(),
)

/** [MobileDownloadManager.enqueue] 的结果：新加入（含失败项重新激活）的集数与因已缓存跳过的集数。 */
data class EnqueueResult(val added: Int, val skipped: Int)

/** 合并产物内某一集对应的播放切片。 */
data class MergedSegment(
    val path: String,
    val mergedFileName: String,
    val qualityLabel: String,
    val startUs: Long,
    val endUs: Long,
)

/** 某剧正在进行的合并任务进度。 */
data class MergeProgress(val progress: Float, val label: String = "")

/** 合并结果通知（走 AppViewModel 的全局通知通道）。 */
data class MergeEvent(val message: String, val ok: Boolean = true)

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

    /** 整部剧合并产物记录（merges.json 持久化）。 */
    private val mergesFile = File(root, "merges.json")
    private val mutableMerges = MutableStateFlow(loadMerges())
    val merges = mutableMerges.asStateFlow()
    /** seriesId → 合并进度（仅合并中存在条目）。 */
    private val mutableMergeStates = MutableStateFlow<Map<String, MergeProgress>>(emptyMap())
    val mergeStates = mutableMergeStates.asStateFlow()
    private val mutableMergeEvents = MutableSharedFlow<MergeEvent>(extraBufferCapacity = 16)
    val mergeEvents = mutableMergeEvents.asSharedFlow()
    /** 合并任务独立于下载调度线程，避免长 IO 阻塞下载队列/状态变更。 */
    private val mergeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mergeJobs = ConcurrentHashMap<String, Job>()
    private val mergeCancelled = ConcurrentHashMap.newKeySet<String>()
    /** 弹幕预热串行限流（单并发 + 起播后延时），绝不抢 JS runtime 的起播闸门。 */
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    init {
        root.mkdirs()
        workDir.mkdirs()
        // 恢复上次未完成的队列任务（下载的完成态保留，中断的进行中重新入队）。
        val resumed = mutableItems.value.filter { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING }
        resumed.forEach { queue.trySend(it.copy(state = DownloadState.QUEUED, progress = 0f)) }
        recomputeSummary()
        if (resumed.isNotEmpty()) ensureWorkers()
        // 开启自动合并且上次退出前已全部缓存完的剧，启动后补做一次（已同指纹的会跳过）。
        if (mutableSettings.value.autoMerge) {
            mergeScope.launch {
                mutableItems.value.map { it.seriesId }.distinct().forEach { maybeAutoMerge(it) }
            }
        }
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
    fun setDirectory(external: Boolean) { updateSettings { it.copy(directoryExternal = external) } }

    fun setAutoMerge(value: Boolean) {
        updateSettings { it.copy(autoMerge = value) }
        if (value) {
            mergeScope.launch {
                mutableItems.value.map { it.seriesId }.distinct().forEach { maybeAutoMerge(it) }
            }
        }
    }

    fun setMergeDeleteSource(value: Boolean) { updateSettings { it.copy(mergeDeleteSource = value) } }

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
    ): EnqueueResult {
        val current = mutableItems.value
        val existingVideos = HashSet<Pair<String, String>>()
        val existingEpisodes = HashSet<Pair<String, Int>>()
        // 失败/取消项允许通过再次缓存原地恢复，而不是新建重复行。
        val retryableByVideo = HashMap<Pair<String, String>, DownloadItem>()
        val retryableByEpisode = HashMap<Pair<String, Int>, DownloadItem>()
        current.forEach { item ->
            when (item.state) {
                DownloadState.FAILED, DownloadState.CANCELLED -> {
                    if (item.videoId.isNotBlank()) retryableByVideo[item.seriesId to item.videoId] = item
                    retryableByEpisode[item.seriesId to item.episodeIndex] = item
                }
                else -> {
                    if (item.videoId.isNotBlank()) existingVideos += item.seriesId to item.videoId
                    existingEpisodes += item.seriesId to item.episodeIndex
                }
            }
        }
        // 原分集合并后被删除时，已缓存状态改由合并产物承载：命中可播放的合并切片同样跳过。
        val mergedProducts = mutableMerges.value.filter { it.seriesId == series.id }
        val mergedUsable = HashMap<String, Boolean>()
        fun coveredByMerged(episodeIndex: Int, videoId: String): Boolean {
            if (mergedProducts.isEmpty()) return false
            return mergedProducts.any { merged ->
                val position = mergedPositionOf(merged, episodeIndex, videoId)
                hasMergedSegmentMeta(merged, position) &&
                    mergedUsable.getOrPut(merged.path) { isStoredPathUsable(merged.path) }
            }
        }

        val quality = mutableSettings.value.defaultQuality
        val added = mutableListOf<DownloadItem>()
        val touchedEpisodes = HashSet<Int>()
        val touchedVideos = HashSet<String>()
        var requeued = 0
        var skipped = 0
        videoIds.forEachIndexed { index, vid ->
            val episodeIndex = indexes?.getOrNull(index) ?: (startIndex + index)
            if (episodeIndex in touchedEpisodes || (vid.isNotBlank() && vid in touchedVideos)) {
                skipped++
                return@forEachIndexed
            }
            if ((vid.isNotBlank() && (series.id to vid) in existingVideos) ||
                (series.id to episodeIndex) in existingEpisodes ||
                coveredByMerged(episodeIndex, vid)
            ) {
                skipped++
                return@forEachIndexed
            }
            val retryable = (if (vid.isNotBlank()) retryableByVideo[series.id to vid] else null)
                ?: retryableByEpisode[series.id to episodeIndex]
            if (retryable != null) {
                requeue(retryable)
                touchedEpisodes += episodeIndex
                touchedEpisodes += retryable.episodeIndex
                if (vid.isNotBlank()) touchedVideos += vid
                if (retryable.videoId.isNotBlank()) touchedVideos += retryable.videoId
                requeued++
                return@forEachIndexed
            }
            added += DownloadItem(
                id = UUID.randomUUID().toString(),
                seriesId = series.id,
                seriesTitle = series.title,
                cover = series.cover,
                videoId = vid,
                episodeIndex = episodeIndex,
                episodeCount = episodeCount,
                state = DownloadState.QUEUED,
                quality = quality,
            )
            touchedEpisodes += episodeIndex
            if (vid.isNotBlank()) touchedVideos += vid
        }
        if (added.isNotEmpty()) {
            mutableItems.value = added + mutableItems.value
            added.forEach { queue.trySend(it) }
            scope.launch { persistItems() }
            recomputeSummary()
            ensureWorkers()
        }
        return EnqueueResult(added = added.size + requeued, skipped = skipped)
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
        if (deleteFile) deleteStoredPath(item.path)
        mutableItems.value = mutableItems.value.filter { it.id != id }
        if (deleteFile) cleanupEmptySeriesFolder(item.seriesTitle, item.seriesId)
        scope.launch { persistItems() }
        recomputeSummary()
    }

    /** 删除某剧的整组缓存。 */
    fun removeSeries(seriesId: String, deleteFile: Boolean = true) {
        val seriesTitle = mutableItems.value.firstOrNull { it.seriesId == seriesId }?.seriesTitle
            ?: mutableMerges.value.firstOrNull { it.seriesId == seriesId }?.seriesTitle
        cancelMergeFor(seriesId)
        deleteSeriesMerges(seriesId)
        val group = mutableItems.value.filter { it.seriesId == seriesId }
        group.forEach { item ->
            activeJobs[item.id]?.cancel()
            activeJobs.remove(item.id)
            if (deleteFile) deleteStoredPath(item.path)
        }
        mutableItems.value = mutableItems.value.filter { it.seriesId != seriesId }
        runCatching { File(workDir, seriesId).deleteRecursively() }
        if (deleteFile) {
            warmupScope.launch { DanmakuCache.store(app).removeSeries(seriesId) }
            cleanupEmptySeriesFolder(seriesTitle, seriesId)
        }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    fun removeCompleted(deleteFile: Boolean = true) {
        val done = mutableItems.value.filter { it.state == DownloadState.COMPLETED }
        // 在清空记录前记下需要清理空目录的剧（含可能只剩合并产物的剧）。
        val folderTargets = (done.map { it.seriesId to it.seriesTitle } +
            mutableMerges.value.map { it.seriesId to it.seriesTitle })
            .filter { it.first.isNotBlank() }
            .distinctBy { it.first }
        cancelAllMerges()
        deleteAllMerges()
        done.forEach { if (deleteFile) deleteStoredPath(it.path) }
        if (deleteFile) warmupScope.launch { DanmakuCache.store(app).clear() }
        mutableItems.value = mutableItems.value.filter { it.state != DownloadState.COMPLETED }
        if (deleteFile) folderTargets.forEach { (sid, title) -> cleanupEmptySeriesFolder(title, sid) }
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
            if (deleteFile) deleteStoredPath(item.path)
        }
        mutableItems.value = mutableItems.value.filter { it.id !in set }
        if (deleteFile) {
            group.map { it.seriesId to it.seriesTitle }.distinctBy { it.first }
                .forEach { (sid, title) -> cleanupEmptySeriesFolder(title, sid) }
        }
        scope.launch { persistItems() }
        recomputeSummary()
    }

    /**
     * 文件全删完后，清理公共下载目录 / 私有目录里留下的空「剧名」文件夹。
     * Android MediaStore 删除文件不会连带删除目录，需要自己按空目录回收；
     * 目录里还有任何文件时保持不动，避免误删同目录下的其它产物。
     */
    private fun cleanupEmptySeriesFolder(seriesTitle: String?, seriesId: String?) {
        if (!seriesTitle.isNullOrBlank()) {
            val folder = sanitizeFolderName(seriesTitle)
            runCatching {
                @Suppress("DEPRECATION")
                val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                deleteEmptyDirectory(File(File(base, DownloadSettings.PUBLIC_FOLDER), folder))
            }
        }
        if (!seriesId.isNullOrBlank() &&
            mutableItems.value.none { it.seriesId == seriesId } &&
            mutableMerges.value.none { it.seriesId == seriesId }
        ) {
            runCatching { deleteEmptyDirectory(File(workDir, seriesId)) }
        }
    }

    /** 只删除空目录（子目录也只删空的）；返回是否删除成功。 */
    private fun deleteEmptyDirectory(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) deleteEmptyDirectory(child)
        }
        val remaining = dir.listFiles()
        return if (remaining != null && remaining.isEmpty()) {
            runCatching { dir.delete() }.getOrDefault(false)
        } else false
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

    /**
     * 已完成的缓存文件位置（供播放器判断是否走离线）：公共目录下是 content:// URI，
     * 私有目录/旧系统下是绝对文件路径。文件已被用户从「下载」目录删除时返回 null。
     */
    fun localPath(seriesId: String, videoId: String): String? {
        val path = mutableItems.value.firstOrNull {
            it.seriesId == seriesId && it.videoId == videoId && it.state == DownloadState.COMPLETED && it.path != null
        }?.path ?: return null
        if (path.startsWith("content://")) {
            val ok = runCatching {
                app.contentResolver.openFileDescriptor(Uri.parse(path), "r")?.use { it.statSize > 0L } == true
            }.getOrDefault(false)
            return if (ok) path else null
        }
        val file = File(path)
        return if (file.exists() && file.length() > 0L) path else null
    }

    /** 判断缓存/合并产物路径当前是否仍可读（content:// 或本地文件）。 */
    private fun isStoredPathUsable(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return if (path.startsWith("content://")) {
            runCatching {
                app.contentResolver.openFileDescriptor(Uri.parse(path), "r")?.use { it.statSize > 0L } == true
            }.getOrDefault(false)
        } else {
            val file = File(path)
            file.exists() && file.length() > 0L
        }
    }

    /** 合并产物是否仍存在且可读。 */
    fun isMergedReadable(merged: MergedFile): Boolean = isStoredPathUsable(merged.path)

    /** 合并产物里对应集的位置：优先按 videoId 匹配，取不到再按集号匹配。 */
    private fun mergedPositionOf(merged: MergedFile, episodeIndex: Int, videoId: String): Int {
        if (videoId.isNotBlank()) {
            val byVideo = merged.episodeVideoIds.indexOf(videoId)
            if (byVideo >= 0 && byVideo < merged.episodeIndexes.size) return byVideo
        }
        return merged.episodeIndexes.indexOf(episodeIndex)
    }

    /** 合并产物该位置是否带有效片内区间；旧版无分段元数据的产物不算可播放缓存，需重新下载重建。 */
    private fun hasMergedSegmentMeta(merged: MergedFile, position: Int): Boolean {
        if (position < 0 || position >= merged.episodeIndexes.size) return false
        val start = merged.episodeStartUs.getOrNull(position) ?: return false
        val end = merged.episodeEndUs.getOrNull(position) ?: return false
        return start >= 0L && end > start
    }

    /** 查找某集所属合并产物内的播放切片（同集优先最新产物）。 */
    fun mergedSegmentFor(seriesId: String, videoId: String): MergedSegment? {
        if (videoId.isBlank() || videoId.startsWith(OFFLINE_MISSING_PREFIX)) return null
        val products = mutableMerges.value
            .filter { it.seriesId == seriesId }
            .sortedByDescending { it.createdAt }
        for (merged in products) {
            val i = merged.episodeVideoIds.indexOf(videoId)
            if (i < 0 || i >= merged.episodeIndexes.size) continue
            val start = merged.episodeStartUs.getOrNull(i) ?: continue
            val end = merged.episodeEndUs.getOrNull(i) ?: continue
            if (start < 0L || end <= start) continue
            if (!isStoredPathUsable(merged.path)) continue
            return MergedSegment(
                path = merged.path,
                mergedFileName = merged.fileName,
                qualityLabel = merged.qualityLabel.ifBlank { "离线合并" },
                startUs = start,
                endUs = end,
            )
        }
        return null
    }

    /** 清理已失效的合并记录（文件被系统/用户删除时，只清记录不删文件）。 */
    fun dropMerged(merged: MergedFile) {
        val next = mutableMerges.value.filterNot {
            it.seriesId == merged.seriesId && it.path == merged.path && it.createdAt == merged.createdAt
        }
        if (next.size == mutableMerges.value.size) return
        mutableMerges.value = next
        persistMerges()
    }

    /**
     * 用户主动删除单个合并产物：删文件 + 清记录 + 清理空剧名目录 + 持久化。
     * 与 [dropMerged] 不同，这里 deleteFile=true 会真的删掉本地缓存文件。
     */
    fun removeMerged(merged: MergedFile, deleteFile: Boolean = true) {
        removeMergedMany(listOf(merged.path), deleteFile)
    }

    /** 批量删除合并产物（按 path 集合），供管理模式全选/多选删除。 */
    fun removeMergedMany(paths: Collection<String>, deleteFile: Boolean = true) {
        if (paths.isEmpty()) return
        val set = paths.toSet()
        val targets = mutableMerges.value.filter { it.path in set }
        if (targets.isEmpty()) return
        if (deleteFile) targets.forEach { deleteStoredPath(it.path) }
        mutableMerges.value = mutableMerges.value.filterNot { it.path in set }
        if (deleteFile) {
            targets.map { it.seriesId to it.seriesTitle }.distinctBy { it.first }
                .forEach { (sid, title) -> cleanupEmptySeriesFolder(title, sid) }
        }
        persistMerges()
    }

    /** 旧系统（API < 29）写入公共下载目录需要 WRITE_EXTERNAL_STORAGE 运行时权限。 */
    fun needsLegacyStoragePermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !hasLegacyStoragePermission()

    private fun hasLegacyStoragePermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** 删除缓存文件：兼容 content://（MediaStore）与文件绝对路径，并连带删除同名 .ass。 */
    private fun deleteStoredPath(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            if (path.startsWith("content://")) {
                val uri = Uri.parse(path)
                assContentUriOf(uri)?.let { app.contentResolver.delete(it, null, null) }
                app.contentResolver.delete(uri, null, null)
            } else {
                val file = File(path)
                assFileOf(file).delete()
                file.delete()
            }
        }
    }

    /** 与 MP4 同目录同主名的 .ass 文件（私有 / legacy 公共目录）。 */
    private fun assFileOf(mp4: File): File =
        File(mp4.parentFile, DanmakuAssWriter.assFileName(mp4.name))

    /** MediaStore 的 RELATIVE_PATH 规范为「不以 / 结尾、以 / 结尾」两种形态，统一去掉尾斜杠。 */
    private fun normalizedRelative(relative: String): String = relative.trim().trimEnd('/')

    /** 由 MediaStore 的 MP4 URI 推导同目录同名 .ass 的 URI（Q+ 公共下载目录）。 */
    private fun assContentUriOf(mp4Uri: Uri): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val name = queryMediaColumn(mp4Uri, MediaStore.MediaColumns.DISPLAY_NAME) ?: return null
            val relative = queryMediaColumn(mp4Uri, MediaStore.MediaColumns.RELATIVE_PATH) ?: return null
            val base = Environment.getExternalStorageDirectory()
            return Uri.fromFile(File(base, "${normalizedRelative(relative)}/${DanmakuAssWriter.assFileName(name)}"))
        }
        val name = queryMediaColumn(mp4Uri, MediaStore.MediaColumns.DISPLAY_NAME) ?: return null
        val relative = queryMediaColumn(mp4Uri, MediaStore.MediaColumns.RELATIVE_PATH) ?: return null
        val assName = DanmakuAssWriter.assFileName(name)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val args = arrayOf("${normalizedRelative(relative)}/", assName)
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID), selection, args, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                return MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon().appendPath(id.toString()).build()
            }
        }
        return null
    }

    /** 同名 .ass 是否已存在（兼容 MediaStore content:// 与私有/legacy 文件）。 */
    private fun assExistsBeside(mp4Path: String?): Boolean {
        if (mp4Path.isNullOrBlank()) return false
        return runCatching {
            if (mp4Path.startsWith("content://")) {
                val uri = assContentUriOf(Uri.parse(mp4Path)) ?: return false
                if (uri.scheme == "file") File(uri.path ?: return false).isFile else true
            } else {
                assFileOf(File(mp4Path)).isFile
            }
        }.getOrDefault(false)
    }

    private fun queryMediaColumn(uri: Uri, column: String): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** 宿主 MP4 是否仍存在：预热排队期间视频可能被自动合并删除，避免写出孤儿 .ass。 */
    private fun isMp4StillPresent(mp4Path: String?): Boolean {
        if (mp4Path.isNullOrBlank()) return false
        return runCatching {
            if (mp4Path.startsWith("content://")) {
                queryMediaColumn(Uri.parse(mp4Path), MediaStore.MediaColumns.DISPLAY_NAME) != null
            } else {
                File(mp4Path).isFile
            }
        }.getOrDefault(false)
    }

    /**
     * 在 MP4 同目录写同名 .ass，供外部播放器自动加载。
     * 兼容私有目录与公共 Download 目录（MediaStore / legacy）。
     */
    private fun writeAssBeside(mp4Path: String?, assText: String) {
        if (mp4Path.isNullOrBlank() || !isMp4StillPresent(mp4Path)) return
        runCatching {
            val bytes = assText.toByteArray(Charsets.UTF_8)
            if (mp4Path.startsWith("content://")) {
                val uri = Uri.parse(mp4Path)
                val name = queryMediaColumn(uri, MediaStore.MediaColumns.DISPLAY_NAME) ?: return
                val relative = queryMediaColumn(uri, MediaStore.MediaColumns.RELATIVE_PATH) ?: return
                val assName = DanmakuAssWriter.assFileName(name)
                val dir = normalizedRelative(relative)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // 同目录同名旧 .ass 先删，避免系统自动改名。
                    val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
                    app.contentResolver.delete(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, arrayOf("$dir/", assName),
                    )
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, assName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val assUri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
                    app.contentResolver.openOutputStream(assUri)?.use { it.write(bytes) }
                    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    runCatching { app.contentResolver.update(assUri, done, null, null) }
                } else {
                    if (!hasLegacyStoragePermission()) return
                    val base = Environment.getExternalStorageDirectory()
                    val file = assFileOf(File(File(base, dir), name))
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                }
            } else {
                val file = assFileOf(File(mp4Path))
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
        }
    }

    /**
     * 预热一集弹幕并落盘同名 .ass。串行、延时、全程静默失败（弹幕是装饰，绝不影响视频缓存）。
     */
    private fun warmupEpisodeAss(
        seriesId: String,
        vid: String,
        durationMs: Long,
        mp4Path: String?,
        startOffsetMs: Long = 0L,
        endOffsetMs: Long = Long.MAX_VALUE,
    ) {
        if (vid.isBlank() || durationMs <= 0L || mp4Path.isNullOrBlank()) return
        warmupScope.launch {
            val wait = DanmakuCache.warmupDelayUntilMs - System.currentTimeMillis()
            if (wait > 0L) kotlinx.coroutines.delay(wait)
            if (!warmupScope.isActive || !isMp4StillPresent(mp4Path)) return@launch
            DanmakuCache.warmEpisode(app, seriesId, vid, durationMs) { !warmupScope.isActive }
            if (!isMp4StillPresent(mp4Path)) return@launch
            val ass = DanmakuCacheWarmup.assForEpisode(
                DanmakuCache.store(app), seriesId, vid, startOffsetMs, endOffsetMs,
            ) ?: return@launch
            writeAssBeside(mp4Path, ass)
        }
    }

    /**
     * 合并产物弹幕：按各集在产物内的时间轴偏移预热并写同名 .ass。
     * 复用 [warmupScope] 的单并发调度并**同步等待落盘**，合并完成提示发出时 .ass 已就位；
     * [onlyIfMissing] 只在同名 .ass 缺失时补写，不覆盖已有文件。
     */
    private suspend fun warmupMergedAss(products: List<MergedFile>, onlyIfMissing: Boolean = false) {
        if (products.isEmpty()) return
        withContext(warmupScope.coroutineContext.minusKey(Job)) {
            val ctx = currentCoroutineContext()
            var waited = false
            for (product in products) {
                if (!ctx.isActive) return@withContext
                if (onlyIfMissing && assExistsBeside(product.path)) continue
                if (!waited) {
                    val wait = DanmakuCache.warmupDelayUntilMs - System.currentTimeMillis()
                    if (wait > 0L) kotlinx.coroutines.delay(wait)
                    waited = true
                }
                val aligned = product.episodeVideoIds.size == product.episodeStartUs.size &&
                    product.episodeVideoIds.size == product.episodeEndUs.size
                if (!aligned) continue
                val segments = ArrayList<DanmakuCacheWarmup.Segment>()
                for (i in product.episodeVideoIds.indices) {
                    val vid = product.episodeVideoIds[i]
                    val startUs = product.episodeStartUs[i]
                    val endUs = product.episodeEndUs[i]
                    if (vid.isBlank() || startUs < 0L || endUs <= startUs) continue
                    val startMs = startUs / 1000L
                    val endMs = endUs / 1000L
                    DanmakuCache.warmEpisode(app, product.seriesId, vid, endMs - startMs) { !ctx.isActive }
                    segments += DanmakuCacheWarmup.Segment(vid, startMs, endMs)
                }
                val ass = DanmakuCacheWarmup.assForMerged(
                    DanmakuCache.store(app), product.seriesId, segments,
                ) ?: continue
                writeAssBeside(product.path, ass)
            }
        }
    }

    /** 探测本地/公共目录 MP4 的时长（毫秒）；失败返回 0。 */
    private fun probeDurationMs(path: String?): Long = runCatching {
        Mp4Merge.probe("probe") { openSourceForPath(path) ?: throw IOException("文件不可读") }.durationUs / 1000L
    }.getOrDefault(0L)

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
        // 取流产物始终是明文 MP4；格式设置是占位，落盘固定 .mp4 保证可解析/可播。
        // 落盘目标由 openSink 决定：公共「Download/红果TV/剧名/」（MediaStore 或旧系统文件）或应用私有目录。
        var sink: DownloadSink? = null
        // 本任务所在 job 的上下文：pause/cancel 取消的正是这个 job。
        val jobContext = currentCoroutineContext()
        try {
            sink = openSink(item)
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
            sink.open().use { os ->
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
            if (written <= 0L) throw IOException("下载文件为空")
            val storedPath = sink.commit(written)
            val size = sink.size(written)
            if (size <= 0L) throw IOException("下载文件为空")
            patch(item.id) {
                it.copy(
                    state = DownloadState.COMPLETED, progress = 1f,
                    bytes = size, path = storedPath,
                    stage = "已完成", speedBytesPerSec = 0L,
                )
            }
            // 缓存单集时连同弹幕一起缓存：后台预热落盘，并在 MP4 同目录产出同名 .ass。
            warmupEpisodeAss(
                seriesId = item.seriesId,
                vid = item.videoId,
                durationMs = probeDurationMs(storedPath),
                mp4Path = storedPath,
            )
            if (mutableSettings.value.autoMerge) {
                val sid = item.seriesId
                mergeScope.launch { maybeAutoMerge(sid) }
            }
        } catch (e: CancellationException) {
            // pause()/cancel() 会先取消 job 再写终态；catch 是异步的，不能覆盖用户已设的终态。
            patch(item.id) {
                if (it.state == DownloadState.CANCELLED) it.copy(stage = "", speedBytesPerSec = 0L)
                else it.copy(state = DownloadState.PAUSED, stage = "", speedBytesPerSec = 0L)
            }
            runCatching { sink?.abort() }
        } catch (e: Throwable) {
            patch(item.id) {
                // 已暂停/已取消的项不被网络异常反向改成 FAILED。
                if (it.state == DownloadState.PAUSED || it.state == DownloadState.CANCELLED) {
                    it.copy(stage = "", speedBytesPerSec = 0L)
                } else {
                    it.copy(state = DownloadState.FAILED, error = e.message ?: "下载失败，请重试", stage = "", speedBytesPerSec = 0L)
                }
            }
            runCatching { sink?.abort() }
        }
    }

    /** 下载落盘目标：文件路径（私有目录或旧系统公共目录）或 MediaStore content URI。 */
    private interface DownloadSink {
        fun open(): OutputStream
        /** 提交文件并返回持久化的位置（绝对路径或 content:// URI）。 */
        fun commit(written: Long): String
        fun abort()
        fun size(written: Long): Long
    }

    private class FileSink(private val file: File) : DownloadSink {
        override fun open(): OutputStream {
            file.parentFile?.mkdirs()
            return file.outputStream()
        }
        override fun commit(written: Long): String = file.absolutePath
        override fun abort() { runCatching { file.delete() } }
        override fun size(written: Long): Long = file.length()
    }

    private inner class ContentSink(private val uri: Uri) : DownloadSink {
        private val resolver get() = app.contentResolver
        override fun open(): OutputStream =
            resolver.openOutputStream(uri) ?: throw IOException("无法写入下载目录")
        override fun commit(written: Long): String {
            // 清除 IS_PENDING 后文件才对文件管理器/媒体库可见。
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            runCatching { resolver.update(uri, values, null, null) }
            return uri.toString()
        }
        override fun abort() { runCatching { resolver.delete(uri, null, null) } }
        override fun size(written: Long): Long =
            runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }
                .getOrNull()?.takeIf { it > 0L } ?: written
    }

    private fun openSink(item: DownloadItem): DownloadSink =
        openSinkFor(item.seriesId, item.seriesTitle, episodeFileName(item.episodeIndex), "${item.videoId}.mp4")

    /** 按指定文件名落盘：分集下载与整部剧合并共用公共下载目录 / 私有目录逻辑。 */
    private fun openSinkFor(
        seriesId: String,
        seriesTitle: String,
        fileName: String,
        privateFileName: String = fileName,
    ): DownloadSink {
        if (!mutableSettings.value.directoryExternal) {
            val dir = File(workDir, seriesId).also { it.mkdirs() }
            return FileSink(File(dir, privateFileName))
        }
        val folder = sanitizeFolderName(seriesTitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = "${Environment.DIRECTORY_DOWNLOADS}/${DownloadSettings.PUBLIC_FOLDER}/$folder"
            // 同一集重新下载：先移除同目录同名旧文件，避免系统自动改名为「第01集 (1).mp4」。
            runCatching {
                app.contentResolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                    arrayOf("$relative/", fileName),
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法在下载目录创建文件")
            return ContentSink(uri)
        }
        if (!hasLegacyStoragePermission()) {
            throw IOException("缺少存储权限，请允许应用访问存储后重试")
        }
        @Suppress("DEPRECATION")
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(File(base, DownloadSettings.PUBLIC_FOLDER), folder)
        return FileSink(File(dir, fileName))
    }

    /** 剧名作为文件夹名：剔除文件系统非法字符与控制符，限制长度，空名兜底。 */
    private fun sanitizeFolderName(raw: String): String {
        val cleaned = raw.replace(ILLEGAL_FOLDER_CHARS, " ")
            .replace(WHITESPACE_CHARS, " ")
            .trim()
            .trimEnd('.')
            .trim()
        return cleaned.take(60).ifBlank { "未分类" }
    }

    private fun episodeFileName(episodeIndex: Int): String =
        String.format(Locale.US, "第%02d集.mp4", episodeIndex.coerceAtLeast(0) + 1)

    // ------------------------------------------------------------ 整部剧合并

    /** 手动合并某剧当前所有已缓存完成的集（缓存页「合并为整部剧」）。 */
    fun mergeSeries(seriesId: String) = startMerge(seriesId, auto = false)

    private fun startMerge(seriesId: String, auto: Boolean) {
        if (mergeJobs[seriesId]?.isActive == true) return
        val job = mergeScope.launch(start = CoroutineStart.LAZY) { runMerge(seriesId, auto) }
        mergeJobs[seriesId] = job
        job.invokeOnCompletion { mergeJobs.remove(seriesId, job) }
        job.start()
    }

    /** 自动合并：只有整部剧的每一集（原分集或历史合并产物覆盖）都齐了才触发。 */
    private fun maybeAutoMerge(seriesId: String) {
        if (!mutableSettings.value.autoMerge) return
        val seriesItems = mutableItems.value.filter { it.seriesId == seriesId }
        if (seriesItems.isEmpty()) return
        val episodeCount = seriesItems.maxOf { it.episodeCount }
        if (episodeCount <= 0) return
        val completedIndexes = seriesItems
            .filter { it.state == DownloadState.COMPLETED && !it.path.isNullOrBlank() }
            .map { it.episodeIndex }.toSet()
        val mergedIndexes = mutableMerges.value.filter { it.seriesId == seriesId }
            .flatMap { it.episodeIndexes }.toSet()
        val covered = completedIndexes + mergedIndexes
        if ((0 until episodeCount).all { it in covered }) startMerge(seriesId, auto = true)
    }

    private class MergeCandidate(
        /** 该输入覆盖的集号（0 基）：原分集单集，旧合并产物则是一段集号。 */
        val episodeIndexes: List<Int>,
        val label: String,
        val path: String,
        val downloadItemId: String?,
        val oldProduct: MergedFile?,
        /** 新下载分集对应的 videoId，供合并产物内分段播放。 */
        val videoId: String? = null,
    ) {
        val minIndex: Int get() = episodeIndexes.minOrNull() ?: Int.MAX_VALUE
    }

    private class ProbedCandidate(val candidate: MergeCandidate, val info: Mp4EpisodeInfo)

    private fun setMergeState(seriesId: String, progress: Float?, label: String = "") {
        mutableMergeStates.update { map ->
            if (progress == null) map - seriesId else map + (seriesId to MergeProgress(progress.coerceIn(0f, 1f), label))
        }
    }

    private fun emitMergeEvent(event: MergeEvent) {
        mutableMergeEvents.tryEmit(event)
    }

    private fun cancelMergeFor(seriesId: String) {
        val job = mergeJobs[seriesId] ?: return
        mergeCancelled += seriesId
        job.cancel()
    }

    private fun cancelAllMerges() {
        mergeJobs.keys.toList().forEach { cancelMergeFor(it) }
    }

    private fun deleteSeriesMerges(seriesId: String) {
        val targets = mutableMerges.value.filter { it.seriesId == seriesId }
        if (targets.isEmpty()) return
        targets.forEach { deleteStoredPath(it.path) }
        mutableMerges.value = mutableMerges.value.filter { it.seriesId != seriesId }
        persistMerges()
    }

    private fun deleteAllMerges() {
        val all = mutableMerges.value
        if (all.isEmpty()) return
        all.forEach { deleteStoredPath(it.path) }
        mutableMerges.value = emptyList()
        persistMerges()
    }

    /** 合并读取源：支持 MediaStore content:// 与本地文件绝对路径。 */
    private fun openSourceForPath(path: String?): MergeRandomSource? {
        if (path.isNullOrBlank()) return null
        if (path.startsWith("content://")) {
            return runCatching {
                val pfd: ParcelFileDescriptor = app.contentResolver.openFileDescriptor(Uri.parse(path), "r")
                    ?: return null
                ChannelMergeSource(pfd, FileInputStream(pfd.fileDescriptor))
            }.getOrNull()
        }
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching { FileMergeSource(file) }.getOrNull()
    }

    /**
     * 合并流程：
     *  1. 选输入：原分集齐全的旧合并产物不参与（用原分集重拼后替换）；被删过源集的旧产物
     *     作为替身参与「续合并」，其覆盖的集不再重复用新分集；
     *  2. 逐集探测后按连续集段 + 参数指纹分组：相同编码参数的连续集段生成一个产物，
     *     画质切换处才切段；只有 1 集的段也生成产物，不再保留特殊的“未合并集”；
     *  3. 产物统一命名为「剧名-画质-第x-y集.mp4」或「剧名-画质-第x集.mp4」；
     *  4. 成功后更新产物记录并删除被替代的旧产物；若设置「删除原文件」，
     *     所有已成功生成产物的原分集统一删除，读取/合并失败的集才保留原文件。
     */
    private suspend fun runMerge(seriesId: String, auto: Boolean) {
        val job = currentCoroutineContext()[Job]
        val itemsForSeries = mutableItems.value.filter { it.seriesId == seriesId }
        val seriesTitle = itemsForSeries.firstOrNull()?.seriesTitle
            ?: mutableMerges.value.firstOrNull { it.seriesId == seriesId }?.seriesTitle
            ?: "未分类"
        val completed = itemsForSeries
            .filter { it.state == DownloadState.COMPLETED && !it.path.isNullOrBlank() }
            .sortedBy { it.episodeIndex }
            .distinctBy { it.episodeIndex }
        val oldProducts = mutableMerges.value.filter { it.seriesId == seriesId }
        val seriesCover = itemsForSeries.firstOrNull { it.cover.isNotBlank() }?.cover
            ?: oldProducts.firstOrNull { it.seriesCover.isNotBlank() }?.seriesCover
            ?: ""
        val seriesEpisodeCount = itemsForSeries.maxOfOrNull { it.episodeCount }
            ?: oldProducts.maxOfOrNull { it.seriesEpisodeCount } ?: 0
        val sourceStamp = completed.joinToString(",") { "${it.episodeIndex}:${it.videoId}:${it.bytes}" }
        val oldHasSegmentMeta = oldProducts.all { p ->
            val n = p.episodeIndexes.size
            n > 0 && p.episodeVideoIds.size == n && p.episodeStartUs.size == n && p.episodeEndUs.size == n &&
                p.episodeStartUs.indices.all { p.episodeStartUs[it] >= 0L && p.episodeEndUs[it] > p.episodeStartUs[it] }
        }
        // 现有产物已完整覆盖本次所有原分集、文件可读、元数据齐全且来源未变：
        // 手动再次点击「合并」或自动合并都不应重新封装（之前只拦了自动合并）。
        val oldCoverage = oldProducts.flatMap { it.episodeIndexes }.toSet()
        val oldProductsReady = oldProducts.isNotEmpty() && oldHasSegmentMeta &&
            oldProducts.all { isStoredPathUsable(it.path) }
        val completedCoveredByOld = completed.all { it.episodeIndex in oldCoverage }
        // 原分集已全部删除时没有新的输入可比对；否则要求分集集合指纹与产物记录一致。
        val stampsMatch = completed.isEmpty() || oldProducts.all { it.sourceStamp == sourceStamp }
        if (oldProductsReady && completedCoveredByOld && stampsMatch) {
            // 复用已有产物时也要保证同名 .ass 不缺（曾预热失败或被删掉的情况）。
            warmupMergedAss(oldProducts, onlyIfMissing = true)
            if (!auto) emitMergeEvent(MergeEvent("合并结果已是最新，无需重复合并", ok = true))
            return
        }
        if (completed.isEmpty() && oldProducts.isEmpty()) return
        setMergeState(seriesId, 0f, "准备合并")
        val created = ArrayList<MergedFile>()
        val consumedOld = ArrayList<MergedFile>()
        val reusedOld = ArrayList<MergedFile>()
        val consumedSourceIds = ArrayList<String>()
        val createdNames = ArrayList<String>()
        try {
            val completedByIndex = completed.associateBy { it.episodeIndex }
            val candidates = ArrayList<MergeCandidate>()
            val coveredByOld = HashSet<Int>()
            for (product in oldProducts.sortedBy { it.createdAt }) {
                val indexes = product.episodeIndexes.distinct().sorted()
                if (indexes.isEmpty()) continue
                // 原分集都还在：旧产物不参与本次输入，由原分集重新合并后替换。
                if (indexes.all { it in completedByIndex }) continue
                // 多个旧产物覆盖范围重叠（极少见）：后一个不动，避免重复集。
                if (indexes.any { it in coveredByOld }) continue
                candidates += MergeCandidate(indexes, product.fileName, product.path, null, product)
                coveredByOld += indexes
            }
            for (item in completed) {
                if (item.episodeIndex in coveredByOld) continue
                candidates += MergeCandidate(
                    episodeIndexes = listOf(item.episodeIndex),
                    label = "第 ${item.episodeIndex + 1} 集",
                    path = item.path!!,
                    downloadItemId = item.id,
                    oldProduct = null,
                    videoId = item.videoId,
                )
            }
            if (candidates.isEmpty()) return

            val probed = ArrayList<ProbedCandidate>()
            val failedLabels = ArrayList<String>()
            for (c in candidates) {
                if (mergeCancelled.contains(seriesId) || job?.isActive != true) throw MergeCancelledException()
                val info = runCatching {
                    Mp4Merge.probe(c.label) { openSourceForPath(c.path) ?: throw IOException("文件不可读") }
                }.getOrNull()
                if (info == null) failedLabels += c.label else probed += ProbedCandidate(c, info)
            }
            if (probed.isEmpty()) {
                if (!auto) emitMergeEvent(MergeEvent("没有可合并的有效缓存文件，原分集已保留", ok = false))
                return
            }
            // 按最早集号排序后，以「连续集段 + 参数指纹」切组：
            // 1~8(1080)、9(720)、10~15(1080)、16(720) 会形成 4 个连续产物，
            // 单集段（例如只有第 9 集）也会作为一个正式合并产物。
            val ordered = probed.sortedWith(compareBy({ it.candidate.minIndex }, { it.info.signatureKey() }))
            val mergeGroups = ArrayList<MutableList<ProbedCandidate>>()
            for (p in ordered) {
                val last = mergeGroups.lastOrNull()
                if (last != null && last.first().info.signatureKey() == p.info.signatureKey()) {
                    last += p
                } else {
                    mergeGroups += mutableListOf(p)
                }
            }

            val groupsTotal = mergeGroups.size
            // 画质切换太频繁时一部剧会被切成很多段：外部播放器从头到尾播放会在段边界累积
            // 音画误差，且产物碎片化。超过阈值时整体跳过合并、保留原分集，并给出提示。
            if (shouldSkipMergeForGroups(groupsTotal)) {
                emitMergeEvent(MergeEvent(mergeGroupLimitMessage(groupsTotal), ok = false))
                return
            }
            val startedAt = System.currentTimeMillis()
            var reusedCount = 0
            for ((gi, group) in mergeGroups.withIndex()) {
                if (mergeCancelled.contains(seriesId) || job?.isActive != true) throw MergeCancelledException()
                val coverage = group.flatMap { it.candidate.episodeIndexes }.distinct().sorted()
                val quality = group.first().info.qualityLabel.ifBlank { "未知画质" }
                // 只有一集且是旧产物单独成段：旧文件已经标准命名，直接保留，不重复复制/重封装。
                val onlyOld = group.size == 1 && group.first().candidate.oldProduct != null &&
                    group.first().candidate.downloadItemId == null
                if (onlyOld) {
                    group.first().candidate.oldProduct?.let { reusedOld += it }
                    reusedCount += coverage.size
                    continue
                }
                val coverageText = coverageLabel(coverage)
                val fileName = sanitizeMergedFileName("$seriesTitle-$quality-$coverageText") + ".mp4"
                var sink: DownloadSink? = null
                try {
                    sink = openSinkFor(seriesId, seriesTitle, fileName)
                    val summary = sink.open().use { os ->
                        Mp4Merge.merge(
                            episodes = group.map { probedItem ->
                                MergeInput(probedItem.info) {
                                    openSourceForPath(probedItem.candidate.path) ?: throw IOException("文件不可读")
                                }
                            },
                            output = os,
                            onProgress = { p ->
                                setMergeState(seriesId, (gi + p.coerceIn(0f, 1f)) / groupsTotal, "正在合并 ${gi + 1}/$groupsTotal 组")
                            },
                            isCancelled = { mergeCancelled.contains(seriesId) || !job.isActive },
                        )
                    }
                    val storedPath = sink.commit(summary.fileBytes)
                    val actualSize = sink.size(summary.fileBytes)
                    if (actualSize <= 0L) throw IOException("合并输出为空")
                    val segmentMeta = buildSegmentMetadata(group)
                    created += MergedFile(
                        seriesId = seriesId,
                        seriesTitle = seriesTitle,
                        fileName = fileName,
                        path = storedPath,
                        sizeBytes = actualSize,
                        episodeIndexes = segmentMeta.indexes,
                        qualityLabel = quality,
                        sourceStamp = sourceStamp,
                        createdAt = startedAt + gi,
                        seriesCover = seriesCover,
                        seriesEpisodeCount = seriesEpisodeCount,
                        episodeVideoIds = segmentMeta.videoIds,
                        episodeStartUs = segmentMeta.startUs,
                        episodeEndUs = segmentMeta.endUs,
                    )
                    group.mapNotNull { it.candidate.oldProduct }.forEach { consumedOld += it }
                    group.mapNotNull { it.candidate.downloadItemId }.forEach { consumedSourceIds += it }
                    createdNames += fileName
                } catch (e: MergeCancelledException) {
                    runCatching { sink?.abort() }
                    throw e
                } catch (e: Throwable) {
                    runCatching { sink?.abort() }
                    // 单组失败不影响其它组；该组的原分集与旧产物保持不动。
                    emitMergeEvent(MergeEvent("「$fileName」合并失败：${e.message ?: "未知错误"}", ok = false))
                }
            }
            if (created.isEmpty()) {
                if (reusedOld.isNotEmpty()) {
                    refreshReusedMerges(reusedOld, sourceStamp, seriesCover, seriesEpisodeCount)
                    setMergeState(seriesId, 1f, "正在生成弹幕")
                    warmupMergedAss(reusedOld, onlyIfMissing = true)
                }
                if (!auto && reusedCount > 0) emitMergeEvent(MergeEvent("合并结果已是最新，无需重复生成", ok = true))
                return
            }
            commitMergeRecords(seriesId, oldProducts, created, consumedOld)
            if (reusedOld.isNotEmpty()) {
                refreshReusedMerges(reusedOld, sourceStamp, seriesCover, seriesEpisodeCount)
            }
            setMergeState(seriesId, 1f, "正在生成弹幕")
            warmupMergedAss(created)
            if (reusedOld.isNotEmpty()) warmupMergedAss(reusedOld, onlyIfMissing = true)
            // 删除原文件：所有成功进入产物的原分集统一删除（含单集产物对应的那 1 集）；
            // 读取/合并失败、未生成产物的集才保留原文件。
            val deleteSources = mutableSettings.value.mergeDeleteSource
            if (deleteSources && consumedSourceIds.isNotEmpty()) {
                withContext(stateDispatcher) { deleteMany(consumedSourceIds, deleteFile = true) }
            }
            val deletedNote = if (deleteSources && consumedSourceIds.isNotEmpty()) {
                "，已删除已合并的原分集 ${consumedSourceIds.size} 集"
            } else ""
            val keptParts = ArrayList<String>()
            if (failedLabels.isNotEmpty()) keptParts += "${failedLabels.joinToString("、")}读取失败"
            val keptNote = if (keptParts.isEmpty()) "" else "；${keptParts.joinToString("，")}，保留原分集"
            val message = if (created.size == 1) {
                "已合并：${createdNames.first()}（${formatBytes(created.first().sizeBytes)}）$deletedNote$keptNote"
            } else {
                "已合并为 ${created.size} 个文件：${createdNames.joinToString("、")}$deletedNote$keptNote"
            }
            emitMergeEvent(MergeEvent(message, ok = true))
        } catch (e: MergeCancelledException) {
            // 用户取消（删除整剧 / 清空缓存），半成品已由 sink.abort 清理；
            // 若取消前已有整组提交成功，也要记账，避免留下无记录的合并产物。
            if (created.isNotEmpty() && seriesId !in mergeCancelled) {
                commitMergeRecords(seriesId, oldProducts, created, consumedOld)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emitMergeEvent(MergeEvent("合并失败：${e.message ?: "未知错误"}", ok = false))
        } finally {
            setMergeState(seriesId, null)
            mergeCancelled.remove(seriesId)
        }
    }

    /** 复用旧单集产物时刷新其来源指纹与剧集补全信息，避免自动合并反复判定为过期。 */
    private fun refreshReusedMerges(
        reused: List<MergedFile>,
        sourceStamp: String,
        seriesCover: String,
        seriesEpisodeCount: Int,
    ) {
        val keys = reused.map { it.path to it.createdAt }.toSet()
        var changed = false
        val next = mutableMerges.value.map { m ->
            if ((m.path to m.createdAt) in keys) {
                val updated = m.copy(
                    sourceStamp = sourceStamp,
                    seriesCover = m.seriesCover.ifBlank { seriesCover },
                    seriesEpisodeCount = if (m.seriesEpisodeCount > 0) m.seriesEpisodeCount else seriesEpisodeCount,
                )
                if (updated != m) changed = true
                updated
            } else m
        }
        if (changed) {
            mutableMerges.value = next
            persistMerges()
        }
    }

    private class SegmentMeta(
        val indexes: List<Int>,
        val videoIds: List<String>,
        val startUs: List<Long>,
        val endUs: List<Long>,
    )

    /**
     * 计算一个合并产物内各集的 videoId 与片内起止时间（微秒）。
     * 旧产物如果自带分段元数据，则整体平移；老版本产物没有元数据时保留空映射，
     * 不影响新追加进来的分集获得正确偏移。
     */
    private fun buildSegmentMetadata(group: List<ProbedCandidate>): SegmentMeta {
        val indexes = ArrayList<Int>()
        val videoIds = ArrayList<String>()
        val startUs = ArrayList<Long>()
        val endUs = ArrayList<Long>()
        var baseUs = 0L
        for (probedItem in group) {
            val candidate = probedItem.candidate
            val inputUs = probedItem.info.durationUs.coerceAtLeast(0L)
            val old = candidate.oldProduct
            if (old != null) {
                val oldIndexes = old.episodeIndexes
                val aligned = oldIndexes.isNotEmpty() &&
                    old.episodeVideoIds.size == oldIndexes.size &&
                    old.episodeStartUs.size == oldIndexes.size &&
                    old.episodeEndUs.size == oldIndexes.size
                if (aligned) {
                    for (j in oldIndexes.indices) {
                        val st = old.episodeStartUs[j]
                        val en = old.episodeEndUs[j]
                        indexes += oldIndexes[j]
                        videoIds += old.episodeVideoIds[j]
                        if (st >= 0L && en > st) {
                            startUs += baseUs + st
                            endUs += baseUs + en
                        } else {
                            startUs += -1L
                            endUs += -1L
                        }
                    }
                } else {
                    for (idx in oldIndexes) {
                        indexes += idx
                        videoIds += ""
                        startUs += -1L
                        endUs += -1L
                    }
                }
            } else {
                for (idx in candidate.episodeIndexes) {
                    indexes += idx
                    videoIds += candidate.videoId.orEmpty()
                    startUs += baseUs
                    endUs += baseUs + inputUs
                }
            }
            baseUs += inputUs
        }
        return SegmentMeta(indexes, videoIds, startUs, endUs)
    }

    /** 合并成功后的记录收尾：清理被替代旧产物文件，写入新产物记录。 */
    private fun commitMergeRecords(
        seriesId: String,
        oldProducts: List<MergedFile>,
        created: List<MergedFile>,
        consumedOld: List<MergedFile>,
    ) {
        val createdCoverage = created.flatMap { it.episodeIndexes }.toSet()
        val consumedPaths = consumedOld.map { it.path }.toSet()
        val superseded = oldProducts.filter { old ->
            old.path !in consumedPaths && old.episodeIndexes.isNotEmpty() &&
                old.episodeIndexes.all { it in createdCoverage }
        }
        val removedOldPaths = consumedPaths + superseded.map { it.path }
        removedOldPaths.forEach { deleteStoredPath(it) }
        val keepOld = oldProducts.filter { it.path !in removedOldPaths }
        mutableMerges.value = mutableMerges.value.filter { it.seriesId != seriesId } + keepOld + created
        persistMerges()
    }

    private fun loadMerges(): List<MergedFile> = runCatching {
        val arr = JSONArray(mergesFile.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val idxArr = o.optJSONArray("episodeIndexes")
            val indexes = ArrayList<Int>()
            if (idxArr != null) for (j in 0 until idxArr.length()) indexes += idxArr.optInt(j)
            val videoArr = o.optJSONArray("episodeVideoIds")
            val videoIds = ArrayList<String>()
            if (videoArr != null) for (j in 0 until videoArr.length()) videoIds += videoArr.optString(j)
            val startArr = o.optJSONArray("episodeStartUs")
            val startUs = ArrayList<Long>()
            if (startArr != null) for (j in 0 until startArr.length()) startUs += startArr.optLong(j, -1L)
            val endArr = o.optJSONArray("episodeEndUs")
            val endUs = ArrayList<Long>()
            if (endArr != null) for (j in 0 until endArr.length()) endUs += endArr.optLong(j, -1L)
            MergedFile(
                seriesId = o.optString("seriesId"),
                seriesTitle = o.optString("seriesTitle"),
                fileName = o.optString("fileName"),
                path = o.optString("path"),
                sizeBytes = o.optLong("sizeBytes"),
                episodeIndexes = indexes.sorted(),
                qualityLabel = o.optString("qualityLabel"),
                sourceStamp = o.optString("sourceStamp"),
                createdAt = o.optLong("createdAt"),
                seriesCover = o.optString("seriesCover"),
                seriesEpisodeCount = o.optInt("seriesEpisodeCount"),
                episodeVideoIds = videoIds,
                episodeStartUs = startUs,
                episodeEndUs = endUs,
            )
        }
    }.getOrDefault(emptyList())

    private fun persistMerges() {
        runCatching {
            val arr = JSONArray()
            mutableMerges.value.forEach { m ->
                arr.put(
                    JSONObject()
                        .put("seriesId", m.seriesId)
                        .put("seriesTitle", m.seriesTitle)
                        .put("fileName", m.fileName)
                        .put("path", m.path)
                        .put("sizeBytes", m.sizeBytes)
                        .put("episodeIndexes", JSONArray(m.episodeIndexes))
                        .put("qualityLabel", m.qualityLabel)
                        .put("sourceStamp", m.sourceStamp)
                        .put("createdAt", m.createdAt)
                        .put("seriesCover", m.seriesCover)
                        .put("seriesEpisodeCount", m.seriesEpisodeCount)
                        .put("episodeVideoIds", JSONArray(m.episodeVideoIds))
                        .put("episodeStartUs", JSONArray(m.episodeStartUs))
                        .put("episodeEndUs", JSONArray(m.episodeEndUs))
                )
            }
            mergesFile.writeText(arr.toString())
            recomputeSummary()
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
            // schema < 2 是旧的「外部目录仅占位」版本：升级后默认切到公共下载目录。
            directoryName = if (o.optInt("schema", 1) < 2) DownloadSettings.DEFAULT_FOLDER
            else o.optString("directoryName", DownloadSettings.DEFAULT_FOLDER),
            directoryExternal = if (o.optInt("schema", 1) < 2) true
            else o.optBoolean("directoryExternal", true),
            autoMerge = o.optBoolean("autoMerge", false),
            mergeDeleteSource = o.optBoolean("mergeDeleteSource", false),
        )
    }.getOrDefault(DownloadSettings())

    private fun settingsToJson(s: DownloadSettings) = JSONObject()
        .put("wifiOnly", s.wifiOnly)
        .put("maxConcurrent", s.maxConcurrent)
        .put("defaultQuality", s.defaultQuality)
        .put("schema", 3)
        .put("autoMerge", s.autoMerge)
        .put("mergeDeleteSource", s.mergeDeleteSource)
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
        val merged = mutableMerges.value
        val queued = list.count { it.state == DownloadState.QUEUED }
        val completedItems = list.filter { it.state == DownloadState.COMPLETED }
        val covered = HashSet<Pair<String, Int>>()
        completedItems.forEach { covered += it.seriesId to it.episodeIndex }
        merged.forEach { m -> m.episodeIndexes.forEach { covered += m.seriesId to it } }
        mutableSummary.value = DownloadSummary(
            activeCount = list.count { it.state == DownloadState.DOWNLOADING },
            queuedCount = queued,
            pausedCount = list.count { it.state == DownloadState.PAUSED },
            failedCount = list.count { it.state == DownloadState.FAILED },
            completedCount = covered.size,
            completedBytes = completedItems.sumOf { it.bytes } + merged.sumOf { it.sizeBytes },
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

/** 文件夹名非法字符（跨平台文件系统）与控制字符。 */
private val ILLEGAL_FOLDER_CHARS = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")
private val WHITESPACE_CHARS = Regex("\\s+")

/** 合并文件名：剔除非法字符并限制长度。 */
private fun sanitizeMergedFileName(raw: String): String {
    val cleaned = raw.replace(ILLEGAL_FOLDER_CHARS, " ")
        .replace(WHITESPACE_CHARS, " ")
        .trim()
        .trim('.')
        .take(80)
    return cleaned.ifBlank { "合并视频" }
}

/** 0 基集号压缩成「1-8,10-15」形式。 */
private fun episodeSpanLabel(sortedIndexes: List<Int>): String {
    val sorted = sortedIndexes.distinct().sorted()
    if (sorted.isEmpty()) return ""
    val parts = ArrayList<String>()
    var start = sorted.first()
    var prev = start
    for (i in 1 until sorted.size) {
        val cur = sorted[i]
        if (cur == prev + 1) {
            prev = cur
        } else {
            parts += if (start == prev) "${start + 1}" else "${start + 1}-${prev + 1}"
            start = cur
            prev = cur
        }
    }
    parts += if (start == prev) "${start + 1}" else "${start + 1}-${prev + 1}"
    return parts.joinToString(",")
}

private fun coverageLabel(sortedIndexes: List<Int>): String {
    val sorted = sortedIndexes.distinct().sorted()
    if (sorted.isEmpty()) return ""
    if (sorted.size == 1) return "第${sorted.first() + 1}集"
    return "第${episodeSpanLabel(sorted)}集"
}

/** Android content:// 文件描述符的随机读源。 */
private class ChannelMergeSource(
    private val pfd: ParcelFileDescriptor?,
    private val stream: FileInputStream,
) : MergeRandomSource {
    private val channel: FileChannel = stream.channel
    override val size: Long get() = channel.size()
    override fun readFully(position: Long, buffer: ByteArray, offset: Int, length: Int) {
        val bb = ByteBuffer.wrap(buffer, offset, length)
        var pos = position
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n <= 0) throw IOException("读取缓存文件失败")
            pos += n
        }
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { stream.close() }
        runCatching { pfd?.close() }
    }
}
