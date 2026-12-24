// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.R
import com.hongguotv.nativeapp.VideoDataSource
import com.hongguotv.nativeapp.playbackStreamSource
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.player.PlayerSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 沉浸暗场首页的自动试看播放器。
 *
 * 只负责「当前停住的那一页」：解析第 1 集地址 → 本地代理流 → 静默起播，
 * 离页即暂停、销毁即释放。不写观看历史、不申请音频焦点（试看按划走即弃处理），
 * 与完整播放页的 PlayerSession 互不干扰。
 */
@UnstableApi
internal class MobileFeedPreview(
    private val context: Context,
    private val vm: AppViewModel,
    private val series: Series,
    /**
     * 暗场 feed 的共享播放器会话。非 null 时本预览不再自建 ExoPlayer，
     * 而是把播放内核委托给它（TV 端单播放器同构）：状态由镜像协程写到下列字段，
     * 画面层通过 [sharedSession] 走轻量 attachFeedSurface（不重建 surface、不堆积预载）。
     * 为 null 时保持旧的轻量试看行为。
     */
    private val session: PlayerSession? = null,
    /**
     * 暗场 feed 专用：强制单播放器模式，绝不退化到自建 ExoPlayer。
     * 之前共享会话一旦短暂为 null / 已释放，首页就自建试看 ExoPlayer 出声；
     * 此时进全屏又会另建 PlayerSession，同一部剧两路声音叠播、画面定格在封面。
     */
    private val forceShared: Boolean = false,
) : com.hongguotv.nativeapp.ui.player.PlaybackCoordinator.Owner {
    val sharedSession: PlayerSession? get() = session
    private val usingSession: Boolean get() = forceShared || session != null
    private var mirrorJob: Job? = null
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var paused by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var firstFrame by mutableStateOf(false)
        private set
    var holding by mutableStateOf(false)
        private set
    var videoWidth by mutableIntStateOf(0)
        private set
    var videoHeight by mutableIntStateOf(0)
        private set
    /** 试看当前进度与总时长：供首页「立即播放」按钮做进度联动显示。 */
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    /** 试看的第 1 集 vid 与剧集收藏文案（详情接口有则展示在行动作列）。 */
    var episodeId by mutableStateOf("")
        private set
    var favoriteText by mutableStateOf("")
        private set
    /** 本集评论总数；-1 表示尚未拿到结果。 */
    var commentTotal by mutableIntStateOf(-1)
        private set
    /** 主演名（空格分隔，如「陈贤宇 张紫璇」），供首页信息区「演员·」胶囊展示。 */
    var actorLine by mutableStateOf("")
        private set
    /** 本集最热评论文本，供首页信息区「热评：」行展示。 */
    var hotComment by mutableStateOf("")
        private set
    private var remote: RemoteVideo? = null
    private var job: Job? = null
    private var progressJob: Job? = null
    private var commentsJob: Job? = null
    private var released = false
    private var generation = 0
    /** 离开停留页时本来是播放态：回到该页自动续播，不覆盖用户的主动暂停。 */
    private var pausedByInactive = false

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            firstFrame = true
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!ended) paused = !playWhenReady
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && !ended) {
                paused = false
                com.hongguotv.nativeapp.ui.player.PlaybackCoordinator.claim(this@MobileFeedPreview)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                ended = true
                paused = true
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val w = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
            val h = videoSize.height
            if (w > 0 && h > 0) {
                videoWidth = w
                videoHeight = h
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            failed = true
            releasePlayer()
        }
    }

    /** 页面激活/失活（翻页、滑动手势中、切 tab）。 */
    fun setActive(scope: CoroutineScope, active: Boolean) {
        if (released) return
        // 共享会话模式：不自建播放器，状态镜像自 session；切剧/起播由上层 settledPage 驱动。
        if (usingSession) {
            setActiveShared(scope, active)
            return
        }
        if (!active) {
            val exo = player
            if (exo != null && exo.playWhenReady && !paused) {
                pausedByInactive = true
                runCatching { exo.pause() }
            }
            return
        }
        if (pausedByInactive) {
            pausedByInactive = false
            if (ended) {
                replay()
            } else {
                player?.play()
            }
            return
        }
        if (player == null && !failed) open(scope)
    }

    // ── 共享会话模式（暗场 feed 单播放器）──────────────────────────────────
    // session 由上层持有并在 settledPage 变化时切剧；这里只做「状态镜像 + 手势转发 + 社交数据」。
    // 不自建 ExoPlayer、不 pause session（多页 preview 会争抢），播放/暂停由上层统一驱动。

    private fun setActiveShared(scope: CoroutineScope, active: Boolean) {
        val s = session?.takeIf { !it.isReleased } ?: return
        if (!active) {
            mirrorJob?.cancel()
            mirrorJob = null
            return
        }
        // 从播放页返回时，播放页 ON_STOP 已 pause session 并标记 resumeOnForeground；
        // feed 停住页重新激活时补一次 onAppForeground，让共享播放器无缝续播。
        s.onAppForeground()
        // 首帧/进度等从 session 镜像到本页字段，feed UI（12 处依赖）无需改动。
        // 从二级页（连接电视/我的/设置）返回首页时本 preview 是新建的，firstFrame 初始 false：
        // 若等 90ms 镜像循环第一轮才同步，期间视频层 alpha=0 露出封面，看起来像「画面卡住、声音在播」。
        // 这里先立即同步一次真实首帧状态，再启动周期性镜像。
        player = s.player
        firstFrame = s.firstFrameReady
        paused = !(s.playing || s.buffering) && s.player != null
        failed = s.error != null
        videoWidth = s.videoWidth
        videoHeight = s.videoHeight
        positionMs = s.position
        durationMs = s.duration
        if (mirrorJob?.isActive == true) return
        mirrorJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive && !released) {
                // 单次镜像异常不能终止 90ms 循环，否则共享播放模式下 positionMs 冻结，
                // 首页按钮进度条不动，进播放页也接不上第一层进度。
                runCatching {
                    if (!s.isReleased) {
                        // feed 里没有播放页那条 350ms 的 refreshPosition ticker；这里主动同步
                        // ExoPlayer 的实时位置/时长到 session.position/duration。否则共享模式下
                        // position 永远停在起播点：进度条不动、进播放页也接不上第一层进度。
                        s.refreshPosition()
                        // 心跳兜底：首帧事件丢失 / surface 换绑漏发时，主动把画面层从封面切到视频。
                        s.ensureFeedFirstFrameVisible()
                        // 仅在引用真正变化时赋值，避免每 90ms 触发 MobileFeedVideoLayer 重组。
                        if (player !== s.player) player = s.player
                        firstFrame = s.firstFrameReady
                        paused = !(s.playing || s.buffering) && s.player != null
                        failed = s.error != null
                        videoWidth = s.videoWidth
                        videoHeight = s.videoHeight
                        positionMs = s.position
                        durationMs = s.duration
                        val eid = s.currentEpisodeId
                        if (eid.isNotBlank() && s.series.id == series.id) episodeId = eid
                    }
                }
                delay(90L)
            }
        }
        // 社交数据（收藏文案 / 评论数）与播放解耦，轻量拉一次，不影响首帧。
        if (favoriteText.isEmpty() || commentTotal < 0) loadSharedSocial(scope)
    }

    private fun loadSharedSocial(scope: CoroutineScope) {
        val gen = ++generation
        job?.cancel()
        job = scope.launch(Dispatchers.Main.immediate) {
            val vid = series.episodes.firstOrNull().orEmpty()
            val detail = withContext(Dispatchers.IO) {
                runCatching { vm.playbackDetail(series) }.getOrNull()
            }
            val fav = detail?.social?.favoriteText.orEmpty()
            // 主演取前两位，拼成「陈贤宇 张紫璇」；详情接口无演员时留空，胶囊自动隐藏。
            val actors = detail?.actors.orEmpty()
                .filter { it.name.isNotBlank() }
                .take(2)
                .joinToString(" ") { it.name }
            if (!released && gen == generation) {
                favoriteText = fav
                actorLine = actors
                episodeId = vid
            }
            if (vid.isNotBlank()) {
                val page = withContext(Dispatchers.IO) {
                    runCatching { vm.officialCommentsPage(series.id, vid) }.getOrNull()
                }
                if (!released && gen == generation && page != null) {
                    commentTotal = page.total
                    // 最热评论：点赞最高的一条；空则留空，热评行自动隐藏。
                    hotComment = page.items.maxByOrNull { it.likes }?.text.orEmpty()
                }
            }
        }
    }

    private fun toggleShared() {
        val s = session ?: return
        if (s.playing || s.buffering) s.pauseAndSave() else s.play()
    }

    /** 长按前 session 的倍率，松手后恢复（避免覆盖用户在设置里选的默认倍速）。 */
    private var speedBeforeHold = 1f

    private fun holdShared(wanted: Boolean) {
        val s = session ?: return
        if (wanted) {
            if (!holding) { speedBeforeHold = s.speed; s.changeSpeed(2f); holding = true }
        } else if (holding) {
            holding = false
            s.changeSpeed(speedBeforeHold)
        }
    }

    private fun open(scope: CoroutineScope) {
        // 暗场 feed 只允许共享会话：没有会话就安静等会话就绪，绝不另起 ExoPlayer 出声。
        if (forceShared) return
        if (released || job?.isActive == true) return
        val gen = ++generation
        job = scope.launch(Dispatchers.Main.immediate) {
            paused = false
            ended = false
            failed = false
            firstFrame = false
            holding = false
            positionMs = 0L
            durationMs = 0L
            episodeId = ""
            favoriteText = ""
            commentTotal = -1
            actorLine = ""
            hotComment = ""
            val client = vm.repository.http
            val resolved = withContext(Dispatchers.IO) {
                runCatching {
                    val detail = vm.playbackDetail(series) ?: error("详情为空")
                    val episodes = detail.episodes
                    if (episodes.isEmpty()) error("没有可播放的剧集")
                    // 试看恒定从第 1 集开始；第 1 集看过一半则接着上次进度。
                    val (savedIndex, savedPos) = vm.resumePoint(series.id, episodes.size)
                    val startMs = if (savedIndex == 0) savedPos else 0L
                    val info = context.playbackStreamSource(client)
                        .stream("${series.id}:${episodes[0]}", vm.library.maxQuality, null)
                    val video = RemoteVideo(client, info)
                    try {
                        video.prepare()
                    } catch (failure: Throwable) {
                        runCatching { video.close() }
                        throw failure
                    }
                    PreviewResolution(video, startMs, episodes[0], detail.social.favoriteText)
                }
            }
            if (released || gen != generation) {
                resolved.getOrNull()?.video?.let { runCatching { it.close() } }
                return@launch
            }
            val item = resolved.getOrElse {
                failed = true
                return@launch
            }
            val video = item.video
            if (released || gen != generation) {
                runCatching { video.close() }
                return@launch
            }
            remote = video
            val startMs = item.startMs
            episodeId = item.episodeId
            favoriteText = item.favoriteText
            try {
                val exo = ExoPlayer.Builder(context).build()
                // 自建试看也是独立音频源：登记进全局互斥，任何一方起播都会先停掉另一方。
                com.hongguotv.nativeapp.ui.player.PlaybackCoordinator.register(this@MobileFeedPreview)
                exo.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    false,
                )
                com.hongguotv.nativeapp.ui.player.PlaybackCoordinator.claim(this@MobileFeedPreview)
                exo.playWhenReady = true
                val mediaItem = MediaItem.Builder()
                    .setMediaId(series.id)
                    .setUri("hongguotv://preview/${series.id}")
                    .setMimeType(MimeTypes.VIDEO_MP4)
                    .build()
                val source = ProgressiveMediaSource.Factory { VideoDataSource(video) { } }
                    .createMediaSource(mediaItem)
                exo.setMediaSource(source)
                exo.addListener(listener)
                exo.prepare()
                if (startMs > 500L) {
                    exo.seekTo(startMs)
                    positionMs = startMs
                }
                player = exo
                startProgressTicker(exo, scope)
                loadCommentTotal(scope, gen, item.episodeId)
            } catch (problem: Throwable) {
                failed = true
                releasePlayer()
            }
        }
    }

    /** 拉一次本集评论总数；失败静默（评论入口仍可点开评论框后重试）。 */
    private fun loadCommentTotal(scope: CoroutineScope, gen: Int, vid: String) {
        commentsJob?.cancel()
        commentsJob = scope.launch(Dispatchers.Main.immediate) {
            val page = runCatching { vm.officialCommentsPage(series.id, vid) }.getOrNull() ?: return@launch
            if (!released && gen == generation) {
                commentTotal = page.total
                hotComment = page.items.maxByOrNull { it.likes }?.text.orEmpty()
            }
        }
    }

    /** 评论框发出/刷新评论后回写数量，让首页行动作列即时更新。 */
    fun updateCommentTotal(total: Int) {
        commentTotal = total.coerceAtLeast(0)
    }

    /** 每 200ms 采样一次播放位置：按钮进度条据此平滑推进，避免高频轮询拖慢试看。 */
    private fun startProgressTicker(exo: ExoPlayer, scope: CoroutineScope) {
        progressJob?.cancel()
        progressJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive && !released && player === exo) {
                val pos = runCatching { exo.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)
                val dur = runCatching { exo.duration }.getOrDefault(0L)
                if (pos > 0L) positionMs = pos
                if (dur > 0L) durationMs = dur
                // 首帧回调丢失兜底：已解码出视频格式且 READY/在播时撤掉封面。
                if (!firstFrame && (exo.videoFormat != null || exo.videoSize.width > 0) &&
                    (exo.playbackState == Player.STATE_READY || exo.isPlaying)
                ) {
                    firstFrame = true
                }
                if (exo.playbackState == Player.STATE_ENDED) {
                    if (dur > 0L) positionMs = dur
                    break
                }
                delay(200L)
            }
        }
    }

    fun toggle() {
        if (usingSession) { toggleShared(); return }
        val exo = player ?: return
        if (ended) {
            replay()
            return
        }
        if (exo.playWhenReady) {
            exo.pause()
            paused = true
        } else {
            exo.play()
            paused = false
        }
    }

    private fun replay() {
        val exo = player ?: return
        ended = false
        paused = false
        positionMs = 0L
        runCatching {
            exo.seekTo(0L)
            exo.play()
        }
    }

    fun hold(wanted: Boolean) {
        if (usingSession) { holdShared(wanted); return }
        val exo = player ?: return
        if (wanted) {
            if (!holding && exo.isPlaying && !ended) {
                runCatching { exo.setPlaybackSpeed(2f) }
                holding = true
            }
        } else if (holding) {
            holding = false
            runCatching { exo.setPlaybackSpeed(1f) }
        }
    }

    fun onAppBackground() {
        // 共享会话由 AppViewModel 的前后台钩子统一处理，这里不重复 pause。
        if (usingSession) return
        val exo = player ?: return
        if (exo.playWhenReady && !paused) {
            pausedByInactive = true
            runCatching { exo.pause() }
        }
    }

    fun onAppForeground() {
        if (usingSession) return
        if (pausedByInactive) {
            pausedByInactive = false
            if (ended) replay() else player?.play()
        }
    }

    fun currentPositionMs(): Long {
        if (usingSession) return session?.position?.coerceAtLeast(0L) ?: 0L
        return player?.currentPosition?.coerceAtLeast(0L) ?: 0L
    }

    private fun releasePlayer() {
        com.hongguotv.nativeapp.ui.player.PlaybackCoordinator.unregister(this)
        progressJob?.cancel()
        progressJob = null
        commentsJob?.cancel()
        commentsJob = null
        positionMs = 0L
        durationMs = 0L
        val exo = player
        player = null
        if (exo != null) {
            runCatching { exo.removeListener(listener) }
            runCatching { exo.release() }
        }
        val video = remote
        remote = null
        if (video != null) runCatching { video.close() }
    }

    /** 被另一个播放源抢占：立刻暂停自建试看，避免与全屏/其它会话叠音。 */
    override fun pauseBecauseOtherStarted() {
        if (released) return
        runCatching { player?.pause() }
        paused = true
    }

    fun release() {
        if (released) return
        released = true
        generation++
        job?.cancel()
        job = null
        mirrorJob?.cancel()
        mirrorJob = null
        // 共享会话由上层持有并统一释放，预览销毁绝不能 release 它（否则其它页/播放页黑屏）。
        if (usingSession) {
            progressJob?.cancel()
            progressJob = null
            commentsJob?.cancel()
            commentsJob = null
            return
        }
        releasePlayer()
    }
}

private data class PreviewResolution(
    val video: RemoteVideo,
    val startMs: Long,
    val episodeId: String,
    val favoriteText: String,
)

@UnstableApi
@Composable
internal fun rememberMobileFeedPreview(
    series: Series,
    active: Boolean,
    vm: AppViewModel,
    sharedSession: PlayerSession? = null,
    forceShared: Boolean = false,
): MobileFeedPreview {
    val context = LocalContext.current
    // key 带上会话实例与是否就绪：共享会话就绪（或换了新实例）后必须重建 preview，
    // 否则会拿着 null/已释放的旧会话空转或退化成自建 ExoPlayer，形成第二路声音。
    val sessionReady = sharedSession != null && !sharedSession.isReleased
    val sessionKey = if (sessionReady) sharedSession else null
    val preview = remember(series.id, sessionReady, sessionKey, forceShared) {
        MobileFeedPreview(
            context.applicationContext, vm, series,
            session = sessionKey,
            forceShared = forceShared,
        )
    }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(preview, active) {
        preview.setActive(scope, active)
    }
    DisposableEffect(preview) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> preview.onAppForeground()
                Lifecycle.Event.ON_STOP -> preview.onAppBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            preview.release()
        }
    }
    return preview
}

/** 竖屏试看：画面居中等比铺满，若裁掉的画面超过 12% 则完整显示（与参考实现一致）。 */
private fun feedAspectResizeMode(videoW: Int, videoH: Int, viewportW: Int, viewportH: Int): Int {
    if (videoW <= 0 || videoH <= 0 || viewportW <= 0 || viewportH <= 0) {
        return AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    if (videoH <= videoW) return AspectRatioFrameLayout.RESIZE_MODE_FIT
    val byHeight = videoW.toLong() * viewportH
    val byWidth = viewportW.toLong() * videoH
    return if (minOf(byHeight, byWidth) * 100 >= maxOf(byHeight, byWidth) * 88) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    } else {
        AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
}

/** 暗场首页的视频画面层：首帧渲染前保持透明，露出底下的封面。 */
@UnstableApi
@Composable
internal fun MobileFeedVideoLayer(
    preview: MobileFeedPreview,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    /** 本页画面确已出画（由调用方校验共享会话属于本剧），防止旧剧最后一帧闪出。 */
    frameReady: Boolean = true,
) {
    val exo = preview.player
    val shared = preview.sharedSession
    var viewportW by remember { mutableIntStateOf(0) }
    var viewportH by remember { mutableIntStateOf(0) }
    // 共享模式下只有停住页允许绑定 surface：相邻预加载页若也绑定，会抢占同一个播放器导致黑屏。
    // active 现在传的是 previewSettled（不含 !pagerScrolling），滑动途中停住页不变 → 保持绑定，
    // 只有停稳切到新页时才解绑旧页/绑定新页，杜绝快速滑动时的 attach/detach 风暴。
    val canRender = if (shared != null) active else true
    Box(modifier.onSizeChanged { viewportW = it.width; viewportH = it.height }) {
        if (canRender && (exo != null || shared != null)) {
            AndroidView(
                factory = { ctx ->
                    val view = android.view.View.inflate(ctx, R.layout.player_view_texture, null) as PlayerView
                    view.useController = false
                    view.isFocusable = false
                    view.isFocusableInTouchMode = false
                    view.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    // 共享会话只用轻量 feed 绑定：不 post 预载、不改双层位置（TV 端切剧不重建 surface 的同构）。
                    // 非共享的旧轻量试看仍直接绑自建 ExoPlayer。
                    if (shared != null) shared.attachFeedSurface(view) else view.player = exo
                    view
                },
                update = { view ->
                    if (shared != null) {
                        // 切剧可能重建了 session.player，update 里幂等同步绑定 + 缩放，无需重建 view。
                        shared.attachFeedSurface(view)
                    } else if (view.player !== exo) {
                        view.player = exo
                    }
                    val mode = if (shared != null) {
                        shared.frameResizeMode
                    } else {
                        feedAspectResizeMode(preview.videoWidth, preview.videoHeight, viewportW, viewportH)
                    }
                    if (view.resizeMode != mode) view.resizeMode = mode
                },
                onRelease = { view ->
                    if (shared != null) shared.detachFeedSurface(view)
                    view.player = null
                },
                // 首帧出来前不显示视频层，避免起播瞬间闪黑盖住封面。
                // 共享模式下直接读 session 的首帧状态（Compose State，零延迟），不走 preview 的
                // 90ms 镜像：从二级页返回时 preview 是新建的、镜像尚未跑第一轮，若读 preview.firstFrame
                // 会让视频层在重新 attach surface 后仍保持 alpha=0，表现为「画面卡住、声音在播」。
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (frameReady) 1f else 0f },
            )
        }
    }
}
