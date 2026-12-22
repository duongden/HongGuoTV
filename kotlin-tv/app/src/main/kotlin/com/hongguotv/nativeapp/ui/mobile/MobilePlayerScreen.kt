// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.Context
import android.content.pm.ActivityInfo
import android.view.WindowManager
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.core.ProgressText
import com.hongguotv.core.SeasonEntry
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.DanmakuRenderer
import com.hongguotv.nativeapp.DanmakuView
import com.hongguotv.nativeapp.GestureZone
import com.hongguotv.nativeapp.LandscapeHorizontalGesture
import com.hongguotv.nativeapp.LandscapeVerticalGesture
import com.hongguotv.nativeapp.TapGestureAction
import com.hongguotv.nativeapp.R
import com.hongguotv.nativeapp.ui.components.PlayerBufferingIndicator
import com.hongguotv.nativeapp.ui.player.BackgroundPlaybackBridge
import com.hongguotv.nativeapp.ui.player.BackgroundPlaybackService
import com.hongguotv.nativeapp.ui.player.PlayerSession
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot
import com.hongguotv.nativeapp.ui.data.SleepAction
import com.hongguotv.nativeapp.ui.data.SleepMode
import com.hongguotv.nativeapp.ui.data.SleepTimerUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

private enum class PlayerSheet { NONE, EPISODES, SPEED, QUALITY, MORE, DANMAKU }

private const val DOUBLE_TAP_WINDOW_MS = 260L
private const val LONG_PRESS_MS = 380L
private const val SEEK_DRAG_SPAN_MS = 180_000L
private const val EPISODE_RANGE_SIZE = 30

// 播放页弹层固定深色体系，与参考端 PlayerPanelColor 对齐（不随主题切换）。
private val PlayerSheetBg = Color(0xFF18181C)
private val PlayerSheetAccent = Color(0xFFF08058)
private val PlayerSheetAccentDeep = Color(0xFFD4522F)
private val PlayerSheetCard = Color(0x0EFFFFFF)
private val PlayerSheetBorder = Color(0x14FFFFFF)
private val PlayerSheetTrack = Color(0x57000000)

// 第二层进度条已播段改为第一层「观看完整」横条同款橙色（MobileImmersiveHomeScreen.ImmersivePlayButton），
// 统一两层观感；缓冲段与轨道保留播放器自身的层次设计。
private val FeedProgressPlayed = Color(0xFFFF7A3C)

/**
 * 手机端播放页。
 *
 * 交互设计（与参考手机端保持一致，并针对本项目的播放内核做适配）：
 *  - 竖屏：上划下一集 / 下划上一集；轻点显示或隐藏控件；双击暂停/继续；
 *    长按临时加速到设置倍率（2×/3×，松手恢复），长按下滑锁定会话倍速（再次下滑解除），
 *    长按后左右滑预览并实时定位进度。
 *  - 横屏：自动隐藏系统栏铺满；左右滑动可调进度，左侧上下滑亮度、右侧上下滑音量；
 *    底部进度条横竖屏均可拖动，拖动时画面实时更新。
 *  - 竖屏布局与参考端 Plan B 对齐：顶栏为返回/第 N 集/定时与后台徽章/更多；
 *    右侧为收藏操作；底部为剧名（点击进详情）+ 细进度条 + 深色操作条
 *    （选集胶囊、弹幕、清晰度、倍速）；暂停时画面中央常驻大播放按钮。
 *  - 横屏布局与参考端对齐：顶栏为返回/剧名/第 N 集/共 M 集/收藏/选集/更多；
 *    底栏为进度条（两侧时间）+ 播放/下一集/弹幕/清晰度/倍速/退出全屏。
 *  - 「更多设置」面板收纳画面模式、睡眠定时、清晰度/倍速、小窗播放、全屏观看、
 *    后台播放、自动连播与竖屏沉浸。选集按每 30 集分段。
 */
@UnstableApi
@Composable
fun MobilePlayerScreen(
    route: MobileRoute.Player,
    vm: AppViewModel,
    onBack: () -> Unit,
    // 携带当前集号与播放位置（供覆盖层详情里的「立即播放」定位续播点）。
    onOpenDetail: (com.hongguotv.core.Series, Int, Long) -> Unit,
    // 详情覆盖层是否打开：打开时静默暂停（不显示暂停/播放图标）、session 保持存活；
    // 关闭时自动续播。全程不切路由、不重建播放器。
    detailOverlayOpen: Boolean = false,
    // 共享播放器会话：从暗场 feed 进播放页时复用同一个 PlayerSession（TV 端同构，
    // 零重新缓冲）。为 null 时保持旧的「本页自建 + 自释放」行为，兼容详情页/搜索/缓存等入口。
    externalSession: PlayerSession? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val appState by vm.state.collectAsStateWithLifecycle()
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    // 仅当已连上电视才显示「接力到电视」入口，未连接时完全隐藏。
    val tvConnected = lanState.connected != null
    val settingsSnapshot: SettingsSnapshot = remember(appState.settingsRevision) { vm.settingsSnapshot() }
    val sleepState by vm.sleepState.collectAsStateWithLifecycle()
    // 播放设置随设置页即时生效；设置落盘时 settingsRevision 自增触发重新读取。
    val autoPip = remember(appState.settingsRevision) { vm.extras.autoPictureInPicture }
    val backgroundPlayback = remember(appState.settingsRevision) { vm.extras.backgroundPlayback }
    val portraitHideDefault = remember(appState.settingsRevision) { vm.extras.portraitHideStatusBar }
    val gestureSettings = remember(appState.settingsRevision) { vm.extras.playerGestures }
    val tapGestures = remember(appState.settingsRevision) { vm.extras.tapGestures }

    // 共享会话优先：从暗场 feed 进来时带上层持有的 session，播放器零重建。
    // 无外部会话（详情页/搜索/缓存入口）时本页自建，行为与旧版完全一致。
    val ownsSession = externalSession == null
    val session = remember(route.series.id, externalSession) {
        externalSession ?: PlayerSession(
            context = vm.getApplication(),
            repository = vm.repository,
            library = vm.library,
            extras = vm.extras,
            onProgressReport = vm::reportPlaybackProgress,
            loadCommentFocus = { seriesId, vid -> vm.loadCommentFocusItems(seriesId, vid) },
            initialSeries = route.series,
            initialEpisodes = route.episodes,
            initialIndex = route.episodeIndex,
            initialPositionMs = route.positionMs,
            startupMode = false,
        )
    }

    // ── 生命周期 ──────────────────────────────────────────────────────────
    DisposableEffect(session) {
        vm.setActivePlayer(session)
        onDispose {
            // 一起看时本机退出播放页，立刻通知对端一起退出。
            vm.lan.notifyPlaybackClosed()
            vm.setActivePlayer(null)
            vm.setPlaybackActive(false)
            // 外部共享会话由上层统一释放，播放页退出不能 release（否则 feed 回去就黑屏）。
            if (ownsSession) session.release()
            vm.syncWatchHistoryDeferred()
        }
    }
    LaunchedEffect(session) {
        snapshotFlow { session.playing || session.buffering }.collect { vm.setPlaybackActive(it) }
    }
    // 「自动甩屏接力」：手机真正起播时把当前进度静默推给已连电视（LanHub 内部按键去重、仅手机端生效）。
    LaunchedEffect(session) {
        snapshotFlow { session.playing }.collect { playing -> if (playing) vm.lan.autoHandoffIfEnabled() }
    }
    // 兜底起播：进入播放页即保证 playWhenReady 为真（从暗场试看交接、后台恢复等时序也自动起播）。
    LaunchedEffect(session) {
        if (!vm.lan.state.value.partyPendingApproval) session.play()
    }
    // 手机发出一起看邀请后强制暂停，等待电视同意期间禁止播放。
    LaunchedEffect(lanState.partyPendingApproval) {
        if (lanState.partyPendingApproval) session.pauseAndSave()
    }
    // 一起看由电视端唯一控制剧/集：手机会话锁掉自动连播/跨季，完全跟随电视心跳。
    LaunchedEffect(lanState.watchParty) {
        session.setFollowHostOnly(lanState.watchParty)
    }
    // 点剧名进详情覆盖层：静默暂停并落盘（session 留在后台、不销毁），关闭后原样续播。
    // 不用 session.pause() 的界面态：覆盖层全屏遮住播放页，这里只管播放器本身。
    LaunchedEffect(detailOverlayOpen) {
        if (detailOverlayOpen) {
            session.pauseAndSave()
            vm.lan.notifyPlaybackToggle(false)
        } else if (!vm.lan.state.value.partyPendingApproval) {
            session.play()
            vm.lan.notifyPlaybackToggle(true)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            session.refreshPosition()
            delay(350)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        // 画中画小窗 / 后台播放时保持出声，不触发切后台暂停。
        // isInPictureInPictureMode 是 API 24 才有的方法，minSdk 23 需做版本守卫；
        // 23 设备不支持画中画，直接按「非画中画」处理，行为不变。
        val inPictureInPicture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            activity?.isInPictureInPictureMode == true
        } else {
            false
        }
        if (!inPictureInPicture) session.onAppBackground()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { session.onAppForeground() }
    LaunchedEffect(Unit) {
        vm.sleepFire.collect { action ->
            if (action == SleepAction.PAUSE) {
                session.pauseAndSave()
                vm.lan.notifyPlaybackToggle(false)
                vm.toast("定时到点，已暂停播放")
            }
        }
    }
    // 定时关闭·集数模式：一集推进到下一集（含手动切集、自动连播、跨季重置为第 1 集）
    // 就回调一次 VM 递减集数；首次组合不回调，避免刚进播放页就把定时集数减掉。
    // 与 TV 端 PlayerScreen 的 onEpisodeAdvanced 接线口径一致。
    var lastEpisodeIndex by remember(session) { mutableIntStateOf(session.index) }
    LaunchedEffect(session, session.index) {
        if (session.index != lastEpisodeIndex) {
            lastEpisodeIndex = session.index
            vm.onEpisodeEnded()
        }
    }

    // 进入播放页放开方向（跟随系统自动旋转）；退出恢复应用默认竖屏。
    // 同时保持屏幕常亮：手机端窗口默认不设 FLAG_KEEP_SCREEN_ON（休眠交给系统），
    // 但播放时若按系统超时息屏，视频还在放、声音还在响，用户体验很差。进播放页加锁、退出解锁。
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        runCatching { activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            runCatching {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity?.window?.attributes = activity.window.attributes.apply { screenBrightness = -1f }
            }
        }
    }

    fun enterLandscape() {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    fun exitLandscape() {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    // ── 界面状态 ──────────────────────────────────────────────────────────
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf(PlayerSheet.NONE) }
    // 进入一起看的瞬间关闭已打开的选集面板，避免留着可点的假入口。
    LaunchedEffect(lanState.watchParty) {
        if (lanState.watchParty) {
            sheet = PlayerSheet.NONE
            session.clearPanelPreview()
        }
    }
    // 本集评论面板：第二层自己持有开关，点评论按钮同帧置 true、直接在本页挂载 Sheet，
    // 不再经过「跨层回调 → 根层 commentsSeq/key 强制重组」那条不稳定链路。
    var commentsOpen by remember { mutableStateOf(false) }
    var moreOpenTimer by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hintToken by remember { mutableIntStateOf(0) }
    var flashPlay by remember { mutableStateOf<Boolean?>(null) }
    var flashToken by remember { mutableIntStateOf(0) }
    var tempSpeedActive by remember { mutableStateOf(false) }
    // 长按下滑锁定的会话倍速：只改 session.speed（切集保留），不写回设置；退出播放器后自动失效。
    var speedLocked by remember { mutableStateOf(false) }
    var lockHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lockHint) {
        if (lockHint != null) {
            delay(1600L)
            lockHint = null
        }
    }
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var scrubDelta by remember { mutableLongStateOf(0L) }
    var swipeVisual by remember { mutableFloatStateOf(0f) }
    var levelHud by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var progressDragFraction by remember { mutableFloatStateOf(-1f) }
    val lastTapMs = remember { mutableLongStateOf(0L) }
    var pendingTapJob by remember { mutableStateOf<Job?>(null) }
    // 竖屏沉浸：默认跟随设置，也支持双指张开/捏合临时切换。
    var portraitImmersive by remember { mutableStateOf(portraitHideDefault) }
    LaunchedEffect(portraitHideDefault) { portraitImmersive = portraitHideDefault }
    // 一起看中退出播放页的确认弹窗（防误触把双方一起看都结束）。
    var exitPartyConfirm by remember { mutableStateOf(false) }
    // 一起看中「发弹幕到电视」输入浮层。
    var lanDanmakuOpen by remember { mutableStateOf(false) }
    var lanDanmakuText by remember { mutableStateOf("") }
    var lanDanmakuRepeat by remember { mutableStateOf("1") }

    // 返回桌面自动进入画中画：后台播放开启时不抢小窗，保持息屏听剧。
    val pip = rememberPlayerPictureInPicture(
        autoEnterEnabled = autoPip && !backgroundPlayback && session.error == null && sheet == PlayerSheet.NONE,
        playing = session.playing,
        videoWidth = session.videoWidth,
        videoHeight = session.videoHeight,
        onTogglePlay = {
            val next = !session.playing
            session.togglePlay()
            vm.lan.notifyPlaybackToggle(next)
        },
    )
    val inPip = pip.active
    if (!inPip) {
        ApplySystemBars(
            lightContent = true,
            hide = landscape,
            hideStatusBarOnly = !landscape && portraitImmersive,
        )
    }

    LaunchedEffect(session, backgroundPlayback, inPip) {
        session.keepAliveInBackground = backgroundPlayback || inPip
    }

    // ── 后台播放（息屏听剧）：通知栏/锁屏播控桥接与状态同步 ──────────────
    DisposableEffect(session, backgroundPlayback) {
        if (backgroundPlayback) {
            BackgroundPlaybackBridge.attach(object : BackgroundPlaybackBridge.Listener {
                override fun onTogglePlay() {
                    val next = !session.playing
                    session.togglePlay()
                    vm.lan.notifyPlaybackToggle(next)
                }
                override fun onNextEpisode() = session.next()
                override fun onPreviousEpisode() = session.previous()
                override fun onStopBackground() {
                    session.pauseAndSave()
                    vm.lan.notifyPlaybackToggle(false)
                    BackgroundPlaybackService.userStop()
                }
            })
        }
        onDispose {
            if (backgroundPlayback) {
                BackgroundPlaybackBridge.attach(null)
                BackgroundPlaybackService.stop()
            }
        }
    }
    LaunchedEffect(backgroundPlayback) {
        if (!backgroundPlayback) {
            BackgroundPlaybackService.stop()
            return@LaunchedEffect
        }
        while (true) {
            if (session.error != null) {
                BackgroundPlaybackService.stop()
            } else {
                BackgroundPlaybackService.sync(
                    context = context,
                    title = session.series.title,
                    subtitle = "第 ${session.index + 1} 集 / 共 ${session.episodes.size} 集",
                    playing = session.playing,
                    hasPrev = session.index > 0,
                    hasNext = session.index < session.episodes.lastIndex,
                    canStart = true,
                )
            }
            delay(500)
        }
    }

    val isFavorite = appState.library.favorites.any { it.id == session.series.id }

    // 收藏文案与本集评论数：与暗场首页第一层同一口径，展示在右侧行动作列。
    var favoriteText by remember { mutableStateOf("") }
    LaunchedEffect(session.series.id) {
        favoriteText = vm.playbackDetail(session.series)?.social?.favoriteText.orEmpty()
    }
    var commentTotal by remember { mutableIntStateOf(-1) }
    LaunchedEffect(session.series.id, session.currentEpisodeId) {
        commentTotal = -1
        val vid = session.currentEpisodeId
        if (vid.isNotBlank()) {
            val page = runCatching { vm.officialCommentsPage(session.series.id, vid) }.getOrNull()
            if (page != null) commentTotal = page.total
        }
    }
    val favoriteCountText = remember(favoriteText) {
        favoriteText.trim()
            .removeSuffix("人收藏")
            .removeSuffix("收藏")
            .trim()
            .takeIf { it.isNotEmpty() }
    }
    val commentCountText = commentTotal.takeIf { it >= 0 }?.let(::formatCompactCount)
    val openComments = {
        CrashReporter.log(
            "COMMENT",
            "第二层 openComments 本地弹窗 series=${session.series.id} ep=${session.currentEpisodeId} " +
                "no=${session.index + 1} total=$commentTotal",
        )
        // 直接在本页打开评论面板，同帧重组、同帧挂载，零跨层传递。
        commentsOpen = true
    }

    fun poke() {
        interactionTick++
        controlsVisible = true
    }
    /** 一起看中主动退出播放页先弹确认，避免误触同时结束双方一起看。 */
    fun requestExit() {
        if (lanState.watchParty) {
            lanDanmakuOpen = false
            exitPartyConfirm = true
        } else {
            onBack()
        }
    }
    fun showHint(text: String, durationMs: Long = 1200L) {
        hint = text
        hintToken++
        scope.launch {
            delay(durationMs)
            if (hint == text) hint = null
        }
    }
    fun flashPauseIcon(play: Boolean) {
        flashPlay = play
        flashToken++
        val token = flashToken
        scope.launch {
            delay(520)
            if (token == flashToken) flashPlay = null
        }
    }
    fun togglePlayWithFlash() {
        // 邀请等待电视同意期间，手机暂停且无法播放。
        if (lanState.partyPendingApproval) {
            vm.toast("等待电视同意一起看…")
            return
        }
        val nextPlaying = !session.playing
        if (session.playing) {
            session.pauseAndSave()
            // 暂停态由中央常驻大播放按钮表达即可，不再叠一个会淡出的 flash 暂停图标，
            // 避免同屏出现「淡出的暂停图标 + 常驻播放图标」两个图标打架、不够清爽。
        } else {
            session.play()
            flashPauseIcon(true)
        }
        // 一起看中任一端主动暂停/继续，立即同步给对端。
        vm.lan.notifyPlaybackToggle(nextPlaying)
        interactionTick++
        controlsVisible = true
    }
    /** 按设置把单击/双击分发到对应动作：暂停播放 或 播控显隐。 */
    fun performTapAction(action: TapGestureAction) {
        when (action) {
            TapGestureAction.PLAY_PAUSE -> togglePlayWithFlash()
            TapGestureAction.TOGGLE_CONTROLS -> {
                if (sheet == PlayerSheet.NONE) {
                    if (controlsVisible) controlsVisible = false else poke()
                }
            }
        }
    }
    // 长按目标倍率来自设置（2×/3×）。会话锁定时把它写进 session.speed（不写回 library），
    // 于是切集 prepare 会沿用、退出播放器后新 session 从 library 重读默认倍速——
    // 正好是「本次播放（含下一集）一直用锁定倍速，退出再进恢复设置倍速」。
    val holdSpeed = settingsSnapshot.longPressSpeed
    fun stopTempSpeed() {
        if (tempSpeedActive) {
            tempSpeedActive = false
            // 锁定时 session.speed 已是锁定倍率；未锁定是会话基准倍速。松手统一回到它。
            session.player?.setPlaybackSpeed(session.speed)
        }
    }
    fun startTempSpeed(): Boolean {
        if (session.error != null) return false
        // 当前会话倍速已不低于目标时，长按不降速，但仍进入临时态（可下滑锁定/解除）。
        if (session.speed < holdSpeed) session.player?.setPlaybackSpeed(holdSpeed)
        tempSpeedActive = true
        return true
    }
    /** 长按下滑：在「锁定到长按倍率」与「解除锁定回到设置倍速」之间切换。 */
    fun toggleSpeedLock() {
        if (session.error != null) return
        if (speedLocked) {
            session.changeSpeed(settingsSnapshot.speed)
            speedLocked = false
            lockHint = "已解除倍速锁定"
        } else {
            session.changeSpeed(holdSpeed)
            speedLocked = true
            lockHint = "已锁定 ${PlaybackSpeed.label(holdSpeed)}"
        }
        tempSpeedActive = false
    }
    /** 手动选速（倍速面板）时解除会话锁定，让新倍速真正生效。 */
    fun applyManualSpeed(value: Float) {
        speedLocked = false
        tempSpeedActive = false
        session.changeSpeed(value)
        vm.setSpeed(value)
    }
    fun switchEpisode(delta: Int) {
        // 一起看由电视端控制：手机侧上下滑/上下集按钮不切集，只给明确提示。
        if (lanState.watchParty) {
            showHint("一起看由电视控制选集", 1400L)
            return
        }
        val target = (session.index + delta).coerceIn(0, session.episodes.lastIndex)
        if (target == session.index) {
            showHint(if (delta > 0) "已经是最后一集" else "已经是第一集")
            return
        }
        stopTempSpeed()
        // 切集不主动亮控制栏：自动连播 / 手动上集下集 / 定时推进都保持当前控件显隐状态，
        // 避免沉浸观看时控制栏突然弹出打断（与双击暂停的清爽处理一致）。
        if (delta > 0) session.next() else session.previous()
    }

    // 自动收起控件
    LaunchedEffect(controlsVisible, interactionTick, session.playing, session.buffering, sheet, session.error, tempSpeedActive) {
        if (!controlsVisible) return@LaunchedEffect
        delay(4200)
        if (session.playing && !session.buffering && sheet == PlayerSheet.NONE && session.error == null && !tempSpeedActive) {
            controlsVisible = false
        }
    }
    // 进度拖动结束的短暂延迟：避免 position 轮询回来前进度条闪回
    LaunchedEffect(progressDragFraction) {
        if (progressDragFraction >= 0f) {
            delay(600)
            progressDragFraction = -1f
        }
    }

    BackHandler {
        when {
            // 确认弹窗/弹幕浮层打开时返回键先关浮层，不退出播放页。
            exitPartyConfirm -> exitPartyConfirm = false
            lanDanmakuOpen -> lanDanmakuOpen = false
            // 评论面板打开时把返回键让给它自己内部的 BackHandler（这里不消费，避免退出播放页）。
            commentsOpen -> Unit
            sheet != PlayerSheet.NONE -> sheet = PlayerSheet.NONE
            landscape -> exitLandscape()
            portraitImmersive && !portraitHideDefault -> {
                portraitImmersive = false
                showHint("已退出竖屏沉浸")
            }
            else -> requestExit()
        }
    }

    // 返回键/手势退出由 Activity 的返回分发；在播放页内上面已做分层处理。
    Box(
        Modifier
            .fillMaxSize()
            .background(MobileColors.PlayerBg),
    ) {
        // ── 视频画面（TextureView 层，横竖屏切换无需重建 surface）────────────
        // 注意：视频区域外（竖屏横向片源上下黑边 / 横屏竖向片源左右黑边）保持纯黑，
        // 不再叠加封面海报底纹或半透明遮罩，避免露出前一页的视觉元素。
        key(session) {
            AndroidView(
                factory = { ctx -> buildMobilePlayerView(ctx, session, 0) },
                update = { view ->
                    view.resizeMode = session.frameResizeMode
                    session.reapplyVideoLayerOrder()
                },
                onRelease = { view -> session.detachPlayerView(view, 0) },
                modifier = Modifier.fillMaxSize(),
            )
            if (session.dualVideoLayers) {
                AndroidView(
                    factory = { ctx -> buildMobilePlayerView(ctx, session, 1) },
                    update = { view ->
                        view.resizeMode = session.frameResizeMode
                        session.reapplyVideoLayerOrder()
                    },
                    onRelease = { view -> session.detachPlayerView(view, 1) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // ── 弹幕层 ─────────────────────────────────────────────────────────
        // 竖屏非沉浸时系统状态栏仍在：弹幕层下移到状态栏以下，避免弹幕画进状态栏。
        val statusBarVisible = !landscape && !portraitImmersive
        key(session) {
            val danmakuView: android.view.View = remember { DanmakuView(context) }
            val renderer = danmakuView as DanmakuRenderer
            AndroidView(
                factory = { danmakuView },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (statusBarVisible) Modifier.statusBarsPadding() else Modifier),
            )
            DisposableEffect(renderer) {
                session.attachDanmaku(renderer)
                onDispose { session.detachDanmaku(renderer) }
            }
        }

        // ── 手势层：轻点/双击/长按加速/长按横滑调进度/竖滑切集/横屏手势（可配置） ──
        val gestureModifier = Modifier
            .fillMaxSize()
            .pointerInput(session, landscape, gestureSettings, tapGestures) {
                val touchSlop = viewConfiguration.touchSlop
                val longPressThreshold = with(density) { 24.dp.toPx() }
                val swipeThreshold = with(density) { 64.dp.toPx() }
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                awaitEachGesture {
                    // 只接管没有被上层控件消费的手势：点在按钮/进度条上时不触发轻点/双击/滑动逻辑。
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val downTime = down.uptimeMillis
                    val pointerId = down.id
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val height = size.height.toFloat().coerceAtLeast(1f)
                    // 横屏按左/中/右三栏取各自的上下滑动动作；横向滑动单独配置。
                    val gestureZone = when {
                        down.position.x < width / 3f -> GestureZone.LEFT
                        down.position.x < width * 2f / 3f -> GestureZone.MIDDLE
                        else -> GestureZone.RIGHT
                    }
                    val landscapeVertical = gestureSettings.verticalAt(gestureZone)
                    val landscapeHorizontalSeek = gestureSettings.horizontal == LandscapeHorizontalGesture.SEEK
                    var totalDx = 0f
                    var totalDy = 0f
                    var longPressed = false
                    var scrubbing = false
                    var swipeMode = 0 // 0 未定；1 竖向切集/亮度音量；2 横向拖动；3 已关闭的横向手势
                    var tempSpeed = false
                    var lockSwiped = false // 本次长按是否已触发下滑锁定/解锁，避免重复触发
                    var startBrightness = 0.5f
                    var startVolume = 0
                    var levelControl = 0 // 0 无；1 亮度；2 音量
                    var scrubStartPos = 0L
                    var pinchStart = 0f
                    var pinchTriggered = false
                    var finished = false
                    while (!finished) {
                        val elapsed = SystemClock.uptimeMillis() - downTime
                        val event = if (!longPressed && !scrubbing && swipeMode == 0) {
                            withTimeoutOrNull((LONG_PRESS_MS - elapsed).coerceAtLeast(1L)) {
                                awaitPointerEvent()
                            }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            // 长按计时到点
                            if (!longPressed && !scrubbing && swipeMode == 0) {
                                longPressed = true
                                tempSpeed = startTempSpeed()
                            }
                            continue
                        }
                        // 竖屏双指张开进入沉浸 / 双指捏合退出沉浸。
                        val pressedCount = event.changes.count { it.pressed }
                        if (!landscape && pressedCount >= 2) {
                            val first = event.changes.firstOrNull { it.pressed }
                            val second = event.changes.lastOrNull { it.pressed && it.id != first?.id }
                            if (first != null && second != null) {
                                val span = hypot(
                                    first.position.x - second.position.x,
                                    first.position.y - second.position.y,
                                )
                                if (pinchStart <= 0f) {
                                    pinchStart = span.coerceAtLeast(1f)
                                } else if (!pinchTriggered) {
                                    val ratio = span / pinchStart
                                    if (ratio > 1.32f || ratio < 0.74f) {
                                        pinchTriggered = true
                                        val enter = ratio > 1f
                                        portraitImmersive = enter
                                        showHint(if (enter) "已进入竖屏沉浸，双指捏合退出" else "已退出竖屏沉浸")
                                    }
                                }
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        if (pinchStart > 0f) {
                            // 双指手势结束：不当作轻点或滑动处理。
                            event.changes.forEach { it.consume() }
                            finished = true
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == pointerId }
                        if (change == null || !change.pressed) {
                            val duration = (change?.uptimeMillis ?: SystemClock.uptimeMillis()) - downTime
                            val dist = hypot(totalDx, totalDy)
                            when {
                                scrubbing -> {
                                    // 松手落点：seek 已在拖动中实时完成，这里只清预览
                                    scrubTarget = null
                                    scrubDelta = 0L
                                    change?.consume()
                                    poke()
                                }
                                longPressed -> {
                                    if (tempSpeed) {
                                        stopTempSpeed()
                                    }
                                    change?.consume()
                                }
                                levelControl != 0 -> {
                                    levelHud = null
                                    change?.consume()
                                }
                                swipeMode == 1 && abs(totalDy) >= swipeThreshold -> {
                                    val shouldSwitch = if (landscape) {
                                        landscapeVertical == LandscapeVerticalGesture.SWITCH_EPISODE
                                    } else {
                                        true
                                    }
                                    if (shouldSwitch) switchEpisode(if (totalDy < 0) 1 else -1)
                                    swipeVisual = 0f
                                    levelHud = null
                                    change?.consume()
                                }
                                dist < touchSlop && duration < 320 -> {
                                    // 轻点 / 双击
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastTapMs.value in 0..DOUBLE_TAP_WINDOW_MS) {
                                        pendingTapJob?.cancel()
                                        pendingTapJob = null
                                        lastTapMs.value = 0L
                                        performTapAction(tapGestures.doubleTap)
                                    } else {
                                        lastTapMs.value = now
                                        pendingTapJob?.cancel()
                                        pendingTapJob = scope.launch {
                                            delay(DOUBLE_TAP_WINDOW_MS)
                                            if (lastTapMs.value != 0L) {
                                                lastTapMs.value = 0L
                                                performTapAction(tapGestures.singleTap)
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    swipeVisual = 0f
                                    levelHud = null
                                }
                            }
                            finished = true
                            break
                        }
                        val delta = change.position - change.previousPosition
                        totalDx += delta.x
                        totalDy += delta.y
                        val dist = hypot(totalDx, totalDy)
                        val nowElapsed = change.uptimeMillis - downTime

                        if (!longPressed && !scrubbing && swipeMode == 0) {
                            if (dist > touchSlop) {
                                swipeMode = if (abs(totalDy) > abs(totalDx)) 1 else 2
                                if (swipeMode == 2 && landscape) {
                                    if (landscapeHorizontalSeek) {
                                        // 横屏直接横滑调进度
                                        scrubbing = true
                                        scrubStartPos = session.position
                                    } else {
                                        swipeMode = 3
                                    }
                                }
                                if (swipeMode == 1 && landscape && nowElapsed > 0) {
                                    // 按当前区域的手势配置决定动作：亮度 / 音量 / 切集 / 关闭
                                    when (landscapeVertical) {
                                        LandscapeVerticalGesture.BRIGHTNESS -> {
                                            levelControl = 1
                                            val current = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
                                                ?: runCatching {
                                                    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                                                }.getOrDefault(0.5f)
                                            startBrightness = current.coerceIn(0.02f, 1f)
                                        }
                                        LandscapeVerticalGesture.VOLUME -> {
                                            if (audioManager != null) {
                                                levelControl = 2
                                                startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            }
                                        }
                                        LandscapeVerticalGesture.SWITCH_EPISODE,
                                        LandscapeVerticalGesture.NONE -> levelControl = 0
                                    }
                                }
                            } else if (nowElapsed >= LONG_PRESS_MS) {
                                longPressed = true
                                tempSpeed = startTempSpeed()
                            }
                        } else if (longPressed) {
                            // 长按后下滑：锁定/解锁会话倍速（纵向占主导且向下超过阈值）。
                            if (!lockSwiped && !scrubbing && totalDy > longPressThreshold && totalDy > abs(totalDx) * 1.1f) {
                                lockSwiped = true
                                toggleSpeedLock()
                                change.consume()
                            }
                            if (!lockSwiped && !scrubbing && abs(totalDx) > longPressThreshold && abs(totalDx) > abs(totalDy) * 1.1f) {
                                scrubbing = true
                                if (tempSpeed) {
                                    stopTempSpeed()
                                    tempSpeed = false
                                }
                                scrubStartPos = session.position
                            }
                            if (scrubbing) {
                                applyScrub(
                                    session = session,
                                    startPos = scrubStartPos,
                                    fraction = totalDx / width,
                                    onTarget = { target, deltaMs ->
                                        scrubTarget = target
                                        scrubDelta = deltaMs
                                    },
                                )
                                change.consume()
                            } else {
                                change.consume()
                            }
                        } else if (scrubbing) {
                            // 横屏横滑实时调进度
                            applyScrub(
                                session = session,
                                startPos = scrubStartPos,
                                fraction = totalDx / width,
                                onTarget = { target, deltaMs ->
                                    scrubTarget = target
                                    scrubDelta = deltaMs
                                },
                            )
                            change.consume()
                        } else if (swipeMode == 1) {
                            if (landscape) {
                                if (levelControl != 0) {
                                    val level = (startBrightnessOrVolumeDelta(
                                        totalDy = totalDy,
                                        height = height,
                                        startBrightness = startBrightness,
                                        startVolume = startVolume,
                                        startVolumeMax = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15,
                                        control = levelControl,
                                        brightness = { v ->
                                            runCatching {
                                                activity?.window?.attributes = activity.window.attributes.apply { screenBrightness = v }
                                            }
                                        },
                                        volume = { v -> runCatching { audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } },
                                    ))
                                    levelHud = (if (levelControl == 1) "亮度" else "音量") to level
                                } else if (landscapeVertical == LandscapeVerticalGesture.SWITCH_EPISODE) {
                                    swipeVisual = (totalDy / swipeThreshold).coerceIn(-1.4f, 1.4f)
                                }
                            } else {
                                swipeVisual = (totalDy / swipeThreshold).coerceIn(-1.4f, 1.4f)
                            }
                            change.consume()
                        }
                    }
                }
            }
        if (!inPip) Box(gestureModifier)

        // ── 缓冲指示（TV / 手机共用）───────────────────────────────────────
        PlayerBufferingIndicator(session.buffering, session.error, session.loadingLabel)

        // ── 双击播放/暂停图标反馈 ─────────────────────────────────────────
        AnimatedVisibility(
            visible = flashPlay != null,
            enter = fadeIn(tween(80)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(Color(0x4D000000)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (flashPlay == true) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(42.dp),
                )
            }
        }

        // ── 长按加速 / 下滑锁定提示（无底色，>>> 流动图标）────────────────
        val boostVisible = (tempSpeedActive || speedLocked || lockHint != null) && !inPip
        val boostPhase by rememberInfiniteTransition(label = "boost-arrows").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
            label = "boost-phase",
        )
        AnimatedVisibility(
            visible = boostVisible,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp),
        ) {
            val boostLabel = when {
                lockHint != null -> lockHint.orEmpty()
                speedLocked -> "已锁定 ${PlaybackSpeed.label(holdSpeed)} · 下滑解除"
                tempSpeedActive -> "${PlaybackSpeed.label(holdSpeed)} 加速中 · 松手恢复 · 下滑锁定"
                else -> ""
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 三个箭头依次点亮并向前流动，表达「正在快进」。
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    repeat(3) { i ->
                        val raw = boostPhase * 3f - i
                        val pulse = (raw - kotlin.math.floor(raw)).let { 1f - kotlin.math.abs(it - 0.5f) * 2f }
                        Text(
                            "›",
                            color = Color.White.copy(alpha = 0.25f + 0.75f * pulse),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    boostLabel,
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = androidx.compose.ui.text.TextStyle(
                        shadow = androidx.compose.ui.graphics.Shadow(
                            color = Color(0x99000000), blurRadius = 4f,
                        ),
                    ),
                )
            }
        }

        // ── 进度拖动 / 横滑预览 HUD ──────────────────────────────────────
        val scrub = scrubTarget
        if (scrub != null) {
            val total = session.duration.coerceAtLeast(1L)
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    ProgressText.clock(scrub),
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "/ ${ProgressText.clock(total)}  ·  ${if (scrubDelta >= 0) "+" else ""}${scrubDelta / 1000}s",
                    color = Color(0xCCFFFFFF),
                    fontSize = 12.sp,
                )
            }
        }

        // ── 亮度 / 音量 HUD ──────────────────────────────────────────────
        levelHud?.let { (label, level) ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(label, color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .width(120.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0x4DFFFFFF)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(level.coerceIn(0f, 1f))
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("${(level * 100).toInt()}%", color = Color(0xCCFFFFFF), fontSize = 12.sp)
            }
        }

        // ── 错误浮层 ──────────────────────────────────────────────────────
        session.error?.let { message ->
            val canRetryDecode = session.decodeError
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MobileColors.PlayerPanel)
                    .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(22.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("播放遇到问题", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(message, color = Color(0xB3FFFFFF), fontSize = 12.5.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (session.sourceError) {
                        PlayerPillButton("重新获取地址", primary = true) {
                            stopTempSpeed()
                            session.retryWithFreshUrl()
                        }
                    } else {
                        PlayerPillButton("重试", primary = true) {
                            stopTempSpeed()
                            session.prepare(session.index, session.position)
                        }
                    }
                    PlayerPillButton("返回", primary = false) { requestExit() }
                }
                if (canRetryDecode) {
                    Spacer(Modifier.height(10.dp))
                    PlayerPillButton("兼容模式重试", primary = false) {
                        stopTempSpeed()
                        session.retryWithoutDualDecoder()
                    }
                }
            }
        }

        // ── 轻提示 ────────────────────────────────────────────────────────
        AnimatedVisibility(
            visible = hint != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Text(
                hint.orEmpty(),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        // ── 控制层 ────────────────────────────────────────────────────────
        val openMore = {
            moreOpenTimer = false
            controlsVisible = false
            sheet = PlayerSheet.MORE
        }
        val openTimer = {
            moreOpenTimer = true
            controlsVisible = false
            sheet = PlayerSheet.MORE
        }
        AnimatedVisibility(
            visible = controlsVisible && session.error == null && sheet == PlayerSheet.NONE && !inPip,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (landscape) {
                LandscapePlayerControls(
                    session = session,
                    tvConnected = tvConnected,
                    onHandoffToTv = {
                        vm.lan.handoff()
                        poke()
                    },
                    watchParty = lanState.watchParty,
                    partyPendingApproval = lanState.partyPendingApproval,
                    onToggleWatchParty = {
                        vm.lan.toggleWatchParty()
                        poke()
                    },
                    onOpenLanDanmaku = {
                        lanDanmakuOpen = true
                        poke()
                    },
                    isFavorite = isFavorite,
                    scrubFraction = progressDragFraction,
                    onScrubFraction = { progressDragFraction = it },
                    onTogglePlay = { togglePlayWithFlash() },
                    onPrevious = { switchEpisode(-1) },
                    onNext = { switchEpisode(1) },
                    onOpenEpisodes = {
                        if (lanState.watchParty) {
                            showHint("一起看由电视控制选集", 1400L)
                        } else {
                            controlsVisible = false
                            sheet = PlayerSheet.EPISODES
                        }
                    },
                    onOpenSpeed = {
                        controlsVisible = false
                        sheet = PlayerSheet.SPEED
                    },
                    onOpenQuality = {
                        controlsVisible = false
                        sheet = PlayerSheet.QUALITY
                    },
                    onToggleDanmaku = {
                        stopTempSpeed()
                        session.toggleDanmaku()
                        showHint(if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭")
                        poke()
                    },
                    onToggleFavorite = {
                        val added = vm.toggleFavorite(session.series)
                        showHint(if (added) "已加入片单" else "已取消收藏")
                        poke()
                    },
                    onOpenComments = openComments,
                    onOpenDetail = {
                        stopTempSpeed()
                        onOpenDetail(session.series, session.index, session.position)
                    },
                    onOpenMore = openMore,
                    onExitFullscreen = { exitLandscape() },
                    onBack = ::requestExit,
                    onPoke = { interactionTick++ },
                )
            } else {
                PortraitPlayerControls(
                    session = session,
                    tvConnected = tvConnected,
                    onHandoffToTv = {
                        vm.lan.handoff()
                        poke()
                    },
                    watchParty = lanState.watchParty,
                    partyPendingApproval = lanState.partyPendingApproval,
                    onToggleWatchParty = {
                        vm.lan.toggleWatchParty()
                        poke()
                    },
                    onOpenLanDanmaku = {
                        lanDanmakuOpen = true
                        poke()
                    },
                    isFavorite = isFavorite,
                    favoriteCountText = favoriteCountText,
                    commentCountText = commentCountText,
                    sleepBadge = if (sleepState.active) sleepState.countdownText.ifBlank { sleepState.summaryText } else null,
                    backgroundPlayback = backgroundPlayback,
                    scrubFraction = progressDragFraction,
                    onScrubFraction = { progressDragFraction = it },
                    onTogglePlay = { togglePlayWithFlash() },
                    onOpenEpisodes = {
                        if (lanState.watchParty) {
                            showHint("一起看由电视控制选集", 1400L)
                        } else {
                            controlsVisible = false
                            sheet = PlayerSheet.EPISODES
                        }
                    },
                    onOpenSpeed = {
                        controlsVisible = false
                        sheet = PlayerSheet.SPEED
                    },
                    onOpenQuality = {
                        controlsVisible = false
                        sheet = PlayerSheet.QUALITY
                    },
                    onToggleDanmaku = {
                        stopTempSpeed()
                        session.toggleDanmaku()
                        showHint(if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭")
                        poke()
                    },
                    onToggleFavorite = {
                        val added = vm.toggleFavorite(session.series)
                        showHint(if (added) "已加入片单" else "已取消收藏")
                        poke()
                    },
                    onOpenComments = openComments,
                    onOpenDetail = {
                        stopTempSpeed()
                        onOpenDetail(session.series, session.index, session.position)
                    },
                    onOpenMore = openMore,
                    onSleepBadge = openTimer,
                    onEnterFullscreen = { enterLandscape() },
                    onBack = ::requestExit,
                    onPoke = { interactionTick++ },
                )
            }
        }

        // ── 一起看邀请等待态：手机暂停且无法播放，等电视点同意 ──────────────
        if (lanState.partyPendingApproval) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xEE141821))
                    .border(1.dp, MobileColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                    .clickable { }
                    .padding(horizontal = 26.dp, vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Rounded.CastConnected,
                        contentDescription = null,
                        tint = MobileColors.Accent,
                        modifier = Modifier.size(34.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("等待电视同意一起看…", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("同意后将以电视为主端同步播放", color = MobileColors.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MobileColors.CanvasDeep)
                            .border(1.dp, MobileColors.Line, RoundedCornerShape(50))
                            .clickable { vm.lan.cancelWatchPartyInvite() }
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        Text("取消邀请", color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // ── 暂停常驻大播放按钮（轻点画面可重新显示控件，点此直接续播）──────
        if (!lanState.partyPendingApproval && !inPip && !detailOverlayOpen && session.error == null &&
            sheet == PlayerSheet.NONE && !landscape &&
            !session.playing && !session.buffering && !tempSpeedActive && controlsVisible
        ) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000))
                    .clickable {
                        // 中心常驻大按钮本身就是明确的点击目标：直接续播，不再叠 flash 图标。
                        // 否则 74dp 的 flash 播放图标会盖在 76dp 的常驻按钮上、原地闪一下
                        // （fadeIn→停留520ms→fadeOut 近 0.8s）才消失，显得不跟手。
                        // flash 反馈只留给「双击画面」这种没有明确按钮的手势。
                        session.play()
                        vm.lan.notifyPlaybackToggle(true)
                        poke()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    "继续播放",
                    tint = Color.White,
                    modifier = Modifier.size(48.dp),
                )
            }
        }

        // ── 底部面板：选集 / 倍速 / 清晰度 / 更多 ─────────────────────────
        MobileSheet(
            visible = sheet != PlayerSheet.NONE,
            onDismiss = {
                if (sheet == PlayerSheet.EPISODES) session.clearPanelPreview()
                sheet = PlayerSheet.NONE
                moreOpenTimer = false
                poke()
            },
            maxHeightFraction = if (sheet == PlayerSheet.MORE || sheet == PlayerSheet.EPISODES) 0.78f else 0.72f,
            scrollable = sheet != PlayerSheet.EPISODES,
            containerColor = PlayerSheetBg,
            handleColor = Color(0x33FFFFFF),
            // 横屏播放页所有面板改为从右侧滑入；竖屏保持从下方弹出。
            fromRight = landscape,
        ) {
            when (sheet) {
                PlayerSheet.EPISODES -> EpisodePickerSheet(
                    session = session,
                    vm = vm,
                    onPicked = {
                        session.clearPanelPreview()
                        sheet = PlayerSheet.NONE
                        // 选集即切集，不主动亮控制栏（与自动连播/上下集一致）。
                    },
                )
                PlayerSheet.SPEED -> SpeedPickerSheet(
                    current = session.speed,
                    onPick = { value ->
                        applyManualSpeed(value)
                        sheet = PlayerSheet.NONE
                        showHint("倍速 ${PlaybackSpeed.label(value)}")
                        poke()
                    },
                )
                PlayerSheet.QUALITY -> QualityPickerSheet(
                    current = session.quality,
                    currentLabel = session.qualityLabel,
                    onPick = { value ->
                        stopTempSpeed()
                        session.changeQuality(value)
                        sheet = PlayerSheet.NONE
                        showHint("清晰度 · ${PlaybackQuality.label(value)}")
                        poke()
                    },
                )
                PlayerSheet.MORE -> PlayerMoreSheet(
                    session = session,
                    snapshot = settingsSnapshot,
                    sleepState = sleepState,
                    startWithTimer = moreOpenTimer,
                    backgroundPlayback = backgroundPlayback,
                    portraitImmersive = portraitImmersive,
                    pipSupported = pip.supported,
                    onPickFrameMode = { mode ->
                        session.changeFrameMode(mode)
                        vm.setFrameMode(mode)
                        showHint("画面模式 · ${mode.label}")
                        poke()
                    },
                    onPickQuality = { value ->
                        stopTempSpeed()
                        session.changeQuality(value)
                        showHint("清晰度 · ${PlaybackQuality.label(value)}")
                        poke()
                    },
                    onPickSpeed = { value ->
                        applyManualSpeed(value)
                        showHint("倍速 ${PlaybackSpeed.label(value)}")
                        poke()
                    },
                    onToggleBackground = { checked ->
                        vm.setBackgroundPlayback(checked)
                        showHint(if (checked) "后台播放已开启" else "后台播放已关闭")
                        poke()
                    },
                    onToggleAutoNext = { checked ->
                        vm.setAutoNext(checked)
                        showHint(if (checked) "自动连播已开启" else "自动连播已关闭")
                        poke()
                    },
                    onToggleImmersive = { checked ->
                        portraitImmersive = checked
                        if (checked) controlsVisible = false
                        showHint(if (checked) "已开启竖屏沉浸" else "已关闭竖屏沉浸")
                        poke()
                    },
                    onSetSleep = { mode, value ->
                        if (mode == SleepMode.OFF) {
                            vm.cancelSleep()
                            showHint("已关闭定时")
                        } else if (mode == SleepMode.EPISODES) {
                            vm.setSleep(SleepMode.EPISODES, value, SleepAction.PAUSE)
                            if (value == 1) showHint("本集播完后暂停")
                        } else {
                            vm.setSleep(SleepMode.MINUTES, value, SleepAction.PAUSE)
                        }
                        poke()
                    },
                    onEnterPip = {
                        sheet = PlayerSheet.NONE
                        if (!pip.enter()) showHint("系统暂不支持小窗播放")
                        poke()
                    },
                    onEnterFullscreen = {
                        sheet = PlayerSheet.NONE
                        enterLandscape()
                    },
                    onOpenSpeed = {
                        sheet = PlayerSheet.SPEED
                    },
                    onOpenQuality = {
                        sheet = PlayerSheet.QUALITY
                    },
                    onOpenDanmakuSettings = {
                        sheet = PlayerSheet.DANMAKU
                    },
                    onDismiss = {
                        sheet = PlayerSheet.NONE
                        poke()
                    },
                )
                PlayerSheet.DANMAKU -> DanmakuQuickSheet(
                    session = session,
                    onDismiss = {
                        sheet = PlayerSheet.NONE
                        poke()
                    },
                )
                else -> Unit
            }
        }

        // ── 本集评论面板（第二层本地挂载）─────────────────────────────────
        // 盖在播放器、控制层、其它面板之上；数据直读 session，切集时 Sheet 内部
        // 通过 watchCurrentEpisode 实时跟随，标题与列表原地刷新。
        if (commentsOpen) {
            MobileCommentsSheet(
                vm = vm,
                series = session.series,
                episodeId = session.currentEpisodeId,
                episodeNumber = session.index + 1,
                initialTotal = commentTotal.coerceAtLeast(0),
                signedIn = appState.account.signedIn,
                onRequestLogin = { vm.requireLogin("登录账号后可发表评论。") },
                onTotalChanged = { commentTotal = it },
                watchCurrentEpisode = { session.currentEpisodeId to (session.index + 1) },
                onDismiss = {
                    CrashReporter.log("COMMENT", "第二层 评论面板关闭 series=${session.series.id}")
                    commentsOpen = false
                },
            )
        }

        // ── 一起看中退出播放页的确认弹窗 ──────────────────────────────────
        if (exitPartyConfirm) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable { exitPartyConfirm = false }
                    .padding(horizontal = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MobileColors.Card)
                        .border(1.dp, MobileColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                        .clickable { }
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.Group, null, tint = MobileColors.Accent, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在与电视一起看", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "退出播放会同时结束双方一起看，电视端也会同步退出。确定退出吗？",
                        color = MobileColors.Muted,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(50))
                                .background(MobileColors.CanvasDeep)
                                .border(1.dp, MobileColors.Line, RoundedCornerShape(50))
                                .clickable { exitPartyConfirm = false }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("继续一起看", color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(50))
                                .background(MobileColors.Accent)
                                .clickable {
                                    exitPartyConfirm = false
                                    onBack()
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("退出并结束", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // ── 一起看中「发弹幕到电视」输入浮层 ───────────────────────────────
        if (lanDanmakuOpen) {
            LanDanmakuComposer(
                text = lanDanmakuText,
                onTextChange = { lanDanmakuText = it.take(80) },
                repeatText = lanDanmakuRepeat,
                onRepeatChange = { lanDanmakuRepeat = it.filter { c -> c.isDigit() }.take(3).ifEmpty { "1" } },
                onSend = {
                    val repeat = lanDanmakuRepeat.toIntOrNull()
                        ?.let { com.hongguotv.core.LanModels.danmakuRepeat(it) } ?: 1
                    vm.lan.sendDanmaku(
                        text = lanDanmakuText,
                        position = com.hongguotv.nativeapp.LanPrefs.danmakuPosition,
                        repeat = repeat,
                    )
                    lanDanmakuText = ""
                    lanDanmakuOpen = false
                    showHint("已发弹幕到电视")
                    poke()
                },
                onDismiss = { lanDanmakuOpen = false; poke() },
            )
        }
    }
}

/** 一起看中发弹幕到电视的一行式输入浮层：[弹幕内容] × [1–999] [发送]。 */
@Composable
private fun LanDanmakuComposer(
    text: String,
    onTextChange: (String) -> Unit,
    repeatText: String,
    onRepeatChange: (String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(onClick = onDismiss)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MobileColors.Card)
                .border(1.dp, MobileColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                .clickable { }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.Send, null, tint = MobileColors.Gold, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("发弹幕到电视", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    "字号/颜色/位置随电视端设置",
                    color = MobileColors.Subtle,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (text.isEmpty()) {
                        Text("发条弹幕到电视", color = MobileColors.Subtle, fontSize = 12.sp)
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        singleLine = true,
                        textStyle = TextStyle(color = MobileColors.Ink, fontSize = 13.sp),
                        cursorBrush = SolidColor(MobileColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text("×", color = MobileColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .width(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicTextField(
                        value = repeatText,
                        onValueChange = onRepeatChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(color = MobileColors.Ink, fontSize = 13.sp, textAlign = TextAlign.Center),
                        cursorBrush = SolidColor(MobileColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (text.isNotBlank()) MobileColors.Accent else MobileColors.CanvasDeep)
                        .clickable(enabled = text.isNotBlank(), onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "发送弹幕",
                        tint = if (text.isNotBlank()) Color.White else MobileColors.Subtle,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 工具函数
// ─────────────────────────────────────────────────────────────────────────────

private fun buildMobilePlayerView(ctx: Context, session: PlayerSession, slot: Int): PlayerView {
    val view = android.view.View.inflate(ctx, R.layout.player_view_texture, null) as PlayerView
    return view.apply {
        useController = false
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)?.setAspectRatio(9f / 16f)
        session.attachPlayerView(this, slot)
        post {
            if (isAttachedToWindow) {
                resizeMode = session.frameResizeMode
                requestLayout()
            }
        }
    }
}

private fun applyScrub(
    session: PlayerSession,
    startPos: Long,
    fraction: Float,
    onTarget: (Long, Long) -> Unit,
) {
    val duration = session.duration
    if (duration <= 0L) return
    val span = duration.coerceAtMost(SEEK_DRAG_SPAN_MS)
    val target = (startPos + (span * fraction.toDouble()).toLong()).coerceIn(0L, (duration - 500L).coerceAtLeast(0L))
    val delta = target - startPos
    onTarget(target, delta)
    session.seekTo(target)
}

private fun startBrightnessOrVolumeDelta(
    totalDy: Float,
    height: Float,
    startBrightness: Float,
    startVolume: Int,
    startVolumeMax: Int,
    control: Int,
    brightness: (Float) -> Unit,
    volume: (Int) -> Unit,
): Float {
    // 上滑增大、下滑减小；整块屏幕高度对应 100% 变化，手感跟手。
    val delta = (-totalDy / (height * 0.72f)).coerceIn(-1f, 1f)
    return if (control == 1) {
        val level = (startBrightness + delta).coerceIn(0.02f, 1f)
        brightness(level)
        level
    } else {
        val level = (startVolume + delta * startVolumeMax).toInt().coerceIn(0, startVolumeMax)
        volume(level)
        if (startVolumeMax > 0) level.toFloat() / startVolumeMax else 0f
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 视频层 + 控制层组件
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PortraitPlayerControls(
    session: PlayerSession,
    tvConnected: Boolean,
    onHandoffToTv: () -> Unit,
    watchParty: Boolean,
    partyPendingApproval: Boolean,
    onToggleWatchParty: () -> Unit,
    onOpenLanDanmaku: () -> Unit,
    isFavorite: Boolean,
    favoriteCountText: String?,
    commentCountText: String?,
    sleepBadge: String?,
    backgroundPlayback: Boolean,
    scrubFraction: Float,
    onScrubFraction: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenQuality: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenComments: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenMore: () -> Unit,
    onSleepBadge: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onBack: () -> Unit,
    onPoke: () -> Unit,
) {
    // 注意：控制层被 AnimatedVisibility 包裹，其内容不是 Box 的直接子节点，
    // 所以必须在这里自己建一个全屏 Box，内部的 align 才能正确贴边定位。
    // 用 BoxWithConstraints 是为了按容器与视频实际画面高度计算「全屏观看」的落点。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // ── 顶部渐变 ─────────────────────────────────────────────────────
        Box(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0x80000000), Color.Transparent))),
        )

        // ── 顶栏：返回 + 第 N 集 + 睡眠/后台徽章 + 更多 ────────────────────
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = 8.dp, top = 4.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerTopIconButton(Icons.Rounded.ChevronLeft, "返回", onBack, size = 40.dp, iconSize = 32.dp)
            Text(
                "第 ${session.index + 1} 集",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (sleepBadge != null) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x73000000))
                        .border(1.dp, MobileColors.Gold.copy(alpha = 0.42f), RoundedCornerShape(50))
                        .clickable(onClick = onSleepBadge)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Bedtime, null, tint = MobileColors.Gold, modifier = Modifier.size(12.dp))
                    Text(sleepBadge, color = MobileColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            if (tvConnected) {
                PlayerTvHandoffButton(onHandoffToTv)
                Spacer(Modifier.width(6.dp))
                PlayerWatchPartyButton(watchParty, partyPendingApproval, onToggleWatchParty)
                Spacer(Modifier.width(6.dp))
                if (watchParty) {
                    PlayerLanDanmakuButton(onOpenLanDanmaku)
                    Spacer(Modifier.width(6.dp))
                }
            }
            if (backgroundPlayback) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Accent.copy(alpha = 0.20f))
                        .border(1.dp, MobileColors.Accent.copy(alpha = 0.42f), CircleShape)
                        .clickable(onClick = onOpenMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Headphones, null, tint = MobileColors.Accent, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
            }
            PlayerTopIconButton(Icons.Rounded.MoreHoriz, "更多设置", onOpenMore, size = 40.dp, iconSize = 26.dp)
        }

        // 横向视频时「全屏观看」入口：贴在画面下沿居中（与参考端 fullScreenButtonTop 一致）
        if (session.videoWidth > session.videoHeight && session.videoWidth > 0) {
            val containerW = maxWidth.value
            val containerH = maxHeight.value
            // 画面按 Fit 居中绘制时的高度：宽度适配优先，高度不超过容器。
            val pictureH = minOf(
                containerH,
                containerW * session.videoHeight.toFloat() / session.videoWidth.toFloat(),
            )
            val rawTop = (containerH + pictureH) / 2f + 14f
            // 铺满/拉伸模式画面覆盖整个容器，按钮会落在画面上；同时限制不让它压到底部信息条。
            val overPicture = rawTop > containerH || session.frameMode != VideoFrameMode.FIT
            val topDp = rawTop.coerceAtMost((containerH - 150f).coerceAtLeast(120f))
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topDp.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (overPicture) Color.Black.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.09f),
                    )
                    .clickable(onClick = onEnterFullscreen)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Rounded.Fullscreen, null, tint = Color.White, modifier = Modifier.size(14.dp))
                Text("全屏观看", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // ── 右侧操作栏：收藏 + 本集评论（随控制栏一起显隐，与第一层一致）──
        // 回到控制层内：用户要的是「不常驻、跟控制栏一起显隐」。此前提到常驻层导致
        // 一直显示；放在这里点击时由 clickable 消费 down，手势层 requireUnconsumed 拿不到，
        // 评论能正常打开。位置抬到底部操作条之上，避免被剧名/进度条遮挡。
        // 底边基准对齐第一层：第一层已删除点赞，只剩收藏/评论两项，整体贴着
        // 底边基准 66dp+底栏59dp=125dp（评论在下、收藏在上）。第二层同为两项，
        // 用同一基准 125dp，两层收藏、评论即落在屏幕同一高度。
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 10.dp, bottom = 125.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            PlayerRailAction(
                icon = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                label = if (isFavorite) "已收藏" else "收藏",
                countText = favoriteCountText,
                active = isFavorite,
                onClick = onToggleFavorite,
            )
            PlayerRailAction(
                icon = Icons.Rounded.ChatBubbleOutline,
                label = "评论",
                countText = commentCountText,
                iconSize = 30.dp,
                onClick = {
                    CrashReporter.log("COMMENT", "竖屏评论按钮 onClick")
                    onOpenComments()
                },
            )
        }

        // ── 底部：剧名 + 细进度条 + 深色操作条 ────────────────────────────
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xB8000000), Color(0xE6000000)),
                        ),
                    )
                    .padding(top = 22.dp),
            ) {
                Row(
                    Modifier
                        .padding(start = 16.dp, end = 72.dp)
                        .heightIn(min = 36.dp)
                        .clickable(onClick = onOpenDetail),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        session.series.title,
                        modifier = Modifier.weight(1f, fill = false),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.height(2.dp))
                ThinPlayerSeekBar(
                    position = session.position,
                    duration = session.duration,
                    buffered = session.player?.bufferedPosition ?: 0L,
                    dragFraction = scrubFraction,
                    onDragFraction = onScrubFraction,
                    onSeek = { session.seekTo(it) },
                    onInteraction = onPoke,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xF20E0E11))
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // 选集胶囊：宽度占满剩余空间，文字与图标整体居中，保留原始字号/高度/配色。
                BoxWithConstraints(Modifier.weight(1f)) {
                    val chapterWidth = maxWidth
                    val shortLabel = chapterWidth < 108.dp
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0x1AFFFFFF))
                            .clickable(onClick = onOpenEpisodes)
                            .padding(horizontal = if (shortLabel) 6.dp else 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            if (shortLabel) 4.dp else 6.dp,
                            Alignment.CenterHorizontally,
                        ),
                    ) {
                        if (chapterWidth >= 66.dp) {
                            Icon(
                                Icons.AutoMirrored.Rounded.FormatListBulleted,
                                null,
                                tint = PlayerSheetAccent,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            if (shortLabel) "选集" else "选集 ${session.index + 1}/${session.episodes.size}",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        if (chapterWidth >= 78.dp) {
                            Icon(
                                Icons.Rounded.ExpandLess,
                                null,
                                tint = Color.White.copy(alpha = 0.62f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                PlayerQuickIcon(
                    icon = if (session.danmakuEnabled) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                    description = if (session.danmakuEnabled) "关闭弹幕" else "开启弹幕",
                    tint = if (session.danmakuEnabled) MobileColors.AccentBright else Color.White,
                    onClick = onToggleDanmaku,
                )
                PlayerQuickText(
                    label = session.qualityLabel.ifBlank { "清晰度" }.uppercase(),
                    description = "清晰度",
                    onClick = onOpenQuality,
                    minWidth = 58.dp,
                )
                PlayerQuickText(
                    label = "倍速 ${PlaybackSpeed.label(session.speed)}",
                    description = "播放速度",
                    onClick = onOpenSpeed,
                    minWidth = 64.dp,
                )
            }
        }
    }
}

@Composable
private fun LandscapePlayerControls(
    session: PlayerSession,
    tvConnected: Boolean,
    onHandoffToTv: () -> Unit,
    watchParty: Boolean,
    partyPendingApproval: Boolean,
    onToggleWatchParty: () -> Unit,
    onOpenLanDanmaku: () -> Unit,
    isFavorite: Boolean,
    scrubFraction: Float,
    onScrubFraction: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenQuality: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenComments: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenMore: () -> Unit,
    onExitFullscreen: () -> Unit,
    onBack: () -> Unit,
    onPoke: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // 顶部渐变
        Box(
            Modifier
                .fillMaxWidth()
                .height(108.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0x7A000000), Color.Transparent))),
        )

        // ── 顶栏：返回 + 剧名 + 第 N 集 / 共 M 集 + 收藏 + 选集 + 更多 ──────
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = 8.dp, top = 2.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerTopIconButton(Icons.Rounded.ChevronLeft, "返回", onBack, size = 44.dp, iconSize = 34.dp)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f, fill = false)
                        .heightIn(min = 44.dp)
                        .clickable(onClick = onOpenDetail),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        session.series.title,
                        modifier = Modifier.weight(1f, fill = false),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "第 ${session.index + 1} 集 / 共 ${session.episodes.size} 集",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (tvConnected) {
                PlayerTvHandoffButton(onHandoffToTv)
                Spacer(Modifier.width(6.dp))
                PlayerWatchPartyButton(watchParty, partyPendingApproval, onToggleWatchParty)
                Spacer(Modifier.width(6.dp))
                if (watchParty) {
                    PlayerLanDanmakuButton(onOpenLanDanmaku)
                    Spacer(Modifier.width(6.dp))
                }
            }
            PlayerTopIconButton(
                icon = Icons.Rounded.ChatBubbleOutline,
                description = "评论",
                onClick = {
                    CrashReporter.log("COMMENT", "横屏评论按钮 onClick")
                    onOpenComments()
                },
                size = 40.dp,
                iconSize = 22.dp,
            )
            PlayerTopIconButton(
                icon = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                description = if (isFavorite) "取消收藏" else "收藏",
                onClick = onToggleFavorite,
                size = 40.dp,
                iconSize = 24.dp,
                tint = if (isFavorite) MobileColors.Gold else Color.White,
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenEpisodes)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("选集", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White, modifier = Modifier.size(21.dp))
            }
            PlayerTopIconButton(Icons.Rounded.MoreHoriz, "更多设置", onOpenMore, size = 40.dp, iconSize = 24.dp)
        }

        // ── 底栏：进度条 + 时间 + 播控 + 快捷项 + 退出全屏 ──────────────────
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xBD000000)))),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 9.dp, end = 14.dp, top = 24.dp, bottom = 4.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val shownPos = if (scrubFraction >= 0f && session.duration > 0) {
                        (session.duration * scrubFraction).toLong()
                    } else {
                        session.position
                    }
                    Text(
                        ProgressText.clock(shownPos),
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                    PlayerSeekBar(
                        position = session.position,
                        duration = session.duration,
                        buffered = session.player?.bufferedPosition ?: 0L,
                        dragFraction = scrubFraction,
                        onDragFraction = onScrubFraction,
                        onSeek = { session.seekTo(it) },
                        onInteraction = onPoke,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    )
                    Text(
                        if (session.duration > 0) ProgressText.clock(session.duration) else "--:--",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val hasPrev = session.index > 0
                    PlayerIconButton(
                        icon = Icons.Rounded.SkipPrevious,
                        contentDescription = "上一集",
                        size = 44.dp,
                        tint = if (hasPrev) Color.White else Color.White.copy(alpha = 0.35f),
                        onClick = { if (hasPrev) onPrevious() },
                    )
                    PlayerIconButton(
                        icon = if (session.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (session.playing) "暂停" else "播放",
                        size = 44.dp,
                        onClick = onTogglePlay,
                    )
                    val hasNext = session.index < session.episodes.lastIndex
                    PlayerIconButton(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = "下一集",
                        size = 44.dp,
                        tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                        onClick = { if (hasNext) onNext() },
                    )
                    Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PlayerQuickIcon(
                            icon = if (session.danmakuEnabled) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                            description = if (session.danmakuEnabled) "关闭弹幕" else "开启弹幕",
                            tint = if (session.danmakuEnabled) MobileColors.AccentBright else Color.White,
                            onClick = onToggleDanmaku,
                        )
                        PlayerQuickText(
                            label = session.qualityLabel.ifBlank { "清晰度" }.uppercase(),
                            description = "清晰度",
                            onClick = onOpenQuality,
                            minWidth = 62.dp,
                        )
                        PlayerQuickText(
                            label = "倍速 ${PlaybackSpeed.label(session.speed)}",
                            description = "播放速度",
                            onClick = onOpenSpeed,
                            minWidth = 88.dp,
                        )
                    }
                    PlayerIconButton(
                        icon = Icons.Rounded.FullscreenExit,
                        contentDescription = "退出全屏",
                        size = 44.dp,
                        onClick = onExitFullscreen,
                    )
                }
            }
        }
    }
}

/** 已连接电视时出现在竖屏/横屏顶栏的「接力到电视」入口；未连接时完全不显示。 */
@Composable
private fun PlayerTvHandoffButton(onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MobileColors.Accent.copy(alpha = 0.22f))
            .border(1.dp, MobileColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Rounded.CastConnected,
            contentDescription = "接力到电视",
            tint = MobileColors.Accent,
            modifier = Modifier.size(15.dp),
        )
        Text(
            "接力",
            color = MobileColors.Accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 已连接电视时与「接力」并列的「一起看」入口；三态：邀请 / 取消邀请 / 退出一起看。 */
@Composable
private fun PlayerWatchPartyButton(
    watchParty: Boolean,
    partyPendingApproval: Boolean,
    onClick: () -> Unit,
) {
    val active = watchParty || partyPendingApproval
    val label = when {
        partyPendingApproval -> "取消邀请"
        watchParty -> "退出一起看"
        else -> "一起看"
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (watchParty) MobileColors.Accent
                else if (partyPendingApproval) MobileColors.Accent.copy(alpha = 0.22f)
                else Color(0x73000000),
            )
            .border(
                1.dp,
                if (active) MobileColors.Accent.copy(alpha = 0.65f)
                else MobileColors.Gold.copy(alpha = 0.42f),
                RoundedCornerShape(50),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Rounded.Group,
            contentDescription = label,
            tint = if (watchParty) Color.White else if (active) MobileColors.Accent else MobileColors.Gold,
            modifier = Modifier.size(15.dp),
        )
        Text(
            label,
            color = if (watchParty) Color.White else if (active) MobileColors.Accent else Color.White,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 一起看进行中出现在顶栏的「发弹幕到电视」入口。 */
@Composable
private fun PlayerLanDanmakuButton(onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x73000000))
            .border(1.dp, MobileColors.Gold.copy(alpha = 0.42f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.Send,
            contentDescription = "发弹幕到电视",
            tint = MobileColors.Gold,
            modifier = Modifier.size(15.dp),
        )
        Text(
            "弹幕",
            color = Color.White,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlayerTopIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    iconSize: androidx.compose.ui.unit.Dp = 26.dp,
    tint: Color = Color.White,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun PlayerRailAction(
    icon: ImageVector,
    label: String,
    countText: String? = null,
    active: Boolean = false,
    iconSize: Dp = 34.dp,
    onClick: () -> Unit,
) {
    // 与第一层 ImmersiveRailAction 完全同款：纯白实心图标 34dp + 数字 12sp，
    // 无深色圆形背景、无「收藏/评论」文字标签；label 仅作无障碍描述。
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Icon(
            icon,
            label,
            tint = if (active) Color(0xFFFF7A5C) else Color.White,
            modifier = Modifier.size(iconSize),
        )
        if (!countText.isNullOrBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                countText,
                fontSize = 12.sp,
                color = if (active) Color(0xFFFFB79F) else Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerQuickIcon(
    icon: ImageVector,
    description: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .height(38.dp)
            .widthIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x14FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PlayerQuickText(
    label: String,
    description: String,
    onClick: () -> Unit,
    minWidth: androidx.compose.ui.unit.Dp = 60.dp,
) {
    Box(
        Modifier
            .height(38.dp)
            .widthIn(min = minWidth)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x14FFFFFF))
            .clickable(onClickLabel = description, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ThinPlayerSeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    dragFraction: Float,
    onDragFraction: (Float) -> Unit,
    onSeek: (Long) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDuration = duration.coerceAtLeast(1L)
    val playingFraction = if (duration > 0) (position.toFloat() / safeDuration).coerceIn(0f, 1f) else 0f
    val fraction = if (dragFraction >= 0f) dragFraction else playingFraction
    val bufferedFraction = if (duration > 0) (buffered.toFloat() / safeDuration).coerceIn(0f, 1f) else 0f
    val dragging = dragFraction >= 0f
    var barWidth by remember { mutableIntStateOf(0) }
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onSizeChanged { barWidth = it.width }
            .pointerInput(barWidth, duration) {
                if (barWidth <= 0 || duration <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    onInteraction()
                    var target = (down.position.x / barWidth).coerceIn(0f, 1f)
                    onDragFraction(target)
                    onSeek((safeDuration * target).toLong())
                    var active = true
                    while (active) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            active = false
                        } else {
                            target = (change.position.x / barWidth).coerceIn(0f, 1f)
                            onDragFraction(target)
                            onSeek((safeDuration * target).toLong())
                            change.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackHeight = if (dragging) 4.dp else 2.5.dp
        Box(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x40FFFFFF)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(bufferedFraction)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x59FFFFFF)),
            )
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(FeedProgressPlayed),
            )
        }
        if (dragging) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(14.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
    }
}

@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    filled: Boolean = false,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (filled) Color(0x4D000000) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.6f))
    }
}

@Composable
private fun PlayerPillButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (primary) Color.White else Color(0xD9FFFFFF),
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (primary) MobileColors.Accent else Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
private fun PlayerSeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    dragFraction: Float,
    onDragFraction: (Float) -> Unit,
    onSeek: (Long) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDuration = duration.coerceAtLeast(1L)
    val playingFraction = (position.toFloat() / safeDuration).coerceIn(0f, 1f)
    val fraction = if (dragFraction >= 0f) dragFraction else playingFraction
    val bufferedFraction = (buffered.toFloat() / safeDuration).coerceIn(0f, 1f)
    var barWidth by remember { mutableIntStateOf(0) }
    Box(
        modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { barWidth = it.width }
            .pointerInput(barWidth, duration) {
                if (barWidth <= 0 || duration <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 抢占这次按下：避免进度条拖动同时被全屏手势层识别成切集/亮度音量滑动。
                    down.consume()
                    onInteraction()
                    var targetFraction = (down.position.x / barWidth).coerceIn(0f, 1f)
                    onDragFraction(targetFraction)
                    onSeek((safeDuration * targetFraction).toLong())
                    var active = true
                    while (active) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            active = false
                        } else {
                            targetFraction = (change.position.x / barWidth).coerceIn(0f, 1f)
                            onDragFraction(targetFraction)
                            onSeek((safeDuration * targetFraction).toLong())
                            change.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // 轨道
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (dragFraction >= 0f) 5.dp else 3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x33FFFFFF)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(bufferedFraction)
                    .height(if (dragFraction >= 0f) 5.dp else 3.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x40FFFFFF)),
            )
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(if (dragFraction >= 0f) 5.dp else 3.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(FeedProgressPlayed),
            )
        }
        // 拖动手柄
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(16.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .size(if (dragFraction >= 0f) 14.dp else 9.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 底部面板内容
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PlayerMoreSheet(
    session: PlayerSession,
    snapshot: SettingsSnapshot,
    sleepState: SleepTimerUiState,
    startWithTimer: Boolean,
    backgroundPlayback: Boolean,
    portraitImmersive: Boolean,
    pipSupported: Boolean,
    onPickFrameMode: (VideoFrameMode) -> Unit,
    onPickQuality: (Int) -> Unit,
    onPickSpeed: (Float) -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onToggleAutoNext: (Boolean) -> Unit,
    onToggleImmersive: (Boolean) -> Unit,
    onSetSleep: (SleepMode, Int) -> Unit,
    onEnterPip: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenDanmakuSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var timerOpen by remember { mutableStateOf(startWithTimer) }
    val summary = buildString {
        append(session.qualityLabel.ifBlank { "自动" })
        append(" · ")
        append(PlaybackSpeed.label(session.speed))
        if (sleepState.active) append(" · 定时")
        if (backgroundPlayback) append(" · 后台")
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (timerOpen) {
            SleepTimerPanel(
                sleepState = sleepState,
                onSetSleep = onSetSleep,
                onCancelSleep = {
                    onSetSleep(SleepMode.OFF, 0)
                    timerOpen = false
                },
                onBack = { timerOpen = false },
            )
            return@Column
        }

        // 头部：标题 + 当前状态胶囊 + 关闭
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("更多设置", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x14FFFFFF))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(summary, color = Color(0xB0FFFFFF), fontSize = 11.sp, maxLines = 1)
                }
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0x1AFFFFFF))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, "关闭", tint = Color(0xC7FFFFFF), modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(12.dp))

        // 3×2 快捷开关（与参考端控制中心一致）
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreActionTile(
                icon = Icons.Rounded.Bedtime,
                label = sleepState.countdownText.ifBlank { sleepState.summaryText }.ifBlank { "定时关闭" },
                active = sleepState.active,
                modifier = Modifier.weight(1f),
                onClick = { timerOpen = true },
            )
            MoreActionTile(
                icon = Icons.Rounded.Headphones,
                label = if (backgroundPlayback) "后台已开" else "后台播放",
                active = backgroundPlayback,
                modifier = Modifier.weight(1f),
                onClick = { onToggleBackground(!backgroundPlayback) },
            )
            MoreActionTile(
                icon = Icons.Rounded.PictureInPicture,
                label = "小窗播放",
                active = false,
                enabled = pipSupported,
                modifier = Modifier.weight(1f),
                onClick = onEnterPip,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreActionTile(
                icon = Icons.Rounded.Tune,
                label = "弹幕设置",
                active = false,
                modifier = Modifier.weight(1f),
                onClick = onOpenDanmakuSettings,
            )
            MoreActionTile(
                icon = Icons.Rounded.Fullscreen,
                label = if (portraitImmersive) "退出沉浸" else "竖屏沉浸",
                active = portraitImmersive,
                modifier = Modifier.weight(1f),
                onClick = { onToggleImmersive(!portraitImmersive) },
            )
            MoreActionTile(
                icon = Icons.Rounded.Repeat,
                label = if (snapshot.autoNext) "自动连播" else "连播已关",
                active = snapshot.autoNext,
                modifier = Modifier.weight(1f),
                onClick = { onToggleAutoNext(!snapshot.autoNext) },
            )
        }
        Spacer(Modifier.height(12.dp))

        // 画面比例
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PlayerSheetCard)
                .border(1.dp, PlayerSheetBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("画面比例", color = Color(0xEBFFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Row(
                Modifier.weight(1f).moreSegmentTrack(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val currentMode = VideoFrameMode.fromStored(snapshot.frameMode)
                VideoFrameMode.entries.forEach { mode ->
                    MoreSegmentItem(
                        text = mode.label,
                        selected = mode == currentMode,
                        modifier = Modifier.weight(1f),
                    ) { onPickFrameMode(mode) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // 清晰度
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PlayerSheetCard)
                .border(1.dp, PlayerSheetBorder, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("清晰度", color = Color(0xEBFFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    session.qualityLabel.ifBlank { "智能匹配当前网络" },
                    color = Color(0x80FFFFFF),
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PlaybackQuality.options.forEach { q ->
                    val selected = q == session.quality
                    val text = if (q == PlaybackQuality.AUTO_HIGH) "自动" else "${q}P"
                    Box(
                        Modifier
                            .height(32.dp)
                            .widthIn(min = 54.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .then(
                                if (selected) Modifier.background(
                                    Brush.linearGradient(listOf(PlayerSheetAccent, PlayerSheetAccentDeep)),
                                ) else Modifier.background(PlayerSheetTrack)
                            )
                            .clickable { onPickQuality(q) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text,
                            color = if (selected) Color.White else Color(0xB8FFFFFF),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // 播放倍速
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PlayerSheetCard)
                .border(1.dp, PlayerSheetBorder, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("播放倍速", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    PlaybackSpeed.label(session.speed),
                    color = PlayerSheetAccent,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onOpenSpeed),
                )
            }
            Row(Modifier.fillMaxWidth().moreSegmentTrack(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                    MoreSegmentItem(
                        text = PlaybackSpeed.label(speed),
                        selected = session.speed == speed,
                        modifier = Modifier.weight(1f),
                    ) { onPickSpeed(speed) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "长按画面临时加速，松手恢复；下滑锁定倍速",
                    color = Color(0x99FFFFFF),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "更多倍速",
                    color = Color(0xBFFFFFFF),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenSpeed)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun SleepTimerPanel(
    sleepState: SleepTimerUiState,
    onSetSleep: (SleepMode, Int) -> Unit,
    onCancelSleep: () -> Unit,
    onBack: () -> Unit,
) {
    val activeMinutes = sleepState.active && sleepState.mode == SleepMode.MINUTES
    val activeEpisodes = sleepState.active && sleepState.mode == SleepMode.EPISODES
    var mode by remember { mutableStateOf(if (activeEpisodes) SleepMode.EPISODES else SleepMode.MINUTES) }
    var minuteInput by remember { mutableStateOf(if (activeMinutes) sleepState.value.toString() else "") }
    var episodeInput by remember { mutableStateOf(if (activeEpisodes) sleepState.value.toString() else "") }
    val input = if (mode == SleepMode.MINUTES) minuteInput else episodeInput
    val value = input.toIntOrNull()
    val valid = value != null && value in 1..999
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ChevronLeft, "返回", tint = Color(0xD1FFFFFF), modifier = Modifier.size(20.dp))
                Text("返回", color = Color(0xD1FFFFFF), fontSize = 13.sp)
            }
            Text("定时关闭", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(44.dp))
        }
        Spacer(Modifier.height(8.dp))

        if (sleepState.active) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PlayerSheetAccent.copy(alpha = 0.14f))
                    .border(1.dp, PlayerSheetAccent.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Bedtime, null, tint = PlayerSheetAccent, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    // 面板里实时剩余全程可见（分钟逐秒、集数逐集），下面是完整动作描述。
                    Text(
                        sleepState.remainingText.ifBlank { sleepState.countdownText }.ifBlank { sleepState.summaryText },
                        color = PlayerSheetAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (sleepState.remainingText.isNotBlank() || sleepState.countdownText.isNotBlank()) {
                        Text(sleepState.summaryText, color = Color(0xA6FFFFFF), fontSize = 11.sp)
                    }
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0x14FFFFFF))
                        .clickable(onClick = onCancelSleep)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("关闭定时", color = Color(0xE6FFFFFF), fontSize = 11.5.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .moreSegmentTrack(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MoreSegmentItem("分钟", mode == SleepMode.MINUTES, Modifier.weight(1f)) { mode = SleepMode.MINUTES }
            MoreSegmentItem("集数", mode == SleepMode.EPISODES, Modifier.weight(1f)) { mode = SleepMode.EPISODES }
        }
        Spacer(Modifier.height(12.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PlayerSheetCard)
                .border(1.dp, PlayerSheetBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (input.isEmpty()) {
                    Text(
                        if (mode == SleepMode.MINUTES) "输入分钟后自动暂停" else "输入播完后自动暂停的集数",
                        color = Color(0x66FFFFFF),
                        fontSize = 14.sp,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(3)
                        if (mode == SleepMode.MINUTES) minuteInput = digits else episodeInput = digits
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    cursorBrush = SolidColor(PlayerSheetAccent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (mode == SleepMode.MINUTES) "分钟" else "集",
                color = Color(0xB3FFFFFF),
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (mode == SleepMode.MINUTES) "可输入 1 – 999 分钟" else "可输入 1 – 999 集，当前集算 1 集",
            color = Color(0x7AFFFFFF),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(16.dp))

        val unchanged = if (value == null) false else {
            (mode == SleepMode.MINUTES && activeMinutes && sleepState.value == value) ||
                (mode == SleepMode.EPISODES && activeEpisodes && sleepState.value == value)
        }
        val actionText = when {
            !valid -> "请输入 1 – 999"
            mode == SleepMode.MINUTES -> "${formatSleepDuration(value)}后自动暂停"
            value == 1 -> "本集播完后自动暂停"
            else -> "再播 $value 集后自动暂停"
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (valid) Brush.linearGradient(listOf(PlayerSheetAccent, PlayerSheetAccentDeep))
                    else Brush.linearGradient(listOf(Color(0x26FFFFFF), Color(0x26FFFFFF)))
                )
                .clickable(enabled = valid) {
                    onSetSleep(mode, value!!)
                    onBack()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (if (unchanged) "更新定时 · " else "开启定时 · ") + actionText,
                color = if (valid) Color.White else Color(0x80FFFFFF),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "到时或播完指定集数后自动暂停并保存当前进度；若开启了「后台播放」会同步停止音频。",
            color = Color(0x7AFFFFFF),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(18.dp))
    }
}

private fun formatSleepDuration(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h <= 0 -> "$minutes 分钟"
        m == 0 -> "$h 小时"
        else -> "$h 小时 $m 分钟"
    }
}

@Composable
private fun MoreActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showDot: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (active) PlayerSheetAccent.copy(alpha = 0.20f) else Color(0x0FFFFFFF)
    val border = if (active) PlayerSheetAccent.copy(alpha = 0.42f) else PlayerSheetBorder
    val fg = when {
        !enabled -> Color(0x59FFFFFF)
        active -> PlayerSheetAccent
        else -> Color(0xE0FFFFFF)
    }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
            Text(
                label,
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showDot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(PlayerSheetAccent),
            )
        }
    }
}

private fun Modifier.moreSegmentTrack(): Modifier = this
    .clip(RoundedCornerShape(12.dp))
    .background(PlayerSheetTrack)
    .border(1.dp, Color(0x0DFFFFFF), RoundedCornerShape(12.dp))
    .padding(4.dp)

@Composable
private fun MoreSegmentItem(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .then(
                if (selected) Modifier.background(Brush.linearGradient(listOf(PlayerSheetAccent, PlayerSheetAccentDeep)))
                else Modifier
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) Color.White else Color(0xB8FFFFFF),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun DanmakuQuickSheet(
    session: PlayerSession,
    onDismiss: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("弹幕设置", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color(0x14FFFFFF))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, "关闭", tint = Color(0xB8FFFFFF), modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("调整即时生效，作用于当前画面", color = Color(0x8FFFFFFF), fontSize = 11.sp)

        // 字号
        Spacer(Modifier.height(14.dp))
        Text("字号 · ${DanmakuPrefs.fontLabel(session.danmakuFont)}", color = Color(0xB8FFFFFF), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().moreSegmentTrack()) {
            DanmakuPrefs.FONT_LABELS.forEachIndexed { index, label ->
                MoreSegmentItem(label, session.danmakuFont == index, Modifier.weight(1f)) {
                    session.changeDanmakuFont(index)
                }
            }
        }

        // 速度
        Spacer(Modifier.height(14.dp))
        Text("速度 · ${DanmakuPrefs.speedLabel(session.danmakuSpeed)}", color = Color(0xB8FFFFFF), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().moreSegmentTrack()) {
            DanmakuPrefs.SPEED_LABELS.forEachIndexed { index, label ->
                MoreSegmentItem(label, session.danmakuSpeed == index, Modifier.weight(1f)) {
                    session.changeDanmakuSpeed(index)
                }
            }
        }

        // 不透明度
        Spacer(Modifier.height(14.dp))
        Text("不透明度 · ${session.danmakuOpacity}%", color = Color(0xB8FFFFFF), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        Slider(
            value = session.danmakuOpacity.toFloat(),
            onValueChange = { session.changeDanmakuOpacity(it.toInt()) },
            valueRange = DanmakuPrefs.OPACITY_MIN.toFloat()..DanmakuPrefs.OPACITY_MAX.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = PlayerSheetAccent,
                activeTrackColor = PlayerSheetAccent,
                inactiveTrackColor = PlayerSheetTrack,
            ),
        )

        // 行数
        Spacer(Modifier.height(8.dp))
        Text("同屏行数 · ${session.danmakuRows} 行", color = Color(0xB8FFFFFF), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().moreSegmentTrack()) {
            (DanmakuPrefs.ROWS_MIN..DanmakuPrefs.ROWS_MAX).forEach { rows ->
                MoreSegmentItem(rows.toString(), session.danmakuRows == rows, Modifier.weight(1f)) {
                    session.changeDanmakuRows(rows)
                }
            }
        }

        // 焦点弹幕开关（与设置页共用同一份偏好，即时生效）
        Spacer(Modifier.height(14.dp))
        Text("焦点弹幕", color = Color(0xB8FFFFFF), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().moreSegmentTrack()) {
            MoreSegmentItem("关闭", !session.danmakuFocus, Modifier.weight(1f)) {
                session.changeDanmakuFocus(false)
            }
            MoreSegmentItem("开启", session.danmakuFocus, Modifier.weight(1f)) {
                session.changeDanmakuFocus(true)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SpeedPickerSheet(current: Float, onPick: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("播放倍速", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(PlaybackSpeed.label(current), color = PlayerSheetAccent, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackSpeed.options.chunked(5).forEach { rowValues ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    rowValues.forEach { value ->
                        val selected = value == current
                        Box(
                            Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) Brush.linearGradient(listOf(PlayerSheetAccent, PlayerSheetAccentDeep))
                                    else Brush.linearGradient(listOf(PlayerSheetCard, PlayerSheetCard))
                                )
                                .border(1.dp, if (selected) PlayerSheetAccent else PlayerSheetBorder, RoundedCornerShape(12.dp))
                                .clickable { onPick(value) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                PlaybackSpeed.label(value),
                                color = if (selected) Color.White else Color(0xD9FFFFFF),
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                    repeat(5 - rowValues.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "提示：播放中长按画面可临时加速，松手恢复；下滑锁定倍速",
            color = Color(0x99FFFFFF),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun QualityPickerSheet(current: Int, currentLabel: String, onPick: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("清晰度", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            if (currentLabel.isNotBlank()) {
                Text("当前画质 $currentLabel", color = Color(0x99FFFFFF), fontSize = 11.5.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackQuality.options.forEach { value ->
                val selected = value == current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) PlayerSheetAccent.copy(alpha = 0.16f) else PlayerSheetCard)
                        .border(1.dp, if (selected) PlayerSheetAccent.copy(alpha = 0.5f) else PlayerSheetBorder, RoundedCornerShape(12.dp))
                        .clickable { onPick(value) }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        PlaybackQuality.label(value),
                        color = if (selected) PlayerSheetAccent else Color.White,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Icon(androidx.compose.material.icons.Icons.Rounded.Check, null, tint = PlayerSheetAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun ColumnScope.EpisodePickerSheet(
    session: PlayerSession,
    vm: AppViewModel,
    onPicked: () -> Unit,
) {
    // 打开面板时按需拉系列季列表；关闭时清掉预览季，下次打开回到当前播放季。
    LaunchedEffect(Unit) { session.loadSeasons() }
    DisposableEffect(Unit) { onDispose { session.clearPanelPreview() } }

    val previewEntry = session.panelEntry
    val isPreviewing = previewEntry != null
    val displayEpisodes = if (previewEntry != null && session.panelEpisodes.isNotEmpty()) {
        session.panelEpisodes
    } else {
        session.episodes
    }
    val playingIndex = if (isPreviewing) -1 else session.index
    val progress = if (isPreviewing) emptyMap() else session.episodeProgress
    val gridScope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val rangeCount = if (displayEpisodes.isEmpty()) 0 else (displayEpisodes.size + EPISODE_RANGE_SIZE - 1) / EPISODE_RANGE_SIZE
    val rangeTabs = rememberLazyListState(initialFirstVisibleItemIndex = (playingIndex.coerceAtLeast(0)) / EPISODE_RANGE_SIZE)
    var rangeTarget by remember(gridState, session.displaySeriesId) {
        mutableIntStateOf((playingIndex.coerceAtLeast(0) / EPISODE_RANGE_SIZE) * EPISODE_RANGE_SIZE)
    }
    // 连续滚动容器：段号由网格第一个可见项派生，滚到底或点段跳转都能一致高亮。
    val activeRange by remember(gridState, displayEpisodes.size, rangeTarget) {
        derivedStateOf {
            if (rangeCount <= 0) 0
            else {
                val first = gridState.firstVisibleItemIndex
                val anchor = when {
                    gridState.canScrollForward -> first
                    rangeTarget >= first -> rangeTarget
                    else -> displayEpisodes.lastIndex
                }
                (anchor / EPISODE_RANGE_SIZE).coerceIn(0, rangeCount - 1)
            }
        }
    }
    LaunchedEffect(activeRange) {
        val layout = rangeTabs.layoutInfo
        val visible = layout.visibleItemsInfo.any {
            it.index == activeRange && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset
        }
        if (!visible) rangeTabs.scrollToItem(activeRange)
    }
    // 打开面板或切季完成后，滚到当前集（预览季从第 1 集开始）所在段。
    LaunchedEffect(session.displaySeriesId, displayEpisodes.size, session.panelLoading) {
        if (!session.panelLoading && displayEpisodes.isNotEmpty()) {
            val anchor = if (!isPreviewing && playingIndex >= 0) playingIndex else 0
            val start = (anchor / EPISODE_RANGE_SIZE) * EPISODE_RANGE_SIZE
            rangeTarget = start
            gridState.scrollToItem(start)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .weight(1f)
            .padding(horizontal = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("选集", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            Text(
                buildString {
                    append("共 ${displayEpisodes.size} 集")
                    if (!isPreviewing) append(" · 当前第 ${session.index + 1} 集")
                    else previewEntry.let { append(" · ${it.label}") }
                },
                fontSize = 12.sp,
                color = Color(0x99FFFFFF),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(12.dp))

        // 其他季：与 TV 端口径一致，只列同系列可播季与可预约季（不显示「其他季」标题）
        if (session.seasons.size > 1) {
            if (isPreviewing) {
                Text("正在预览 ${previewEntry.label}", color = PlayerSheetAccent, fontSize = 11.5.sp, maxLines = 1)
                Spacer(Modifier.height(8.dp))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                session.seasons.forEach { entry ->
                    val current = entry.series.id == session.displaySeriesId
                    val reserved = entry.subscribed || vm.isReservedFor(entry.series.id)
                    val reservable = entry.reservable
                    val shape = RoundedCornerShape(50)
                    val label = when {
                        reservable -> entry.label + if (reserved) " · 取消预约" else " · 立即预约"
                        entry.upcoming -> entry.label + " · 待上线"
                        else -> entry.label
                    }
                    val canClick = reservable || (!entry.upcoming && !current)
                    val bg = when {
                        current -> PlayerSheetAccent
                        reservable -> PlayerSheetAccent.copy(alpha = if (reserved) 0.24f else 0.14f)
                        entry.upcoming -> Color(0x0FFFFFFF)
                        else -> Color(0x14FFFFFF)
                    }
                    val fg = when {
                        current -> Color.White
                        reservable -> PlayerSheetAccent
                        entry.upcoming -> Color(0x66FFFFFF)
                        else -> Color(0xD9FFFFFF)
                    }
                    Box(
                        Modifier
                            .clip(shape)
                            .background(bg)
                            .border(
                                1.dp,
                                when {
                                    current -> PlayerSheetAccent
                                    reservable -> PlayerSheetAccent.copy(alpha = 0.6f)
                                    else -> Color(0x1FFFFFFF)
                                },
                                shape,
                            )
                            .clickable(enabled = canClick) {
                                if (reservable) {
                                    vm.toggleSeasonReserve(entry)
                                } else {
                                    session.previewSeason(entry)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            label,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = if (current || reservable) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // 区间条：横向可滚动，不再挤压换行；与连续网格双向联动
        if (displayEpisodes.size > EPISODE_RANGE_SIZE) {
            LazyRow(
                Modifier.fillMaxWidth(),
                state = rangeTabs,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rangeCount) { range ->
                    val start = range * EPISODE_RANGE_SIZE
                    val end = minOf(start + EPISODE_RANGE_SIZE - 1, displayEpisodes.lastIndex)
                    val active = range == activeRange
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) PlayerSheetAccent else Color.Transparent)
                            .clickable {
                                val target = start
                                rangeTarget = target
                                gridScope.launch { gridState.animateScrollToItem(target) }
                            }
                            .heightIn(min = 36.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${start + 1}-${end + 1}",
                            color = if (active) Color.White else Color(0xBFFFFFFF),
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (session.panelLoading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(color = PlayerSheetAccent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                state = gridState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
            ) {
                itemsIndexed(displayEpisodes) { index, _ ->
                    val playing = index == playingIndex
                    val ratio = progress[index] ?: 0f
                    Box(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (playing) PlayerSheetAccent else Color(0x14FFFFFF))
                            .clickable {
                                // 双保险：一起看期间选集面板不会打开，即便残留也拒绝本地切集/切季。
                                if (vm.lan.state.value.watchParty) return@clickable
                                if (previewEntry != null) {
                                    session.selectSeason(previewEntry, index)
                                } else {
                                    session.selectEpisode(index)
                                }
                                onPicked()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (index + 1).toString(),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (ratio > 0f && !playing) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(2.5.dp)
                                    .background(Color(0x14FFFFFF)),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(ratio.coerceIn(0f, 1f))
                                        .height(2.5.dp)
                                        .background(PlayerSheetAccent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
