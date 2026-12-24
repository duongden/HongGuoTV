// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.DanmakuLoader
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.StreamInfo
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.Series
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.core.VideoRotation
import com.hongguotv.core.VideoRotation.Companion.next
import com.hongguotv.js.HongguoJsStreamSource
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.DanmakuCache
import com.hongguotv.nativeapp.DanmakuRenderer
import com.hongguotv.nativeapp.Library
import com.hongguotv.nativeapp.PlaybackExtras
import com.hongguotv.nativeapp.playbackStreamSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Android 14 及以下仍会回调 RUNNING_CRITICAL；Android 14 起系统不再发送该级别。
// 保留其历史数值，避免引用 Android 15 已废弃的 SDK 常量。
private const val TRIM_MEMORY_RUNNING_CRITICAL_LEVEL = 15

/** 观看时长心跳周期：每 5 秒把真实观看秒数落一次账本。 */
private const val WATCH_TICK_MS = 5_000L

/**
 * 跨季连播到头时，下一季还没上线但可预约的提示载荷。
 * [seasonLabel] 是季名（如「第 2 季」），[reservationId] 是官方 subscribe_item.item_id。
 */
data class SeasonReserveHint(
    val series: Series,
    val seasonLabel: String,
    val reservationId: String,
)

/**
 * 一次播放会话：负责解析地址、准备加密数据源、驱动 ExoPlayer、记录进度。
 * 界面层只读这里的状态，所有网络与解密工作都在 IO 线程完成。
 *
 * 连播采用单播放器 playlist 预载（addMediaSource + PreloadConfiguration）：
 * 当前集播放期间后台解析并预载下一集，播完自动过渡，手动切集直接前进，全程只占一路解码器。
 */
/**
 * 速度格式化公共函数：入参 bit/s，转成字节/秒（÷8）后按 KB/s、MB/s 自动选单位，比 Mbps 直观。
 * 用 1024 进制；<1 KB/s 退到 B/s，避免小区流显示成 0 KB/s；≤0 显示「—」。
 * 播放页右上角常驻网速与调试面板共用，保证口径一致、单点维护。
 */
internal fun formatRate(bitsPerSec: Float): String {
    if (bitsPerSec <= 0f) return "—"
    val bytes = bitsPerSec / 8f
    return when {
        bytes >= 1_048_576f -> "%.2f MB/s".format(bytes / 1_048_576f)
        bytes >= 1024f -> "%.0f KB/s".format(bytes / 1024f)
        else -> "%.0f B/s".format(bytes)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
/**
 * 首页视频流（第一层推荐放映 / 沉浸刷剧）「记入观看历史」的触发策略。
 * 手机与电视端第一层均实时读取该设置；第一层以外的播放（第二层点播）不受影响。
 *
 * - [ALL]：任意播放（开始起播即记）。
 * - [FIRST_EPISODE]：当前剧播完整整第一集才记。
 * - [FULLSCREEN]：仅当进入第二层全屏观看才记（视频流里不记）。
 * - [PLAY_5S]/[PLAY_10S]/[PLAY_20S]/[PLAY_30S]：当前剧累计播放达到该秒数才记。
 * - [LEGACY]：保持历史默认行为（放映刷剧只记播完的集），未注入策略时的兜底。
 */
enum class FeedHistoryPolicy(val key: String, val label: String, val summary: String) {
    ALL("all", "全部", "视频流里播放的短剧全部记入观看历史，划走也记"),
    FIRST_EPISODE("first_episode", "播完第一集", "视频流里完整看完第一集才记入历史"),
    FULLSCREEN("fullscreen", "进入全屏观看", "只在进入全屏播放页观看后才记入历史"),
    PLAY_5S("play_5s", "播放5秒", "视频流里单集播放满 5 秒即记入历史"),
    PLAY_10S("play_10s", "播放10秒", "视频流里单集播放满 10 秒即记入历史"),
    PLAY_20S("play_20s", "播放20秒", "视频流里单集播放满 20 秒即记入历史"),
    PLAY_30S("play_30s", "播放30秒", "视频流里单集播放满 30 秒即记入历史"),
    LEGACY("legacy", "", "");

    /** 对用户可见的选项（LEGACY 是内部兜底，不展示）。 */
    companion object {
        val userOptions: List<FeedHistoryPolicy> = listOf(
            ALL, FIRST_EPISODE, FULLSCREEN, PLAY_5S, PLAY_10S, PLAY_20S, PLAY_30S
        )

        fun fromKey(key: String?): FeedHistoryPolicy =
            userOptions.find { it.key == key } ?: LEGACY
    }
}

class PlayerSession(
    private val context: Context,
    private val repository: ContentRepository,
    private val library: Library,
    private val extras: PlaybackExtras,
    /**
     * 退出播放节点（暂停/切后台/播完/切集/离开）的进度上报回调；心跳不触发。
     * 本地进度已由 [save] 落盘，这里只做云端上行，避免每 5 秒心跳都起一个 JS Runtime。
     */
    private val onProgressReport: ((com.hongguotv.core.BackupProgress) -> Unit)? = null,
    /**
     * 焦点弹幕的评论来源：按当前集拉取普通评论文本（已按点赞降序由 VM 排好）。
     * 由 HongguoApp 注入 VM 实现；返回空列表表示本集不弹评论焦点（如 JS 脚本未实现该 action）。
     */
    private val loadCommentFocus: suspend (seriesId: String, vid: String) -> List<com.hongguotv.core.CommentFocusItem> = { _, _ -> emptyList() },
    initialSeries: Series,
    initialEpisodes: List<String>,
    initialIndex: Int,
    /** 进入播放器时的续播位置（详情页「继续第 N 集」带过来的毫秒数）。 */
    initialPositionMs: Long = 0L,
    /**
     * 是否处于「推荐放映」刷剧模式。放映时只把**播完整集**记入接着看/历史，
     * 划走的半集不写，避免每划过一部剧就污染列表；切剧时按本地历史进度续播。
     * 详情页/点播为 false，原有的看一半也写续播行为完全不变。
     */
    private val startupMode: Boolean = false,
    /**
     * 单画面视图模式：暗场 feed 只有一个 PlayerView，走轻量画面绑定，
     * 切剧由上层 settledPage 驱动，不绑定全屏画面层。播放页保持 false。
     */
    private val singleViewMode: Boolean = false,
    /**
     * 首页视频流历史策略的运行时读取器。手机与电视端第一层 session 均注入 VM/UI 状态读取，
     * 用户改设置后立即生效；第二层自建 session 不注入 → 默认 LEGACY，行为不变。
     */
    private val feedHistoryPolicyProvider: () -> FeedHistoryPolicy = { FeedHistoryPolicy.LEGACY },
    /**
     * 当前 session 是否正处在「第一层视频流」形态。进入第二层全屏播放页时，
     * 由 UI 置 false，使 FULLSCREEN 策略判定为「已进全屏」；返回第一层再置回 true。
     * 仅在 feedHistoryPolicy=FULLSCREEN 时参与判定，其余策略不影响。
     */
    var inVideoFlow: Boolean = true,
    /**
     * 当前集进入可播状态后触发的剧内批预热回调（对齐 MyDouyin 5 集 pending 池）：
     * 由 VM 注入，把当前集之后的 4 集一次交给官方 preloadVideos，并在手机端把前 3 集
     * 完整地址落进 90s StreamInfo 缓存，切集时直接命中、零脚本解析。
     */
    private val onEpisodeReady: ((seriesId: String, episodeIds: List<String>, index: Int) -> Unit)? = null,
    /**
     * 会话真正释放时的回调：让上层及时取消本会话触发的剧内批预热 IO，
     * 避免退出播放页后仍跑完剩余延迟与后台预取、和白名单/新会话抢 JS 闸门。
     */
    private val onRelease: (() -> Unit)? = null,
) : PlaybackCoordinator.Owner {
    // 跨季连播会在同一会话内把剧集整体换成下一季，因此 series/episodes 必须可观察，
    // 让 PlayerScreen 的季标题、集数、选集列表随之重组。
    var series by mutableStateOf(initialSeries)
        private set
    var episodes by mutableStateOf(initialEpisodes)
        private set
    var index by mutableIntStateOf(initialIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0)))
        private set

    /**
     * JS 取流需要「剧集 ID:分集 ID」组合（与 adapter chapter.id 一致）；
     * series.id 形如 "hongguo:7690..."，拼上分集 ID 后由 HongguoJsStreamSource 解析。
     */
    private fun episodeKey(videoId: String): String = "${series.id}:$videoId"

    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    /** 只保存当前主实例对应的监听器；每个 listener 捕获自己的 ExoPlayer。 */
    private var activeMainListener: Player.Listener? = null
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    /**
     * 当前剧/集的首帧是否已真正渲染（由 onRenderedFirstFrame 置位，切集/换剧时归零）。
     * 与 [ready] 的区别：ready 表示媒体已 READY，这里严格对应「屏幕上真的出画了」。
     * 每次 prepare 递增 generation 并归零，供首帧渲染的事件时序判断使用。
     */
    var firstFrameReady by mutableStateOf(false)
        private set
    var firstFrameGeneration by mutableIntStateOf(0)
        private set
    /**
     * feed 画面层（[attachFeedSurface] / [detachFeedSurface]）是否已绑定 surface。
     * 仅用于首帧兜底：Media3 的 onRenderedFirstFrame 是单点易失事件，surface 重绑（进二级页返回）
     * 或弱网视频轨迟到时可能不补发；当播放器已 READY 且视频轨格式就绪、画面层也已绑定时，
     * 据此主动撤掉封面，避免「声音在播但永久停在首帧前的全屏海报」。
     */
    private var feedSurfaceAttached = false
    /** 当前真正持有 feed 画面的 PlayerView；旧页 onRelease 晚到时不误清新一轮绑定。 */
    private var feedSurfaceView: PlayerView? = null
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set

    /**
     * 每集观看进度（集号 → 0..1），供选集抽屉的进度环显示。
     * 由 [save]/切集时写入并落到本地持久化（[Library.saveEpisodeProgress]）；进入本剧时
     * 通过 [reloadEpisodeProgress] 从本地读回，因此从详情页/播放页任何入口进来，
     * 之前看过的集数都能显示进度，而不只是「本次进入后看过的集」。
     */
    val episodeProgress = mutableStateMapOf<Int, Float>()

    /**
     * 从本地持久化加载当前剧的每集进度到会话表。先清空，避免换剧/换季时把上一部剧的进度串进来。
     * 纯本地读取（[Library.episodeProgress] 走同步 prefs），不阻塞首帧；失败时保留空表即可。
     */
    private fun reloadEpisodeProgress() {
        episodeProgress.clear()
        runCatching { episodeProgress.putAll(library.episodeProgress(series.id)) }
    }

    var error by mutableStateOf<String?>(null)
        private set
    /** 跨季连播的短暂提示（如「《第二季》已上线，继续播放」），由 UI 层显示后自动消隐。 */
    var seasonNotice by mutableStateOf<String?>(null)
        private set

    /**
     * 跨季连播到头、但存在可预约的待上线下一季时发出的提示。
     * 与 [seasonNotice] 互斥：一个是「有下一季可播，已切过去」，一个是「下一季还没上线，可预约」。
     * UI 弹出可一键预约的提示卡，确定键提交预约、返回键关闭后调 [clearSeasonReservePrompt]。
     */
    var seasonReservePrompt by mutableStateOf<SeasonReserveHint?>(null)
        private set
    fun clearSeasonReservePrompt() { seasonReservePrompt = null }
    /** 自动降低分辨率尝试后仍是 1080p 的提示，由 UI 层显示后自动消隐。 */
    var downgradeNotice by mutableStateOf<String?>(null)
        private set
    /** 提示所属的集号：切集后若提示还没被消费就作废，避免串到下一集。 */
    var downgradeNoticeIndex: Int = -1
        private set
    fun clearDowngradeNotice() { downgradeNotice = null; downgradeNoticeIndex = -1 }

    /**
     * 自动连播推进集号的通知（单调递增计数，UI 层监听变化即可）。
     * 只在本集自然播完、由 session 自动进下一集时自增；手动切集/切剧不动。
     * 第一层选剧态据此自动进入第二层完整控制层。
     */
    var autoAdvancedNotice: Long by mutableLongStateOf(0L)
        private set
    private fun noticeAutoAdvanced() { autoAdvancedNotice++ }

    /**
     * 手动切集/切季通知（单调递增计数，第二层监听变化触发 VerticalPager 翻页动画）。
     * 与 [autoAdvancedNotice] 互斥：只由用户点选集、手势切集、切季触发，自动连播不增。
     */
    var manualSwitchNotice: Long by mutableLongStateOf(0L)
        private set

    private fun noticeManualSwitch() { manualSwitchNotice++ }

    /** 主播放器首帧优先缓冲档：切集先用小缓冲抢首帧，出画后切回主档。 */
    private val loadControl = FastStartLoadControl()

    /**
     * 错误归属，界面据此给不同的补救动作：
     * `decode` 解码/分辨率 → 兼容模式重试；`source` 取流与分段 → 重新获取地址；`other` 只重试。
     * 之前不区分，"片段不可用"也会显示「兼容模式重试」，而那条路复用同一条失效地址，点了必然再错。
     */
    var errorKind by mutableStateOf("")
        private set

    /** 当前错误是「地址/取流」类：界面显示「重新获取地址」。 */
    val sourceError: Boolean get() = errorKind == ERROR_KIND_SOURCE

    /** 当前错误是解码类：界面才提供「兼容模式重试」。 */
    val decodeError: Boolean get() = errorKind == ERROR_KIND_DECODE
    var qualityLabel by mutableStateOf("")
        private set
    var speed by mutableFloatStateOf(library.playbackSpeed)
        private set
    var frameMode by mutableStateOf(library.frameMode)
        private set
    /** 画面旋转（会话级）：进入播放页读全局默认值，单击图标循环 +90°；切集保持，退出重进回到全局默认。 */
    var screenRotation by mutableStateOf(library.screenRotation)
        private set

    /**
     * 跨 0° 边界旋转时的播放器重建待办：
     * 0° 用 SurfaceView、非 0° 用 TextureView，两者不能热切，必须 release 旧 player、
     * 重建 view 后再建新 player 并 seek 回原进度。这里暂存恢复所需的进度/播放状态，
     * 由 [attachPlayerView] 在新 view 挂载后消费。非 0° 之间切换只改角度，不触发。
     */
    private var pendingRotationRebuild: Triple<Int, Long, Boolean>? = null
    /** 旋转重建后若原来处于暂停：attach 会无条件 playWhenReady=true，这里在首次起播时再按回去。 */
    private var rotationPauseAfterReady = false
    /**
     * 离页（切 tab / 切频道 / 关详情 / 主动暂停）后若异步取流还在跑，
     * attach / 起播里那句 playWhenReady=true 会把刚按下的暂停顶掉，
     * 造成「切到剧场等其它页面后后台偷偷起播」。pauseAndSave 置位，所有起播点
     * 经 [allowAutoPlay] 压制，直到用户主动 play() 清位。与 rotationPauseAfterReady 并列。
     */
    private var pauseAfterAsyncReady = false
    /** 异步准备完成后是否允许自动起播：离页挂起期间一律不自动起播。 */
    private fun allowAutoPlay(): Boolean = !pauseAfterAsyncReady
    var loadingLabel by mutableStateOf("正在解析播放地址")
        private set
    var danmakuEnabled by mutableStateOf(library.danmaku)
        private set
    var quality by mutableIntStateOf(library.maxQuality)
        private set

    /** 播放信息叠层：仅在设置开启时由界面读取。 */
    var videoWidth by mutableIntStateOf(0)
        private set
    var videoHeight by mutableIntStateOf(0)
        private set
    var videoBitrate by mutableIntStateOf(0)
        private set
    var videoFrameRate by mutableFloatStateOf(0f)
        private set
    /** 左上角入场胶囊用：当前集真实视频编码（如 H.264 / HEVC），首帧时取 videoFormat。 */
    var videoCodec by mutableStateOf("")
        private set
    /** 左上角入场胶囊用：当前集真实音频编码（如 AAC）。 */
    var audioCodec by mutableStateOf("")
        private set
    /** 左上角入场胶囊用：当前集色彩（SDR / HDR10 / HLG）。 */
    var hdrLabel by mutableStateOf("SDR")
        private set
    /** 左上角入场胶囊第二排：视频位深（8 / 10 / 12），取不到为 0。 */
    var videoBitDepth by mutableIntStateOf(0)
        private set
    /** 左上角入场胶囊第二排：音频声道数（2 → 2.0），取不到为 0。 */
    var audioChannels by mutableIntStateOf(0)
        private set
    var networkMbps by mutableFloatStateOf(0f)
        private set

    /** 把 Media3 的 mime/codecs 归一成胶囊上的友好名（H.264 / AAC），不暴露 avc1 这类原始串。 */
    private fun prettyCodec(mime: String?, codecs: String?): String {
        val raw = ((mime ?: "") + " " + (codecs ?: "")).lowercase()
        return when {
            "av01" in raw -> "AV1"
            "hevc" in raw || "hvc1" in raw || "h265" in raw -> "H.265"
            "avc" in raw || "h264" in raw -> "H.264"
            "vp09" in raw || "vp9" in raw -> "VP9"
            "mp4a" in raw || "aac" in raw -> "AAC"
            "opus" in raw -> "Opus"
            "ac3" in raw -> "AC-3"
            else -> (codecs?.takeIf { it.isNotBlank() }?.take(12))
                ?: mime?.substringAfter('/')?.take(12) ?: ""
        }
    }

    var danmakuLoaded by mutableIntStateOf(0)
        private set

    /** 调试模式快照：仅在播放信息切到「调试模式」时由心跳生成，界面只读。 */
    var debugInfo by mutableStateOf(PlaybackDebugInfo())
        private set

    // 缓存弹幕数据源：命中本地整集缓存时零网络零 JS 返回，未命中走 JS 并回填。
    private val danmakuSource = DanmakuCache.source(context)
    private var danmakuView: DanmakuRenderer? = null
    private var danmakuLoader: DanmakuLoader? = null
    /** 合并弹幕（10 秒内相同文本合并并显示 ×N）；镜像成 Compose state，切换后立刻下发给渲染器重排。 */
    var danmakuMergeRepeat by mutableStateOf(library.danmakuMergeRepeat)
        private set
    /** 当前绑定的「集 + 时长」，避免同一集被 READY/刷新重复重建 loader。 */
    private var danmakuKey = ""

    /** 单实例 playlist 预载：已解析好、等待接管或已追加进队列的下一集。 */
    private var queuedIndex = -1
    private var queuedStream: PreparedStream? = null
    /** 下一集是否已追加到 ExoPlayer playlist；autoNext 关闭时只缓存流，不允许播放器自动跳集。 */
    private var queuedAppended = false
    /** 取流仍在进行的目标集；STATE_READY/重新缓冲回调重复到达时不得取消并重开同一预载。 */
    private var queuePreparingIndex = -1
    private var queueJob: Job? = null
    /** 下一集在途预载的结果：用户抢先点下一集时，prepare 直接等待并接管它，不取消重解析。 */
    private var queueInFlight: CompletableDeferred<PreparedStream>? = null
    /** 单实例预载的 IO 取消令牌，避免旧清晰度/旧目标的结果迟到写入队列。 */
    private var queueGeneration = 0
    /** 剧内 5 集批预热去重键（剧 + 集 + 季），避免同一集反复缓冲恢复时重复起批。 */
    private var upcomingWarmKey = ""

    /** 上一集预载：单播放器 playlist 只能向后追加，上一集以独立 PreparedStream 缓存供快速上切。 */
    private var previousPrepared: PreparedStream? = null
    private var previousPreparingIndex = -1
    private var previousJob: Job? = null
    private var previousGeneration = 0

    /**
     * [greenDowngraded] 记录这一路流在取流阶段是否触发过绿屏降档。
     * 预载流切上来成为当前集时，靠它把「本集降过档」恢复到全局标志，供调试面板显示。
     */
    private data class PreparedStream(val video: RemoteVideo, val quality: String, val greenDowngraded: Boolean = false)

    /**
     * 预载流的后台预读窗口：按当前正在播的码率估算「目标秒数」需要的字节，
     * 低码率保底 8MB、高码率封顶 32MB。同剧同档，当前集码率可代表下一集。
     */
    private fun preloadAheadBytes(): Long {
        val bps = videoBitrate.toLong()
        val byTime = if (bps > 0) bps / 8L * PRELOAD_AHEAD_SECONDS else 0L
        return byTime.coerceIn(PRELOAD_AHEAD_MIN_BYTES, PRELOAD_AHEAD_MAX_BYTES)
    }

    /** Closes a partially prepared stream if parsing or preparation fails. */
    private fun createPreparedStream(
        client: OkHttpClient,
        episodeId: String,
        notifyOnFallback: Boolean = true,
        /**
         * 本集取流档位覆盖；为 null 时用 [effectiveQuality]（用户设定 + 设备解码器降档，
         * 不含绿屏降档）。绿屏是片源问题，降档只在这一路流内部生效，绝不写全局，
         * 以免传染下一集。预载 / 备用流程因此能各自独立判断，每集用自己的清晰度。
         */
        qualityHint: Int? = null,
        /** 是否允许绿屏前移检测；一路流内只降一次，递归重取低档时传 false。默认所有流程都检测。 */
        allowGreenDowngrade: Boolean = true,
        /** 是否为主播放流程：仅主流程登记本集降档状态（供兜底提示 / debug 用）；预载流局部降档，不写全局。 */
        primaryPlayback: Boolean = false,
        /** 播放中途失效的地址；非空时脚本强制刷新签名缓存、换线重取。仅重取流程传入。 */
        avoidUrl: String? = null,
        /** 后台预读窗口字节数；仅预载流关心，主播放流用默认值即可（其预读由 exo 播放驱动）。 */
        aheadBytes: Long = PRELOAD_AHEAD_DEFAULT_BYTES,
    ): PreparedStream {
        val startedAt = SystemClock.elapsedRealtime()
        val requestedQuality = qualityHint ?: effectiveQuality
        if (episodeId.startsWith(com.hongguotv.nativeapp.ui.data.OFFLINE_MISSING_PREFIX)) {
            throw java.io.IOException("该集尚未缓存，当前无法离线播放")
        }
        val downloadManager = com.hongguotv.nativeapp.ui.data.MobileDownloadManager.get(context)

        // 离线优先：该集已缓存到本地明文 MP4 时，直接从文件起播，完全不联网、不取流、不解密。
        // 缓存时写入的就是 readInto 产出的明文，因此这里 key=null、无需 OOIUa 校验。
        val localCached = downloadManager.localPath(series.id, episodeId)
        if (localCached != null) {
            val localInfo = StreamInfo(
                url = if (localCached.startsWith("content://")) localCached else "file://$localCached",
                key = null, quality = "离线缓存", mimeType = MimeTypes.VIDEO_MP4,
            )
            // content://（MediaStore）已由 localPath 验证可读，直接由 ContentDataSource 读取；
            // 不再用 File(content://...) 去解析，避免公共下载目录缓存被误判失效。
            if (localCached.startsWith("content://")) {
                PlaybackDiagnostics.event("STREAM_OFFLINE_HIT", "play from local content uri", mapOf(
                    "episodeId" to episodeId, "path" to localCached,
                ))
                return PreparedStream(RemoteVideo(client, localInfo), localInfo.quality)
            }
            val localVideo = RemoteVideo(client, localInfo, localFile = java.io.File(localCached))
            return try {
                localVideo.prepare()
                PlaybackDiagnostics.event("STREAM_OFFLINE_HIT", "play from local cache", mapOf(
                    "episodeId" to episodeId, "path" to localCached,
                ))
                PreparedStream(localVideo, localInfo.quality)
            } catch (failure: Throwable) {
                // 本地文件损坏/被删：关掉后回落到正常联网取流。
                runCatching { localVideo.close() }
                PlaybackDiagnostics.event("STREAM_OFFLINE_FALLBACK", failure.toString(), mapOf("episodeId" to episodeId))
                downloadManager.removeByPath(localCached, deleteFile = true)
                createPreparedStream(client, episodeId, notifyOnFallback, qualityHint, allowGreenDowngrade, primaryPlayback, avoidUrl)
            }
        }

        // 原分集已删除（或本集来自合并产物）：命中合并文件内该集的切片，交给 episodeSource 裁剪。
        val merged = downloadManager.mergedSegmentFor(series.id, episodeId)
        if (merged != null) {
            val url = if (merged.path.startsWith("content://")) merged.path else "file://${merged.path}"
            val localInfo = StreamInfo(
                url = url, key = null, quality = merged.qualityLabel, mimeType = MimeTypes.VIDEO_MP4,
            )
            // 本地切片由 MediaSource + ContentDataSource/FileDataSource 直接读取，这里只做轻量占位。
            val mergedVideo = RemoteVideo(client, localInfo)
            PlaybackDiagnostics.event("STREAM_MERGED_HIT", "play from merged segment", mapOf(
                "episodeId" to episodeId, "path" to merged.path,
                "startUs" to merged.startUs, "endUs" to merged.endUs,
            ))
            return PreparedStream(mergedVideo, merged.qualityLabel)
        }

        PlaybackDiagnostics.event("STREAM_RESOLVE_BEGIN", "resolve stream", mapOf(
            "episodeId" to episodeId, "quality" to requestedQuality,
            "notifyFallback" to notifyOnFallback,
        ))
        val info = try {
            context.playbackStreamSource(client, notifyOnFallback = notifyOnFallback)
                .stream(episodeKey(episodeId), requestedQuality, avoidUrl)
        } catch (failure: Throwable) {
            PlaybackDiagnostics.event("STREAM_RESOLVE_FAILED", failure.toString(), mapOf(
                "episodeId" to episodeId, "elapsedMs" to (SystemClock.elapsedRealtime() - startedAt),
                "failureType" to failure.javaClass.name,
            ))
            throw failure
        }
        val video = RemoteVideo(client, info, aheadBytes = aheadBytes)
        return try {
            PlaybackDiagnostics.event("STREAM_RESOLVED", "stream address resolved", mapOf(
                "episodeId" to episodeId, "quality" to info.quality,
                "resolveElapsedMs" to (SystemClock.elapsedRealtime() - startedAt),
            ))
            video.prepare()
            PlaybackDiagnostics.event("STREAM_PREPARED", "RemoteVideo prepared", mapOf(
                "episodeId" to episodeId, "quality" to info.quality,
                "totalElapsedMs" to (SystemClock.elapsedRealtime() - startedAt),
            ))
            // 绿屏风险前移检测：每一路流都做（主播放 + 预载），每集独立判断，
            // 命中才降档；绿块从未渲染，比 STATE_READY 兜底更早，且不走播放器重建。
            if (allowGreenDowngrade && library.autoDowngradeNonAligned) {
                val (w, h) = video.videoSize
                val next = greenDowngradeTarget(w, h, requestedQuality)
                if (next != null) {
                    // 仅主播放流程登记全局标志，供本集 STATE_READY 兜底与 debug 显示用；
                    // 预载流程只局部降档，绝不写全局，避免污染正在播放的集。
                    // 降档只改这一路流的 qualityHint，不写 qualityOverride：
                    // 下一集用回自己的基准清晰度，做到每集独立判断。
                    if (primaryPlayback) {
                        // 绿屏降档只登记绿屏自己的标志；绝不碰解码器降档的 autoDowngraded。
                        // autoDowngraded 是解码器降档的专用锁（downgradeFor 拦截、软解判断），
                        // 一旦被绿屏降档占用，后续真正的解码错误会跳过降档阶梯直接进软解。
                        nonAlignedDowngraded = true
                    }
                    PlaybackDiagnostics.event("NONALIGNED_DOWNGRADE_EARLY", "pre-play tkhd green-screen risk, auto downgrade", mapOf(
                        "size" to "${w}x${h}", "fromQuality" to requestedQuality.toString(),
                        "toQuality" to next.toString(), "episodeId" to episodeId,
                    ))
                    runCatching { video.close() }
                    // 局部递归重取：只靠 qualityHint 传低档，绝不污染全局档位。
                    return createPreparedStream(
                        client, episodeId, notifyOnFallback,
                        qualityHint = next, allowGreenDowngrade = false,
                        primaryPlayback = primaryPlayback, avoidUrl = avoidUrl,
                        aheadBytes = aheadBytes,
                    ).copy(greenDowngraded = true) // 无论主播放/预载都标记，供预载流切上来恢复调试标志。
                }
            }
            PreparedStream(video, info.quality)
        } catch (failure: Throwable) {
            PlaybackDiagnostics.event("STREAM_PREPARE_FAILED", failure.toString(), mapOf(
                "episodeId" to episodeId, "elapsedMs" to (SystemClock.elapsedRealtime() - startedAt),
                "failureType" to failure.javaClass.name,
            ))
            runCatching { video.close() }
            throw failure
        }
    }

    /** 1080p 档长边非 8 倍数对齐 → 部分电视硬解驱动顶部绿块并卡死。判据来自真值验证。 */
    private fun isGreenRisk(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val longSide = maxOf(width, height)
        return longSide in 1900..2000 && longSide % 8 != 0
    }

    /** 命中绿屏风险且当前档位还能下降时，返回目标低档；否则 null。 */
    private fun greenDowngradeTarget(width: Int, height: Int, quality: Int): Int? {
        if (!isGreenRisk(width, height)) return null
        return when (quality) {
            PlaybackQuality.AUTO_HIGH, PlaybackQuality.AUTO_COMPAT, 1080 -> 720
            else -> null
        }
    }

    /**
     * 解码器报「不支持该分辨率」时的一次性降档：不改用户的清晰度设置，
     * 只对当前这一集生效，切集/用户手动改清晰度都会清掉。
     */
    @Volatile private var qualityOverride: Int? = null
    @Volatile private var autoDowngraded = false

    /**
     * 本集是否已因「长边非 8 倍数对齐」自动降过档。
     * 判据真值 100% 命中：1080p 档长边被 8 整除（1920）不绿，非 8 对齐（1922/1924）在部分设备上顶部绿块并卡死。
     * 降档后若取流层仍返回同一分辨率（低档全是 BYTEVC2 被脚本过滤），靠此标志避免无限重建。
     */
    @Volatile private var nonAlignedDowngraded = false

    /**
     * 硬解在某段码流上崩溃后的最后一档：换软解重建播放器。
     * 有些电视盒子（尤其 Amlogic/老 MTK）的硬解驱动遇到非标 SPS/PPS 或大 B 帧会直接报
     * DECODING_FAILED，降清晰度若拿到的还是同一路编码就完全无效，只有软解能过。
     */
    private var softwareDecoderForced = false

    /**
     * 真正在跑的解码器：由 Media3 的解码器初始化回调写入，不是从设置里推断。
     * 硬解崩了切软解时，面板上要能看到「换成了哪一颗」，否则「解码模式：软解」只是一句口号。
     */
    private var videoDecoderName = ""
    private var audioDecoderName = ""
    private var videoDecoderInitMs = -1L
    // Media3 没有 ExoPlayer.totalDroppedFrames；丢帧由 AnalyticsListener.onDroppedVideoFrames
    // 以增量回调，这里累加成会话总数，换播放器实例时清零。
    private var droppedVideoFrames = 0L
    private var decoderWatch: Pair<ExoPlayer, AnalyticsListener>? = null

    // ---- 画面停滞看门狗（治「播一会儿后画面冻结、声音/进度继续、不切集」）----
    // 每帧回调只写一个 Long 时间戳（零对象分配）；判断与自愈都放到 400ms 心跳里做。
    /** 当前主播放器最后一帧即将渲染的时刻（elapsedRealtime）；0 表示尚未收到任何帧。 */
    @Volatile private var lastVideoFrameAtMs = 0L
    /** 已经挂在播放器上的帧元数据监听器，换实例时随 decoderWatch 一起摘除。 */
    private var frameStallListener: androidx.media3.exoplayer.video.VideoFrameMetadataListener? = null
    /** 连续判定停滞的心跳次数：避免偶发抖动误伤，需连续多次才触发自愈。 */
    private var frameStallHits = 0
    /** 本轮停滞是否已做过一次 seek 自愈；true 时再次停滞将降级重建而非反复 seek。 */
    private var frameStallRecovered = false
    /** 发起 seek 自愈的时刻（elapsedRealtime）；用于给 seek 完成/首帧渲染留观察期，0 表示无。 */
    private var frameStallSeekAtMs = 0L

    /** 这一集里解码类错误已经重试过几次，用于避免「降档→同样的错→再降档」死循环。 */
    private var decodeRetries = 0

    /** 这一集里「地址失效/分段读不到」已经自动重新取流几次。 */
    private var sourceRetries = 0

    /** 降档前那一档的档位名，用来判断降档到底有没有换到别的码流。 */
    private var failedQualityLabel = ""

    /**
     * 全屏交接专用的一次性放行：进入/退出全屏时播放器可能还没推进到有效位置（position=0），
     * 此时仍允许写入一条观看记录（FULLSCREEN 策略要求「点开全屏即算看过」）。
     */
    private var allowZeroPositionWrite = false

    /** 首页视频流策略（全部 / 播放满 N 秒）本集已触发落盘的键，避免每次心跳重复写盘。 */
    private var feedPolicySavedKey = ""

    /**
     * 自愈令牌：每次 prepare 都会自增。
     * 解码恢复要延迟几百毫秒才动手，这期间用户可能已经切集或退出——
     * 令牌对不上就说明这次恢复已经过期，不能把用户刚切的集覆盖掉。
     */
    private var recoveryToken = 0

    private val effectiveQuality: Int get() = qualityOverride ?: library.maxQuality

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())

    // ── 观看时长心跳：只在 isPlaying 为真时按真实经过时间累加到账本 ─────────
    // 用 elapsedRealtime 差值而非 position，倍速/拖动/seek 都不污染；缓冲/暂停时 isPlaying=false，
    // ExoPlayer 会回调，期间不计时。每 WATCH_TICK_MS 落一次盘，切剧/退出结算残余。
    private var watchJob: Job? = null
    private var watchSeriesSnapshot: Series? = null
    @Volatile private var watchLastRealtime = 0L
    @Volatile private var watchTickToken = 0

    /** 结算当前这一段真实观看秒数并停止心跳（切剧/暂停/退出都调用）。 */
    private fun settleWatchTime() {
        watchTickToken++
        watchJob?.cancel()
        watchJob = null
        val snapshot = watchSeriesSnapshot
        watchSeriesSnapshot = null
        if (snapshot != null && watchLastRealtime > 0L) {
            val elapsed = SystemClock.elapsedRealtime() - watchLastRealtime
            val residualSeconds = if (elapsed > 0L) elapsed / 1000L else 0L
            // 账本残余补记 + 会话流水（心跳累计 + 残余）合成一条，一次落盘。
            // 残余为 0 时心跳累计仍会记一条整段流水，避免短会话丢失。
            runCatching {
                library.watchTime.settleSession(snapshot, residualSeconds, System.currentTimeMillis())
            }
        }
        watchLastRealtime = 0L
    }

    /** 开始一段新的观看计时（isPlaying 变 true、且未计时中时调用）。 */
    private fun startWatchTime() {
        if (watchJob != null) return
        val snapshot = series
        watchSeriesSnapshot = snapshot
        watchLastRealtime = SystemClock.elapsedRealtime()
        // 会话开始在 store 侧登记墙钟起点（仅内存、不落盘，不碰起播路径）。
        runCatching { library.watchTime.beginSession(System.currentTimeMillis()) }
        val token = ++watchTickToken
        watchJob = scope.launch(Dispatchers.IO) {
            while (watchTickToken == token && !released) {
                delay(WATCH_TICK_MS)
                if (watchTickToken != token || released) break
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - watchLastRealtime
                if (elapsed >= WATCH_TICK_MS) {
                    val seconds = elapsed / 1000L
                    // 心跳只累加内存，落盘交给 WatchTimeStore 内部 30s 节流；切剧/暂停/退出时结算强制落盘。
                    if (seconds > 0L) runCatching { library.watchTime.addSeconds(snapshot, seconds, flush = false) }
                    watchLastRealtime = now
                }
            }
        }
    }

    private var remote: RemoteVideo? = null
    /**
     * 待避让的失效地址：invalidateStreamAddress() 记录当前这一集的死地址，
     * 下一次 prepare 取流时消费一次并传给脚本，强制刷新签名、换线重取。
     * 用 Pair(集ID, url) 防止切集后把上一集的死地址误传给新集。
     */
    private var pendingAvoidUrl: Pair<String, String>? = null
    private var loadJob: Job? = null
    /** 令阻塞 IO 返回的旧解析结果失效，避免切集/改画质后旧结果覆盖新播放器。 */
    private var loadGeneration = 0
    /** 跨季连播的异步取季任务与令牌：换季 IO 期间用户若手动切集/退出，用令牌作废迟到的结果。 */
    private var crossSeasonJob: Job? = null
    private var crossSeasonToken = 0
    private var released = false
    /** 供上层共享会话判断是否可以继续复用（feed → 播放页交接时核对）。 */
    val isReleased: Boolean get() = released
    private var lastSavedAt = 0L
    private var lastDiagnosticPositionAt = 0L
    private val retiredRemotes = mutableListOf<RemoteVideo>()

    // ------------------------------------------------------------ 会话级音频焦点
    /**
     * 焦点由整个播放会话统一持有，不跟随播放器实例切换。
     * 会话开始 request 一次、结束 abandon 一次，中间重建播放器实例都不碰焦点，
     * 避免 release 旧实例时 abandon 焦点导致被系统 fade/mute。
     */
    private val audioManager: AudioManager? =
        runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
    private var audioFocusRequest: AudioFocusRequest? = null
    private var audioFocusHeld = false
    /** 仅当因焦点丢失而暂停时才置位，避免焦点回来覆盖用户此前的手动暂停。 */
    private var resumeOnAudioFocusGain = false
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        onAudioFocusChanged(focusChange)
    }

    // ------------------------------------------------------------ 会话状态

    /** 当前显示的画面层。 */
    private var playerView: PlayerView? = null

    /** 刚刚播完（已写入 completed=true）的集号，防止紧接着的切集把它覆盖成未看完。 */
    private var completedIndex = -1

    /** playlist 快进目标：同一次切集被连按两次时不重复重建数据源。 */
    private var switchingTo = -1
    private var switchingAt = 0L

    val currentEpisodeId: String get() = episodes.getOrNull(index).orEmpty()

    /** 遥控器左右键单次快进步长。 */
    val seekStepMillis: Long get() = extras.seekStepSeconds * 1000L

    private val bandwidthMeter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).build()

    private fun mainListenerFor(owner: ExoPlayer): Player.Listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (released || owner !== player) return
            val stateName = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN"
            }
            PlaybackDiagnostics.event("PLAYER_STATE", "state=$stateName($playbackState)", mapOf(
                "stateName" to stateName, "episodeIndex" to index, "positionMs" to owner.currentPosition,
                "durationMs" to owner.duration, "playWhenReady" to owner.playWhenReady,
                "isPlaying" to owner.isPlaying, "mediaItemCount" to owner.mediaItemCount,
                "video" to "${owner.videoFormat?.width ?: 0}x${owner.videoFormat?.height ?: 0}",
                "videoMime" to owner.videoFormat?.sampleMimeType,
                "videoCodecs" to owner.videoFormat?.codecs,
                "decoderMode" to if (softwareDecoderForced) "software" else "default",
            ))
            when (playbackState) {
                Player.STATE_BUFFERING -> buffering = true
                Player.STATE_READY -> {
                    buffering = false
                    ready = true
                    // 首帧回调丢失兜底：READY 且视频轨已就绪、feed 画面层已绑定时撤掉封面。
                    // 放在 downgrading 等提前 return 之前，弱网/降档路径同样能救回画面。
                    promoteFirstFrameIfReady()
                    // 真正播起来了，把「地址失效」的重试额度还回去：同一集后面再出问题还能再救一次。
                    sourceRetries = 0
                    errorKind = ""
                    val exo = player ?: return
                    duration = exo.duration.coerceAtLeast(0L)
                    var downgrading = false
                    exo.videoFormat?.let { format ->
                        videoWidth = format.width
                        videoHeight = format.height
                        videoBitrate = format.bitrate
                        videoFrameRate = format.frameRate
                        // 左上角入场胶囊：当前集真实编码/色彩/音频，随每集刷新。
                        videoCodec = prettyCodec(format.sampleMimeType, format.codecs)
                        hdrLabel = when (format.colorInfo?.colorTransfer) {
                            C.COLOR_TRANSFER_ST2084 -> "HDR10"
                            C.COLOR_TRANSFER_HLG -> "HLG"
                            else -> "SDR"
                        }
                        // 胶囊第二排：位深按色彩推断（HDR 通常 10bit，SDR 8bit），声道从音频格式取。
                        videoBitDepth = if (hdrLabel == "SDR") 8 else 10
                        exo.audioFormat?.let { af ->
                            audioCodec = prettyCodec(af.sampleMimeType, af.codecs)
                            audioChannels = af.channelCount
                        }
                        // 自动降低分辨率：前移检测已在取流阶段处理降档；这里是 tkhd 读不到时的兜底。
                        // 低档若全是 BYTEVC2 被脚本过滤，取回流还是同档，靠 nonAlignedDowngraded 只降一次。
                        downgrading = maybeDowngradeNonAligned(format.width, format.height, exo.currentPosition)
                        if (!downgrading) noticeGreenRiskIfNeeded(format.width, format.height)
                    }
                    if (downgrading) return
                    startDanmaku()
                    // 原版时机：当前集真正可播后才启动预载，避免和主播放抢带宽。
                    queueNextEpisode(index)
                    // 手机端同步预载上一集，让「上一集」也能像下一集一样从已预热的流直接起播；
                    // TV 端克制，不额外开一路预读。
                    if (com.hongguotv.nativeapp.DeviceFormDetector.detect(context) !=
                        com.hongguotv.nativeapp.DeviceForm.TV
                    ) {
                        queuePreviousEpisode(index)
                    }
                }
                Player.STATE_ENDED -> {
                    val actualIndex = owner.currentMediaItem?.mediaId?.let(episodes::indexOf) ?: -1
                    if (actualIndex >= 0 && actualIndex != index) {
                        applyEpisodeTransition(actualIndex)
                        return
                    }
                    // 极端情况下播放器报告 ENDED 时 playlist 的下一项仍在队列但未自动推进：
                    // 直接消费已预载 MediaItem，避免重新取流打断连播过渡。
                    val nextMediaIndex = owner.currentMediaItemIndex + 1
                    if (library.autoNext && queuedAppended && nextMediaIndex < owner.mediaItemCount &&
                        owner.getMediaItemAt(nextMediaIndex).mediaId == episodes.getOrNull(index + 1)
                    ) {
                        save(completed = true, report = true)
                        completedIndex = index
                        owner.seekToNextMediaItem()
                        return
                    }
                    ready = false
                    save(completed = true, report = true)
                    completedIndex = index
                    playing = false
                    // playlist 已包含下一集时由 Media3 自己过渡，不能再手动 prepare(index+1)。
                    if (library.autoNext && !queuedAppended && index < episodes.lastIndex) {
                        noticeAutoAdvanced()
                        prepare(index + 1, 0L)
                    } else if (library.autoNext && library.autoSeason && index == episodes.lastIndex) {
                        // 本季最后一集播完且开启跨季连播：异步取下一季，在同一会话内接着播。
                        switchToNextSeason(expectedSeriesId = series.id, expectedIndex = index)
                    }
                }
            }
        }

        /** 单实例 playlist 自动/手动过渡到下一集：状态、弹幕、进度都换到新集。 */
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            if (released || owner !== player) return
            PlaybackDiagnostics.event("MEDIA_ITEM_TRANSITION", "reason=$reason mediaId=${mediaItem?.mediaId.orEmpty()}", mapOf("oldIndex" to index))
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            ) return
            // 修复：单实例 playlist 恒被收敛成 [当前集, 下一集] 两项，currentMediaItemIndex
            // 只有 0/1，不能当绝对集号用——从第 2 集起 newIndex(1) 恰好等于 index(1)，
            // 过渡会被 "newIndex == index" 误判为没换集而丢弃，index 卡住、不预载再下一集；
            // 播完后 STATE_ENDED 又用错误的 index+1 重新 prepare，于是重新取流又播回当前集。
            // 改用 mediaId 在 episodes 里反查真实集号。
            val newIndex = mediaItem?.mediaId?.let { episodes.indexOf(it) } ?: -1
            if (newIndex < 0 || newIndex == index) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && index in episodes.indices) {
                // AUTO transition 表示当前集自然播完；先保存完播，避免下一集开始后旧集仍未完成。
                save(completed = true, report = true)
                completedIndex = index
                noticeAutoAdvanced()
            }
            applyEpisodeTransition(newIndex)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (released || owner !== player) return
            PlaybackDiagnostics.event("IS_PLAYING_CHANGED", "isPlaying=$isPlaying", mapOf("episodeIndex" to index, "positionMs" to owner.currentPosition))
            // 跨 0° 边界旋转重建：attach 无条件 playWhenReady=true，若旋转前是暂停态，
            // 首次起播这一刻立刻按回去，保持用户原来的暂停状态（一次性）。
            if (isPlaying && rotationPauseAfterReady) {
                rotationPauseAfterReady = false
                runCatching { owner.pause() }
                playing = false
                danmakuView?.setPlaybackActive(false)
                return
            }
            // 离页暂停后的兜底：若某条异步起播路径漏改、在 pauses 挂起期间真的起播了，
            // 这里在首次 isPlaying 时按回去，杜绝缓冲阶段切 tab 后台偷偷播放。
            // 注意不在这里清 pauseAfterAsyncReady——它由用户主动 play() 清除，
            // 否则连播下一集时会被误放开。
            if (isPlaying && pauseAfterAsyncReady) {
                runCatching { owner.pause() }
                playing = false
                danmakuView?.setPlaybackActive(false)
                return
            }
            playing = isPlaying
            // 真正起播即抢占：其它残留会话（如首页共享会话/旧全屏页）立即静音暂停，
            // 杜绝首页与全屏各一套声音同时播放。
            if (isPlaying) PlaybackCoordinator.claim(this@PlayerSession)
            // 起播后补一次首帧兜底：onRenderedFirstFrame 可能因 surface 换绑而丢失。
            if (isPlaying) promoteFirstFrameIfReady()
            // 观看时长账本：真正在播才开始计时，暂停/缓冲停下并结算这一段。
            if (isPlaying) startWatchTime() else settleWatchTime()
            // 弹幕跟着播放状态走：暂停时停帧，继续时从当前媒体时间接着滚。
            // 之前没人通知弹幕层，暂停后再播弹幕会卡在暂停那一帧不动。
            danmakuView?.setPlaybackActive(isPlaying)
        }

        override fun onPlayerError(playerError: PlaybackException) {
            if (released || owner !== player) return
            loadControl.endFastStart()
            PlaybackDiagnostics.event("PLAYER_ERROR", "code=${playerError.errorCode} ${playerError.errorCodeName}", mapOf(
                "episodeIndex" to index, "positionMs" to owner.currentPosition,
                "message" to (playerError.message ?: "").take(500),
                "cause" to (playerError.cause?.toString() ?: "").take(500),
                "video" to "${owner.videoFormat?.width ?: 0}x${owner.videoFormat?.height ?: 0}",
            ))
            buffering = false
            playing = false
            val decodeIssue = isDecodeIssue(playerError)
            val sourceIssue = !decodeIssue && isSourceIssue(playerError)
            PlayerLog.error(
                "onPlayerError code=${playerError.errorCode}(${playerError.errorCodeName})" +
                    " decode=$decodeIssue source=$sourceIssue soft=$softwareDecoderForced" +
                    " quality=$qualityLabel/${PlaybackQuality.label(effectiveQuality)}" +
                    " at=$position size=${videoWidth}x$videoHeight" +
                    " cause=${playerError.cause?.let { it::class.java.simpleName + ":" + (it.message ?: "") }?.take(200)}",
            )
            if (decodeIssue) {
                // 解码器已证明扛不住并发：本次进程内禁掉首页预热池，避免再申请一路 codec 把主画面挤掉。
                FeedWarmupHolder.noteDecoderFailure()
            }
            if (!decodeIssue) {
                // 取流/分段类：签名地址可能在中途失效（过期、CDN 403/416、Range 对不上）。
                // 原地重开同一条流没用——地址缓存 90 秒内还是同一条死地址，
                // 必须让它失效后重新取一次。这也是「点兼容模式重试还是同一个错」的原因。
                if (sourceIssue && sourceRetries < MAX_SOURCE_RETRIES) {
                    val resumeAt = runCatching { player?.currentPosition ?: position }.getOrDefault(position)
                    sourceRetries += 1
                    val token = ++recoveryToken
                    error = null
                    errorKind = ""
                    buffering = true
                    position = resumeAt
                    loadingLabel = "播放地址已失效，正在重新获取"
                    PlayerLog.warn("source retry ${sourceRetries}/$MAX_SOURCE_RETRIES at=$resumeAt episode=$index")
                    invalidateStreamAddress()
                    mainHandler.postDelayed({
                        if (released || recoveryToken != token) return@postDelayed
                        prepare(index, resumeAt)
                    }, SOURCE_RETRY_BASE_MS * sourceRetries)
                    return
                }
                errorKind = if (sourceIssue) ERROR_KIND_SOURCE else ERROR_KIND_OTHER
                error = when {
                    playerError.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        playerError.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                        "网络连接中断，请检查网络后重试"
                    sourceIssue -> "播放地址已失效，请重新获取地址后重试"
                    else -> friendlyError(playerError)
                }
                return
            }
            errorKind = ERROR_KIND_DECODE
            decodeRetries += 1
            // 第二优先：只剩一路还在挂，才考虑降档。
            val next = downgradeFor(playerError)
            if (next != null) {
                failedQualityLabel = qualityLabel
                qualityOverride = next
                autoDowngraded = true
                error = null
                loadingLabel = "设备不支持当前分辨率，正在切换到 ${PlaybackQuality.label(next)}"
                prepare(index, position)
                return
            }
            // 第三优先：硬解这条路过不去了（或降档拿回来的还是同一路编码），换软解重建。
            if (!softwareDecoderForced) {
                loadingLabel = "正在切换到兼容解码"
                error = null
                rebuildForDecoderIssue(softwareOnly = true)
                return
            }
            // 全都试过了，如实报错，别让用户对着转圈干等。
            error = friendlyError(playerError)
        }

        /** 解码类错误返回降一档后的清晰度；已降过或没得降则返回 null。 */
        private fun downgradeFor(playerError: PlaybackException): Int? {
            if (autoDowngraded) return null
            if (decodeRetries > MAX_DECODE_RETRIES) return null
            if (!isDecodeIssue(playerError)) return null
            // 本集已因绿屏降档：前移降档不写全局档位，effectiveQuality 仍是用户设定值（可能 1080），
            // 但播放器实际在播 720。从实际档位 720 继续往下降，避免按 stale 值重复降回 720 做无效重建；
            // 若绿屏降档其实失败（低档被过滤、仍在播 1080 风险流），直接降到 720 也是安全的下一档。
            if (nonAlignedDowngraded) return nextLowerQuality(720) ?: 480
            val current = when (val q = effectiveQuality) {
                PlaybackQuality.AUTO_HIGH, PlaybackQuality.AUTO_COMPAT -> 1080
                else -> q
            }
            return nextLowerQuality(current)
        }

        /** 清晰的降档阶梯：1080 → 720 → 540 → 480 → 360 → 到底。 */
        private fun nextLowerQuality(current: Int): Int? = when (current) {
            1080 -> 720
            720 -> 540
            540 -> 480
            480 -> 360
            else -> null
        }

        private fun isDecodeIssue(playerError: PlaybackException): Boolean {
            val raw = (playerError.cause?.message ?: playerError.message).orEmpty()
            return playerError.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                playerError.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                playerError.cause is androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException ||
                raw.contains("分辨率", true) ||
                raw.contains("resolution", true) ||
                raw.contains("not supported", true)
        }

        /**
         * 取流/分段类故障：地址失效、CDN 拒绝、Range 不匹配。
         *
         * 这类错误和分辨率、解码器都无关，重新取一条地址往往就恢复了；
         * 但必须先让地址缓存失效，否则重试拿回的还是同一条。
         */
        private fun isSourceIssue(playerError: PlaybackException): Boolean {
            val raw = (playerError.cause?.message ?: playerError.message).orEmpty()
            // 切集/退出播放页时我们会主动 close 数据源，会以「播放请求已取消」结束。
            // 那不是故障，绝不能当成地址失效去重试（否则切集会莫名其妙地重播）。
            if (raw.contains("已取消") || raw.contains("取消")) return false
            return when (playerError.errorCode) {
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
                -> true
                else -> raw.contains("分段") || raw.contains("资源已变化")
            }
        }

        /** 首帧真正出画：记录渲染事实，与诊断事件同源。 */
        override fun onRenderedFirstFrame() {
            if (released || owner !== player) return
            // 首帧真正出画：记录渲染事实，与诊断事件同源。
            firstFrameReady = true
            loadControl.endFastStart()
            PlaybackDiagnostics.event("FIRST_FRAME_RENDERED", "main player rendered first frame", mapOf(
                "episodeIndex" to index, "positionMs" to owner.currentPosition,
                "video" to "${owner.videoFormat?.width ?: 0}x${owner.videoFormat?.height ?: 0}",
                "mime" to owner.videoFormat?.sampleMimeType, "codecs" to owner.videoFormat?.codecs,
            ))
        }
    }

    /** 系统内存吃紧时第一时间释放首页预热槽，把内存和解码器让给主画面。 */
    private val memoryCallback = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            PlaybackDiagnostics.event("MEMORY_TRIM", "onTrimMemory level=$level", mapOf("episodeIndex" to index))
            if (level >= TRIM_MEMORY_RUNNING_CRITICAL_LEVEL) {
                // 预热槽是纯锦上添花，系统吃紧时第一时间让出解码器与内存给主画面。
                FeedWarmupHolder.releaseAll()
            }
        }

        @Deprecated("Android 14 and newer use onTrimMemory instead.")
        override fun onLowMemory() {
            PlaybackDiagnostics.event("LOW_MEMORY", "onLowMemory", mapOf("episodeIndex" to index))
            FeedWarmupHolder.releaseAll()
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    init {
        PlaybackCoordinator.register(this)
        // 选集抽屉的进度环要显示「之前看过的集」，进入时先从本地读回每集进度。
        reloadEpisodeProgress()
        PlaybackDiagnostics.beginSession(series.id, currentEpisodeId, index, false)
        PlaybackDiagnostics.event("PLAYER_SESSION_INIT", "session initialized", mapOf(
            "episodeCount" to episodes.size, "quality" to library.maxQuality,
            "autoNext" to library.autoNext,
        ))
        if (buildPlayer()) {
            runCatching { context.registerComponentCallbacks(memoryCallback) }
            // 会话级申请音频焦点：整个播放期间持有，切换播放器实例不释放。
            requestAudioFocus()
            // 续播位置必须带进第一次 prepare：之前固定从 0 开始，
            // 用户从详情页「继续观看」进来也是从头播，看起来就像进度没保存。
            prepare(index, initialPositionMs.coerceAtLeast(0L))
        }
    }

    /** 所有播放器实例共用的音频属性：媒体用途 + 电影内容类型，焦点交给会话级统一管理。 */
    private fun mediaAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    /**
     * 会话开始申请一次焦点。焦点归整个会话所有，与具体哪个 ExoPlayer 实例在播无关。
     * Android 12+ 用 AudioFocusRequest，低版本走已废弃的 requestAudioFocus；
     * 请求失败也照常播放（只是失去系统级焦点保护），不阻断用户看剧。
     */
    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        if (audioFocusHeld) return
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusRequest = request
            runCatching { manager.requestAudioFocus(request) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                manager.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN,
                )
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        }
        audioFocusHeld = granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        PlayerLog.info("requestAudioFocus granted=$audioFocusHeld api=${Build.VERSION.SDK_INT}")
    }

    /** 会话结束放弃焦点；未持有则不重复 abandon。 */
    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        if (!audioFocusHeld) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { request ->
                runCatching { manager.abandonAudioFocusRequest(request) }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching { manager.abandonAudioFocus(audioFocusListener) }
        }
        audioFocusRequest = null
        audioFocusHeld = false
        resumeOnAudioFocusGain = false
    }

    /**
     * 焦点变化处理：永久丢失/短暂丢失暂停并标记，可 duck 保持播放，重新获得时续播。
     * 恢复播放前检查 released 与标记，避免覆盖用户手动暂停或已退出会话。
     */
    private fun onAudioFocusChanged(focusChange: Int) {
        if (released) return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnAudioFocusGain) {
                    resumeOnAudioFocusGain = false
                    if (player?.isPlaying != true) runCatching { player?.play() }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (player?.isPlaying == true) {
                    resumeOnAudioFocusGain = true
                    runCatching { player?.pause() }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 短暂让路（如通知音）：保持播放，由系统混音，不暂停以避免画面一顿。
            }
        }
    }

    private fun buildPlayer(): Boolean {
        var created: ExoPlayer? = null
        return try {
            val exo = ExoPlayer.Builder(context)
                // 主播放器原来没开解码器回退：硬解初始化一失败就直接整集报废。
                .waitForSlowCodecRelease(context)
                .setRenderersFactory(renderersFactory())
                .setBandwidthMeter(bandwidthMeter)
                // 显式分档缓冲：ExoPlayer 默认 50s/50s 会在第一层 feed 起播时激进拉流，
                // 与首帧预热槽（1s/2.5s）争带宽和内存；主播放档收敛到 15s/30s。
                .setLoadControl(loadControl)
                .build()
            created = exo
            // 统一音频属性：不各自申请焦点（handleAudioFocus=false），
            // 焦点由会话级 AudioFocusRequest 统一持有，切换播放器实例不会丢焦点。
            // 主实例此前没设这个，默认也是 USAGE_MEDIA 但 contentType=UNKNOWN。
            exo.setAudioAttributes(mediaAudioAttributes(), false)
            exo.setHandleAudioBecomingNoisy(true)
            runCatching {
                exo.setWakeMode(if (keepAliveInBackground) C.WAKE_MODE_NETWORK else C.WAKE_MODE_NONE)
            }
            // 离页暂停后重建播放器不自动起播（缓冲阶段切 tab 后台播放修复）。
            exo.playWhenReady = allowAutoPlay()
            applyPlaylistPolicy(exo)
            val listener = mainListenerFor(exo)
            exo.addListener(listener)
            attachDecoderWatch(exo)
            player = exo
            activeMainListener = listener
            // 重建播放器（解码恢复/旋转/降档重建）后必须把当前画面层改绑到新实例：
            // 否则画面层仍挂着已释放的旧 ExoPlayer —— 新实例有声音，画面却永远不动/定格封面。
            feedSurfaceView?.let { view -> if (view.player !== exo) view.player = exo }
            playerView?.let { view -> if (view.player !== exo) view.player = exo }
            true
        } catch (problem: Exception) {
            created?.let { runCatching { it.release() } }
            player = null
            activeMainListener = null
            buffering = false
            ready = false
            error = "播放器初始化失败：${problem.message ?: problem::class.java.simpleName}"
            PlayerLog.error("buildPlayer 失败：${problem::class.java.simpleName}: ${problem.message}")
            false
        }
    }

    /**
     * 把解码器初始化回调挂到当前主播放器，记录实际生效的解码器名字与初始化耗时。
     * 主播放器会在重建时换实例，所以每次换实例都要重新挂。
     */
    private fun attachDecoderWatch(exo: ExoPlayer) {
        detachDecoderWatch()
        val listener = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                videoDecoderName = decoderName
                videoDecoderInitMs = initializationDurationMs
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                audioDecoderName = decoderName
            }

            // 丢帧是增量回调，累加成会话总数供调试面板显示。
            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long,
            ) {
                droppedVideoFrames += droppedFrames
            }
        }
        runCatching { exo.addAnalyticsListener(listener) }
        decoderWatch = exo to listener
        // 画面停滞看门狗：每帧只打一个时间戳，不分配任何对象、不打日志。
        // 挂在 attachDecoderWatch 里的好处：主播放器重建
        // 都会重新调用本函数，监听器自动跟随当前生效实例，绝不会留在废弃 player 上。
        val frameListener = androidx.media3.exoplayer.video.VideoFrameMetadataListener {
            _, _, _, _ -> lastVideoFrameAtMs = SystemClock.elapsedRealtime()
        }
        runCatching { exo.setVideoFrameMetadataListener(frameListener) }
        frameStallListener = frameListener
        resetFrameStall()
    }

    private fun detachDecoderWatch() {
        decoderWatch?.let { (exo, listener) -> runCatching { exo.removeAnalyticsListener(listener) } }
        // 帧监听是挂在具体 player 实例上的，必须先按旧实例摘除再清空引用。
        frameStallListener?.let { listener ->
            decoderWatch?.first?.let { exo -> runCatching { exo.clearVideoFrameMetadataListener(listener) } }
        }
        frameStallListener = null
        decoderWatch = null
        droppedVideoFrames = 0L
        resetFrameStall()
    }

    /** 换实例 / 切集 / 恢复播放时复位看门狗，避免用上一集的帧时间戳误判新集。 */
    private fun resetFrameStall() {
        lastVideoFrameAtMs = 0L
        frameStallHits = 0
        frameStallRecovered = false
        frameStallSeekAtMs = 0L
    }

    /** 软解兜底时把系统软解 codec 排到最前；平时保持系统默认优先级。 */
    private fun renderersFactory(): DefaultRenderersFactory {
        val factory = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        if (softwareDecoderForced) {
            factory.setMediaCodecSelector(
                MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                    MediaCodecUtil.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                        .sortedByDescending { it.softwareOnly }
                },
            )
        }
        return factory
    }

    /**
     * 播到一半解码器挂掉：释放当前实例，按当前进度重建。
     * 不重新解析用户的清晰度设置，只在当前这一集内自救。
     */
    /**
     * 自动降低分辨率：1080p 档长边非 8 对齐（1922/1924 等）在部分电视硬解驱动上会顶部绿块并卡死，
     * 这类片源降到低分辨率后长边 8 对齐、可正常播放。只在 1080p 档生效。
     *
     * 判据来自真值验证：1080p 长边 1920（8 倍数）不绿、1922/1924（非 8 倍数）绿；
     * 4K 3840×2160 双向 8 对齐不绿；低清档 854 虽非 8 对齐但不绿（绿屏只在 1080p 档发生）。
     *
     * 只降一次（[nonAlignedDowngraded]）：取流层若因低档全是 BYTEVC2 被过滤而仍返回 1080p，
     * 不会反复重建，而是给出「降档后仍是 1080p」的提示。切集 / 手动改清晰度会重置。
     */
    private fun maybeDowngradeNonAligned(width: Int, height: Int, atMs: Long): Boolean {
        if (!library.autoDowngradeNonAligned) return false
        if (width <= 0 || height <= 0) return false
        val longSide = maxOf(width, height)
        val is1080p = longSide in 1900..2000
        if (nonAlignedDowngraded) {
            // 本集已由前移检测降过档：这里只负责阻止重复降档（低档被过滤、仍是风险流时不再重建）。
            // 提示统一由 noticeGreenRiskIfNeeded 在「当前集确立」时按真实 videoFormat 发出，
            // 这样 playlist 过渡等不回调 STATE_READY 的路径也能覆盖。
            return false
        }
        // 本模式只在 1080p 档生效；4K / 720p / 480p 一律不参与判定。
        if (!is1080p) return false
        // 判据：长边能被 8 整除就是安全的。
        if (longSide % 8 == 0) return false
        if (released) return false
        // 只有还能往下降的档才动；已经在 720/480 就没意义（绿屏只发生在 1080p）。
        val current = effectiveQuality
        val next = when (current) {
            PlaybackQuality.AUTO_HIGH, PlaybackQuality.AUTO_COMPAT, 1080 -> 720
            else -> return false
        }
        nonAlignedDowngraded = true
        val resumeAt = atMs.coerceAtLeast(0L)
        val target = index
        val token = ++recoveryToken
        PlaybackDiagnostics.event("NONALIGNED_DOWNGRADE", "non-8-aligned 1080p, auto downgrade", mapOf(
            "size" to "${width}x${height}", "longSide" to longSide.toString(),
            "fromQuality" to current.toString(), "toQuality" to next.toString(),
            "episodeIndex" to target, "positionMs" to resumeAt.toString(),
        ))
        qualityOverride = next
        // 不设 autoDowngraded：那是解码器降档的专用锁（downgradeFor 拦截 + 软解判断）。
        // 绿屏降档只动 nonAlignedDowngraded，后续若真遇解码错误仍可正常走降档阶梯，不被锁死。
        queueJob?.cancel()
        discardQueue()
        activeMainListener?.let { listener -> runCatching { player?.removeListener(listener) } }
        activeMainListener = null
        runCatching { playerView?.player = null }
        runCatching { player?.release() }
        player = null
        error = null
        buffering = true
        ready = false
        playing = false
        position = resumeAt
        loadingLabel = "正在降低分辨率…"
        mainHandler.postDelayed({
            if (released || recoveryToken != token) return@postDelayed
            if (!buildPlayer()) return@postDelayed
            playerView?.player = player
            prepare(target, resumeAt)
        }, DECODER_RELEASE_DELAY_MS)
        return true
    }

    /**
     * 降档失败提示：按当前集真实 videoFormat 判断，覆盖所有「集确立」路径——
     * 主播放器 STATE_READY、单播放器 playlist 过渡。
     *
     * 之所以不放在 STATE_READY 兜底里：playlist 过渡是手动补参数、
     * 不回调 STATE_READY；而前移检测在非主播放流程不登记标志。改看真实宽高就不依赖这些状态，
     * 只要当前在播的是「1080p 非 8 对齐」风险流，就说明降档没成功（低档全是 BYTEVC2 被过滤）。
     * 只有开关开启时才提示；8 对齐的安全 1080p / 4K / 低清一律不提示。
     */
    private fun noticeGreenRiskIfNeeded(width: Int, height: Int) {
        if (!library.autoDowngradeNonAligned) return
        // 本集已提示过就不再重复；若残留的是上一集未消费的提示，允许本集覆盖。
        if (downgradeNotice != null && downgradeNoticeIndex == index) return
        if (!isGreenRisk(width, height)) return
        downgradeNotice = "自动降低分辨率失败，当前视频可能会引起绿屏"
        downgradeNoticeIndex = index
        PlaybackDiagnostics.event("NONALIGNED_DOWNGRADE_STILL_1080P", "still 1080p after downgrade", mapOf(
            "size" to "${width}x${height}", "episodeIndex" to index.toString(),
        ))
    }

    private fun rebuildForDecoderIssue(softwareOnly: Boolean) {
        if (released) return
        val resumeAt = runCatching { player?.currentPosition ?: position }.getOrDefault(position)
        val target = index
        val token = ++recoveryToken
        queueJob?.cancel()
        discardQueue()
        softwareDecoderForced = softwareOnly
        // 先彻底释放：同一颗解码器在旧实例刚 release 时立刻被新实例申请，成功率很低，
        // 尤其是设备本来就在资源紧张状态。这里让系统先回收，再建新实例。
        activeMainListener?.let { listener -> runCatching { player?.removeListener(listener) } }
        activeMainListener = null
        // 重建前先让 PlayerView 脱离旧实例；若新实例构建失败，View 也不会继续持有已 release 的播放器。
        runCatching { playerView?.player = null }
        detachDecoderWatch()
        runCatching { player?.release() }
        player = null
        error = null
        buffering = true
        loadingLabel = "正在切换到兼容解码"
        PlayerLog.warn("rebuildForDecoderIssue soft=$softwareOnly at=$resumeAt episode=$target")
        mainHandler.postDelayed({
            if (released || recoveryToken != token) return@postDelayed
            if (!buildPlayer()) return@postDelayed
            playerView?.player = player
            prepare(target, resumeAt)
        }, DECODER_RELEASE_DELAY_MS)
    }

    /**
     * 解码器被系统回收后的原地重开：复用同一条流，不重新取播放地址。
     *
     * 重新取流要重新解析地址、可能换到别的线路，既慢又引入新变量；而解码失败跟链路无关。
     * 复用现有 RemoteVideo 是这里最快、也最可控的一条路。
     */
    private fun retrySameStream(atMs: Long) {
        if (released) return
        val exo = player
        val video = remote
        if (exo == null || video == null) {
            // 流已经不在了（可能用户刚切集），退回完整准备流程。
            prepare(index, atMs)
            return
        }
        val target = index
        error = null
        buffering = true
        ready = false
        position = atMs.coerceAtLeast(0L)
        loadingLabel = "正在恢复播放"
        runCatching {
            exo.stop()
            exo.clearMediaItems()
            exo.setMediaSource(episodeSource(episodes[target], video))
            if (atMs > 0L) exo.seekTo(atMs)
            exo.prepare()
            exo.playWhenReady = allowAutoPlay()
            exo.setPlaybackSpeed(speed)
        }.onFailure { problem ->
            buffering = false
            error = "恢复播放失败：${problem.message ?: "未知错误"}"
        }.onSuccess {
            // clearMediaItems 会把刚排好的下一集一起清掉，队列状态必须跟着重置，
            // 否则用户按「下一集」会指向一个已经不存在的媒体项。
            queuedIndex = -1
            queuedStream = null
            queuedAppended = false
            if (index + 1 < episodes.size) queueNextEpisode(index, force = true)
        }
        PlayerLog.warn("retrySameStream at=$atMs episode=$target")
    }

    // ------------------------------------------------------------ 界面挂载

    // ------------------------------------------------------------ 界面挂载

    /** 由播放页在当前 PlayerView 创建后调用，绑定主播放器；旋转重建时同步恢复进度。 */
    fun attachPlayerView(view: PlayerView) {
        PlaybackDiagnostics.event("SURFACE_ATTACH", "view=${view.javaClass.simpleName}", mapOf("episodeIndex" to index))
        playerView = view
        if (pendingRotationRebuild != null && player == null) {
            val pending = pendingRotationRebuild!!
            pendingRotationRebuild = null
            val (target, resumeAt, wasPlaying) = pending
            rotationPauseAfterReady = !wasPlaying
            if (!released && buildPlayer()) {
                view.player = player
                prepare(target, resumeAt)
            }
        }
        view.alpha = 1f
        view.translationX = 0f
        if (view.player !== player) view.player = player
        // 会话可能先于画面视图创建：视图加入后补一次下一集预载。
        view.post {
            if (released || !ready) return@post
            if (queuedIndex == -1) queueNextEpisode(index, force = true)
        }
    }

    fun detachPlayerView(view: PlayerView) {
        PlaybackDiagnostics.event("SURFACE_DETACH", "matches=${playerView === view}", mapOf("episodeIndex" to index))
        if (playerView === view) playerView = null
    }

    /**
     * 暗场 feed 的轻量画面绑定（对齐 TV 端「切剧只换内容、不重建 surface」）。
     *
     * feed 是单画面、无方向键切集，绝不能复用 [attachPlayerView]：
     * 那套会 post queueNextEpisode、绑定全屏画面层，快速滑动时
     * 每页 AndroidView 反复 attach 就会堆积一堆预载任务、并和 switchSeries 抢同一个 surface，
     * 正是真人/漫剧/AI 频道「刷两下闪退」的根因（推荐频道池稳定、切剧少所以不复现）。
     *
     * 这里只做两件事：把当前主播放器绑到 view、同步缩放模式。不注册进 playerView，
     * 不 post 任何预载——切剧由上层 settledPage 事件驱动 switchSeries。
     */
    fun attachFeedSurface(view: PlayerView) {
        if (released) return
        CrashReporter.log(
            "FEED",
            "attachSurface view=${System.identityHashCode(view)} series=${series.id} player=${System.identityHashCode(player)}",
        )
        feedSurfaceView = view
        if (view.player !== player) view.player = player
        view.resizeMode = frameResizeMode
        view.alpha = 1f
        view.translationX = 0f
        feedSurfaceAttached = true
        // 返回首页时 surface 重绑，若播放器本就 READY/在播，首帧回调可能已错过且不补发，
        // 这里兜底确认首帧可见，避免视频层 alpha=0 永久露出封面。
        promoteFirstFrameIfReady()
    }

    /** feed 画面解绑：只断播放器引用，不碰播放页那套双层状态。 */
    fun detachFeedSurface(view: PlayerView) {
        CrashReporter.log(
            "FEED",
            "detachSurface view=${System.identityHashCode(view)} series=${series.id} bound=${view.player === player}",
        )
        // 旧页面的 onRelease 可能晚于新页面 attach（Pager 回收顺序不定）：
        // 之前无条件把 feedSurfaceAttached 清 false，会误伤刚绑定的新页面，
        // 使首帧兜底与封面撤除永久失效（声音在播、画面卡封面）。
        val isCurrent = feedSurfaceView === view
        if (view.player === player) view.player = null
        if (isCurrent) {
            feedSurfaceView = null
            feedSurfaceAttached = false
        }
    }

    /**
     * 供首页预览镜像心跳调用：只要当前确有 feed 画面层绑定、解码已出视频格式且播放器
     * READY/在播，就把首帧视为可见。Media3 的 onRenderedFirstFrame 是单点易失事件，
     * 弱网、surface 重绑、切剧都可能漏发；每 90ms 兜一次，绝不长期停留在「有声无画」。
     */
    fun ensureFeedFirstFrameVisible() {
        promoteFirstFrameIfReady()
    }

    /**
     * 首帧兜底：Media3 1.11.1 的 [Player.Listener.onRenderedFirstFrame] 是单点易失事件——
     * surface 重绑（onOutputChanged → lowerFirstFrameState(NOT_RENDERED)）或弱网视频轨迟到时
     * 不会补发，而 prepare() 又无条件把 [firstFrameReady] 归零。若只凭该回调决定封面可见性，
     * 就会出现「声音在播（STATE_READY + isPlaying）、画面层 alpha=0、永久卡在全屏海报」。
     *
     * 当播放器已 READY 且视频轨格式就绪（videoFormat != null，说明已解出画面尺寸、正在/即将出画），
     * 且 feed 画面层已绑定 surface 时，主动把首帧置为可见。正常起播时 onRenderedFirstFrame 更早
     * 置位，兜底无副作用；只在回调丢失时救回画面。
     */
    private fun promoteFirstFrameIfReady() {
        if (released || firstFrameReady || !feedSurfaceAttached) return
        val exo = player ?: return
        // 画面层仍绑在旧实例上时不能置位（否则撤掉封面只露出黑屏/旧画面）。
        if (feedSurfaceView?.player !== exo) return
        val hasVideo = exo.videoFormat != null ||
            (exo.videoSize.width > 0 && exo.videoSize.height > 0) ||
            runCatching { exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) }.getOrDefault(false)
        if (hasVideo &&
            (exo.playbackState == Player.STATE_READY || exo.isPlaying)
        ) {
            firstFrameReady = true
            loadControl.endFastStart()
            PlaybackDiagnostics.event(
                "FEED_FIRST_FRAME_FALLBACK",
                "promote firstFrameReady on READY+videoFormat (onRenderedFirstFrame lost)",
                mapOf("episodeIndex" to index, "positionMs" to exo.currentPosition),
            )
        }
    }

    private fun friendlyError(error: PlaybackException): String {
        val raw = (error.cause?.message ?: error.message).orEmpty()
        return when {
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ->
                "视频解码中断，已尝试自动恢复。请重试或换一集"
            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                "当前设备无法解码该视频，可尝试降低清晰度"
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "网络连接中断，请检查网络后重试"
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "视频服务器返回异常，请稍后重试"
            raw.contains("分段", true) -> raw
            else -> "播放失败：${raw.take(80)}"
        }
    }

    fun prepare(targetIndex: Int, startMs: Long) {
        if (released) return
        if (targetIndex !in episodes.indices) return
        // 起播优先：压制后台弹幕预热，把 JS runtime 并发让给取流与首帧。
        DanmakuCache.notePlaybackStarted()
        // 新一轮准备重置首帧状态：递增 generation、归零 ready，保证首帧事件与当前剧/集对应。
        firstFrameGeneration += 1
        firstFrameReady = false
        // 剧内 5 集批地址预热前移到起播之前（不阻塞本次取流，全部走 JsPriority.BACKGROUND）：
        // 之前放在 STATE_READY 之后再 delay 350ms，晚于 queueNextEpisode 的第 2 集现场解析，
        // 导致起播后马上点下一集仍要现跑 resolveMedia。暗场共享会话由 warmImmersiveNeighbors 负责。
        if (!startupMode || !singleViewMode) {
            val key = "${series.id}|$targetIndex|${episodes.getOrNull(targetIndex).orEmpty()}"
            if (key != upcomingWarmKey) {
                upcomingWarmKey = key
                onEpisodeReady?.invoke(series.id, episodes, targetIndex)
            }
        }
        PlaybackDiagnostics.event("PREPARE_BEGIN", "prepare target=${targetIndex + 1}", mapOf(
            "fromIndex" to index, "targetIndex" to targetIndex, "startMs" to startMs,
            "queuedIndex" to queuedIndex, "queuePreparingIndex" to queuePreparingIndex,
        ))
        // 任何一次新的准备都让之前挂着的解码恢复、跨季取季任务作废，
        // 避免用户在跨季 IO 期间手动切集后，迟到的下一季结果覆盖当前播放。
        recoveryToken += 1
        crossSeasonToken += 1
        // 新 prepare 立即作废上一轮阻塞取流，即使 coroutine cancel 不能中断底层 IO。
        loadGeneration += 1
        loadJob?.cancel()
        loadJob = null
        // 目标正是同一播放器 playlist 里预载好的下一集，直接前进，不重建。
        if (startMs == 0L && switchToQueued(targetIndex)) {
            loadControl.endFastStart()
            return
        }
        switchingTo = -1
        // 用户抢先点下一集时，+1 的预载往往还在解析/建连中。接管这条在途预载，
        // 而不是 discardQueue 取消它再现场重解析一遍——后者正是「每集都要解析缓冲」的根因。
        val inflight = queueInFlight?.takeIf { queuePreparingIndex == targetIndex && it.isActive }
        if (inflight != null) queueInFlight = null
        // 首帧优先小缓冲：切剧/手动切集先用 1s/2.5s 抢出第 0 帧，出画后恢复主档。
        loadControl.beginFastStart()
        val episodeId = episodes[targetIndex]
        // 消费待避让地址：仅当它属于本集时才用，防止切集后把上一集的死地址传给新集。
        // 走到这里说明不会走上面的 playlist 队列接管捷径，确实要重新取流。
        val avoidForThis = pendingAvoidUrl?.takeIf { it.first == episodeKey(episodeId) }?.second
        if (avoidForThis != null) pendingAvoidUrl = null
        if (index != targetIndex) {
            // 换集重新给一次降档机会：上一集被降档不代表这一集也不行。
            autoDowngraded = false
            qualityOverride = null
            failedQualityLabel = ""
            decodeRetries = 0
            sourceRetries = 0
            errorKind = ""
        }
        if (index != targetIndex || duration > 0 || position > 0) saveLeavingEpisode(targetIndex)
        index = targetIndex
        error = null
        buffering = true
        ready = false
        position = startMs.coerceAtLeast(0L)
        duration = 0L
        loadingLabel = if (inflight != null) "正在切换第 ${targetIndex + 1} 集" else "正在解析第 ${targetIndex + 1} 集"
        loadJob?.cancel()
        stopDanmaku()
        danmakuLoaded = 0
        // 先停止并清空旧 MediaSource，再关闭其 RemoteVideo，避免旧数据源仍在读取时断流。
        player?.let { exo ->
            PlaybackDiagnostics.event("PLAYER_CLEAR_BEGIN", "stop and clear before prepare", mapOf("mediaItemCount" to exo.mediaItemCount, "currentMediaItemIndex" to exo.currentMediaItemIndex))
            runCatching { exo.playWhenReady = false }
            runCatching { exo.stop() }
            runCatching { exo.clearMediaItems() }
            PlaybackDiagnostics.event("PLAYER_CLEAR_END", "media items cleared")
        }
        // clearMediaItems() 会异步释放 MediaSource/DataSource；旧 RemoteVideo 延迟退役，
        // 给正在退出的读取回调留出收尾窗口，避免切集瞬间把旧流强制 close。
        remote?.let(::releaseSoon)
        remote = null
        if (inflight != null) {
            // 保留在途预载协程，只清掉已追加进 playlist 的旧引用，避免误取消正在解析的下一集。
            queuedIndex = -1
            queuedStream = null
            queuedAppended = false
        } else {
            discardQueue()
        }
        player?.let(::applyPlaylistPolicy)
        val requestGeneration = loadGeneration
        loadJob = scope.launch {
            // Retain ownership outside withContext: cancellation may win during dispatch back to Main.
            val pending = AtomicReference<PreparedStream?>(null)
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (inflight != null) {
                            PlaybackDiagnostics.event("QUEUE_TAKEOVER", "await inflight next-episode preload", mapOf("targetIndex" to targetIndex))
                            inflight.await()
                        } else {
                            createPreparedStream(repository.http, episodeId, primaryPlayback = true, avoidUrl = avoidForThis)
                        }.also(pending::set)
                    }
                }
                if (released || loadGeneration != requestGeneration) return@launch
                result.onSuccess { preparedStream ->
                    qualityLabel = preparedStream.quality
                    if (autoDowngraded && !softwareDecoderForced &&
                        failedQualityLabel.isNotEmpty() && preparedStream.quality == failedQualityLabel
                    ) {
                        PlayerLog.warn("降档未换流（${preparedStream.quality}），直接切软解")
                        pending.compareAndSet(preparedStream, null)
                        runCatching { preparedStream.video.close() }
                        rebuildForDecoderIssue(softwareOnly = true)
                        return@onSuccess
                    }
                    remote = preparedStream.video
                    pending.compareAndSet(preparedStream, null)
                    attach(preparedStream.video, targetIndex, startMs)
                }.onFailure { failure ->
                    val message = failure.message.orEmpty()
                    val fatal = message.contains("不支持", true) || message.contains("解码", true) ||
                        message.contains("未缓存", true) || message.contains("尚未缓存", true)
                    // 解析自愈：进第二层 / 切集后的首次解析（createPreparedStream → resolveMedia）
                    // 一旦失败，旧实现直接置 error 卡死，用户只能反复手点「重试」——即「不自愈、
                    // 一直解析」。这里对齐播放中地址失效的 source retry：非致命失败做有限次退避
                    // 重试 + 让地址缓存失效换线；次数封顶，避免真的无限解析。
                    if (!fatal && sourceRetries < MAX_SOURCE_RETRIES &&
                        !released && loadGeneration == requestGeneration
                    ) {
                        sourceRetries += 1
                        val token = ++recoveryToken
                        error = null
                        errorKind = ""
                        buffering = true
                        loadingLabel = "解析未成功，正在重试 ${sourceRetries}/${MAX_SOURCE_RETRIES}"
                        PlaybackDiagnostics.event("RESOLVE_RETRY", "解析失败自愈重试", mapOf(
                            "episodeIndex" to targetIndex,
                            "attempt" to sourceRetries,
                            "reason" to message.take(160),
                        ))
                        invalidateStreamAddress()
                        mainHandler.postDelayed({
                            if (released || loadGeneration != requestGeneration || recoveryToken != token) return@postDelayed
                            prepare(targetIndex, startMs)
                        }, SOURCE_RETRY_BASE_MS * sourceRetries)
                    } else {
                        buffering = false
                        error = when {
                            fatal -> message
                            else -> "无法获取播放地址：${message.takeIf { it.isNotBlank() } ?: "未知错误"}"
                        }
                    }
                }
            } finally {
                pending.getAndSet(null)?.video?.let { runCatching { it.close() } }
            }
        }
    }

    private fun attach(prepared: RemoteVideo, targetIndex: Int, startMs: Long) {
        if (released) {
            runCatching { prepared.close() }
            return
        }
        val exo = player
        if (exo == null) {
            runCatching { prepared.close() }
            buffering = false
            error = "播放器尚未初始化，请重试"
            return
        }
        try {
            exo.setMediaSource(episodeSource(episodes[targetIndex], prepared))
            if (startMs > 0L) exo.seekTo(startMs)
            exo.prepare()
            // 离页暂停后异步 attach 不自动起播：否则会顶掉切 tab 时的暂停，后台偷偷播放。
            exo.playWhenReady = allowAutoPlay()
            exo.setPlaybackSpeed(speed)
            loadingLabel = ""
        } catch (problem: Exception) {
            // MediaSource/Player 可能在切页或重建边界失效；把异常收敛到播放错误状态，
            // 不让 IllegalStateException 从主线程直接导致应用闪退。
            runCatching { exo.stop() }
            runCatching { exo.clearMediaItems() }
            if (remote === prepared) {
                remote = null
                releaseSoon(prepared)
            } else {
                runCatching { prepared.close() }
            }
            buffering = false
            ready = false
            playing = false
            error = "播放器准备失败：${problem.message ?: problem::class.java.simpleName}"
            PlayerLog.error("attach 失败：${problem::class.java.simpleName}: ${problem.message}")
        }
    }

    // ------------------------------------------------------------ 单实例 playlist 预载

    /**
     * 把下一集作为第二个 MediaItem 追加到同一个播放器队列，用 PreloadConfiguration
     * 在当前集播放期间预载；播完自动过渡，手动切集直接前进。
     */
    private fun queueNextEpisode(current: Int, force: Boolean = false) {
        PlaybackDiagnostics.event("QUEUE_REQUEST", "queue next episode", mapOf(
            "currentIndex" to current, "nextIndex" to current + 1, "force" to force,
            "queuedIndex" to queuedIndex,
            "preparingIndex" to queuePreparingIndex, "jobActive" to (queueJob?.isActive == true),
        ))
        if (released) return
        // 单播放器 playlist 预载是唯一的连播预载路径。
        // 该开关只决定是否启用第二路解码器；单播放器始终提前准备下一集。
        val nextIndex = current + 1
        if (nextIndex > episodes.lastIndex) {
            discardQueue()
            return
        }
        if (queuedIndex == nextIndex && queuedStream != null) return
        if (queuePreparingIndex == nextIndex && queueJob?.isActive == true) return
        val exo = player ?: return
        discardQueue()
        val targetId = episodes[nextIndex]
        val requestGeneration = ++queueGeneration
        queuePreparingIndex = nextIndex
        val result = CompletableDeferred<PreparedStream>()
        queueInFlight = result
        PlaybackDiagnostics.event("QUEUE_START", "fetch next episode", mapOf("targetIndex" to nextIndex, "generation" to requestGeneration))
        queueJob = scope.launch {
            val pending = AtomicReference<PreparedStream?>(null)
            try {
                val prepared = withContext(Dispatchers.IO) {
                    // 剧内 5 集批预热正在后台把 +1 完整地址落进 90s 缓存；最多短候 600ms，
                    // 命中后 createPreparedStream 直接零解析，避免提前发一路 INTERACTIVE
                    // resolveMedia 抢闸门/现场解析。超时仍走原路径，不影响可用性。
                    val cacheId = episodeKey(targetId)
                    val deadline = SystemClock.elapsedRealtime() + QUEUE_CACHE_WAIT_MS
                    while (isActive && SystemClock.elapsedRealtime() < deadline &&
                        HongguoJsStreamSource.peek(cacheId, effectiveQuality) == null
                    ) {
                        delay(60L)
                    }
                    runCatching {
                        createPreparedStream(repository.http, targetId, aheadBytes = preloadAheadBytes())
                            .also(pending::set)
                            .also { it.video.warm() } // 启动后台预读：切集后首帧到连续播放不断流
                    }.getOrNull()
                }
                if (released || queueGeneration != requestGeneration || prepared == null) {
                    if (queueGeneration == requestGeneration) queuePreparingIndex = -1
                    result.completeExceptionally(java.io.IOException("下一集预载未完成"))
                    return@launch
                }
                queuePreparingIndex = -1
                // 先把流从 finally 的兜底关闭里移出所有权，再交出结果：
                // 用户抢先点下一集时 prepare 会等待并接管它，绝不能在这里被误关。
                pending.compareAndSet(prepared, null)
                result.complete(prepared)
                if (index != current) return@launch
                queuedIndex = nextIndex
                queuedStream = prepared
                PlaybackDiagnostics.event("QUEUE_READY", "next episode stream prepared", mapOf("targetIndex" to nextIndex, "quality" to prepared.quality, "autoNext" to library.autoNext))
                queuedAppended = false
            // 自动连播开启才加入 playlist。关闭自动连播时仅缓存 RemoteVideo，
            // 手动按「下一集」仍可直接复用预载，但播放器不会自己跳集。
            if (library.autoNext) {
                runCatching { exo.removeMediaItems(0, exo.currentMediaItemIndex) }
                if (force) runCatching {
                    exo.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(PLAYLIST_PRELOAD_US))
                }
                runCatching { exo.addMediaSource(episodeSource(targetId, prepared.video)) }
                    .onSuccess { queuedAppended = true }
                    .onFailure {
                        queuedIndex = -1
                        queuedStream = null
                        queuedAppended = false
                        runCatching { prepared.video.close() }
                    }
            }
            } finally {
                pending.getAndSet(null)?.video?.let { runCatching { it.close() } }
            }
        }
    }

    /**
     * 手机端上一集预载：与下一集不同，它不能追加进单播放器 playlist，
     * 只把已解析并预热好的 RemoteVideo 缓存起来，点「上一集」时直接接管，零现场解析。
     */
    private fun queuePreviousEpisode(current: Int) {
        if (released || current <= 0) {
            discardPrevious()
            return
        }
        val prevIndex = current - 1
        if (previousPrepared != null && previousPreparingIndex == prevIndex) return
        if (previousPreparingIndex == prevIndex && previousJob?.isActive == true) return
        discardPrevious()
        val targetId = episodes[prevIndex]
        val generation = ++previousGeneration
        previousPreparingIndex = prevIndex
        previousJob = scope.launch {
            val cacheId = episodeKey(targetId)
            val deadline = SystemClock.elapsedRealtime() + QUEUE_CACHE_WAIT_MS
            // 让 +1 与当前集先拿资源，再短候上一集地址落缓存。
            delay(200L)
            while (isActive && SystemClock.elapsedRealtime() < deadline &&
                HongguoJsStreamSource.peek(cacheId, effectiveQuality) == null
            ) {
                delay(60L)
            }
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    createPreparedStream(repository.http, targetId, aheadBytes = PRELOAD_AHEAD_DEFAULT_BYTES)
                        .also { it.video.warm() }
                }.getOrNull()
            }
            if (released || previousGeneration != generation || prepared == null) {
                if (previousGeneration == generation) previousPreparingIndex = -1
                prepared?.video?.let { runCatching { it.close() } }
                return@launch
            }
            previousPrepared = prepared
            previousPreparingIndex = -1
            PlaybackDiagnostics.event("PREVIOUS_READY", "previous episode stream prepared", mapOf(
                "targetIndex" to prevIndex, "quality" to prepared.quality,
            ))
        }
    }

    private fun discardPrevious() {
        previousGeneration += 1
        previousJob?.cancel()
        previousJob = null
        previousPreparingIndex = -1
        previousPrepared?.video?.let(::releaseSoon)
        previousPrepared = null
    }

    /** 消费一份已预载好的流并直接 attach；供下一集缓存与上一集缓存共用。 */
    private fun attachPreparedStream(prepared: PreparedStream, targetIndex: Int): Boolean {
        val exo = player ?: return false
        switchingTo = -1
        saveLeavingEpisode(targetIndex)
        val previous = remote
        index = targetIndex
        error = null
        errorKind = ""
        position = 0L
        duration = 0L
        buffering = true
        ready = false
        resetFrameStall()
        loadingLabel = "正在切换第 ${targetIndex + 1} 集"
        loadJob?.cancel()
        stopDanmaku()
        danmakuLoaded = 0
        runCatching { exo.playWhenReady = false }
        runCatching { exo.stop() }
        runCatching { exo.clearMediaItems() }
        discardQueue()
        remote = prepared.video
        qualityLabel = prepared.quality
        nonAlignedDowngraded = prepared.greenDowngraded
        previous?.let(::releaseSoon)
        applyPlaylistPolicy(exo)
        attach(prepared.video, targetIndex, 0L)
        return true
    }

    /** 目标集已在队列里且就是下一项：直接前进，由 onMediaItemTransition 统一收尾。 */
    private fun switchToQueued(targetIndex: Int): Boolean {
        val exo = player ?: return false
        if (switchingTo == targetIndex && SystemClock.elapsedRealtime() - switchingAt < SWITCH_GUARD_MS) return true
        // 上一集命中手机端预载缓存：直接接管，不走现场解析。
        if (targetIndex == index - 1) {
            val prepared = previousPrepared ?: return false
            previousPrepared = null
            previousJob?.cancel()
            previousJob = null
            return attachPreparedStream(prepared, targetIndex)
        }
        if (queuedIndex != targetIndex || queuedStream == null) return false

        // autoNext 关闭时只做预解析缓存，不追加 playlist；手动切集直接消费缓存流。
        if (!queuedAppended) {
            val prepared = queuedStream ?: return false
            queuedStream = null
            queuedIndex = -1
            queuedAppended = false
            return attachPreparedStream(prepared, targetIndex)
        }

        val nextItem = exo.currentMediaItemIndex + 1
        if (nextItem >= exo.mediaItemCount) return false
        if (exo.getMediaItemAt(nextItem).mediaId != episodes[targetIndex]) return false
        switchingTo = targetIndex
        switchingAt = SystemClock.elapsedRealtime()
        if (!runCatching { exo.seekToNextMediaItem() }.isSuccess) {
            switchingTo = -1
            return false
        }
        mainHandler.postDelayed({
            if (!released && switchingTo == targetIndex && index != targetIndex) {
                switchingTo = -1
                prepare(targetIndex, 0L)
            }
        }, SWITCH_FALLBACK_MS)
        return true
    }

    /** 队列过渡完成：把界面状态、进度、弹幕、数据源全部换到新集，并继续预载再下一集。 */
    private fun applyEpisodeTransition(newIndex: Int) {
        if (newIndex !in episodes.indices) return
        PlaybackDiagnostics.event("EPISODE_TRANSITION_BEGIN", "playlist transition", mapOf(
            "fromIndex" to index, "toIndex" to newIndex, "queuedIndex" to queuedIndex,
            "queuePreparingIndex" to queuePreparingIndex, "mediaItemCount" to (player?.mediaItemCount ?: -1),
        ))
        switchingTo = -1
        val queued = queuedStream?.takeIf { queuedIndex == newIndex }
        saveLeavingEpisode(newIndex)
        val previous = remote
        index = newIndex
        error = null
        position = 0L
        duration = 0L
        buffering = true
        ready = false
        nonAlignedDowngraded = false
        resetFrameStall() // 切集不换 player 实例，帧时间戳必须清零，避免用旧集最后一帧误判新集。
        loadingLabel = ""
        stopDanmaku()
        danmakuLoaded = 0
        if (queued != null) {
            remote = queued.video
            qualityLabel = queued.quality
            // 预载流降档发生在取流阶段（未登记全局标志），切上来时恢复，供调试面板正确显示。
            nonAlignedDowngraded = queued.greenDowngraded
            queuedIndex = -1
            queuedStream = null
            queuedAppended = false
        }
        if (queued == null) remote = null
        previous?.let(::releaseSoon)
        val exo = player
        if (exo != null && exo.playbackState == Player.STATE_READY) {
            runCatching {
                duration = exo.duration.coerceAtLeast(0L)
                exo.videoFormat?.let { format ->
                    videoWidth = format.width
                    videoHeight = format.height
                    videoBitrate = format.bitrate
                    videoFrameRate = format.frameRate
                    videoCodec = prettyCodec(format.sampleMimeType, format.codecs)
                    hdrLabel = when (format.colorInfo?.colorTransfer) {
                        C.COLOR_TRANSFER_ST2084 -> "HDR10"
                        C.COLOR_TRANSFER_HLG -> "HLG"
                        else -> "SDR"
                    }
                    videoBitDepth = if (hdrLabel == "SDR") 8 else 10
                    exo.audioFormat?.let { af ->
                        audioCodec = prettyCodec(af.sampleMimeType, af.codecs)
                        audioChannels = af.channelCount
                    }
                    // playlist 过渡不回调 STATE_READY，按真实宽高补一次降档失败提示。
                    noticeGreenRiskIfNeeded(format.width, format.height)
                }
            }
            ready = true
            buffering = false
            startDanmaku()
        }
        PlaybackDiagnostics.event("EPISODE_TRANSITION_END", "playlist transition applied", mapOf("episodeIndex" to index, "hasQueuedStream" to (queued != null)))
        queueNextEpisode(newIndex)
        if (com.hongguotv.nativeapp.DeviceFormDetector.detect(context) !=
            com.hongguotv.nativeapp.DeviceForm.TV
        ) {
            queuePreviousEpisode(newIndex)
        }
    }

    /** 关闭预载通道：把已追加的下一集从队列里摘掉，再释放它的数据源。 */
    private fun discardQueue() {
        queueGeneration += 1
        queueJob?.cancel()
        queueJob = null
        queueInFlight?.completeExceptionally(java.io.IOException("预载队列已放弃"))
        queueInFlight = null
        queuePreparingIndex = -1
        val exo = player
        val targetId = episodes.getOrNull(queuedIndex)
        // 只有实际追加进 playlist 的项目才需要摘除；未追加的缓存仅释放数据源。
        if (queuedAppended && exo != null && targetId != null) {
            for (i in exo.mediaItemCount - 1 downTo 0) {
                if (i != exo.currentMediaItemIndex && exo.getMediaItemAt(i).mediaId == targetId) {
                    runCatching { exo.removeMediaItem(i) }
                }
            }
        }
        queuedIndex = -1
        queuedAppended = false
        queuedStream?.video?.let(::releaseSoon)
        queuedStream = null
        discardPrevious()
    }

    /** 切集后旧数据源可能仍被上一个 MediaItem 的 MediaSource 引用，延后关闭。 */
    private fun releaseSoon(video: RemoteVideo) {
        PlaybackDiagnostics.event("REMOTE_RELEASE_SCHEDULED", "remote close scheduled after 800ms", mapOf("delayMs" to 800L, "episodeIndex" to index))
        retiredRemotes += video
        mainHandler.postDelayed({
            retiredRemotes.remove(video)
            PlaybackDiagnostics.event("REMOTE_RELEASE_BEGIN", "closing retired RemoteVideo")
            closeRemote(video)
            PlaybackDiagnostics.event("REMOTE_RELEASE_END", "retired RemoteVideo closed")
        }, 800L)
    }

    /** 给同一播放器实例配置 playlist 预载深度。 */
    private fun applyPlaylistPolicy(exo: ExoPlayer) {
        runCatching {
            exo.setPreloadConfiguration(
                ExoPlayer.PreloadConfiguration(PLAYLIST_PRELOAD_US)
            )
        }
    }

    private fun episodeSource(id: String, video: RemoteVideo): MediaSource {
        // 已离线缓存的集：直接读本地明文 MP4，不走网络/解密。
        // 公共下载目录里的缓存是 content:// URI（MediaStore），私有目录/旧系统是文件路径。
        // 若原分集已删除但存在合并产物，则读取合并文件并用 ClippingMediaSource 裁出本集区间，
        // 使切换、续播、下一集仍按普通单集时间轴工作。
        val manager = com.hongguotv.nativeapp.ui.data.MobileDownloadManager.get(context)
        val localCached = manager.localPath(series.id, id)
        val merged = if (localCached == null) manager.mergedSegmentFor(series.id, id) else null
        val localPath = localCached ?: merged?.path
        val localUri = localPath?.let { p ->
            if (p.startsWith("content://")) android.net.Uri.parse(p)
            else android.net.Uri.fromFile(java.io.File(p))
        }
        val item = MediaItem.Builder()
            .setMediaId(id)
            .setUri(
                localUri
                    ?: android.net.Uri.parse("hongguotv://episode/$id?q=${android.net.Uri.encode(video.info.quality.ifBlank { "auto" })}")
            )
            .setMimeType(MimeTypes.VIDEO_MP4)
            .build()
        val source = ProgressiveMediaSource.Factory(
            VideoPlaybackCache.dataSourceFactory(context, video, localPath = localPath)
        ).createMediaSource(item)
        if (merged == null) return source
        return ClippingMediaSource.Builder(source)
            .setStartPositionUs(merged.startUs)
            .setEndPositionUs(merged.endUs)
            .build()
    }

    /** 关闭流；主链路共享 repository.http，不在此表登记。 */
    private fun closeRemote(video: RemoteVideo) {
        runCatching { video.close() }
    }

    // ---------------------------------------------------------------- 弹幕

    fun attachDanmaku(view: DanmakuRenderer) {
        // 旋转 key 重建会产生全新的 DanmakuView 实例。旧 loader 曾 bind 在已销毁的旧 view 上，
        // 而 startDanmaku 有同集去重（loader!=null && key 相同 → return）：若不处理，新 view
        // 的 startDanmaku 会直接 return、永远 bind 不到 loader（日志 attached 恢复后仍
        // loader=false 的根因）。故检测到新实例时清掉旧 loader 与去重键，强制重新 bind。
        if (danmakuView !== view) {
            danmakuLoader?.cancel()
            danmakuLoader = null
            danmakuKey = ""
        }
        danmakuView = view
        // 页面级激活驱动：只在这里开 tick，旋转/切集都不碰。
        view.activate(true)
        applyDanmakuPrefs()
        view.setBlockedFilter { extras.blocks(it) }
        startDanmaku()
    }

    /** 局域网实时弹幕：直接叠加到当前弹幕宿主的独立通道，不碰官方弹幕调度。 */
    fun showRemoteDanmaku(
        text: String,
        color: Int? = null,
        position: Int = 0,
        repeat: Int = 1,
    ) {
        danmakuView?.showRemote(text, color, position, repeat)
    }

    /** 离开弹幕宿主（退出播放页）时停驱动并彻底释放引用，含 View 持有的 Activity context。
     *  旋转由 PlayerScreen 的 key(needsTexture) 处理：会新建 View 并重新 attachDanmaku，
     *  不依赖旧引用，所以这里置 null 是安全的。 */
    fun detachDanmaku(view: DanmakuRenderer) {
        if (danmakuView === view) {
            danmakuLoader?.cancel()
            danmakuLoader = null
            danmakuKey = ""
            runCatching { view.unbind() }
            view.activate(false)
            danmakuView = null
        }
    }

    private fun applyDanmakuPrefs() {
        val view = danmakuView ?: return
        view.applyPrefs(library.danmakuOpacity, library.danmakuFont, library.danmakuSpeed, library.danmakuRows)
        view.setColorMode(extras.danmakuColorMode)
        view.setMergeRepeat(library.danmakuMergeRepeat)
        view.setMergeRules(
            showN = library.danmakuShowN,
            focus = library.danmakuFocus,
            windowSec = library.danmakuWindowSec,
            threshold = library.danmakuFocusThreshold,
            holdSteps = library.danmakuHoldSteps,
        )
        view.setFocusAppearance(
            scaleIdx = library.danmakuFocusScale,
            slotsIdx = library.danmakuFocusSlots,
            fontColorMode = library.danmakuFocusFontColor,
            bgMode = library.danmakuFocusBg,
            bgAlphaIdx = library.danmakuFocusBgAlpha,
            posIdx = library.danmakuFocusPosition,
        )
        view.setCommentFocus(library.danmakuCommentFocus)
    }

    // --- 播放页内联弹幕面板 ---
    // 面板就在画面里调，不再把用户甩到设置页：数值写回 library/extras（与设置页同一份偏好、
    // 同样落盘），再立刻 applyDanmakuPrefs()，本集画面马上跟着变。
    // 镜像成 Compose state，左右键改完面板上的数字才能即时刷新。

    var danmakuOpacity by mutableIntStateOf(library.danmakuOpacity)
        private set
    var danmakuFont by mutableIntStateOf(library.danmakuFont)
        private set
    var danmakuSpeed by mutableIntStateOf(library.danmakuSpeed)
        private set
    var danmakuRows by mutableIntStateOf(library.danmakuRows)
        private set
    var danmakuColor by mutableIntStateOf(extras.danmakuColorMode)
        private set
    var danmakuFocus by mutableStateOf(library.danmakuFocus)
        private set

    fun changeDanmakuOpacity(value: Int) {
        danmakuOpacity = DanmakuPrefs.opacity(value)
        library.danmakuOpacity = danmakuOpacity
        applyDanmakuPrefs()
    }

    fun changeDanmakuFont(value: Int) {
        danmakuFont = DanmakuPrefs.font(value)
        library.danmakuFont = danmakuFont
        applyDanmakuPrefs()
    }

    fun changeDanmakuSpeed(value: Int) {
        danmakuSpeed = DanmakuPrefs.speed(value)
        library.danmakuSpeed = danmakuSpeed
        applyDanmakuPrefs()
    }

    fun changeDanmakuRows(value: Int) {
        danmakuRows = DanmakuPrefs.rows(value)
        library.danmakuRows = danmakuRows
        applyDanmakuPrefs()
    }

    /** 颜色取值 0=默认、1=多彩、2..9=八种单色，与设置页同一套编号。 */
    fun changeDanmakuColor(value: Int) {
        danmakuColor = value.coerceIn(0, 9)
        extras.danmakuColorMode = danmakuColor
        applyDanmakuPrefs()
    }

    /** 合并弹幕总开关，切换后统一下发渲染器重排当前窗口（含全部合并规则）。 */
    fun changeDanmakuMergeRepeat(value: Boolean) {
        danmakuMergeRepeat = value
        library.danmakuMergeRepeat = value
        applyDanmakuPrefs()
    }

    /** 焦点弹幕开关，切换后统一下发渲染器即时生效（与设置页共用同一份 library 偏好）。 */
    fun changeDanmakuFocus(value: Boolean) {
        danmakuFocus = value
        library.danmakuFocus = value
        applyDanmakuPrefs()
    }

    fun resetDanmakuStyle() {
        changeDanmakuOpacity(DanmakuPrefs.OPACITY_DEFAULT)
        changeDanmakuFont(DanmakuPrefs.FONT_DEFAULT)
        changeDanmakuSpeed(DanmakuPrefs.SPEED_DEFAULT)
        changeDanmakuRows(DanmakuPrefs.ROWS_DEFAULT)
        changeDanmakuColor(0)
        changeDanmakuMergeRepeat(false)
    }

    private fun startDanmaku() {
        val view = danmakuView ?: return
        if (!danmakuEnabled || currentEpisodeId.isBlank()) {
            danmakuLoader?.cancel()
            danmakuLoader = null
            danmakuKey = ""
            runCatching { view.unbind() }
            return
        }
        // 有些片源（HLS / 直播切片）拿不到时长，duration 一直是 0；
        // 给一个足够长的兜底时长，让弹幕先跑起来。
        val span = if (duration > 0L) duration else UNKNOWN_DURATION_MS
        val key = "$currentEpisodeId@$span"
        if (danmakuLoader != null && danmakuKey == key) return
        danmakuLoader?.cancel()
        applyDanmakuPrefs()
        val loader = DanmakuLoader(danmakuSource, series.id, currentEpisodeId, span)
        danmakuLoader = loader
        danmakuKey = key
        // 时钟与播放态都读 player 实时值：旋转重建后 player 字段自动指向新实例，
        // 不依赖 UI 快照或外部事件同步。
        view.bind(
            loader,
            { runCatching { player?.currentPosition }.getOrNull()?.coerceAtLeast(0L) ?: position },
            { p -> scope.launch(Dispatchers.IO) { runCatching { loader.loadUpTo(p) } } },
            playing,
            { (runCatching { player?.isPlaying }.getOrNull() == true) || playing },
        )
        scope.launch(Dispatchers.IO) {
            runCatching { loader.loadUpTo(position) }
        }
        // 当前集普通评论 → 焦点弹幕来源。异步拉取，完成后确认仍是本集、view 仍是当前实例，
        // 避免切集/旋转的迟到结果把旧集评论灌进新集。失败/空列表则本集不弹评论焦点。
        val focusSeriesId = series.id
        val focusVid = currentEpisodeId
        scope.launch(Dispatchers.IO) {
            val items = runCatching { loadCommentFocus(focusSeriesId, focusVid) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (danmakuKey != key || danmakuView !== view || items.isEmpty()) return@withContext
                view.submitCommentFocus(items)
            }
        }
    }

    private fun stopDanmaku() {
        danmakuLoader?.cancel()
        danmakuLoader = null
        danmakuKey = ""
        runCatching { danmakuView?.unbind() }
    }

    /**
     * 画面停滞看门狗：每 400ms 心跳调用一次。
     *
     * 现象：播一会儿后画面冻结，但声音照常、进度条继续走、且不自动切下一集。
     * 根因是 video renderer 停摆——音频时钟独立推进，而 Media3 要等所有 renderer
     * 排空才进 STATE_ENDED，视频卡住就永远等不到，于是既不刷新也不切集。
     *
     * 这里不猜具体根因（硬解 buffer 累积 / surface 变换滞后 / codec 被回收 / 预载竞争
     * 都可能），只认最终事实：播放中却长时间没有新帧渲染。命中后先 seekTo 强制
     * 解码器 flush 重出帧（复用同一 player，内存零增长），连续自愈无效才降级重建。
     *
     * 全部判断都靠已有时钟和状态字段，不分配对象；帧回调本身只写一个 Long 时间戳。
     */
    private fun checkFrameStall(exo: ExoPlayer) {
        val lastFrameAt = lastVideoFrameAtMs
        // 守卫 1：只有「确实在播放」才检测。暂停/缓冲/未就绪/出错时无帧是正常的。
        val inNormalPlayback = ready && !buffering && error.isNullOrEmpty() &&
            exo.playbackState == Player.STATE_READY && exo.isPlaying
        // 守卫 2：片尾区间交给正常的 STATE_ENDED / 预载过渡处理，不在这里 seek，避免抢切集。
        val nearEnd = duration > 0L && position >= duration - 3_000L
        // 守卫 5：还没收到过任何帧（刚建实例/刚复位），没有判断依据。
        // 注意：守卫命中时只清「连续命中计数」，绝不清 frameStallRecovered / frameStallSeekAtMs。
        // 否则 seek 自愈后的缓冲窗口（!inNormalPlayback）会把「已自愈一次」的标记擦掉，
        // 使第二次命中仍走 seek 而非降级，retrySameStream 在该场景永远不可达（F1）。
        if (!inNormalPlayback || nearEnd || lastFrameAt <= 0L) {
            if (frameStallHits > 0) frameStallHits = 0
            return
        }
        val nowMs = SystemClock.elapsedRealtime()
        val silentMs = nowMs - lastFrameAt
        if (silentMs < VIDEO_STALL_THRESHOLD_MS) {
            // 有帧在正常渲染：本轮停滞结束（含此前的 seek 自愈成功），清干净整套标记，
            // 让下一次真卡顿时能重新获得一次 seek 机会。
            if (frameStallHits > 0 || frameStallRecovered || frameStallSeekAtMs > 0L) {
                frameStallHits = 0
                frameStallRecovered = false
                frameStallSeekAtMs = 0L
            }
            return
        }
        // silentMs 已超阈值且仍在正常播放态 → 确实长时间无帧。
        // 已经自愈过一次：先过观察期，再降级走现有的解码器原地重开路径。
        if (frameStallRecovered) {
            // seek 后 decoder flush + 关键帧重出需要时间，观察期内即便仍无帧也不急着重建，
            // 避免把「慢恢复」误判成「seek 无效」；观察期过仍无帧才判定 seek 失败。
            if (frameStallSeekAtMs > 0L && nowMs - frameStallSeekAtMs < VIDEO_STALL_SEEK_GRACE_MS) return
            PlaybackDiagnostics.event("VIDEO_STALL_ESCALATE", "seek recovery failed, rebuild", mapOf(
                "episodeIndex" to index, "silentMs" to silentMs, "positionMs" to position,
            ))
            // 重建前整套复位（含帧时间戳）：让看门狗在重建缓冲期静默，等新帧到达再恢复判定。
            resetFrameStall()
            val resumeAt = runCatching { exo.currentPosition }.getOrDefault(position)
            retrySameStream(resumeAt)
            return
        }
        frameStallHits += 1
        // 连续 3 次心跳（约 1.2s）都无帧才动手，滤掉单次抖动/解码瞬断。
        if (frameStallHits < VIDEO_STALL_CONFIRM_HITS) return
        frameStallHits = 0
        frameStallRecovered = true
        frameStallSeekAtMs = nowMs
        // 关键：这里不再清零 lastVideoFrameAtMs。清零会让守卫 5（lastFrameAt <= 0）在
        // 后续每次心跳都命中并 return，使降级分支永远不可达（F1 的根因之一）。
        // 保留旧帧时间戳，seek 成功后新帧会自然刷新它、走上面的恢复分支。
        val resumeAt = runCatching { exo.currentPosition }.getOrDefault(position)
        PlaybackDiagnostics.event("VIDEO_STALL_SEEK", "no video frames, seek to flush decoder", mapOf(
            "episodeIndex" to index, "silentMs" to silentMs, "positionMs" to resumeAt,
        ))
        // +1ms 保证是一次真实 seek，强制 decoder flush 并从最近关键帧重出画面。
        runCatching { exo.seekTo(resumeAt + 1L) }
    }

    fun refreshPosition() {
        val exo = player ?: return
        if (released) return
        // 位置与时长是进度条的唯一数据源：最先刷新并独立保护，
        // 避免 checkFrameStall / save 等后续步骤抛异常时让 position 停更。
        runCatching {
            position = exo.currentPosition.coerceAtLeast(0L)
            duration = exo.duration.coerceAtLeast(0L)
        }
        checkFrameStall(exo)
        runCatching {
            // Heartbeat 校正实际 MediaItem，修复极端回调时序下画面已切集而进度仍属于旧集。
            val actualIndex = exo.currentMediaItem?.mediaId?.let(episodes::indexOf) ?: -1
            if (actualIndex >= 0 && actualIndex != index) applyEpisodeTransition(actualIndex)
        }
        networkMbps = runCatching { bandwidthMeter.bitrateEstimate / 1_000_000f }.getOrDefault(0f)
        // STATE_READY 只来一次：若那一刻时长/集号还没就绪，弹幕会整集静默。
        // 每 400ms 的刷新顺带补一次启动，失败也能自愈。
        if (danmakuEnabled && danmakuLoader == null && duration > 0L &&
            currentEpisodeId.isNotBlank() && ready
        ) {
            startDanmaku()
        }
        val now = System.currentTimeMillis()
        if (now - lastDiagnosticPositionAt >= 15_000L) {
            lastDiagnosticPositionAt = now
            PlaybackDiagnostics.event("PLAYBACK_HEARTBEAT", "periodic playback snapshot", mapOf(
                "episodeIndex" to index, "episodeId" to currentEpisodeId,
                "positionMs" to position, "durationMs" to duration,
                "playing" to exo.isPlaying, "playWhenReady" to exo.playWhenReady,
                "bufferedPositionMs" to exo.bufferedPosition,
                "bufferedPercent" to exo.bufferedPercentage,
                "networkMbps" to networkMbps, "quality" to qualityLabel,
                "video" to "${videoWidth}x${videoHeight}", "bitrate" to videoBitrate,
                "frameRate" to videoFrameRate, "queueIndex" to queuedIndex,
                "queuePreparingIndex" to queuePreparingIndex,
                "dmEnabled" to danmakuEnabled, "dmLoader" to (danmakuLoader != null),
                "dmKey" to danmakuKey, "dmReady" to ready,
                "dmView" to (danmakuView?.diagnostics() ?: "null"),
            ))
        }
        // 首页视频流「全部 / 播放满 N 秒」策略：达到阈值的那次心跳立即落盘，
        // 不等 5 秒轮询（否则「播放5秒」可能拖到 10 秒才写入）；每集每种策略只触发一次。
        val policyNow = if (startupMode && inVideoFlow) feedHistoryPolicyProvider() else null
        val policyKey = policyNow?.let { "${it.key}:${series.id}:$currentEpisodeId" }.orEmpty()
        val policyReached = policyNow != null && duration > 0 && position > 0 &&
            policyKey != feedPolicySavedKey && when (policyNow) {
            FeedHistoryPolicy.ALL -> true
            FeedHistoryPolicy.PLAY_5S -> position >= 5_000L
            FeedHistoryPolicy.PLAY_10S -> position >= 10_000L
            FeedHistoryPolicy.PLAY_20S -> position >= 20_000L
            FeedHistoryPolicy.PLAY_30S -> position >= 30_000L
            else -> false
        }
        if ((now - lastSavedAt > 5000 && position > 0 && duration > 0) || policyReached) {
            lastSavedAt = now
            if (policyReached) feedPolicySavedKey = policyKey
            save(completed = false)
        }
        // 调试模式才生成快照：正常观看不参与，避免每 400ms 无谓构建。
        if (library.videoInfoMode == 3) refreshDebugInfo()
    }

    /** 汇总播放器内部状态成一屏诊断快照；只在「调试模式」下由心跳调用。 */
    private fun refreshDebugInfo() {
        val exo = player
        fun fmt(ms: Long): String {
            if (ms <= 0) return "0:00"
            val s = ms / 1000
            return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
        }
        fun yes(value: Boolean) = if (value) "是" else "否"

        val stateName = when (exo?.playbackState) {
            Player.STATE_IDLE -> "空闲"
            Player.STATE_BUFFERING -> "缓冲中"
            Player.STATE_READY -> if (exo.isPlaying) "播放中" else "已暂停"
            Player.STATE_ENDED -> "已结束"
            else -> if (ready) "就绪" else "初始化"
        }
        // 播放器/取流细节：只在调试模式读取，正常观看不参与。
        val vf = exo?.videoFormat
        val af = exo?.audioFormat
        val videoCodec = vf?.codecs?.ifBlank { vf.sampleMimeType } ?: "—"
        val audioCodec = af?.codecs?.ifBlank { af.sampleMimeType } ?: "—"
        val dropped = if (exo != null) droppedVideoFrames else -1L
        // 解码器诊断：名字来自 Media3 初始化回调（真正在跑的那颗），不是从设置推断。
        val videoDecoder = videoDecoderName.ifBlank { "—" }
        val audioDecoder = audioDecoderName.ifBlank { "—" }
        val decoderInit = if (videoDecoderInitMs >= 0) "${videoDecoderInitMs} ms" else "—"
        val decoderSlots = DecoderCapacity.maxInstances(vf?.sampleMimeType, videoWidth, videoHeight)
        // 色彩 / 加密：对齐 Media3 公开常量，供解码兼容性排查。
        val colorInfo = vf?.colorInfo
        val colorSpace = when (colorInfo?.colorSpace) {
            C.COLOR_SPACE_BT709 -> "BT.709"
            C.COLOR_SPACE_BT601 -> "BT.601"
            C.COLOR_SPACE_BT2020 -> "BT.2020"
            else -> "—"
        }
        val hdr = when (colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> "SDR"
        }
        val crypto = if (vf?.cryptoType == C.CRYPTO_TYPE_NONE) "明文" else "加密"
        // 旋转：面板要跟的是「画面旋转」（screenRotation，点旋转图标实时变、会触发 view 重建），
        // 不是片源元数据 rotationDegrees（竖屏源常恒 0°）——否则旋转后这一行纹丝不动，容易被当成没跟上。
        // 片源元数据保留作旁证，标注「源」区分。
        val sourceRotation = vf?.let { "${it.rotationDegrees}°" } ?: "—"
        val rotation = "${screenRotation.degree}°（源 $sourceRotation）"
        val audioSpec = af?.let {
            val rate = if (it.sampleRate > 0) "${it.sampleRate / 1000}kHz" else "—"
            "$rate · ${it.channelCount}ch"
        } ?: "—"
        val rv = remote
        val stats = runCatching { rv?.stats() }.getOrNull()
        val fetchedMb = stats?.fetchedBytes?.let { "%.1f MB".format(it / 1_048_576f) } ?: "—"
        val variantCount = rv?.info?.variants?.size ?: -1
        // 可用档位：脚本透传的全部候选地址档位（去重降序），反映这一集取流实际可选清晰度。
        val availableQualities = rv?.info?.variants.orEmpty()
            .map { it.quality }
            .filter { it > 0 }
            .distinct()
            .sortedDescending()
            .let { list -> if (list.isEmpty()) "—" else list.joinToString(" · ") { "${it}P" } }
        val sampleCount = runCatching { rv?.preparedSampleCount ?: -1 }.getOrDefault(-1)
        val referer = rv?.info?.referer?.takeIf { it.isNotBlank() }?.removePrefix("https://")?.removePrefix("http://")?.take(22) ?: "内置"
        // 渲染模式：与 PlayerScreen 的 needsTexture 同构——0° 走 SurfaceView，
        // 非 0° 旋转走 TextureView。放在原「取流档位」位置，直观反映当前画面合成路径。
        val surfaceMode = if (screenRotation.degree != 0) "TextureView" else "SurfaceView"
        val renderMode = "$surfaceMode · $frameMode"

        // 进度是固定短格式，必须完整可见：抽成面板顶部独立横条，不参与多列值区挤压。
        val progressText = "${fmt(position)} / ${fmt(duration)}"
        val progressRatio = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else -1f

        // 地址脱敏：丢掉 query，只留协议 + 主机 + 路径尾段，避免签名/令牌出现在画面上。
        fun maskUrl(url: String?): String = runCatching {
            val noQuery = url.orEmpty().substringBefore('?')
            if (noQuery.isBlank()) "—"
            else if (noQuery.length <= 46) noQuery else "…" + noQuery.takeLast(45)
        }.getOrDefault("—")
        val safeUrl = maskUrl(rv?.info?.url)

        // 分组按「两列各 25 行」均衡：右列=播放主流程，左列=画面传输与诊断。
        val playSection = DebugSection("播放", listOf(
            DebugRow("状态", stateName + if (!error.isNullOrBlank()) " · 错误" else "",
                if (!error.isNullOrBlank()) 3 else if (stateName == "缓冲中") 2 else 1),
            DebugRow("剧集", "第 ${index + 1}/${episodes.size} 集 · ${currentEpisodeId.take(14)}"),
            DebugRow("缓冲", if (exo != null) "${exo.bufferedPercentage}%" else "—",
                if (exo != null && exo.bufferedPercentage < 15) 2 else 0),
            DebugRow("错误", error?.take(24)?.replace('\n', ' ') ?: "无",
                if (error.isNullOrBlank()) 1 else 3),
            DebugRow("地址", safeUrl),
        ), column = 1)

        val videoSection = DebugSection("视频", listOf(
            DebugRow("分辨率", if (videoWidth > 0) "${videoWidth}×${videoHeight}" else "—"),
            DebugRow("旋转", rotation),
            DebugRow("画质", qualityLabel.ifBlank { "—" }),
            DebugRow("可用档位", availableQualities),
            DebugRow("渲染模式", renderMode),
            DebugRow("编码", videoCodec),
            DebugRow("加密", crypto),
            DebugRow("音频", audioCodec),
            DebugRow("音频规格", audioSpec),
            DebugRow("色彩", "$colorSpace · $hdr"),
            // 码率是视频流本身的大小，行业惯例用 bit/s（Mbps），不套 formatRate 的字节口径。
            DebugRow("码率", if (videoBitrate > 0) "%.2f Mbps".format(videoBitrate / 1_000_000f) else "—"),
            DebugRow("帧率", if (videoFrameRate > 0f) "%.0f fps".format(videoFrameRate) else "—"),
            DebugRow("帧模式", frameMode.toString()),
        ), column = 0)

        val preloadVideo = queuedStream?.video
        val preloadQualityLabel = queuedStream?.quality.orEmpty().ifBlank { "—" }
        val preloadStats = runCatching { preloadVideo?.stats() }.getOrNull()
        val preloadFetched = preloadStats?.fetchedBytes?.let { "%.1f MB".format(it / 1_048_576f) } ?: "—"
        val preloadStatus = when {
            queueJob?.isActive == true || queuePreparingIndex >= 0 -> "取流中"
            queuedIndex >= 0 && queuedAppended -> "已入队列"
            queuedIndex >= 0 -> "已缓存"
            else -> "—"
        }
        val preloadIndexLabel = if (queuedIndex >= 0) queuedIndex else queuePreparingIndex
        val preloadUrl = if (preloadVideo != null) maskUrl(preloadVideo.info.url) else "—"
        val cacheLine = buildString {
            if (stats != null) {
                val all = stats.cacheHits + stats.cacheMisses
                if (all > 0) append("${stats.cacheHits * 100 / all}% 命中")
                if (stats.aheadShare > 0) append(" · 预读${stats.aheadShare}%")
            }
            if (isEmpty()) append("—")
        }
        val networkSection = DebugSection("网络", listOf(
            DebugRow("实时网速", formatRate(networkMbps * 1_000_000f),
                if (networkMbps < 2f) 2 else 1),
            DebugRow("带宽估计", if (exo != null) formatRate(bandwidthMeter.bitrateEstimate.toFloat()) else "—"),
            DebugRow("候选地址", if (variantCount >= 0) "$variantCount 条" else "—",
                if (variantCount > 1) 1 else 0),
            DebugRow("缓存", cacheLine),
            DebugRow("已取字节", fetchedMb),
            DebugRow("Referer", referer),
        ), column = 0)

        val seamlessSection = DebugSection("连播", listOf(
            DebugRow("预载方式", "playlist 队列"),
            DebugRow("预载集", if (preloadIndexLabel >= 0) "第 ${preloadIndexLabel + 1} 集" else "—"),
            DebugRow("预载状态", preloadStatus,
                if (preloadStatus == "已入队列" || preloadStatus == "已缓存") 1
                else if (preloadStatus == "—") 0 else 2),
            DebugRow("预载画质", preloadQualityLabel),
            DebugRow("预载字节", preloadFetched),
            DebugRow("预载地址", preloadUrl),
            DebugRow("队列", if (queuedIndex >= 0) "第 ${queuedIndex + 1} 集" else "—"),
        ), column = 1)

        val decodeSection = DebugSection("解码", listOf(
            DebugRow("解码模式", if (softwareDecoderForced) "软解" else "默认",
                if (softwareDecoderForced) 2 else 1),
            DebugRow("视频解码器", videoDecoder),
            DebugRow("音频解码器", audioDecoder),
            DebugRow("解码耗时", decoderInit),
            DebugRow("解码上限", "$decoderSlots 路", if (decoderSlots >= 2) 1 else 2),
            DebugRow("丢帧", if (dropped >= 0) "$dropped" else "—",
                if (dropped > 30) 2 else if (dropped >= 0) 1 else 0),
            DebugRow("加密样本", if (sampleCount >= 0) "$sampleCount" else "—"),
            DebugRow("倍速", "%.2f×".format(speed)),
            DebugRow("兼容模式", yes(autoDowngraded || qualityOverride != null),
                if (autoDowngraded || qualityOverride != null) 2 else 1),
            // danmakuLoaded 只被清零、从没赋过实际值，恒显示 0；改用 Loader 现成的 buffered 计数。
            DebugRow("弹幕", "${danmakuLoader?.buffered ?: 0} 条 · ${yes(danmakuMergeRepeat)}"),
        ), column = 1)

        // 容灾诊断：把取流失败/重试/换线的内部状态显式化，正是排查「一直转圈」的抓手。
        val errKindLabel = when (errorKind) {
            ERROR_KIND_SOURCE -> "取流"
            ERROR_KIND_DECODE -> "解码"
            ERROR_KIND_OTHER -> "其他"
            else -> "无"
        }
        val avoidLabel = pendingAvoidUrl?.second?.let { url ->
            "待换线 · …" + url.substringBefore('?').takeLast(16)
        } ?: "无"
        val compatLabel = when {
            failedQualityLabel.isNotBlank() -> failedQualityLabel
            autoDowngraded -> "自动降档"
            else -> "无"
        }
        val resilienceSection = DebugSection("容灾", listOf(
            DebugRow("错误类型", errKindLabel, if (errorKind.isBlank()) 1 else 3),
            DebugRow("源重试", "$sourceRetries/$MAX_SOURCE_RETRIES",
                if (sourceRetries >= MAX_SOURCE_RETRIES) 3 else if (sourceRetries > 0) 2 else 1),
            DebugRow("解码重试", "$decodeRetries", if (decodeRetries > 0) 2 else 1),
            DebugRow("绿屏降档", yes(nonAlignedDowngraded), if (nonAlignedDowngraded) 2 else 1),
            DebugRow("软解强制", yes(softwareDecoderForced), if (softwareDecoderForced) 2 else 1),
            DebugRow("待换线", avoidLabel, if (pendingAvoidUrl != null) 4 else 1),
            DebugRow("兼容降档", compatLabel, if (compatLabel == "无") 1 else 2),
        ), column = 0)

        debugInfo = PlaybackDebugInfo(
            sections = listOf(
                playSection, videoSection, networkSection,
                seamlessSection, decodeSection, resilienceSection,
            ),
            updatedAt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()),
            progressText = progressText,
            progressRatio = progressRatio,
        )
    }

    fun togglePlay() {
        val exo = player ?: return
        // 用户主动切换播放态：取消「焦点回来自动续播」的挂起意图。
        resumeOnAudioFocusGain = false
        if (error != null) {
            pauseAfterAsyncReady = false
            prepare(index, position)
            return
        }
        if (exo.isPlaying) {
            exo.pause()
            // 暂停就落一次盘：用户停在这里切走/息屏，记录也不会丢；同时上报云端进度。
            save(completed = false, report = true)
            // 与 pauseAndSave 一致挂起压制：主动暂停后不该被在途异步 attach 顶起来。
            pauseAfterAsyncReady = true
        } else {
            pauseAfterAsyncReady = false
            exo.play()
        }
    }

    fun play() {
        // 用户主动恢复播放：取消「焦点回来自动续播」与「离页压制异步起播」的挂起意图。
        resumeOnAudioFocusGain = false
        pauseAfterAsyncReady = false
        // 先抢占再起播：若另有会话仍在响（如首屏旧剧/未释放的全屏会话），此刻立即停掉。
        PlaybackCoordinator.claim(this)
        player?.play()
    }

    fun pause() {
        // 用户主动暂停：焦点回来就不该再自动续播。
        resumeOnAudioFocusGain = false
        player?.pause()
    }

    /**
     * 暂停并立即落盘：用户点暂停、离开视频流切 tab、切频道时调用。
     * 之前这些位置只调 pause() 不保存，导致「播放满 N 秒 / 全部」等策略在切走前从未写入历史。
     */
    fun pauseAndSave() {
        pause()
        // 挂起「异步起播压制」：离页暂停后，在途的 switchSeries→prepare→attach 完成时
        // 不得再自动起播（缓冲阶段切 tab 后台偷偷播放的根因）。用户主动 play() 会清掉。
        pauseAfterAsyncReady = true
        save(completed = false, report = true)
    }

    /**
     * 第二层全屏交接落盘：进入全屏、退出全屏各调用一次。
     * 全屏属于点播语义（调用时 inVideoFlow=false，save 会跳过首页视频流策略直接记录），
     * 即使 position 还是 0（刚点全屏马上退出）也写一条记录；
     * 但已有历史进度时不拿 0 去覆盖旧记录。
     */
    fun saveFullscreenView(report: Boolean = true) {
        refreshPosition()
        if (position <= 0L && library.progress(series.id) != null) return
        allowZeroPositionWrite = true
        try {
            // 位置还是 0 的补记只写本机，不上报云端（避免把云端已有进度写成 0）。
            save(completed = false, report = report && position > 0L)
        } finally {
            allowZeroPositionWrite = false
        }
    }

    /** 切到后台前是否在播：仅当切后台时正在播，回到前台才自动恢复，避免覆盖用户的手动暂停。 */
    private var resumeOnForeground = false

    /**
     * 后台播放（息屏听剧）：开启后切后台/锁屏不暂停，并给播放器挂上网络唤醒锁，
     * 避免息屏后 CPU 休眠导致解码/下一集衔接停住。
     */
    var keepAliveInBackground: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            applyWakeMode()
        }

    private fun applyWakeMode() {
        val mode = if (keepAliveInBackground) C.WAKE_MODE_NETWORK else C.WAKE_MODE_NONE
        runCatching { player?.setWakeMode(mode) }
    }

    /**
     * Activity 进入后台（ON_STOP）：暂停播放并落盘进度。
     * 之前没有生命周期监听，切后台时页面未 dispose、播放器继续解码播放（声音/流量都在跑）。
     * 开启「后台播放（息屏听剧）」时保持播放，由通知栏/锁屏播控接管暂停与切集。
     */
    fun onAppBackground() {
        if (released) return
        if (keepAliveInBackground) {
            // 保持出声：不暂停、不改用户播放意图；顺手落一次本地进度避免意外被杀丢进度。
            resumeOnForeground = false
            runCatching { save(completed = false, report = false) }
            return
        }
        resumeOnForeground = playing
        if (resumeOnForeground) {
            runCatching { player?.pause() }
            // 暂停即落盘：切后台/息屏时进度不丢；同时上报云端进度。
            save(completed = false, report = true)
        }
    }

    /** Activity 回到前台（ON_START）：只在切后台前正在播时恢复，尊重用户此前的暂停。 */
    fun onAppForeground() {
        if (released) return
        val shouldResume = resumeOnForeground
        resumeOnForeground = false
        if (shouldResume && player?.isPlaying != true) {
            runCatching { player?.play() }
        }
    }

    fun seekTo(ms: Long) {
        val exo = player ?: return
        val target = ms.coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
        exo.seekTo(target)
        position = target
        // 同步弹幕层：把焦点水位线移到落点、清掉在途槽位，避免跳转后连播一串历史焦点。
        runCatching { danmakuView?.seekTo(target) }
    }

    fun seekBy(deltaMs: Long) {
        seekTo(position + deltaMs)
    }


    /**
     * 跨季连播：本季最后一集播完后，异步取下一季分集并在同一会话内接着播。
     * 全程不重建播放器（切季和切集走同一条 prepare 通道），避免闪屏/黑帧。
     * 任何一次用户主动切集/改画质/退出都会让 crossSeasonToken 变化，作废这里迟到的结果。
     */
    private fun switchToNextSeason(expectedSeriesId: String, expectedIndex: Int) {
        if (released || crossSeasonJob?.isActive == true) return
        val token = ++crossSeasonToken
        crossSeasonJob = scope.launch {
            // playable=可播的下一季；reservable=下一季还没上线但可预约。
            data class Lookup(
                val playable: com.hongguotv.core.Detail? = null,
                val reservable: SeasonReserveHint? = null,
            )
            val lookup = withContext(Dispatchers.IO) {
                runCatching {
                    val seasons = repository.seasons(expectedSeriesId)
                    if (seasons.isEmpty()) return@runCatching Lookup()
                    // 先用官方 ID 精确定位当前季；投播/合成 ID 匹配不到时用标题季号兜底。
                    var pos = seasons.indexOfFirst { it.series.id == expectedSeriesId }
                    if (pos < 0) {
                        val currentNumber = com.hongguotv.core.seasonNumber(series.title)
                        if (currentNumber != Int.MAX_VALUE) {
                            pos = seasons.indexOfFirst { it.number == currentNumber }
                        }
                    }
                    if (pos < 0 || pos + 1 >= seasons.size) return@runCatching Lookup()
                    val nextSeason = seasons[pos + 1]
                    // 下一季待上线且带预约 id：不给播放器，改为发预约提示（前提是确实没有可播下一季）。
                    if (nextSeason.upcoming && nextSeason.reservable) {
                        return@runCatching Lookup(
                            reservable = SeasonReserveHint(
                                series = nextSeason.series,
                                seasonLabel = nextSeason.label,
                                reservationId = nextSeason.reservationId,
                            ),
                        )
                    }
                    val detail = repository.detail(nextSeason.series.id)
                    if (detail.episodes.isEmpty()) Lookup() else Lookup(playable = detail)
                }.getOrNull()
            }
            // 取季期间用户可能已切集/退出，令牌或剧集变了就放弃，绝不覆盖当前播放。
            if (released || crossSeasonToken != token || series.id != expectedSeriesId || index != expectedIndex) {
                crossSeasonJob = null
                return@launch
            }
            // 无可播下一季，但下一季可预约：弹预约提示卡，不换季。
            if (lookup?.reservable != null) {
                seasonReservePrompt = lookup.reservable
                crossSeasonJob = null
                return@launch
            }
            val next = lookup?.playable
            if (next == null) {
                crossSeasonJob = null
                return@launch
            }
            // 换季前先清掉本季的队列：discardQueue 依赖旧 episodes 找 mediaId，
            // 换数据后它就找不到目标了。completedIndex 复位避免 saveLeavingEpisode 误判。
            discardQueue()
            completedIndex = -1
            position = 0L
            duration = 0L
            nonAlignedDowngraded = false
            settleWatchTime() // 旧季的观看时长先结算，新季起播后由 onIsPlaying 重新计时
            series = next.series
            episodes = next.episodes
            // 换季后选集抽屉要显示新一季看过的集：清掉旧季进度并从本地读回。
            reloadEpisodeProgress()
            seasonNotice = "《${next.series.title}》已上线，继续播放"
            prepare(0, 0L)
            crossSeasonJob = null
        }
    }

    /** 清除跨季提示（UI 提示展示完后调用）。 */
    fun clearSeasonNotice() { seasonNotice = null }

    // ── 选集抽屉·选季 ─────────────────────────────────────────────────────────
    // 同系列的全部季，供选集抽屉顶部的季签展示；进入抽屉时按需加载一次。
    // 只列可播季与可预约季（upcoming），与详情页季签口径一致。
    var seasons by mutableStateOf<List<com.hongguotv.core.SeasonEntry>>(emptyList())
        private set

    /**
     * 按需加载当前剧所属系列的全部季。换剧/换季后 series.id 变化，重复调用会用最新 id 重新取。
     * 异步 IO，不阻塞首帧；失败时保留空表，抽屉退化成「只有当前季」。
     */
    fun loadSeasons() {
        if (released) return
        val seriesId = series.id
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { repository.seasons(seriesId) }.getOrDefault(emptyList())
            }
            // 取季期间用户可能已切剧，id 变了就丢弃迟到结果。
            if (!released && series.id == seriesId) seasons = loaded
        }
    }

    /**
     * 真正切到目标季并起播（面板里点某一集时走这里）。复用跨季连播的 prepare 通道，不闪屏。
     * [targetIndex] 让切季直接落在用户点的那一集，而不是永远从第 1 集开始。
     * 待上线季（upcoming）不可播，直接忽略（预约由详情页/季末弹窗负责）。
     */
    fun selectSeason(entry: com.hongguotv.core.SeasonEntry, targetIndex: Int = 0) {
        if (released || entry.upcoming || entry.series.id == series.id) return
        if (crossSeasonJob?.isActive == true) return
        val token = ++crossSeasonToken
        val expectedId = series.id
        crossSeasonJob = scope.launch {
            val detail = withContext(Dispatchers.IO) {
                runCatching { repository.detail(entry.series.id) }.getOrNull()
            }
            // 取季期间用户可能已切剧/切集，令牌或剧集变了就放弃，绝不覆盖当前播放。
            if (released || crossSeasonToken != token || series.id != expectedId) {
                crossSeasonJob = null
                return@launch
            }
            if (detail == null || detail.episodes.isEmpty()) {
                crossSeasonJob = null
                return@launch
            }
            discardQueue()
            completedIndex = -1
            position = 0L
            duration = 0L
            nonAlignedDowngraded = false
            autoDowngraded = false
            qualityOverride = null
            error = null
            settleWatchTime() // 旧季账本结算，新季起播后重新计时
            series = detail.series
            episodes = detail.episodes
            reloadEpisodeProgress()
            seasonNotice = "已切换到《${detail.series.title}》"
            // 真正切季播放后清掉面板预览态：面板跟随新的播放季。
            clearPanelPreview()
            noticeManualSwitch()
            prepare(targetIndex.coerceIn(0, detail.episodes.lastIndex), 0L)
            crossSeasonJob = null
        }
    }

    // ── 选集抽屉·季预览（只切面板界面，不切播放）───────────────────────────
    // 点季签只把面板剧集列表换成目标季的内容，播放中的剧/集/进度一概不动；
    // 只有用户在预览季里点了具体某一集，才走 selectSeason(entry, index) 真正跳播。
    /** 面板当前预览的季；null 表示跟随正在播放的季（未预览其它季）。 */
    var panelEntry by mutableStateOf<com.hongguotv.core.SeasonEntry?>(null)
        private set
    /** 面板预览季的剧集列表；仅 [panelEntry] != null 时有效。 */
    var panelEpisodes by mutableStateOf<List<String>>(emptyList())
        private set
    /** 预览季详情加载中：面板据此显示占位，避免旧列表闪一下。 */
    var panelLoading by mutableStateOf(false)
        private set
    private var panelPreviewToken = 0

    /**
     * 点季签：只切面板剧集列表，不动播放。
     * 点回当前正在播放的季、或待上线季，直接清空预览态回到「跟随播放」。
     */
    fun previewSeason(entry: com.hongguotv.core.SeasonEntry) {
        if (released || entry.upcoming) return
        if (entry.series.id == series.id) {
            clearPanelPreview()
            return
        }
        val token = ++panelPreviewToken
        val sid = entry.series.id
        panelLoading = true
        scope.launch {
            val detail = withContext(Dispatchers.IO) {
                runCatching { repository.detail(sid) }.getOrNull()
            }
            // 预览期间用户可能又点了别的季/关了面板，令牌作废就丢弃迟到结果。
            if (released || panelPreviewToken != token) return@launch
            panelLoading = false
            if (detail != null && detail.episodes.isNotEmpty()) {
                panelEntry = entry
                panelEpisodes = detail.episodes
            }
        }
    }

    /** 关面板 / 换剧时清掉预览态，面板回到跟随当前播放季。 */
    fun clearPanelPreview() {
        panelPreviewToken++
        panelEntry = null
        panelEpisodes = emptyList()
        panelLoading = false
    }

    /** 面板剧集列表使用的季 id（预览中=预览季，否则=播放季），供 UI 判断高亮/切集。 */
    val displaySeriesId: String get() = panelEntry?.series?.id ?: series.id

    /**
     * 启动选剧第一层的上下切剧：在同一会话内把整部剧换成候选剧，复用当前播放器与画面层，
     * 全程不重建 PlayerSession、不重建 SurfaceView、不经过整页转场——这是与「重建 route」
     * 方案的本质区别，后者会经历 fade/slide + 全新播放器从零取流，正是「切换画面那一闪」。
     *
     * 与 [switchToNextSeason] 走同一条 prepare 通道（跨季换季已验证不闪屏）。
     * 换剧数据由 feed 直出、零 detail 网络，因此同步切换，无需异步取季。
     */
    fun switchSeries(next: com.hongguotv.core.Series, nextEpisodes: List<String>) {
        if (released || nextEpisodes.isEmpty()) return
        if (next.id == series.id) return
        // 先用「旧剧」身份落盘当前进度：save() 读 series/episodes/index/position，
        // 若换成新剧数据后再 prepare（内部会 saveLeavingEpisode），旧进度会被记到新剧名下。
        saveLeavingEpisode()
        // 换剧前清掉本季队列：discardQueue 依赖旧 episodes 找 mediaId，换数据后就找不到了。
        discardQueue()
        completedIndex = -1
        position = 0L
        duration = 0L
        nonAlignedDowngraded = false
        autoDowngraded = false
        // 主动切到新剧就是要起播：清掉切频道/离页时 pauseAndSave 挂起的异步压制标志，
        // 否则新剧异步起播完成后会被 onIsPlaying 的兜底（isPlaying && pauseAfterAsyncReady）
        // 又按回暂停态，表现为「切剧类标签后新剧停住、必须手动点一下继续」。
        // 与 next()/previous()/selectEpisode() 的切集语义一致；同剧守卫在上方已 return，
        // 不影响「切回同一部剧保持暂停」的补丁（在首页切剧 effect 里处理）。
        pauseAfterAsyncReady = false
        qualityOverride = null
        error = null
        settleWatchTime() // 旧剧账本结算，新剧起播后由 onIsPlaying 重新计时（归到新剧名下）
        series = next
        episodes = nextEpisodes
        // 换剧后选集抽屉显示新剧看过的集：清掉旧剧进度并从本地读回。
        reloadEpisodeProgress()
        // 放映刷剧遇到「已看过/已看完」的剧：按本地历史进度续播，而不是从第 1 集重头播。
        // 口径和首页「接着看」一致：该集已看完就进下一集开头，否则停在原集原位置。
        // 没有进度（没看过）就照旧从第 1 集 0 秒起播。
        var startIndex = 0
        var startMs = 0L
        if (startupMode) {
            val progress = runCatching { library.progress(next.id) }.getOrNull()
            if (progress != null) {
                val point = com.hongguotv.core.ResumePolicy.pointOf(
                    completed = progress.completed,
                    episodeIndex = progress.episodeIndex,
                    position = progress.position,
                    episodeCount = nextEpisodes.size,
                )
                startIndex = point.first
                startMs = point.second
            }
        }
        // 先把 index 归到起播集：这样 prepare 内 saveLeavingEpisode 的守卫
        // (index != targetIndex) 为 false，不会用新剧身份重复保存旧进度。
        index = startIndex
        // 续播起点用 startMs。
        prepare(startIndex, startMs)
    }

    fun next() {
        if (index < episodes.lastIndex) {
            noticeManualSwitch()
            nonAlignedDowngraded = false; pauseAfterAsyncReady = false; prepare(index + 1, 0L)
        }
    }

    fun previous() {
        if (index > 0) {
            noticeManualSwitch()
            nonAlignedDowngraded = false; pauseAfterAsyncReady = false; prepare(index - 1, 0L)
        }
    }

    fun selectEpisode(target: Int) {
        if (target != index) {
            noticeManualSwitch()
            // 切走前先把当前集进度记入会话表并落盘，避免心跳还没到就切集导致进度环缺一格。
            if (duration > 0L && position > 0L) {
                val ratio = (position.toFloat() / duration).coerceIn(0f, 1f)
                episodeProgress[index] = ratio
                runCatching { library.saveEpisodeProgress(series.id, index, ratio) }
            }
            nonAlignedDowngraded = false
            pauseAfterAsyncReady = false
            prepare(target, 0L)
        }
    }

    fun changeSpeed(value: Float) {
        speed = value
        player?.setPlaybackSpeed(value)
    }

    /** 用户点「兼容模式重试」：清空队列并按当前进度原地重开同一条流。 */
    fun retryWithCompatibleDecoder() {
        if (released) return
        recoveryToken += 1
        errorKind = ""
        discardQueue()
        retrySameStream(position)
    }

    /**
     * 错误卡上的「重新获取地址」：清掉这一集的地址缓存，按当前进度重新取流。
     *
     * 和「兼容模式重试」的区别很关键：那个复用同一个 RemoteVideo（同一条 URL、同一份分段缓存），
     * 只换解码器。地址失效时报的是 IO 错误，换解码器毫无作用，点了还是同一个错——
     * 这正是「播到一半片段不可用，点兼容模式重试也没用」的原因。
     */
    fun retryWithFreshUrl() {
        if (released) return
        recoveryToken += 1
        sourceRetries = 0
        error = null
        errorKind = ""
        buffering = true
        loadingLabel = "正在重新获取播放地址"
        invalidateStreamAddress()
        prepare(index, position)
    }

    /** 让当前这一集的取流地址缓存立即失效，下一次 stream() 会重新签名并避开这条死地址。 */
    private fun invalidateStreamAddress() {
        runCatching {
            val videoId = episodes.getOrNull(index) ?: return@runCatching
            val key = episodeKey(videoId)
            // 记住当前正在用的地址，供下一次 prepare 传给脚本触发 refreshModel + 换线。
            remote?.info?.url?.takeIf { it.isNotBlank() }?.let { pendingAvoidUrl = key to it }
            HongguoJsStreamSource.invalidate(key, effectiveQuality)
        }
    }

    fun changeQuality(value: Int) {
        quality = value
        library.maxQuality = value
        // 用户手动选清晰度后，之前那次自动降档就该失效。
        qualityOverride = null
        autoDowngraded = false
        nonAlignedDowngraded = false
        failedQualityLabel = ""
        decodeRetries = 0
        prepare(index, position)
    }

    fun changeFrameMode(mode: VideoFrameMode) {
        frameMode = mode
        library.frameMode = mode
    }

    /**
     * 旋转图标单击：按旋转范围跳档（横竖 0⇄270，360 为 0→90→180→270→0），会话内不写全局设置。
     *
     * 只有跨 0° 边界（0°↔非0°，usesTexture 变化）才需要重建 surface——
     * 0° 用 SurfaceView、非 0° 用 TextureView，ExoPlayer 不能在这两种 surface 间热切，
     * 否则 TV 上解码器/surface 回调竞态会卡死。跨边界时先保存进度、干净释放旧 player，
     * 再让 Compose 重建 view（key 随 needsTexture 变化），新 view 挂载后由
     * [attachPlayerView] 重建 player 并 seek 回原进度、恢复播放。
     * 90↔180↔270 之间都用 TextureView，只改角度，不重建。
     */
    fun rotateScreen() {
        if (released) return
        val previous = screenRotation
        // 按用户设置的旋转范围取下一档：横竖 0⇄270，360 四档循环。
        val next = previous.next(library.rotationScope)
        val rebuild = VideoRotation.requiresSurfaceRebuild(previous, next)
        if (rebuild) {
            val resumeAt = runCatching { player?.currentPosition ?: position }.getOrDefault(position)
            val wasPlaying = playing
            pendingRotationRebuild = Triple(index, resumeAt.coerceAtLeast(0L), wasPlaying)
            // 旋转重建播放器时不停弹幕：时钟闭包读 player?.currentPosition ?: position，
            // 重建期间 player=null 回退到 position（已设为 resumeAt），新 player READY 后
            // 自动读实时值；startDanmaku 因 loader/key 未变会去重 return，保持原绑定。
            // 先让 view 脱离旧 player，再停/清/释放，避免 release 后 surface 回调打到已废弃实例。
            // 旧实例由 owner 身份守卫（各回调都检查 owner === player），不会串到新实例。
            runCatching { playerView?.player = null }
            activeMainListener?.let { listener -> runCatching { player?.removeListener(listener) } }
            activeMainListener = null
            detachDecoderWatch()
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
            error = null
            buffering = true
            ready = false
            playing = false
            position = resumeAt.coerceAtLeast(0L)
            loadingLabel = "正在旋转画面…"
        }
        screenRotation = next
    }

    /** 旋转变化后由视图层回调；单画面模式下无需重算双层位置。 */
    fun reapplyVideoLayerOrder() = Unit

    fun remoteAction(key: com.hongguotv.nativeapp.ui.data.RemoteKey): String = when (key) {
        com.hongguotv.nativeapp.ui.data.RemoteKey.UP -> extras.remoteUpAction
        com.hongguotv.nativeapp.ui.data.RemoteKey.DOWN -> extras.remoteDownAction
        com.hongguotv.nativeapp.ui.data.RemoteKey.CONFIRM -> extras.remoteConfirmAction
        com.hongguotv.nativeapp.ui.data.RemoteKey.MENU -> extras.remoteMenuAction
    }

    fun toggleDanmaku() {
        danmakuEnabled = !danmakuEnabled
        library.danmaku = danmakuEnabled
        if (danmakuEnabled) startDanmaku() else stopDanmaku()
    }

    val frameResizeMode: Int
        get() = when (frameMode) {
            VideoFrameMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoFrameMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoFrameMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }

    /**
     * 离开当前集之前的进度落盘。
     * 刚播完的那一集（completedIndex）已经写成「已看完」，这里不能再写 completed=false，
     * 否则自动连播一切集，「已看完」立刻被抹掉、详情页又显示「继续观看」。
     *
     * @param nextIndex 紧接着要进入的集号；只是退出/离开时传 -1。
     */
    private fun saveLeavingEpisode(nextIndex: Int = -1) {
        if (nextIndex != index && index == completedIndex) return
        // 离开当前集/退出播放：落盘并把这份进度上报云端。
        save(completed = false, report = true)
    }

    /**
     * 落盘当前进度。[report] 为 true 时额外把这份进度上报云端。
     * 心跳（每 5 秒）走默认 false，只落本地；暂停/切后台/播完/切集/离开这些退出节点传 true，
     * 让云端进度在用户停止观看时即时更新，又不必每 5 秒起一个 JS Runtime。
     */
    fun save(completed: Boolean, report: Boolean = false) {
        if (episodes.isEmpty()) return
        // 用播放器的实时位置，而不是 400ms 心跳缓存的 position：片尾最后一两秒的误差
        // 正好压在「算不算看完」的边界上。只在播放器确实停在当前集时取值，
        // 避免播放列表已自动过渡到下一集时，把下一集的几秒钟记到上一集头上。
        // 整个访问包在 runCatching 里：save() 会在 onCleared/退出播放时调用，
        // 那时 ExoPlayer 可能已经 release，读任何成员都会抛 IllegalStateException。
        val live = player
        if (live != null) {
            runCatching {
                if (live.currentMediaItem?.mediaId != currentEpisodeId) return@runCatching
                val at = live.currentPosition
                if (at > 0L) position = at
                val total = live.duration
                if (total > 0L) duration = total
            }
        }
        if (position <= 0 && !completed && !allowZeroPositionWrite) return
        // STATE_ENDED 不是唯一信号：用户在片尾最后几秒按返回、或片源时长比实际画面长，
        // 都收不到 ENDED，只靠事件标记会留下「99% 未看完」的记录（历史页挂着进度条、
        // 详情页写着「继续第 N 集」）。这里统一按「片尾余量」补判，口径见 WatchState。
        val finished = completed || com.hongguotv.core.WatchState.isFinished(position, duration)
        // 每集进度环：会话内 Map 供本次选集抽屉即时显示；同时落盘到本地，退出再进、详情页选集
        // 也能看到。completed 记满。这是「按集」的观看痕迹，不进接着看/历史列表，放映模式照写。
        if (duration > 0L && (position > 0L || finished)) {
            val ratio = if (finished) 1f else (position.toFloat() / duration).coerceIn(0f, 1f)
            episodeProgress[index] = ratio
            runCatching { library.saveEpisodeProgress(series.id, index, ratio) }
        }
        // 放映刷剧模式的历史写入策略：
        //  - 未注入策略（第二层自建 session / 用户未设置）：LEGACY，保持原行为——
        //    只记播完的集，划走的半集跳过，避免刷一屏就在「接着看」堆一堆只看开头的新剧。
        //  - 手机与电视端第一层视频流注入策略后按策略判定（全部 / 播完第一集 / 进全屏 / 满 N 秒）。
        //  - 进入第二层全屏后 inVideoFlow=false，跳过策略、按点播行为写（看一半退出也记），
        //    这正是「进入全屏观看」策略想要的效果。
        if (startupMode && inVideoFlow) {
            val policy = feedHistoryPolicyProvider()
            if (policy == FeedHistoryPolicy.LEGACY) {
                if (!finished) return
            } else {
                val allowed = when (policy) {
                    FeedHistoryPolicy.ALL -> true
                    FeedHistoryPolicy.FIRST_EPISODE -> finished && index == 0
                    FeedHistoryPolicy.FULLSCREEN -> false // 视频流里不记，只在第二层全屏记
                    FeedHistoryPolicy.PLAY_5S -> position >= 5_000L || finished
                    FeedHistoryPolicy.PLAY_10S -> position >= 10_000L || finished
                    FeedHistoryPolicy.PLAY_20S -> position >= 20_000L || finished
                    FeedHistoryPolicy.PLAY_30S -> position >= 30_000L || finished
                    FeedHistoryPolicy.LEGACY -> finished
                }
                if (!allowed) return
            }
        }
        val progress = com.hongguotv.core.BackupProgress(
            series = series,
            episodeId = currentEpisodeId,
            episodeIndex = index,
            position = if (finished) 0L else position,
            duration = duration,
            completed = finished,
            updatedAt = System.currentTimeMillis(),
            // 播放会话里 episodes 一定非空（上面已判空），这是全站唯一能稳定拿到总集数的地方。
            // 落盘后海报卡才能显示「共 N 集」，云端上报也不必再用「当前集 + 1」凑数。
            episodeCount = episodes.size,
        )
        runCatching { library.save(progress) }
        // 云端/跨端上报不可打断播放心跳或用户按暂停（togglePlay → save）这条关键路径。
        if (report) runCatching { onProgressReport?.invoke(progress) }
    }

    /** 被其它播放源抢占（新全屏会话/新共享会话起播）：立即静音暂停，不落盘不覆盖设置。 */
    override fun pauseBecauseOtherStarted() {
        if (released) return
        // 压制在途异步起播：切剧/取流完成后也不得再自动出声。
        pauseAfterAsyncReady = true
        runCatching { player?.pause() }
    }

    fun release() {
        if (released) return
        val releaseStartedAt = android.os.SystemClock.elapsedRealtime()
        val caller = Throwable().stackTrace
            .drop(1).take(8)
            .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        PlaybackDiagnostics.event("PLAYER_RELEASE_BEGIN", "PlayerSession release", mapOf(
            "episodeIndex" to index, "positionMs" to position, "mediaItemCount" to (player?.mediaItemCount ?: -1),
            "caller" to caller,
        ))
        saveLeavingEpisode()
        settleWatchTime() // 结算最后一段真实观看秒数，退出不丢账
        released = true
        // 尽早取消本会话触发的剧内批预热，避免退出后继续占着 JS 闸门。
        onRelease?.invoke()
        PlaybackCoordinator.unregister(this)
        // 会话结束放弃音频焦点，避免退出后仍占用焦点影响其它 app。
        abandonAudioFocus()
        // 退出会话时先静音、摘掉监听并主动断开当前视频流。
        // ExoPlayer 的加载线程很可能正阻塞在网络读取上，player.release() 会等它退出，
        // 最坏要等到 socket 读超时才返回；这段时间全在主线程上，表现就是
        // 「播完返回详情页要等好几秒」。先关流能让阻塞中的 read 立刻抛错返回，
        // release 随即结束。此时已经 released = true，不会再回调上层。
        activeMainListener?.let { listener -> runCatching { player?.removeListener(listener) } }
        activeMainListener = null
        detachDecoderWatch()
        runCatching { player?.volume = 0f }
        runCatching { remote?.close() }
        runCatching { player?.stop() }
        discardQueue()
        mainHandler.removeCallbacksAndMessages(null)
        stopDanmaku()
        danmakuView = null
        runCatching { context.unregisterComponentCallbacks(memoryCallback) }
        loadGeneration += 1
        queueGeneration += 1
        crossSeasonToken += 1
        crossSeasonJob?.cancel()
        crossSeasonJob = null
        loadJob?.cancel()
        scope.cancel()
        activeMainListener?.let { listener -> runCatching { player?.removeListener(listener) } }
        activeMainListener = null
        // 保持「先 release 播放器、再收流」的顺序，避免数据源在播放器仍读取时被关闭。
        runCatching { player?.release() }
        player = null
        remote?.let(::closeRemote)
        remote = null
        retiredRemotes.toList().forEach(::closeRemote)
        retiredRemotes.clear()
        // view 解绑播放器（view 本身由 Compose 负责销毁）。
        runCatching { playerView?.player = null }
        playerView = null
        PlaybackDiagnostics.event(
            "PLAYER_RELEASE_END",
            "PlayerSession released",
            mapOf("costMs" to (android.os.SystemClock.elapsedRealtime() - releaseStartedAt)),
        )
        PlaybackDiagnostics.endSession("播放器正常释放")
    }

    private companion object {
        /** 片源不报时长时，弹幕窗口按这个跨度铺开（短剧远达不到 45 分钟）。 */
        const val UNKNOWN_DURATION_MS = 45 * 60_000L

        /**
         * 释放解码器后等系统真正归还资源的时间。
         * 立刻重建时同一颗 codec 经常还被旧实例占着，会再失败一次。
         */
        const val DECODER_RELEASE_DELAY_MS = 600L

        /** 画面停滞阈值：超过这么久没有新帧即视为 video renderer 卡住（400ms 心跳判定）。 */
        const val VIDEO_STALL_THRESHOLD_MS = 2_000L

        /** 连续这么多次心跳都判定停滞才自愈，滤掉解码瞬断/单次抖动（约 1.2 秒）。 */
        const val VIDEO_STALL_CONFIRM_HITS = 3

        /**
         * seek 自愈后的观察期：这段时间内即便仍无帧也不判降级，给 decoder flush 与
         * 关键帧重出留时间，避免把「慢恢复」误判成「seek 无效」。观察期过仍无帧才重建。
         */
        const val VIDEO_STALL_SEEK_GRACE_MS = 2_000L

        /** 单集内解码类错误的最大自愈次数，超过就如实报错，避免无限重试。 */
        const val MAX_DECODE_RETRIES = 4

        /** playlist 预载深度：15 秒，足够覆盖一集尾巴加切集握手。 */
        const val PLAYLIST_PRELOAD_US = 15_000_000L

        /** 同一次「下一集」请求在这个窗口内重复到达时视为连按，不重建数据源。 */
        const val SWITCH_GUARD_MS = 3_000L

        /** seek 到队列下一项后迟迟没有过渡回调时的兜底时限。 */
        const val SWITCH_FALLBACK_MS = 1_200L

        /** 下一集预载等待剧内批预热把 +1 地址落进缓存的上限；超时直接现场解析。 */
        /** 下一集预载对 +1 地址缓存的短候上限：预热未命中时不白等太久，尽快起解析。 */
        const val QUEUE_CACHE_WAIT_MS = 240L

        /** 错误归属：界面据此决定给哪个补救按钮。 */
        const val ERROR_KIND_DECODE = "decode"
        const val ERROR_KIND_SOURCE = "source"
        const val ERROR_KIND_OTHER = "other"

        /** 一集里最多自动重新取流几次，以及第 N 次的退避（800ms / 1600ms）。 */
        const val MAX_SOURCE_RETRIES = 2
        const val SOURCE_RETRY_BASE_MS = 800L

        /** 预载流后台预读的目标时长（秒）：按当前集码率换算成字节，让切集后首帧到连续播放不断流。 */
        const val PRELOAD_AHEAD_SECONDS = 12L
        /** 预读窗口下限/上限：低码率保底 8MB（原值），高码率封顶 32MB 防内存峰值。 */
        const val PRELOAD_AHEAD_MIN_BYTES = 8L * 1024 * 1024
        const val PRELOAD_AHEAD_MAX_BYTES = 32L * 1024 * 1024
        /** 预载流默认预读窗口（码率未知时兜底）。 */
        const val PRELOAD_AHEAD_DEFAULT_BYTES = 8L * 1024 * 1024

    }
}
