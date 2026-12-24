// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import android.app.ActivityManager
import android.content.Context
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.Series
import com.hongguotv.core.StreamInfo
import com.hongguotv.js.HongguoJsStreamSource
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * 手机端暗场首页的「首帧预热池」。
 *
 * 与 MyDouyin `PhoneFeedPlayerPool` 同构，但按我们的架构做了两处必要收敛：
 *  ① 我们的共享 `PlayerSession` 独立承担当前页（对应他们池里的 `index` slot），
 *     所以池只维护 `index-1 / index+1` 两个 slot（capacity 2），总解码器数与他们一致；
 *  ② 预热只允许消费 `warmImmersiveNeighbors` 已经解析好的 `StreamInfo`（90s 缓存只读命中），
 *     绝不自己开一路 JS runtime 抢当前页交互取流的闸门。
 *
 * 每个 slot 是静音、暂停、小缓冲（1s/2.5s/500ms/500ms）的 ExoPlayer，绑定到 TextureView
 * 上只解出第 0 帧。切页瞬间用 [WarmSlotFrame] 盖住共享会话首帧空窗，共享会话出首帧后撤掉。
 * 景观：`index-1` 的 slot 保留已渲染暖帧供回滑，`index+1` 才重新 warm，始终最多一路新取流。
 *
 * TV 端与手机端同样最多 +2 路暖槽；容量按「硬件声明的并发解码实例数 - 主会话 1 路」
 * 及运行时成败逐级回退（2 → 1 → 0），不再用 `isLowRamDevice` / 剩余内存直接一刀切关掉；
 * 只有主播放器报解码器故障时才在本次进程内禁用。所有降级都在 [feedWarmupCapacity] 集中决定。
 */
internal data class FeedWarmupPlan(
    val keep: Set<Int>,
    val warm: Int?,
    /** 按优先级排好的预热目标（TV 向下切：+1、+2；手机：+1）。 */
    val targets: List<Int> = listOfNotNull(warm),
)

/** 允许的最大暖槽数（主会话之外再开 +1、+2 两路）。 */
internal const val MAX_WARM_SLOTS = 2

/**
 * 按硬件解码并发与运行时降级档位决定的暖槽容量。
 * [decoderSlots] 是「除主会话外还可开的解码器数」（即 maxSupportedInstances - 1）。
 */
internal fun feedWarmupCapacity(
    decoderSlots: Int,
    decoderHealthy: Boolean,
    degradedCapacity: Int = MAX_WARM_SLOTS,
): Int = if (!decoderHealthy) 0 else minOf(MAX_WARM_SLOTS, decoderSlots.coerceAtLeast(0), degradedCapacity.coerceAtLeast(0))

/**
 * 围绕当前页规划保留/预热的页：
 * - 手机（[forward]=false）：保 `index-1 / index+1`，只对 `index+1` 重新解首帧；
 * - TV 第一层（[forward]=true，遥控器主要往下切）：按 `index+1 → index+2` 顺序预热；
 *   切剧瞬间主会话首帧未出时 [includeCurrent]=true，先把当前剧已暖好的第 0 帧保留住贴帧，
 *   主会话出画后再 [includeCurrent]=false 释放当前槽并铺满 +1/+2。
 *   容量只够 1 路时自然退到只保一步，容量 0 时全关。
 */
internal fun planFeedWarmup(
    index: Int,
    pageCount: Int,
    capacity: Int,
    forward: Boolean = false,
    includeCurrent: Boolean = false,
): FeedWarmupPlan {
    if (capacity <= 0 || index !in 0 until pageCount) return FeedWarmupPlan(emptySet(), null)
    if (forward) {
        val from = if (includeCurrent) index else index + 1
        val to = from + capacity - 1
        val targets = (from..to).filter { it in 0 until pageCount }.toList()
        return FeedWarmupPlan(targets.toSet(), targets.firstOrNull(), targets)
    }
    val next = (index + 1).takeIf { it in 0 until pageCount }
    if (capacity == 1) return FeedWarmupPlan(setOfNotNull(next), next)
    val keep = listOf(index - 1, index + 1).filter { it in 0 until pageCount }.toSet()
    return FeedWarmupPlan(keep, next)
}

/**
 * 连切时地址预热可能比停稳事件晚几百毫秒才落缓存：暖槽短候最多这么久再放弃，
 * 避免「+1 明明马上就能解析，暖帧却已经提前撤了」的断档。总等待控制在 0.6s 内，不拖慢切剧。
 */
internal const val WARM_CACHE_WAIT_TRIES = 6
internal const val WARM_CACHE_WAIT_INTERVAL_MS = 120L

/** 预热槽的唯一键，与 [HongguoJsStreamSource] 的缓存键完全一致。 */
private fun warmKey(seriesId: String, episodeId: String, maxQuality: Int): String =
    "$seriesId:$episodeId|$maxQuality"

@UnstableApi
internal class FeedWarmupPool(
    private val context: Context,
    private val http: OkHttpClient,
    private val maxQuality: Int,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()),
) {
    inner class Slot {
        var page by mutableIntStateOf(-1)
            internal set
        var key by mutableStateOf<String?>(null)
            internal set
        var player by mutableStateOf<ExoPlayer?>(null)
            internal set
        /** 第 0 帧已真正渲染到本槽的 TextureView 上。 */
        var ready by mutableStateOf(false)
            internal set
        var aspect by mutableFloatStateOf(9f / 16f)
            internal set
        internal var job: Job? = null
        internal var remote: RemoteVideo? = null
        internal var client: OkHttpClient? = null

        internal val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                ready = true
                recoverCapacity()
                PlaybackDiagnostics.event(
                    "FEED_WARM_FIRST_FRAME",
                    "warm slot rendered frame 0",
                    mapOf("page" to page, "key" to (key ?: "")),
                )
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                if (w > 0 && videoSize.height > 0) aspect = w.toFloat() / videoSize.height
            }

            override fun onPlayerError(error: PlaybackException) {
                // 预热失败只静默回收本槽并逐级降档，绝不影响主共享会话；也不重试用坏链反复请求。
                degradeCapacity()
                release(this@Slot)
            }
        }
    }

    // 手机保 index-1/index+1 两槽 + 新建一槽；TV 保 +1/+2 两槽，3 个足够轮换。
    private val slots = List(MAX_WARM_SLOTS + 1) { Slot() }
    private var closed = false

    /** 运行时逐级回退档位：2 → 1 → 0；某路预热失败降一档，成功解出首帧回升一档。 */
    @Volatile
    private var runtimeCapacity = MAX_WARM_SLOTS

    private fun degradeCapacity() {
        runtimeCapacity = (runtimeCapacity - 1).coerceAtLeast(0)
    }

    private fun recoverCapacity() {
        runtimeCapacity = (runtimeCapacity + 1).coerceAtMost(MAX_WARM_SLOTS)
    }

    companion object {
        /**
         * 主播放器一旦报解码器初始化/解码失败就置位：本次进程内不再开预热槽。
         * 这台设备的解码器已经证明扛不住并发，再预热只会反复触发系统回收主 codec（甚至 native abort）。
         * 只有显式离开沉浸主题 / Activity 结束时才由 [resetDecoderFailure] 恢复。
         */
        @Volatile
        private var decoderDisabled = false

        fun noteDecoderFailure() {
            decoderDisabled = true
        }

        fun resetDecoderFailure() {
            decoderDisabled = false
        }
    }

    /** 当前页停稳时调用：按设备能力重新规划保留/预热槽；返回本设备是否启用了预热池。 */
    fun activate(
        index: Int,
        pages: List<Series>,
        mainMime: String?,
        mainWidth: Int,
        mainHeight: Int,
        forward: Boolean = false,
        includeCurrent: Boolean = false,
    ): Boolean {
        if (closed || pages.isEmpty()) return false
        val capacity = currentCapacity(mainMime, mainWidth, mainHeight)
        if (capacity <= 0) {
            releaseAll()
            return false
        }
        val plan = planFeedWarmup(index, pages.size, capacity, forward, includeCurrent)
        for (slot in slots) {
            val i = slot.page
            val stillMatches = i in 0 until pages.size &&
                i in plan.keep &&
                warmKey(pages[i].id, pages[i].episodes.firstOrNull().orEmpty(), maxQuality) == slot.key &&
                pages[i].episodes.firstOrNull().orEmpty().isNotBlank()
            if (!stillMatches) {
                release(slot)
            } else {
                slot.player?.playWhenReady = false
            }
        }
        // 按目标优先级逐个补齐缺失的槽：TV 先 +1 后 +2，手机只 +1。
        for (page in plan.targets) {
            val target = pages[page]
            val episodeId = target.episodes.firstOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val key = warmKey(target.id, episodeId, maxQuality)
            if (slots.any { it.page == page && it.key == key }) continue
            val slot = slots.firstOrNull { it.page < 0 } ?: break
            release(slot)
            warm(slot, page, target, episodeId, key)
        }
        return true
    }

    /**
     * 返回分配给 [page] 的槽（无论首帧是否已渲染），供 UI 订阅 [Slot.player] / [Slot.ready]。
     * 不能只在 ready 时返回：那样 UI 不会订阅该槽的 State，首帧解出后不会触发重组。
     */
    fun slotFor(page: Int): Slot? = slots.firstOrNull { it.page == page && it.key != null }

    /** 释放全部预热资源（离开沉浸主题 / 切后台 / 内存紧张时调用）。 */
    fun releaseAll() {
        slots.forEach(::release)
    }

    fun shutdown() {
        closed = true
        releaseAll()
        runtimeCapacity = MAX_WARM_SLOTS
        scope.cancel()
    }

    private fun currentCapacity(mainMime: String?, mainWidth: Int, mainHeight: Int): Int {
        // 主播放器尚未出视频轨时不能证明设备支持并发解码，保守不预热；
        // 等它出画后下一次 settled 事件会自然接上。不用 isLowRamDevice / 剩余内存一刀切。
        val decoderHealthy = !decoderDisabled &&
            mainMime?.startsWith("video/", ignoreCase = true) == true &&
            mainWidth >= 16 && mainHeight >= 16
        // 主会话已占 1 路，剩余可并发路数即暖槽上限；系统只报 1 路时退到 0，报 3+ 路时最多 +2。
        val decoderSlots = DecoderCapacity.maxInstances(mainMime, mainWidth, mainHeight) - 1
        return feedWarmupCapacity(decoderSlots, decoderHealthy, runtimeCapacity)
    }

    private fun warm(slot: Slot, page: Int, series: Series, episodeId: String, key: String) {
        // 只读命中地址缓存：绝不自己触发 JS 解析，最多短候预热任务落缓存。
        slot.page = page
        slot.key = key
        slot.ready = false
        slot.job = scope.launch(Dispatchers.Main.immediate) {
            val info = awaitCachedStream("${series.id}:$episodeId", maxQuality)
            if (info == null) {
                if (!closed && slot.key == key) {
                    slot.page = -1
                    slot.key = null
                }
                return@launch
            }
            if (closed || slot.key != key) return@launch
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val client = newWarmClient(http)
                    val video = RemoteVideo(client, info, aheadBytes = 0L).apply { prepare() }
                    video to client
                }.getOrNull()
            }
            if (prepared == null || closed || slot.key != key) {
                if (prepared == null) degradeCapacity()
                prepared?.let { (video, client) ->
                    runCatching { video.close() }
                    closeClient(client)
                }
                if (!closed && slot.key == key) {
                    slot.page = -1
                    slot.key = null
                }
                return@launch
            }
            val (video, client) = prepared
            slot.remote = video
            slot.client = client
            val player = runCatching { warmPlayer(context) }.getOrNull()
            if (player == null) {
                degradeCapacity()
                release(slot)
                return@launch
            }
            player.addListener(slot.listener)
            player.volume = 0f
            player.playWhenReady = false
            player.repeatMode = Player.REPEAT_MODE_OFF
            val item = MediaItem.Builder()
                .setMediaId(episodeId)
                .setUri("hongguotv://warm/$key")
                .setMimeType(MimeTypes.VIDEO_MP4)
                .build()
            val source = ProgressiveMediaSource.Factory(
                VideoPlaybackCache.dataSourceFactory(context, video),
            ).createMediaSource(item)
            runCatching {
                slot.player = player
                player.setMediaSource(source)
                player.prepare()
            }.onFailure {
                degradeCapacity()
                release(slot)
            }
        }
    }

    /** 短候预热任务把 StreamInfo 落进缓存；只读命中，绝不自己开一路 JS 解析。 */
    private suspend fun awaitCachedStream(id: String, maxQuality: Int): StreamInfo? {
        for (attempt in 0 until WARM_CACHE_WAIT_TRIES) {
            HongguoJsStreamSource.peek(id, maxQuality)?.let { return it }
            if (attempt < WARM_CACHE_WAIT_TRIES - 1) delay(WARM_CACHE_WAIT_INTERVAL_MS)
        }
        return null
    }

    private fun release(slot: Slot) {
        slot.job?.cancel()
        slot.job = null
        slot.player?.let { player ->
            runCatching { player.removeListener(slot.listener) }
            runCatching { player.release() }
        }
        slot.player = null
        slot.remote?.let { runCatching { it.close() } }
        slot.remote = null
        slot.client?.let(::closeClient)
        slot.client = null
        slot.page = -1
        slot.key = null
        slot.ready = false
    }

    private fun newWarmClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .dispatcher(okhttp3.Dispatcher())
        .connectionPool(ConnectionPool())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun closeClient(client: OkHttpClient) {
        runCatching { client.dispatcher.cancelAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.connectionPool.evictAll() }
    }
}

/** 首帧预热专用小缓冲：只要第 0 帧，绝不和主播放器抢带宽与内存。 */
@UnstableApi
private fun warmPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context)
        .waitForSlowCodecRelease(context)
        .setLoadControl(PlaybackBufferPolicy.warm())
        .build()
        .also { it.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT }

/**
 * 暖槽第 0 帧的 TextureView 覆盖层。
 *
 * 关键点：View 必须始终留在窗口里（不需要显示时把 alpha 置 0，而不是从组合树移除），
 * 否则 TextureView 的 SurfaceTexture 销毁后已解出的首帧会丢失，回滑就没有暖帧可用。
 */
@UnstableApi
@Composable
internal fun WarmSlotFrame(
    slot: FeedWarmupPool.Slot,
    visible: Boolean,
    zoom: Boolean,
    modifier: Modifier = Modifier,
) {
    val player = slot.player ?: return
    // 海报停留窗口结束后再平滑淡入，保住切剧那一瞬间的全屏海报，不硬切。
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(120),
        label = "warmSlotAlpha",
    )
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds().graphicsLayer { this.alpha = alpha }) {
        val aspect = slot.aspect.coerceIn(0.25f, 4f)
        val fit = fittedWarmSize(maxWidth, maxHeight, aspect, zoom)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { TextureView(it) },
                modifier = Modifier.requiredSize(fit),
                update = { view ->
                    if (view.tag !== player) {
                        (view.tag as? ExoPlayer)?.let { runCatching { it.clearVideoTextureView(view) } }
                        view.tag = player
                        player.setVideoTextureView(view)
                    }
                },
                onRelease = { view ->
                    runCatching { player.clearVideoTextureView(view) }
                },
            )
        }
    }
}

private fun fittedWarmSize(
    containerW: androidx.compose.ui.unit.Dp,
    containerH: androidx.compose.ui.unit.Dp,
    aspect: Float,
    zoom: Boolean,
): DpSize {
    if (containerW <= 0.dp || containerH <= 0.dp) return DpSize(containerW, containerH)
    val fitW = minOf(containerW, containerH * aspect)
    val fitH = fitW / aspect
    if (!zoom) return DpSize(fitW, fitH)
    val scale = max(containerW / fitW, containerH / fitH)
    return DpSize(fitW * scale, fitH * scale)
}

/**
 * 进程级持有者：与 [FeedPlaybackHolder] 同生命周期，路由切换/组合重建不释放预热槽。
 * 只在离开沉浸主题或 Activity 结束时显式 [release]。
 */
internal object FeedWarmupHolder {
    @Volatile
    private var pool: FeedWarmupPool? = null

    @Synchronized
    fun getOrCreate(
        context: Context,
        http: OkHttpClient,
        maxQuality: Int,
    ): FeedWarmupPool? {
        val existing = pool
        if (existing != null) return existing
        val created = runCatching {
            FeedWarmupPool(context.applicationContext, http, maxQuality)
        }.getOrNull() ?: return null
        pool = created
        return created
    }

    /** 只是释放预热槽（进二级页/内存吃紧），保留池对象；返回首页后可重新预热。 */
    @Synchronized
    fun releaseAll() {
        pool?.let { runCatching { it.releaseAll() } }
    }

    /** 主播放器报解码器故障：立刻释放已占的预热槽并在本次进程内禁用预热。 */
    @Synchronized
    fun noteDecoderFailure() {
        FeedWarmupPool.noteDecoderFailure()
        releaseAll()
    }

    @Synchronized
    fun release() {
        pool?.let { runCatching { it.shutdown() } }
        pool = null
        FeedWarmupPool.resetDecoderFailure()
    }
}
