// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import com.hongguotv.core.ActorRankBoard
import com.hongguotv.core.ActorRankEntry
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.ContentType
import com.hongguotv.core.Detail
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.RecentSearch
import com.hongguotv.core.SeasonEntry
import com.hongguotv.core.Series
import com.hongguotv.core.TheaterFilterGroup
import com.hongguotv.nativeapp.ui.nav.CollectionKind

enum class ShelfStyle { RESUME, POSTER }

/** 全局提示类型：统一通道用同一套视觉语言区分普通信息、成功与失败。 */
enum class NoticeKind { INFO, SUCCESS, ERROR }

/** 播放页可自定义的四个遥控器按键。 */
enum class RemoteKey(val label: String, val fallback: String) {
    UP("上键", "previous"),
    DOWN("下键", "next"),
    CONFIRM("确认键", "play_pause"),
    MENU("菜单键", "menu"),
}

fun videoInfoLabel(mode: Int): String = when (mode) {
    1 -> "简要（分辨率）"
    2 -> "详细（码率与帧率）"
    3 -> "调试模式（全屏诊断）"
    else -> "关闭"
}

data class ShelfEntry(
    val series: Series,
    val label: String? = null,
    val progress: Float? = null,
    val rank: Int? = null,
    /**
     * 竖版海报第三行的文案；为 null 时退回 [label]。
     *
     * [label] 是「看至第 3 集/共 24 集 · 03:20」这种一整句，装在横向「接着看」卡上正合适，
     * 但竖卡的剧名下方已经固定有一行「共 N 集」，第三行再来一遍就是一卡说两遍。
     */
    val posterLabel: String? = null,
    /** 整部剧是否已看完：竖卡右上角据此显示「已看完」，与追剧页/账户页同口径。 */
    val completed: Boolean = false,
)

data class Shelf(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val style: ShelfStyle = ShelfStyle.POSTER,
    val entries: List<ShelfEntry> = emptyList(),
    val collection: CollectionKind? = null,
)

data class HomeState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val hero: List<Series> = emptyList(),
    val shelves: List<Shelf> = emptyList(),
    val heroIndex: Int = 0,
    val updatedAt: Long = 0L,
) {
    val visibleShelves: List<Shelf> get() = shelves.filter { it.entries.isNotEmpty() }
}

data class TheaterState(
    val type: ContentType = ContentType.SHORT,
    /** true=「找剧」综合口径（不按剧种过滤，type 传 null）；false=按 type 过滤。 */
    val comprehensive: Boolean = false,
    val groups: List<TheaterFilterGroup> = emptyList(),
    val selection: Map<String, String> = emptyMap(),
    val items: List<Series> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = true,
    // 未开始加载 ≠ 正在加载：默认 false，否则首帧会被当成「加载中」，
    // 而调用方又用 !loading 作为发起加载的条件，结果首屏永远转圈。
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/**
 * 手机「筛选页」独立状态：筛选页走 landpage 筛选接口（固定真人剧口径，拿到 groups + 结果），
 * 与剧场首页的 [TheaterState] 完全解耦——综合/真人/漫剧/AI tab 只管首页海报流，互不覆盖。
 * 这样从任意 tab 点进筛选页都只影响本状态，返回后剧场首页 tab 不变，也不需要
 * 「groups 为空就偷偷切口径」这类补丁。
 */
data class FilterPanelState(
    val groups: List<TheaterFilterGroup> = emptyList(),
    val selection: Map<String, String> = emptyMap(),
    val items: List<Series> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    /** 首屏是否已成功拉过筛选项；避免每次进筛选页都重复请求。 */
    val loaded: Boolean = false,
)

data class RankingState(
    /** 内容类型：综合 / 真人剧 / 漫剧 / AI剧。 */
    val board: RankBoard = RankBoard.TOTAL,
    /** 榜单口径：推荐 / 热播 / 新剧 / 预约 / 热搜 / 臻果 / 追更 / 必看 / 收藏。默认推荐榜（对齐参考图）。 */
    val kind: RankKind = RankKind.RECOMMEND,
    val items: List<Series> = emptyList(),
    val heat: Map<String, String> = emptyMap(),
    val page: Int = 1,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val updatedText: String = "",
)

data class SearchState(
    val query: String = "",
    val type: ContentType? = null,
    val results: List<Series> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val history: List<RecentSearch> = emptyList(),
    val hot: List<Series> = emptyList(),
    val hotLoading: Boolean = true,
    val searching: Boolean = false,
    val page: Int = 1,
    val hasMore: Boolean = true,
    val error: String? = null,
    val submitted: Boolean = false,
    val keyboardVisible: Boolean = false,
)

data class DetailState(
    val loading: Boolean = true,
    val series: Series? = null,
    val detail: Detail? = null,
    val error: String? = null,
    val favorite: Boolean = false,
    val synopsisExpanded: Boolean = false,
    val resumeIndex: Int = 0,
    val resumePosition: Long = 0L,
    val resumeProgress: Float? = null,
    /**
     * 上次看的那一集是否已看完（含「片尾最后几秒退出」，判据见 WatchState）。
     *
     * 详情页据此把「继续第 N 集」换成「继续第 N+1 集 / 从头观看」，
     * 否则看完一整部剧回到详情页，按钮还写着「继续第 24 集」。
     */
    val resumeCompleted: Boolean = false,
    /** 每集观看进度（集号 -> 0..1），供选集格子显示进度；从本地持久化读取。 */
    val episodeProgress: Map<Int, Float> = emptyMap(),
    val seasons: List<SeasonEntry> = emptyList(),
    /** 当前剧是否已在「我的预约」里：决定主按钮显示「立即预约」还是「取消预约」。 */
    val reserved: Boolean = false,
    /** 当前剧的预约凭证（官方 item_id）；待上线剧据此发起预约/取消。 */
    val reserveId: String = "",
)

/**
 * 演员档案弹窗的数据。
 *
 * [actor] 非空即弹窗可见；关闭时由 ViewModel 清空，避免切换到另一部剧时
 * 新详情页继承上一位演员的弹窗。
 *
 * [nextOffset] 是官方游标（已消耗行数），不是页码：加载更多只能原样回传，
 * 用 page × count 反推会在上游丢弃畸形行时越翻越偏（实测会漏条目）。
 */
data class ActorState(
    val actor: com.hongguotv.core.Actor? = null,
    val items: List<Series> = emptyList(),
    val total: Int = 0,
    val nextOffset: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/**
 * 演员榜页面（剧星榜 / 星光榜）。
 *
 * [nextOffset] 是官方游标（已消耗行数），[sessionId] 必须随翻页回传：
 * 实测不带会话直接翻第 2 页，拿回来的还是第 1 页那 20 个人。
 */
data class ActorRankState(
    val board: ActorRankBoard = ActorRankBoard.DRAMA,
    val items: List<ActorRankEntry> = emptyList(),
    val nextOffset: Int = 0,
    val sessionId: String = "",
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

/**
 * 详情页「出品方」区块状态。
 *
 * 从 creatorList 里挑出品方（main_creator_user_list，relativeType=3），
 * 名字/头像以 creatorList 为准，creatorProfile 只补关注状态/作品数；
 * 作品列表来自 creatorWorks，游标 [nextCursor] 原样回传。
 */
data class CreatorState(
    val creator: com.hongguotv.core.Creator? = null,
    val works: List<Series> = emptyList(),
    val nextCursor: String = "",
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loadingWorks: Boolean = false,
    val error: String? = null,
)

/** 详情页「剧评」区块状态。游标 [cursor] 原样回传。 */
data class ReviewState(
    val items: List<com.hongguotv.core.Review> = emptyList(),
    val total: Int = 0,
    val cursor: String = "",
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

data class LibraryState(
    val favorites: List<Series> = emptyList(),
    val history: List<BackupProgress> = emptyList(),
    val later: List<Series> = emptyList(),
    val favoriteLabels: Map<String, String> = emptyMap(),
    // 已「整部剧看完」的剧 id：最后一集已看完才算，第 5 集看完不算。供收藏页显示「已看完」角标。
    val completedIds: Set<String> = emptySet(),
    /** 预约列表来自云端账号片单；未登录时为空。 */
    val reservations: List<CloudReservation> = emptyList(),
    val version: Int = 0,
    val groupFilter: String? = null,
)

data class SettingsSnapshot(
    val quality: Int,
    val speed: Float,
    val autoNext: Boolean,
    val autoSeason: Boolean,
    val danmaku: Boolean,
    val showClock: Boolean,
    val frameMode: String,
    /** 画面旋转档位名（VideoRotation.name），全局设置。给默认值兼容只构造部分字段的调用点（如预览测试）。 */
    val screenRotation: String = com.hongguotv.core.VideoRotation.R0.name,
    /** 旋转范围名（RotationScope.name），默认横竖旋转。 */
    val rotationScope: String = com.hongguotv.core.RotationScope.HORIZONTAL_VERTICAL.name,
    // ---- 弹幕细化 ----
    val danmakuOpacity: Int = 100,
    val danmakuFont: Int = 2,
    val danmakuSpeed: Int = 2,
    val danmakuRows: Int = 2,
    /** 合并弹幕：同一文本 [danmakuWindowSec] 秒内的重复合并为一条。默认开启。 */
    val danmakuMergeRepeat: Boolean = true,
    /** 滚动弹幕是否显示 ×N；焦点弹幕永远带 N，不受此项影响。 */
    val danmakuShowN: Boolean = true,
    /** 是否把刷屏文案升格为焦点弹幕。 */
    val danmakuFocus: Boolean = true,
    /** 统计时间窗（秒）：合并去重与焦点峰值共用。 */
    val danmakuWindowSec: Int = com.hongguotv.core.DanmakuPrefs.WINDOW_SEC_DEFAULT,
    /** 焦点升格条数（滑动窗峰值）。 */
    val danmakuFocusThreshold: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_THRESHOLD_DEFAULT,
    /** 焦点定格总时长步进（单位 0.5 秒）。 */
    val danmakuHoldSteps: Int = com.hongguotv.core.DanmakuPrefs.HOLD_STEPS_DEFAULT,
    /** 剧集评论是否参与互动补位（默认关闭；彩蛋档永不参与）。 */
    val danmakuCommentFocus: Boolean = com.hongguotv.core.DanmakuPrefs.COMMENT_FOCUS_DEFAULT,
    /** 焦点字号倍数档位（联动普通弹幕字号）。 */
    val danmakuFocusScale: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_SCALE_DEFAULT,
    /** 焦点同屏数量档位（1/2/3/4/全屏）。 */
    val danmakuFocusSlots: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_SLOTS_DEFAULT,
    /** 焦点位置样式档位（四面环绕/上方横排/左右两侧/随机铺满）。 */
    val danmakuFocusPosition: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_POSITION_DEFAULT,
    /** 焦点字体色模式（跟随原色/纯白/鎏金/暖白）。 */
    val danmakuFocusFontColor: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_FONT_COLOR_DEFAULT,
    /** 焦点背景配色（0 推荐 / 1..32 指定 / 33 随机）。 */
    val danmakuFocusBg: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_BG_DEFAULT,
    /** 焦点背景透明度档位（下标，默认 80%）。 */
    val danmakuFocusBgAlpha: Int = com.hongguotv.core.DanmakuPrefs.FOCUS_BG_ALPHA_DEFAULT,
    /** 播控跟随画面旋转：播控与弹幕一起跟随画面转；关闭则只有画面转。默认开启。 */
    val controlFollowRotation: Boolean = true,
    val danmakuColor: Int = 0,
    val blockedWords: List<String> = emptyList(),
    // ---- 播放增强 ----
    /** 启动落地目标：内置 tab 名 / RECOMMEND / SEARCH / CAST / shortcut:<id>。 */
    val startupTarget: String = "HOME",
    val seamlessPlayback: Boolean = false,
    /** 返回桌面自动进入画中画。 */
    val autoPictureInPicture: Boolean = false,
    /** 后台播放（息屏听剧）。 */
    val backgroundPlayback: Boolean = false,
    /** 竖屏默认隐藏状态栏。 */
    val portraitHideStatusBar: Boolean = false,
    /** 长按画面/下滑锁定的加速倍率（2×/3×）。 */
    val longPressSpeed: Float = 2f,
    /** 横屏手势配置：左/中/右三栏上下滑动与横向滑动。 */
    val playerGestures: com.hongguotv.nativeapp.PlayerGestureSettings = com.hongguotv.nativeapp.PlayerGestureSettings(),
    /** 单击/双击画面的动作配置。默认单击切换播控、双击暂停/播放。 */
    val tapGestures: com.hongguotv.nativeapp.TapGestureSettings = com.hongguotv.nativeapp.TapGestureSettings(),
    /** 自动降低分辨率：非 8 对齐的 1080p 档自动降到低分辨率，默认关闭。 */
    val autoDowngradeNonAligned: Boolean = false,
    val seekStepSeconds: Int = 10,
    // ---- 画面 ----
    /** 界面整体缩放百分比，100 为原尺寸；驱动字体、圆角与布局尺寸（见 Theme.kt）。 */
    val uiScale: Int = 100,
    val posterColumns: Int = 0,
    /** 首页大海报的取数来源，见 [com.hongguotv.nativeapp.HeroSource]，默认综合。 */
    val heroSource: String = "mixed",
    val videoInfoMode: Int = 0,
    val showNetworkSpeed: Boolean = false,
    /** 屏幕最底部常驻一条极细进度条；默认关闭，不影响观感。 */
    val persistentProgress: Boolean = false,
    /** 是否在页面顶部显示可点击的返回箭头；默认关闭，遥控器按返回键即可返回。 */
    val showScreenBack: Boolean = false,
    // ---- 按键 ----
    val remoteUp: String = "previous",
    val remoteDown: String = "next",
    val remoteMenu: String = "menu",
    val homeIndicatorAction: String = "recommend",
    // ---- 网络 ----
    val dnsProvider: String = "tencent",
    val dnsCustom: String = "",
    /** QuickJS 任务并发档位，见 [com.hongguotv.core.JsConcurrency]。 */
    val jsConcurrency: String = "balanced",
) {
    /** 0 表示跟随屏幕宽度自动计算。 */
    val effectivePosterColumns: Int get() = posterColumns.coerceIn(0, 8)
}

/** 账号页的两种登录方式。 */
enum class LoginMode { QR, PHONE }

data class AccountState(
    val signedIn: Boolean = false,
    val nickname: String = "",
    val avatar: String = "",
    val qrBitmap: ByteArray? = null,
    val qrLoading: Boolean = false,
    val qrHint: String = "使用红果 App 扫码登录",
    val busy: Boolean = false,
    val message: String? = null,
    val cloudFavorites: Int = 0,
    val cloudHistory: Int = 0,
    /** 账号云端预约数量：登录即拉取，仅用于账号页数字展示，与云同步开关无关。 */
    val cloudReservationCount: Int = 0,
    /** 官方云端预约「已上线/未上线」两态总数（reservations 响应的 online/offline_total_count）。 */
    val reservationOnlineTotal: Int? = null,
    val reservationOfflineTotal: Int? = null,
    // ---- 云端缓存 ----
    // 登录即加载、与本机追剧库隔开的一份云端数据，仅供账号页数字与海报展示。
    // 与云同步开关无关：即使同步关闭，账号页也展示账号真实数据；每次进账号页刷新。
    val cloudCacheFavorites: List<Series> = emptyList(),
    val cloudCacheHistory: List<BackupProgress> = emptyList(),
    /** 云端预约缓存：登录即加载，供账号页预约海报展示，与本机 library.reservations 隔开。 */
    val cloudCacheReservations: List<com.hongguotv.core.CloudReservation> = emptyList(),
    // ---- 云同步 ----
    /** 同步开关：默认关闭，账号数据与本机隔离；开启后双向合并。 */
    val syncEnabled: Boolean = false,
    /** 正在合并/上传中，UI 显示进度且禁止重复触发。 */
    val syncBusy: Boolean = false,
    /** 同步结果提示，如「已合并 12 条 · 上传 3 条」。 */
    val syncStatus: String = "",
    /**
     * 还没写进云端的动作条数（收藏/进度/删除）。
     * 非 0 表示「本机已经记下了，云端暂时还没收到」——多半是断网或接口失败在退避重试，
     * 账号页据此给出提示，避免用户以为记录丢了。
     */
    val pendingUploads: Int = 0,
    // ---- 手机验证码 ----
    val mode: LoginMode = LoginMode.QR,
    /** 手机号区号：+86 时号码按国内 11 位校验，其它区号按 5-15 位国际号码校验。 */
    val countryCode: String = "+86",
    val phone: String = "",
    val code: String = "",
    val codeSent: Boolean = false,
    val phoneMasked: String = "",
    val sending: Boolean = false,
    val verifying: Boolean = false,
    val countdown: Int = 0,
    val phoneError: String? = null,
) {
    val phoneValid: Boolean
        get() = if (countryCode == "+86") PHONE_PATTERN.matches(phone) else INTL_PATTERN.matches(phone)
    val codeValid: Boolean get() = code.length in 4..8

    companion object {
        private val PHONE_PATTERN = Regex("1[3-9]\\d{9}")
        private val INTL_PATTERN = Regex("[0-9]{5,15}")
    }
}

/** 投播阶段。界面文案、状态灯与步骤高亮全部由它推导，不再散落布尔量。 */
enum class CastPhase { OFF, STARTING, READY, RECEIVING, FAILED }

/** 匹配成功后交给界面的一次性跳转请求：谁消费谁清空，避免重复进详情。 */
data class CastOpen(
    val series: Series,
    val episodeId: String? = null,
    val episodeLabel: String = "",
)

data class CastState(
    val phase: CastPhase = CastPhase.OFF,
    /** 手机访问地址（含 http://），二维码与地址栏共用同一个值。 */
    val url: String = "",
    val message: String = "正在启动投播服务…",
    /** 识别进度、失败原因等第二行说明。 */
    val detail: String? = null,
    val candidates: List<Series> = emptyList(),
    /** 本轮成功收到的分享条数：0 表示还没人发过。 */
    val received: Int = 0,
    /** 最近一次识别出的剧名，用于「已找到《X》，正在打开…」。 */
    val lastTitle: String = "",
    val open: CastOpen? = null,
    val port: Int = 0,
) {
    val running: Boolean
        get() = phase == CastPhase.STARTING || phase == CastPhase.READY || phase == CastPhase.RECEIVING
}

/**
 * 局域网甩屏接力的一次性开播请求：谁消费谁清空，避免重组重复进播放页。
 * 两端界面（TV [com.hongguotv.nativeapp.ui.HongguoApp] / 手机 [com.hongguotv.nativeapp.ui.mobile.MobileApp]）
 * 各自订阅并跳转到对应播放路由。
 */
data class LanOpen(
    val series: com.hongguotv.core.Series,
    val episodes: List<String>,
    val episodeIndex: Int,
    val positionMs: Long,
)

/** 手机端「识别」页的打开请求：与 TV 投播共用的匹配结果，由页面消费后清空。 */
data class IdentifyOpen(
    val series: Series,
    val episodeId: String? = null,
    val episodeLabel: String = "",
)

/** 手机端「识别」页状态：粘贴分享文案 -> 识别来源 -> 打开剧集/列出候选。 */
data class IdentifyState(
    val busy: Boolean = false,
    val message: String = "",
    val detail: String? = null,
    val error: Boolean = false,
    val candidates: List<Series> = emptyList(),
    val lastTitle: String = "",
    val open: IdentifyOpen? = null,
)

/** 定时关闭的计时方式。OFF 表示未设置。 */
enum class SleepMode { OFF, MINUTES, EPISODES }

/** 定时到点后的动作：暂停播放（保留进度）或彻底退出应用。 */
enum class SleepAction { PAUSE, EXIT }

/**
 * 无人观看的两个视觉阶段：正常 → 变暗。
 *
 * 不再有「全黑」这一档：整屏纯黑会被当成应用崩了或电视坏了。
 * 变暗之后若长时间仍无操作，只把常亮锁还给系统（见 ComposeActivity 的 handOff），
 * 画面维持变暗不变——息屏、待机、关机都由系统自己判定。
 */
enum class IdleStage { NONE, DIM }

/**
 * 定时关闭状态。应用级持有，切剧/跨季连播都不重置；
 * 只有用户主动关闭、到点触发、或切换计时方式时才改变。
 */
data class SleepTimerUiState(
    val mode: SleepMode = SleepMode.OFF,
    /** 分钟模式的分钟数，或集数模式的集数。 */
    val value: Int = 0,
    val action: SleepAction = SleepAction.PAUSE,
    /** 面板底部/无障碍朗读用的完整描述，例如「30 分钟后暂停播放」。 */
    val summaryText: String = "",
    /** 右上角临界倒计时文案：分钟<=60s 逐秒到 0、集数<=3 逐集，其余为空（不常驻）。 */
    val countdownText: String = "",
    /** 定时面板里显示的实时剩余（全程可见）：分钟「X 分 Y 秒」、集数「还剩 N 集」。 */
    val remainingText: String = "",
    val active: Boolean = false,
) {
    val badgeOn: Boolean get() = active
}

/**
 * 上新日历页状态。日期条与剧列表分开存：切日期只重拉当天的剧，日期条复用上一次结果。
 * 分页游标是官方 offset / subscribe_offset / session_id，必须原样回传（见 JS calendar）。
 */
data class CalendarState(
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val days: List<com.hongguotv.core.CalendarDay> = emptyList(),
    val items: List<com.hongguotv.core.CalendarItem> = emptyList(),
    val selectedDate: String = "",
    val nextOffset: Int = 0,
    val subscribeOffset: Int = 0,
    val sessionId: String = "",
    val hasMore: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
)

/**
 * 「新剧预约」（发现）页状态。三组筛选由官方动态面板下发，
 * [selected] 为 key→selector_item_id（空串/缺省=该维度「全部」）。
 */
data class UpcomingState(
    val rows: List<com.hongguotv.core.UpcomingSelectorRow> = emptyList(),
    val selected: Map<String, String> = emptyMap(),
    val items: List<com.hongguotv.core.UpcomingItem> = emptyList(),
    val nextOffset: Int = 0,
    val sessionId: String = "",
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
)

/**
 * 「新剧」页状态。页面三个子标签：新剧推荐 + 上新日历（复用 calendar）+ 新剧预约（[UpcomingState]）。
 * 这里只存新剧推荐那一份；日历状态沿用 [CalendarState]，预约状态沿用 [UpcomingState]。
 */
data class NewDramaState(
    /** 当前子标签：0=新剧推荐，1=上新日历，2=新剧预约。 */
    val subTab: Int = 0,
    /** 新剧推荐的受众筛选：0=全部，1=男频，2=女频（UI 顺序；映射到 NewSeriesGender）。 */
    val genderIndex: Int = 0,
    /**
     * 页面是否已完成过至少一次首屏加载（任一标签请求成功即置位，含空数据的成功）。
     * 对齐排行榜 items 非空的首屏判定，但更稳：接口返回空列表时也不会永远卡在「正在整理页面」。
     * 只在成功时置位——首屏失败仍走整页 ErrorState 供重试。
     */
    val everLoaded: Boolean = false,
    val items: List<com.hongguotv.core.Series> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

data class AppState(
    val booted: Boolean = false,
    val bootError: String? = null,
    val home: HomeState = HomeState(),
    val theater: TheaterState = TheaterState(),
    /** 手机筛选页独立状态，与剧场首页 theater 解耦。 */
    val filterPanel: FilterPanelState = FilterPanelState(),
    val ranking: RankingState = RankingState(),
    val newDrama: NewDramaState = NewDramaState(),
    val upcoming: UpcomingState = UpcomingState(),
    val calendar: CalendarState = CalendarState(),
    val search: SearchState = SearchState(),
    val detail: DetailState = DetailState(),
    val actor: ActorState = ActorState(),
    val actorRank: ActorRankState = ActorRankState(),
    /** 详情页发布作者（独立于演员弹窗）。 */
    val creator: CreatorState = CreatorState(),
    /** 详情页剧评。 */
    val reviews: ReviewState = ReviewState(),
    val library: LibraryState = LibraryState(),
    val account: AccountState = AccountState(),
    val cast: CastState = CastState(),
    /** 局域网甩屏接力的一次性开播请求；消费后清空。 */
    val lanOpen: LanOpen? = null,
    /** 一起看对端退出播放时自增，驱动本端退出播放页；0 表示无。 */
    val lanExitPlaybackSeq: Int = 0,
    val script: ScriptUpdateState = ScriptUpdateState(),
    /** 首次启动的脚本准备态：APK 不带 main.js，全新安装要先下载一次。 */
    val scriptSetup: ScriptSetupState = ScriptSetupState(),
    val toast: String? = null,
    /** 当前提示的类型（见 [NoticeKind]），由 AppViewModel 的统一提示队列维护。 */
    val toastKind: NoticeKind = NoticeKind.INFO,
    /** 需要登录时自增，驱动全局「去登录/返回」弹窗；0 表示无。 */
    val loginRequired: Int = 0,
    /** 触发登录弹窗时附带的说明文案。 */
    val loginMessage: String = "",
    /**
     * 全局账号面板开关。放 VM 而非 UI 局部 remember：账号入口分布在 MINE/日历/新剧/预约
     * 等多个 tab，切 tab 会重建局部 remember，出现「回调置 true、根层读 false」的脱节，
     * 面板永远打不开。VM 单例 StateFlow 写入即重组、读取同源，彻底根治。
     */
    val accountSheetOpen: Boolean = false,
    /** 设置项被改写时自增，让设置页快照重新计算。 */
    val settingsRevision: Int = 0,
    /** 界面整体缩放百分比，100 为原尺寸。主题层订阅它以即时重组整棵视图树。 */
    val uiScale: Int = 100,
)

/**
 * 首次启动的脚本准备态。只有「本地没有任何可用脚本」时才会亮起：
 * 全新安装、或当前版与上一版都损坏。下载成功后复位，主界面才开始渲染。
 */
data class ScriptSetupState(
    val preparing: Boolean = false,
    val error: String? = null,
) {
    val active: Boolean get() = preparing || error != null
}

/**
 * 数据脚本（main.js）的热更新状态。全程自动：启动时检查、后台下载、
 * 校验通过后立即生效（只有播放中会推迟到退出播放页），用户不需要做任何操作。
 */
data class ScriptUpdateState(
    /** 运行中脚本的版本号，如「v1.0.3」；清单未带版本号时回退构建时间。 */
    val version: String = "",
    /** 运行中脚本的构建时间（清单 builtAt，如「2026-11-29 20:00:24 +08:00」）；与版本号一起显示。 */
    val builtAt: String = "",
    /** 运行中脚本 sha256 前 8 位，用于肉眼区分两版。 */
    val digest: String = "",
    /** true = 来自在线更新（含上一版兜底），false = APK 内置。 */
    val fromUpdate: Boolean = false,
    val checking: Boolean = false,
    /** 已落盘、等待切换的版本号；切换完成后清空。 */
    val pendingVersion: String = "",
    val checkedAt: Long = 0L,
    val installedAt: Long = 0L,
    val lastError: String? = null,
    /** 手动点击「接口版本」后的临时反馈，几秒后自动清除。 */
    val manualHint: String? = null,
    /** 提示序号，防止旧的延时把新提示清掉。 */
    val manualHintSeq: Int = 0,
)
