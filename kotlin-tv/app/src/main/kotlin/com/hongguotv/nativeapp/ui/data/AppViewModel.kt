// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hongguotv.core.Actor
import com.hongguotv.core.ActorRankBoard
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.CloudFavorite
import com.hongguotv.core.CloudFavoriteFolder
import com.hongguotv.core.CloudFavoriteFolderPage
import com.hongguotv.core.CloudMessageCounts
import com.hongguotv.core.CloudMessagePage
import com.hongguotv.core.CloudProfile
import com.hongguotv.core.CalendarItem
import com.hongguotv.core.CloudProgress
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.OfficialComment
import com.hongguotv.core.Creator
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.ContentType
import com.hongguotv.core.Detail
import com.hongguotv.core.OfficialCommentPage
import com.hongguotv.core.JsAccount
import com.hongguotv.core.JsContent
import com.hongguotv.core.PhoneField
import com.hongguotv.core.PhoneForm
import com.hongguotv.core.PhoneInputServer
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.RequestScope
import com.hongguotv.core.RecentSearch
import com.hongguotv.core.Series
import com.hongguotv.core.SyncEngine
import com.hongguotv.core.SleepTimer
import com.hongguotv.core.SyncMode
import com.hongguotv.core.SyncOp
import com.hongguotv.core.SyncTombstone
import com.hongguotv.core.TheaterFilterGroup
import com.hongguotv.nativeapp.SyncStore
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.core.VideoRotation
import com.hongguotv.core.RotationScope
import com.hongguotv.core.AppUpdate
import com.hongguotv.core.AppUpdateRepository
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.DnsProvider
import com.hongguotv.core.DnsSettings
import com.hongguotv.core.JsConcurrency
import com.hongguotv.core.JsConcurrencySettings
import com.hongguotv.core.NetworkTuning
import com.hongguotv.js.HongguoJs
import com.hongguotv.js.HongguoJsAccount
import com.hongguotv.js.HongguoJsContent
import com.hongguotv.js.DeviceRotation
import com.hongguotv.js.HongguoJsStore
import com.hongguotv.js.HongguoJsStreamSource
import com.hongguotv.js.JsScriptUpdater
import com.hongguotv.js.ScriptUpdateOutcome
import com.hongguotv.nativeapp.ui.components.qrPngBytes
import com.hongguotv.nativeapp.AppUpdateInstaller
import com.hongguotv.nativeapp.BuildConfig
import com.hongguotv.nativeapp.HeroSource
import com.hongguotv.nativeapp.ui.player.FeedHistoryPolicy
import com.hongguotv.nativeapp.Library
import com.hongguotv.nativeapp.PlaybackExtras
import com.hongguotv.nativeapp.playbackStreamSource
import com.hongguotv.nativeapp.ui.ComposeActivity
import com.hongguotv.nativeapp.ui.mobile.LibrarySection
import com.hongguotv.nativeapp.ui.mobile.MobileCommentTarget
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import com.hongguotv.js.JsRuntimeDiagnostics
import com.hongguotv.nativeapp.ui.nav.CollectionKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.Inet4Address
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * 全应用唯一的数据入口。网络与解析在 IO 线程完成，本地片单在主线程读写，
 * 页面只订阅不可变状态，避免旧实现里到处手动刷新 View 的碎片化逻辑。
 */
/**
 * 播放器第一层的剧种标签。左右键在这些标签间切换，切到哪类就播哪类第一部。
 * [contentType] 为 null 表示「推荐」——直接复用 feed 的启动候选池，不走分类页。
 */
enum class StartupCategory(val label: String, val contentType: ContentType?) {
    RECOMMEND("推荐", null),
    SHORT("真人剧", ContentType.SHORT),
    COMIC("漫剧", ContentType.COMIC),
    AI("AI剧", ContentType.AI),
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val repository = ContentRepository()
    val library = Library(app)
    val extras = PlaybackExtras(app)
    /** 局域网互动协调器（TV ↔ 手机，仅局域网、不走云端）。 */
    val lan = com.hongguotv.nativeapp.LanHub.get(app)
    /** 当前前台活跃的播放会话，由两端播放页注册/注销；LanHub 只读它的状态与播控。 */
    @Volatile private var activePlayer: com.hongguotv.nativeapp.ui.player.PlayerSession? = null
    /** 最近一次有效注册的会话：Compose 注销时序交错时兜底，只要它未释放就说明仍在播。 */
    @Volatile private var lastPlayerSession: com.hongguotv.nativeapp.ui.player.PlayerSession? = null
    /** 活跃会话是否由第二层主动播放页注册（首页第一层视频流为 false）。 */
    @Volatile private var activePlayerExplicit = false
    /** 播放退出节点触发 LAN 同步的防抖任务（仅在自动同步开启且已连接时存在）。 */
    private var lanProgressSyncJob: kotlinx.coroutines.Job? = null
    /** 手机端离线缓存管理器（进程单例），供缓存页、下载设置与播放页加入缓存共用。 */
    val downloadManager = MobileDownloadManager.get(app)
    private val prefs = app.getSharedPreferences("native-library-v1", Context.MODE_PRIVATE)
    private val accountPrefs = app.getSharedPreferences("compose-account-v1", Context.MODE_PRIVATE)
    /**
     * 是否曾经成功拉取过数据脚本。首次安装没有 JS，需要显示一次拉取引导；
     * 之后即便脚本因更新/损坏需要重新下载，也静默进行，不再弹「拉取中」全屏界面。
     */
    private val everBootstrapped: Boolean get() = prefs.getBoolean("jsBootstrappedOnce", false)
    /** 云同步状态仓库：按账号隔离开关、墓碑与同步游标。 */
    private val syncStore = SyncStore(app)
    /**
     * 自动双向同步的后台轮询任务：同步开启且 App 在前台时，每 [AUTO_SYNC_INTERVAL_MS]
     * 静默拉一次云端（收藏/历史/预约）。切后台或关闭同步即停，播放中跳过避免抢 JS 闸门。
     *
     * 说明：官方接口无推送通道，客户端拿不到服务器主动推，「实时」由「本机事件即时上行 +
     * 前台定时轮询 + 回前台/退播放立即补拉」共同近似，而不是真正的长连接。
     */
    private var autoSyncJob: Job? = null
    /** 首页进入时延迟发起的云同步：让首屏推荐请求先占用 JS 运行时，避免互相拖慢。 */
    private var homeSyncJob: Job? = null
    /**
     * 当前是否停留在「消费云端数据」的页面（首页接着看 / 追剧 / 账户）。
     *
     * 轮询只在这些页面跑：设置、搜索、剧场、排行榜、播放页都不显示云端收藏/历史/预约，
     * 在它们上面空转只会白白起 JS runtime、耗电耗流量。页面进入那一刻另由 [syncIfStale]
     * 立即补一轮，轮询只是「人停留在这个页面上时」的兜底。
     */
    @Volatile private var cloudSyncVisible = false
    /** App 是否在前台：切后台停轮询、回前台补拉一轮。默认前台（启动即视为可见）。 */
    @Volatile private var appInForeground = true
    /**
     * 手动/自动同步互斥：静默同步不占用 UI 的 syncBusy（否则每轮都会闪「同步中」），
     * 靠这个标志防止自动轮询与手动「立即同步」并发重入。
     */
    @Volatile private var syncInFlight = false
    /**
     * 手动「立即同步」撞上正在跑的静默同步时置位：静默同步不占 syncBusy，按钮看起来可点，
     * 但 runSync 开头会被 syncInFlight 挡掉，过去直接 return 且无任何反馈（「点了没反应」）。
     * 记下这一次手动意图，等当前轮结束后补跑一轮，并即时给提示。
     */
    @Volatile private var pendingManualSync = false
    /**
     * 账号会话代号：登录成功 / 退出登录时自增。异步请求返回后若代号已变，说明
     * 已切换账号或已退出，结果必须丢弃，不能写回新会话的状态/本机库/账号缓存。
     */
    @Volatile private var accountEpoch = 0

    /**
     * 本机 → 云端的串行闸门。
     *
     * 增量上行（收藏/进度/删除）与 [runSync] 的上行段都要经过它。旧实现里两者各自
     * `viewModelScope.launch`，互不知情：快速连点收藏会出现两个 favoriteUpdate 并发、
     * 云端最终状态取决于到达顺序；LOCAL_WINS 正在软删云端历史时，一条迟到的进度上传
     * 还能把刚删的项写回去。串行化牺牲一点延迟，换「云端最终等于本机最后一次操作」。
     */
    private val upstreamMutex = Mutex()

    /**
     * 删除快速通道专用闸门：只串行化「取消收藏 / 删历史」这两个即时请求。
     *
     * 故意不用 upstreamMutex —— 那个闸门被 runSync 的全量合并长期占用（几百条进度串行
     * 上传，几十秒），删除若排在它后面，用户就是「本地删了、云端迟迟没反应」。JS runtime
     * 从池里借独立实例（见 JsScriptRunner.call），并发调用是安全的，所以删除不必等那把大锁。
     * 这里的小锁只保证「同一部剧的删除不会自己跟自己并发」，不与进度上传互相阻塞。
     */
    private val deleteMutex = Mutex()

    /** 待上行队列的排空任务：同一时刻只允许一个，避免多线程各起一个 flush。 */
    private var outboxJob: Job? = null
    private val outboxLock = Any()
    /**
     * 一轮 worker 最多连续失败几次。
     *
     * 2s + 5s + 10s + 15s×7 ≈ 两分钟，足够扛过常见的网络抖动与短时风控，
     * 又不会让一只长期离线的电视无限重试。到顶后 worker 退出，队列留在磁盘上，
     * 等下一次入队 / 回前台 / 进首页 / runSync 再把 worker 拉起来。
     */
    private val maxOutboxAttempts = 10
    /** 划过剧去重：3 天内不再出现在启动推荐 feed 池。 */
    private val swipedStore = com.hongguotv.nativeapp.SwipedStore(app)
    /**
     * 推荐 feed 的分页游标（跨进程）。对齐官方「游标只前进」的做法：
     * 冷启动不再固定从第 1 页重来，否则脚本会重置分页会话，每次开机都给同一批。
     */
    private val feedCursor = com.hongguotv.nativeapp.FeedCursorStore(app)
    /**
     * 下一次冷启动的首屏预取：游标之后、尚未进池的一页。
     * 冷启动优先用它起播，保证「每次开机的第一屏是上次没看过的那一页」。
     */
    private val nextScreenStore = com.hongguotv.nativeapp.NextScreenStore(app)

    /** 脚本热更新器：走共享连接池与统一 DNS，检查结果持久化在独立 prefs。 */
    private val scriptUpdater = JsScriptUpdater(app, repository.http)

    // Gateways are process-global registries; keep our exact instances so this ViewModel
    // can unregister them on clear without erasing a newer ViewModel's registrations.
    private var installedJs: HongguoJs? = null
    private var installedContentGateway: HongguoJsContent? = null
    private var installedAccountGateway: HongguoJsAccount? = null

    private val _state = MutableStateFlow(AppState(uiScale = library.uiScale))
    val state: StateFlow<AppState> = _state.asStateFlow()

    /**
     * 第一层评论弹框目标。放 VM 单例而非 UI 局部 remember：feed 切剧/切 tab 会重建组合，
     * 局部 remember 写入与根层读取会脱节（点开几次后打不开）。VM 写入即重组、读写同源。
     */
    /**
     * 手机端「我的」页当前分区（历史/收藏/预约/缓存）。放 VM 单例而非 UI 局部 remember：
     * 真机埋点证实分区点击写的是本层 remember，但整个组合被重建后又被初始化为 HISTORY，
     * 导致每次点击日志都是「HISTORY -> X」、页面永远停在历史分区。VM 持有则跨重建稳定。
     */
    private val _mineSection = MutableStateFlow(LibrarySection.HISTORY)
    val mineSection: StateFlow<LibrarySection> = _mineSection.asStateFlow()

    fun setMineSection(section: LibrarySection) {
        _mineSection.value = section
    }

    /**
     * 「我的」页内子筛选与管理模式：与 [mineSection] 同因，组合被重建时
     * 局部 remember 会丢→「收藏 真人剧/漫剧/AI剧」点了立刻弹回「全部」，看起来分不清剧种。
     * 一律放 VM 单例，跨重建保留。
     */
    private val _mineHistoryFilter = MutableStateFlow(0)
    val mineHistoryFilter: StateFlow<Int> = _mineHistoryFilter.asStateFlow()
    fun setMineHistoryFilter(index: Int) { _mineHistoryFilter.value = index }

    private val _mineFavoriteFilter = MutableStateFlow(0)
    val mineFavoriteFilter: StateFlow<Int> = _mineFavoriteFilter.asStateFlow()
    fun setMineFavoriteFilter(index: Int) { _mineFavoriteFilter.value = index }

    private val _mineReserveFilter = MutableStateFlow(0)
    val mineReserveFilter: StateFlow<Int> = _mineReserveFilter.asStateFlow()
    fun setMineReserveFilter(index: Int) { _mineReserveFilter.value = index }

    private val _mineManageMode = MutableStateFlow(false)
    val mineManageMode: StateFlow<Boolean> = _mineManageMode.asStateFlow()
    fun setMineManageMode(enabled: Boolean) { _mineManageMode.value = enabled }

    private val _commentSheet = MutableStateFlow<MobileCommentTarget?>(null)
    val commentSheet: StateFlow<MobileCommentTarget?> = _commentSheet.asStateFlow()

    fun openCommentSheet(target: MobileCommentTarget) {
        PlaybackDiagnostics.event(
            "COMMENT_UI",
            "VM openCommentSheet series=${target.series.id} ep=${target.episodeId}",
        )
        _commentSheet.value = target
    }

    fun closeCommentSheet() {
        PlaybackDiagnostics.event("COMMENT_UI", "VM closeCommentSheet")
        _commentSheet.value = null
    }

    /**
     * 沉浸式首页当前频道（推荐/真人剧/漫剧/AI剧）。放 VM 单例而非 UI 局部 remember：
     * 底部 tab 切到剧场/我的再切回首页时，首页 Composable 会被 dispose 再重进，
     * 局部 rememberSaveable 在同 Activity 内不保留 → 频道退回「推荐」。VM 持有则跨 tab 稳定。
     * 直接复用 data 层的 StartupCategory（与 UI 标签一一对应、文案相同）。
     */
    private val _immersiveHomeChannel = MutableStateFlow(StartupCategory.RECOMMEND)
    val immersiveHomeChannel: StateFlow<StartupCategory> = _immersiveHomeChannel.asStateFlow()

    fun setImmersiveHomeChannel(category: StartupCategory) {
        _immersiveHomeChannel.value = category
    }

    /**
     * 首页视频流「记入观看历史」策略。设置页可改，持久化到 prefs。
     * 手机与电视端第一层播放器均通过 [feedHistoryPolicy] 实时读取；第二层自建 session 不读。
     * 默认「播完第一集」：看完整第一集才记，避免刷一屏就堆一堆只看开头的新剧。
     */
    private val _feedHistoryPolicy = MutableStateFlow(
        prefs.getString("feed_history_policy", null)
            ?.let { FeedHistoryPolicy.fromKey(it) }
            ?.takeIf { it != FeedHistoryPolicy.LEGACY }
            ?: FeedHistoryPolicy.PLAY_5S
    )
    val feedHistoryPolicy: StateFlow<FeedHistoryPolicy> = _feedHistoryPolicy.asStateFlow()

    fun setFeedHistoryPolicy(policy: FeedHistoryPolicy) {
        if (policy == FeedHistoryPolicy.LEGACY) return
        _feedHistoryPolicy.value = policy
        prefs.edit().putString("feed_history_policy", policy.key).apply()
    }

    /**
     * 收藏剧种兜底修复。
     *
     * 收藏接口行通常不带剧种编码，云端同步/旧数据把漫剧、AI 剧都落到默认 SHORT（真人剧），
     * 于是收藏页「真人剧/漫剧/AI剧」筛选和角标全错。修复分两步：
     *  1. tags 里已有明确分类词（真人剧/漫剧/AI剧）的直接就地纠正，不发请求；
     *  2. 仍判不出的（默认 SHORT 且无分类词）后台查一次详情回填 contentType，
     *     并把剧种词合并进 tags，之后不会再重复请求。
     * 详情本身也没给出剧种时不乱标，留待下次（脚本升级后）再试。
     */
    private val favoriteTypeRepairTried = ConcurrentHashMap.newKeySet<String>()
    private val favoriteTypeRepairRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 进入「我的 → 收藏」时主动触发一次剧种兜底修复；force 时重试本会话已试过的条目。 */
    fun ensureFavoriteTypes(force: Boolean = false) {
        if (force) favoriteTypeRepairTried.clear()
        repairFavoriteTypesIfNeeded()
    }

    /** tags 里明确的剧种词 → ContentType；没有明确分类词则返回 null（不能猜）。 */
    private fun favoriteTypeFromTags(tags: String): ContentType? {
        val words = tags.split(" ", "/", "·", "・", "‧", "•", ",", "，", "、", "|").map { it.trim() }
        if (words.any { it == "AI剧" || it == "AI短剧" || it == "AI生成" }) return ContentType.AI
        if (words.any { it == "漫剧" || it == "漫画剧" || it == "漫画" || it == "动漫" || it == "动画" || it == "二次元" }) return ContentType.COMIC
        if (words.any { it == "真人剧" || it == "真人短剧" || it == "真人" || it == "真人版" }) return ContentType.SHORT
        return null
    }

    /** 合并多段 tags，去重保序（最多 8 个词）。 */
    private fun mergeTagWords(vararg groups: String): String {
        val out = LinkedHashSet<String>()
        groups.forEach { g ->
            g.split(" ", "/", "·", "・", "‧", "•", ",", "，", "、", "|").forEach { w ->
                val word = w.trim()
                if (word.isNotEmpty()) out += word
            }
        }
        return out.take(8).joinToString(" · ")
    }

    private fun repairFavoriteTypesIfNeeded() {
        if (!library.isLoaded || favoriteTypeRepairRunning.get()) return
        val favorites = library.favorites()

        // 第 1 步：tags 已写明剧种的，直接就地把 contentType 对齐（不重复请求详情）。
        val tagFixed = LinkedHashMap<String, Series>()
        favorites.forEach { fav ->
            val byTag = favoriteTypeFromTags(fav.tags) ?: return@forEach
            if (fav.contentType != byTag) tagFixed[fav.id] = fav.copy(contentType = byTag)
        }
        if (tagFixed.isNotEmpty() && library.patchFavorites(tagFixed)) {
            refreshLibraryState()
        }

        // 第 2 步：仍判不出的条目（默认 SHORT 且 tags 无分类词）查详情回填，每部每会话只查一次。
        val candidates = library.favorites().filter { fav ->
            fav.contentType == ContentType.SHORT &&
                favoriteTypeFromTags(fav.tags) == null &&
                favoriteTypeRepairTried.add(fav.id)
        }.take(120)
        if (candidates.isEmpty()) return
        if (!favoriteTypeRepairRunning.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val gate = Semaphore(4)
                        candidates.map { fav ->
                            async {
                                gate.withPermit {
                                    runCatching { repository.detail(fav.id) }.getOrNull()?.series
                                }
                            }
                        }.awaitAll()
                    }
                }
                val current = library.favorites().associateBy { it.id }
                val updates = LinkedHashMap<String, Series>()
                resolved.forEach { detailSeries ->
                    if (detailSeries == null) return@forEach
                    val row = current[detailSeries.id] ?: return@forEach
                    val tagType = favoriteTypeFromTags(detailSeries.tags)
                    val resolvedType = when {
                        detailSeries.contentType != ContentType.SHORT -> detailSeries.contentType
                        tagType != null -> tagType
                        else -> null
                    }
                    // 详情也没给出剧种（旧脚本/接口没字段）：不猜、不乱标，避免把漫剧写死成真人剧。
                    if (resolvedType == null) return@forEach
                    val typeWord = when (resolvedType) {
                        ContentType.SHORT -> "真人剧"
                        ContentType.COMIC -> "漫剧"
                        ContentType.AI -> "AI剧"
                    }
                    val merged = row.copy(
                        contentType = resolvedType,
                        tags = mergeTagWords(row.tags, detailSeries.tags, typeWord),
                        badge = row.badge.ifBlank { detailSeries.badge },
                        episodes = row.episodes.ifEmpty { detailSeries.episodes },
                        description = row.description.ifBlank { detailSeries.description },
                    )
                    if (merged != row) updates[row.id] = merged
                }
                if (updates.isNotEmpty() && library.patchFavorites(updates)) {
                    refreshLibraryState()
                }
            } finally {
                favoriteTypeRepairRunning.set(false)
                repairFavoriteTypesIfNeeded()
            }
        }
    }

    /**
     * 沉浸式首页各频道上次刷到的页码（第几部剧）。放 VM 而非 UI 局部 remember：
     * 局部用 rememberSaveable(channel) 作 key，切走再切回时旧 state 被销毁、新 state 归零，
     * 各频道的刷剧位置留不住。这里按频道各存一份，切回来直接恢复到离开前那一部。
     * 注意这里只记「第几部」；「第几集/播放秒数」按剧 id 存观看历史，恢复同一部后自动续上。
     */
    private val immersiveChannelPages = ConcurrentHashMap<StartupCategory, Int>()

    /**
     * 沉浸首页推荐池「本进程已按 swipedStore 旋转过一次」标志。
     * 之前是 Composable 里的 rememberSaveable：进第二层全屏（切路由使首页整棵 dispose）再返回时
     * 该状态丢失 → 返回瞬间又跑一次 recommendForIndicator → 池顺序被 rotate → 同一页码指向另一部剧，
     * 切剧 effect 据此把共享会话切走，表现为「进全屏再返回，视频有概率变了」。
     * 提到 VM 单例后整个进程生命周期只旋转一次；刷新/清池时重置。
     */
    var immersiveRecommendRotated: Boolean = false

    fun savedImmersiveChannelPage(category: StartupCategory): Int = immersiveChannelPages[category] ?: 0

    fun saveImmersiveChannelPage(category: StartupCategory, page: Int) {
        immersiveChannelPages[category] = page
    }

    /** 接口指示器状态：顶栏品牌灯与「设置 · 网络」共用。 */
    private val _apiStatus = MutableStateFlow(ApiStatusState())
    val apiStatus: StateFlow<ApiStatusState> = _apiStatus.asStateFlow()

    /** 更新弹窗状态：检查、下载、校验、安装全流程共用。 */
    private val _update = MutableStateFlow(UpdateUiState())
    val update: StateFlow<UpdateUiState> = _update.asStateFlow()
    private var updateJob: Job? = null
    @Volatile private var activeUpdateRepository: AppUpdateRepository? = null
    @Volatile private var updateGeneration = 0L

    /** 数据脚本热更新状态：设置页只读展示，更新过程完全自动。 */
    private val _scriptUpdate = MutableStateFlow(ScriptUpdateState())
    val scriptUpdate: StateFlow<ScriptUpdateState> = _scriptUpdate.asStateFlow()

    // ---------------------------------------------------------------- 无人观看
    // 与定时关闭无关：定时是用户主动下的"N 分钟后暂停/退出"，这里是"没人看了就让位"。
    // 播放器（含缓冲）处于活动态时，Activity 的空闲检测必须持续刷新计时，绝不推进阶段。
    private val _playbackActive = MutableStateFlow(false)
    val playbackActive: StateFlow<Boolean> = _playbackActive.asStateFlow()

    fun setPlaybackActive(active: Boolean) {
        if (_playbackActive.value != active) _playbackActive.value = active
    }

    /** 无人观看阶段：正常 → 变暗。只驱动 UI 遮罩与窗口亮度，不参与任何系统电源决策。 */
    private val _idleStage = MutableStateFlow(IdleStage.NONE)
    val idleStage: StateFlow<IdleStage> = _idleStage.asStateFlow()

    fun setIdleStage(stage: IdleStage) {
        if (_idleStage.value != stage) _idleStage.value = stage
    }

    // ---------------------------------------------------------------- 定时关闭
    // 应用级持有，切剧/跨季连播都不重置；播放页只读状态并订阅到点动作。
    private val sleepTimer = SleepTimer { SystemClock.elapsedRealtime() }
    private val _sleepState = MutableStateFlow(SleepTimerUiState())
    val sleepState: StateFlow<SleepTimerUiState> = _sleepState.asStateFlow()
    /** 到点动作：暂停播放 / 退出应用，由播放页与顶层分别收集执行。 */
    private val _sleepFire = MutableSharedFlow<SleepAction>(extraBufferCapacity = 1)
    val sleepFire: SharedFlow<SleepAction> = _sleepFire.asSharedFlow()
    private var sleepJob: Job? = null

    /** 局域网收到 APK 后，通知 UI 申请「安装未知应用」权限并拉起系统安装器（绝对路径）。 */
    private val _incomingApk = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val incomingApk: SharedFlow<String> = _incomingApk.asSharedFlow()
    @Volatile private var pendingIncomingApk = ""
    fun consumeIncomingApk() { pendingIncomingApk = "" }

    /**
     * 启动自动播放的切剧池。冷启动只等第 1 页（1 次运行时 + 网络）即起播，
     * 剩余页在后台静默拉齐后追加进来，切剧列表随之变长。
     * 首屏用 Route 里的快照立即起播，这个 flow 只负责「上下键切剧」的可选范围。
     */
    private val _startupCandidates = MutableStateFlow<List<Series>>(emptyList())
    val startupCandidates: StateFlow<List<Series>> = _startupCandidates.asStateFlow()
    private var startupFillJob: Job? = null
    /**
     * 起播后的「整池地址预热」独立任务。
     *
     * 从 [startupFillJob] 拆出来的原因：用户一进来就按上下键切剧时，要把这批排在
     * JS 闸门里的预热任务整体作废，让这一次切剧的 resolveMedia 先拿到 runtime；
     * 若和补池共用一个 Job，取消预热就会连翻页补池一起取消。
     */
    private var startupWarmJob: Job? = null
    /**
     * 信标「开启推荐放映」的单飞任务：连点多次复用同一结果。
     * 旧实现每次点击都新起一个协程各拉一遍 feed，慢的时候会依次提交 route，
     * 表现为「点了没反应、过一会儿连开好几个」。
     */
    private var indicatorEntryJob: kotlinx.coroutines.Deferred<List<Series>>? = null

    /** 顶栏布局（次序/显隐/直达）：独立持久化，改动即时反映到顶栏。 */
    private val navLayoutStore = com.hongguotv.nativeapp.ui.nav.NavLayoutStore(app)
    private val _navLayout = MutableStateFlow(navLayoutStore.load())
    val navLayout: StateFlow<com.hongguotv.nativeapp.ui.nav.NavLayout> = _navLayout.asStateFlow()

    // 设备身份轮换进度：已用条数 + 上次抽中的 iid，设置页只读展示。
    data class RotationState(val used: Int = 0, val last: String? = null)
    private val _rotation = MutableStateFlow(
        RotationState(
            used = DeviceRotation.usedCount(app),
            last = DeviceRotation.lastIdentity(app),
        )
    )
    val rotation: StateFlow<RotationState> = _rotation.asStateFlow()

    /**
     * 手动轮换的异步进度。拉取远端设备池要走 6 线路竞速，可能耗好几秒，
     * 用一个显式状态流驱动设置页弹窗：点确定后按钮转「加载中…」并转圈，
     * 完成后转「完成」、文案提示即将重启，避免点了没反应、用户以为卡死。
     */
    sealed interface RotationProgress {
        data object Idle : RotationProgress
        data object Loading : RotationProgress
        data class Success(val message: String) : RotationProgress
        data class Failure(val message: String) : RotationProgress
    }
    private val _rotationProgress = MutableStateFlow<RotationProgress>(RotationProgress.Idle)
    val rotationProgress: StateFlow<RotationProgress> = _rotationProgress.asStateFlow()
    /**
     * 轮换成功后的重启倒计时（秒）：5→4→3→2→1→0。0 表示时间到、触发自动重启。
     * UI 把「完成」按钮显示成「完成(N)」；用户提前点完成则跳过倒计时直接重启。
     */
    private val _rotationRestartCountdown = MutableStateFlow(0)
    val rotationRestartCountdown: StateFlow<Int> = _rotationRestartCountdown.asStateFlow()
    private var rotationCountdownJob: Job? = null
    /**
     * 三个剧种（真人/漫剧/AI）首部的独立预热 Job。必须从 startupFillJob 拆出来：
     * feed 刷新会 cancel 后者，若预热挂在它里面，用户一切标签就白预热了。
     * 独立 Job 保证预热结果稳定落在 categoryPools + JS model 缓存里，供左右键切标签秒开。
     */
    private var categoryWarmJob: Job? = null

    /**
     * 第一层左右键切剧种：按类型加载的候选池缓存。
     * 推荐类直接复用 [_startupCandidates]（feed 自带分集）；真人/漫剧/AI 走 [repository.home]
     * 拿剧单后用 [playbackDetail] 补分集，缓存起来，来回切标签不再重复拉 detail。
     */
    private val categoryPools = ConcurrentHashMap<StartupCategory, List<Series>>()

    /**
     * 「首部加载」单飞任务：同一剧种的 home+detail 只跑一次。
     *
     * 冷启动时预热（warmStartupCategories）和用户首次切标签会**同时**想要同一个剧种的首部。
     * 之前两边各发一次 catalogPage + detail，4 路 JS 闸门被同一批重复请求占满，互相拖到超时，
     * 于是「切过去没内容 / 视频不切」。现在两边都 join 同一个 Deferred，只发一次请求：
     * 预热先到就预热的结果给用户用，用户先到就同一个结果给预热用，不可能一个成功一个失败。
     */
    private val categoryFirstJobs = ConcurrentHashMap<StartupCategory, kotlinx.coroutines.Deferred<List<Series>>>()

    /**
     * 已补齐「整池」（[STARTUP_CATEGORY_POOL_SIZE] 部）的剧种。
     *
     * 与 categoryPools 的区别：首部加载只放 2 部占位，不能用「池里有几部」判断是否补全——
     * 那样 2 部就满足 size>1 直接返回，用户上下滑永远只有 2 部可切（现象：栏目刷不动）。
     */
    private val categoryPoolsComplete = java.util.Collections.synchronizedSet(mutableSetOf<StartupCategory>())

    /**
     * 第一层无限滑：每个剧种的分页游标。page 是「下一页要拉的页码」，hasMore 为 false 时到底。
     * 与 categoryPools 分工：后者仍是"已就绪可切"的池快照；这里额外记录翻页进度，
     * 让上下键滑到池尾能继续拉下一页，而不是被 STARTUP_CATEGORY_POOL_SIZE 卡死。
     */
    private data class FeedPager(
        var nextPage: Int = 2,
        var hasMore: Boolean = true,
        var loading: Boolean = false,
        /** 连续「整页都是重复 ID」的次数。feed 分页常有重叠，不能因一页全重复就判到底。 */
        var emptyStreak: Int = 0,
        /**
         * 翻页在途时又收到池尾滑动请求（TV 边界键 / 手机 nearEnd）：记一笔，当前这轮拉完
         * 自动补拉一次。否则那次请求被 loading 吞掉，用户滑到池尾按了没反应，得往回滑
         * 一格才重新触发（实测 53/53 滑不动）。bool 即可——连按多次只需补拉一轮。
         */
        var pending: Boolean = false,
    )
    private val categoryPagers = ConcurrentHashMap<StartupCategory, FeedPager>()
    private val categoryLoadJobs = ConcurrentHashMap<StartupCategory, Job>()

    // ---- 账号个性化「猜你喜欢」会话（TV/手机共用，三条取数路径共享同一 state 游标）----
    /** 会话所属 owner：登录取稳定账号 key，未登录取固定游客串；变化即整段重置。 */
    private var personalizedOwner: String = ""
    /** main.js guessFeedPersonalized 返回的 state，原样回传续页；空表示首屏或缺导出降级。 */
    private var personalizedStateJson: String = ""
    private var personalizedHasMore: Boolean = true
    /**
     * 下拉刷新 / 脚本热更新后置位：下一次 recommendSlice 首屏必须 `reset=true` 清掉 JS 侧
     * `gfp:state:v2:` 持久化会话。只清内存 state 不够——restore 会从旧 checkpoint 续页，
     * 用户下拉刷新就"刷不动"（还是那批剧）。消费后清零。
     */
    private var recommendForceReset: Boolean = false
    /** 取数同步锁：开机/信标/后台补齐/无限滑可能并发，必须串行共享同一 state 游标。 */
    private val personalizedLock = Any()
    // 无限滑池对外：UI 订阅它拿到「可切剧列表」，随翻页实时变长。推荐池复用 startupCandidates，
    // 这三个是真人/漫剧/AI 各自的可切列表。
    private val _shortPool = MutableStateFlow<List<Series>>(emptyList())
    val shortPool: StateFlow<List<Series>> = _shortPool.asStateFlow()
    private val _comicPool = MutableStateFlow<List<Series>>(emptyList())
    val comicPool: StateFlow<List<Series>> = _comicPool.asStateFlow()
    private val _aiPool = MutableStateFlow<List<Series>>(emptyList())
    val aiPool: StateFlow<List<Series>> = _aiPool.asStateFlow()

    /** 已预热过的首集 vid，避免翻页/切剧时对同一部剧重复 resolveMedia。 */
    private val warmedVids = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * 播放页是否可见。热更新在播放中不切换脚本：
     * 换集会重新取流，切换后可能拿到另一条线路或另一套 ID。
     */
    @Volatile
    private var playerVisible = false

    /** 新脚本已落盘但当时正在播放，等退出播放页再换。 */
    private var scriptSwitchPending = false

    /** 切换正在进行：巡检与「退出播放」可能同时触发，只让第一个进。 */
    private var scriptSwitching = false

    private var homeShort: List<Series> = emptyList()
    private var homeComic: List<Series> = emptyList()
    private var homeAi: List<Series> = emptyList()

    /**
     * 首页大海报的候选池：固定取第 2 页，按设置决定取哪几类、每类取几部。
     * 与 [homeShort]/[homeComic]/[homeAi]（第 1 页、供货架消费）分开存，
     * 保证「大图与货架零重叠」，切换设置时也能独立刷新。
     */
    private var homeHeroSeed: List<Series> = emptyList()

    /** [homeHeroSeed] 对应的来源；设置切走后旧种子立即失效，不再拿错分类的图充数。 */
    private var homeHeroSeedSource: HeroSource = HeroSource.MIXED
    private var homeJob: Job? = null
    /** 只刷新大海报候选的任务；切换「首页大海报」设置时用它，避免连货架一起重拉。 */
    private var heroJob: Job? = null
    /** 冷启动用缓存顶首屏后，网络刷新被推迟到「切走首页」或兜底计时器。 */
    private var homeRefreshPending = false
    private var homeDeferJob: Job? = null
    /** 上次首页网络拉取成功的时间，用于回首页时判断是否已经过期。 */
    private var homeFetchedAt = 0L
    @Volatile
    private var homeVisible = true
    private var theaterJob: Job? = null
    private var rankingJob: Job? = null
    private var theaterMoreJob: Job? = null
    private var rankingMoreJob: Job? = null
    private var theaterGeneration = 0L
    private var rankingGeneration = 0L
    /** 加载更多连续失败次数：单次失败不再判到底，连续失败够了才收手。 */
    private var theaterMoreFailures = 0
    private var rankingMoreFailures = 0
    /** 连续空页计数：服务端返回空页但 has_more=true 时用来跳过并最终收尾。 */
    private var theaterEmptyPages = 0
    private var rankingEmptyPages = 0
    // 手机筛选页独立请求链：与剧场首页 theater 系列完全分开，互不取消、互不覆盖。
    private var filterPanelJob: Job? = null
    private var filterPanelMoreJob: Job? = null
    private var filterPanelGeneration = 0L
    private var filterPanelMoreFailures = 0
    private var filterPanelEmptyPages = 0
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    /** 演员作品的请求；切演员或关闭弹窗时取消，避免旧结果覆盖新演员。 */
    private var actorJob: Job? = null
    private var actorGeneration = 0
    /** 详情页发布作者 / 剧评的请求；切剧时取消，避免旧剧结果盖住新剧。 */
    private var socialJob: Job? = null
    private var socialGeneration = 0
    /** 当前详情请求及其补充任务共用一个生命周期；播放同一部剧时继续保留。 */
    private var detailJob: Job? = null
    private var detailGeneration = 0L
    private var activeDetailId: String? = null
    /** 分模块记录补充任务，某一模块失败不影响其他模块，也不会被误记为全部完成。 */
    private var detailSeasonsReadyId: String? = null
    private var detailRelatedReadyId: String? = null
    private var detailPrefetchAttemptedId: String? = null
    /** 演员榜的请求；切榜或离开页面时取消，避免旧榜结果盖住新榜。 */
    private var actorRankJob: Job? = null
    private var actorRankGeneration = 0L
    /** 「新剧」页三块数据的请求代号：切筛选/切日期时递增，旧的慢返回不得覆盖当前选择。 */
    private var newSeriesGeneration = 0L
    private var calendarGeneration = 0L
    private var upcomingGeneration = 0L
    /** 预约面板请求在飞：追剧入口 + 进页 LaunchedEffect 可能同帧各触发一次，去重防重复 panel 请求。 */
    private var upcomingPanelInFlight = false
    private var accountPoll: Job? = null
    private var scriptBootstrapJob: Job? = null
    /** 云端预约片单缓存：TV 端只读展示，写入/取消在手机端完成。 */
    private var cloudReservations: List<com.hongguotv.core.CloudReservation> = emptyList()
    private var cloudReservationsJob: Job? = null
    /** 正在取消预约的剧集 id：防止连点重复提交（取消接口非幂等重试会打扰用户）。 */
    private val reservationCancelInFlight: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()
    /**
     * 刚取消成功的剧集（series.id → 取消时刻）：取消提交成功即回写界面，但随后异步重拉
     * 云端列表时服务端快照可能还是旧数据，会把刚取消的剧又盖回「已预约」。在短时间内
     * 过滤这些剧，避免界面「取消后复活」。超过 TTL 自动失效，以云端真实状态为准。
     */
    private val reservationCanceledAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val reservationCanceledTtlMs = 90_000L
    /** 云端缓存刷新请求；进账号页时重新拉取，避免旧结果盖住新结果。 */
    private var cloudCacheJob: Job? = null
    private val jsAccount get() = JsAccount.required()

    val isTelevision: Boolean
        get() = getApplication<Application>().packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)

    init {
        // 整部剧合并结果统一走全局通知通道（与其它提示同一队列/样式）。
        viewModelScope.launch {
            downloadManager.mergeEvents.collect { event ->
                toast(event.message, if (event.ok) NoticeKind.SUCCESS else NoticeKind.ERROR)
            }
        }
        JsRuntimeDiagnostics.install { name, fields ->
            PlaybackDiagnostics.event(name, "QuickJS runtime", fields)
        }
        installLanHooks()
        applyDnsSettings()
        scriptUpdater.clearPending()
        // APK 不再内置 main.js：本地有脚本才装门面进主界面，否则先走引导下载。
        val ready = HongguoJsStore.getOrNull(app, repository.http)
        if (ready != null) {
            installScriptGateways(ready)
            startBoot()
        } else if (everBootstrapped) {
            // 非首次：脚本因更新/损坏暂时不可用，后台静默拉取，不再显示「拉取中」界面。
            // 拉取期间 library 照常 loadAsync 进主界面；脚本门面在拉到后由 bootstrapScript 补装。
            startBoot()
            if (scriptBootstrapJob?.isActive != true) {
                scriptBootstrapJob = viewModelScope.launch { bootstrapScript(silent = true) }
            }
        } else {
            // 真正首次：本地没有任何脚本，显示一次拉取引导。
            _state.update { it.copy(scriptSetup = ScriptSetupState(preparing = true)) }
            launchBootstrap()
        }
    }

    /** 把脚本实例接到内容与账号两个门面上；切换脚本时也走这里。 */
    private fun installScriptGateways(js: HongguoJs) {
        val contentGateway = HongguoJsContent(js)
        val accountGateway = HongguoJsAccount(js)
        installedJs = js
        installedContentGateway = contentGateway
        installedAccountGateway = accountGateway
        JsContent.gateway = contentGateway
        JsAccount.gateway = accountGateway
        // 界面第一段显示清单版本号（CI 写入，如 v1.0.3），其后紧跟清单 builtAt 构建时间。
        // 版本号与时间都从脚本同目录的 sidecar 读取，和摘要走同一条回退路径：
        // 当前版损坏退到 prev 时，显示的版本号 / 时间也是 prev 那一版的，绝不会与摘要错位。
        // 早期落盘的脚本没有这两份 sidecar，版本号回退到头部构建时间，时间留空。
        _scriptUpdate.value = ScriptUpdateState(
            version = js.version.ifBlank { js.builtAt },
            // version 已回退到头部时间时不再重复显示；正常清单版才带 builtAt。
            builtAt = js.builtAt.takeIf { js.version.isNotBlank() }.orEmpty(),
            digest = js.contentDigest.take(8),
            fromUpdate = js.fromUpdate,
            // 能走到这里说明落盘的脚本已经加载生效，不存在「待生效」。
            pendingVersion = "",
            checkedAt = scriptUpdater.lastCheckedAt(),
            installedAt = scriptUpdater.installedAt(),
            lastError = scriptUpdater.lastError().ifBlank { null },
        )
    }

    private var bootStarted = false

    private fun startBoot() {
        if (bootStarted) return
        bootStarted = true
        library.loadAsync(
            onFailure = { failure ->
                val message = failure.message ?: "本地数据读取失败"
                _state.update {
                    it.copy(bootError = message, scriptSetup = ScriptSetupState())
                }
                // 手机端已去掉冷启动整页门，读库失败不再有启动页承载错误，用统一提示兜底。
                toast("本地数据读取失败：$message", NoticeKind.ERROR)
            },
            onReady = {
                _state.update { it.copy(booted = true, bootError = null, scriptSetup = ScriptSetupState()) }
                refreshLibraryState()
                // 启动页为「推荐放映」时 feed 绝对优先：门控阶段不预加载首页，
                // 让 feed 独占首屏的脚本运行时与网络。首页数据推迟到起播后/放行到首页时，
                // 由 setHomeVisible 触发加载。其它启动页保持原行为（缓存顶首屏、网络后补）。
                if (extras.startupTarget != com.hongguotv.nativeapp.PlaybackExtras.STARTUP_RECOMMEND) loadHome(deferNetwork = true)
                restoreAccount()
                bootstrapPreferences()
                // 接口探针会并发发起多次脚本调用；延后到首屏渲染完成后再跑，首屏阶段只留首页那一个 runtime。
                viewModelScope.launch {
                    delay(5_000)
                    refreshApiStatus()
                }
                // 只做 DNS 预解析：搜索/联想/详情首次解析不再等系统 getaddrinfo。
                viewModelScope.launch {
                    delay(1_200)
                    withContext(Dispatchers.IO) { NetworkTuning.warmDns() }
                }
                startScriptAutoUpdate()
            },
        )
    }

    /**
     * 首次安装的脚本下载。APK 不带 main.js，这条路走不通就进不了主界面。
     *
     * 自动重试两次（间隔 4s / 8s）：刚开机 Wi-Fi 往往还没就绪，
     * 比让用户立刻看到「下载失败」更有用。仍失败才把重试交给用户。
     */
    private fun launchBootstrap() {
        if (scriptBootstrapJob?.isActive == true) return
        scriptBootstrapJob = viewModelScope.launch { bootstrapScript(silent = false) }
    }

    /**
     * [silent]=true 表示非首次启动的静默重拉：全程不碰 scriptSetup，绝不弹「拉取中/失败」界面。
     * 成功只负责把门面补装回 JsContent/JsAccount；失败留空，用户仍在正常主界面，下次启动再试。
     */
    private suspend fun bootstrapScript(silent: Boolean) {
        var attempt = 0
        while (true) {
            val outcome = scriptUpdater.check(force = true)
            if (outcome is ScriptUpdateOutcome.Installed || outcome is ScriptUpdateOutcome.UpToDate) {
                HongguoJsStore.reload()
                val js = HongguoJsStore.getOrNull(getApplication(), repository.http)
                if (js != null) {
                    installScriptGateways(js)
                    // 记录「曾成功拉取过」，以后启动都走静默路径，不再显示拉取界面。
                    prefs.edit().putBoolean("jsBootstrappedOnce", true).apply()
                    if (!silent) {
                        // 引导页保留到本地库加载完成（onReady 里收起），中间不闪空主界面。
                        startBoot()
                    }
                    return
                }
            }
            attempt++
            if (attempt > SCRIPT_BOOTSTRAP_RETRIES) {
                if (!silent) {
                    val message = bootstrapErrorText(
                        (outcome as? ScriptUpdateOutcome.Failed)?.message ?: "数据脚本下载失败",
                    )
                    _state.update { it.copy(scriptSetup = ScriptSetupState(preparing = false, error = message)) }
                }
                return
            }
            if (!silent) _state.update { it.copy(scriptSetup = ScriptSetupState(preparing = true)) }
            delay(SCRIPT_BOOTSTRAP_RETRY_MS * attempt)
        }
    }

    /** 把更新器里的技术性错误翻成能照着做的一句话。 */
    private fun bootstrapErrorText(raw: String): String = when {
        raw.contains("HTTP 4") || raw.contains("HTTP 5") -> "发布服务器暂时不可用（$raw），请稍后重试"
        raw.contains("超时") || raw.contains("timeout", ignoreCase = true) -> "连接发布通道超时，请检查电视网络"
        raw.contains("长度") || raw.contains("摘要") || raw.contains("编译") || raw.contains("有效脚本") ->
            "下载内容校验未通过，已自动重试"
        else -> raw
    }

    /** 引导页「重试」。 */
    fun retryScriptBootstrap() {
        if (_state.value.scriptSetup.preparing) return
        _state.update { it.copy(scriptSetup = ScriptSetupState(preparing = true)) }
        launchBootstrap()
    }

    // ---------------------------------------------------------------- 网络

    private fun applyDnsSettings() {
        val provider = prefs.getString("dnsProvider", DnsProvider.TENCENT.key)
        val custom = prefs.getString("dnsCustom", "")
        DnsSettings.update(provider, custom)
        // 并发档位在脚本门面加载前恢复，保证第一次脚本调用就按用户档位限流。
        // 首次启动按设备形态给默认值：手机端 SoC 强，默认进阶 6 路拉数据更快；
        // TV 端 CPU 弱，维持均衡 4 路。用户手动设置过则以存储值为准，不再套默认。
        val defaultConcurrency =
            if (isTelevision) JsConcurrency.BALANCED.key else JsConcurrency.ADVANCED.key
        JsConcurrencySettings.set(prefs.getString("jsConcurrency", defaultConcurrency))
    }

    fun setDnsProvider(key: String) {
        val provider = DnsProvider.of(key)
        prefs.edit().putString("dnsProvider", provider.key).apply()
        DnsSettings.update(provider.key, prefs.getString("dnsCustom", ""))
        touchSettings()
        toast(
            if (provider == DnsProvider.CUSTOM && DnsSettings.parseServers(prefs.getString("dnsCustom", "")).isEmpty()) {
                "DNS · 自定义（未填写服务器，暂用系统）"
            } else {
                "DNS · ${DnsSettings.activeLabel()}"
            },
        )
    }

    fun setDnsCustom(text: String) {
        val servers = DnsSettings.parseServers(text)
        prefs.edit().putString("dnsCustom", servers.joinToString(", ")).apply()
        DnsSettings.update(prefs.getString("dnsProvider", DnsProvider.TENCENT.key), servers.joinToString(", "))
        touchSettings()
        toast(if (servers.isEmpty()) "自定义 DNS 已清空" else "DNS · ${servers.joinToString(", ")}")
    }

    /**
     * 推荐放映的闸门预留开关（由播放器进入/退出时上报）。
     *
     * 置 1 后，后台任务（预热、翻页、补分集）最多用掉 `许可 − 1` 个，剩下一个位专门留给
     * 播放取流——弱网下起播后台一次推十二部预热时，按一下切剧不必排在它们后面。
     * 离开播放器立刻归零，首页/搜索不受影响。
     */
    /**
     * 推荐放映期间的 VIP 闸门开关：只表达「请求预留」，是否真预留由档位裁决——
     * 保守档（2 路）不预留，均衡及以上留 1 个专属位给取流。
     */
    fun setStartupGateReserve(active: Boolean) {
        JsConcurrencySettings.setInteractiveReserve(active)
    }

    fun setJsConcurrency(key: String) {
        val level = JsConcurrency.of(key)
        prefs.edit().putString("jsConcurrency", level.key).apply()
        JsConcurrencySettings.set(level.key)
        touchSettings()
        toast("任务并发 · ${level.label}（${level.hint}）")
    }

    private fun bootstrapPreferences() {
        // 首次启动时写入一份默认海报列数与主题偏好，旧版本升级也无需迁移。
        if (!prefs.getBoolean("composeUIInitialized", false)) {
            prefs.edit().putBoolean("composeUIInitialized", true).apply()
        }
    }

    /**
     * 启动时恢复本地登录态。凭据损坏直接清掉；云端资料拉取失败只保留本地登录态，
     * 不清凭据——断网不该让用户掉登录。
     */
    private fun restoreAccount() {
        val saved = accountPrefs.getString("credentials", null) ?: return
        val credentials = runCatching { com.hongguotv.core.AccountCredentials.fromJson(saved) }.getOrNull()
        if (credentials == null) {
            accountPrefs.edit().clear().apply()
            return
        }
        // 先用上次成功拉到的昵称/头像占位，避免冷启动或断网时账号页先闪成"红果用户+首字"。
        // profile 回来后会用最新值覆盖；失败则保留缓存，头像不因一次网络抖动消失。
        val cachedNickname = accountPrefs.getString("nickname", "").orEmpty()
        val cachedAvatar = accountPrefs.getString("avatar", "").orEmpty()
        // 冷启动先读落盘缓存上屏：账号页数字/三排海报秒显，不等网络。
        // 网络拉取回来后会正常覆盖刷新；无缓存或换了账号则退回"等网络"。
        val diskCache = restoreCloudCacheFromDisk(credentials)
        _state.update {
            it.copy(
                account = it.account.copy(
                    signedIn = true,
                    busy = true,
                    nickname = cachedNickname.ifBlank { it.account.nickname },
                    avatar = cachedAvatar.ifBlank { it.account.avatar },
                    cloudCacheFavorites = diskCache?.favorites ?: it.account.cloudCacheFavorites,
                    cloudCacheHistory = diskCache?.history ?: it.account.cloudCacheHistory,
                    cloudCacheReservations = diskCache?.reservations ?: it.account.cloudCacheReservations,
                    cloudFavorites = diskCache?.cloudFavorites ?: it.account.cloudFavorites,
                    cloudHistory = diskCache?.cloudHistory ?: it.account.cloudHistory,
                    cloudReservationCount = diskCache?.cloudReservationCount ?: it.account.cloudReservationCount,
                ),
            )
        }
        // 先用上次固化的 syncAccountKey 立即恢复同步开关，不等网络：否则冷启动会先显示关闭，
        // 且 profile 偶发失败/离线时会被当成新命名空间读出默认 OFF，用户感受就是「重启后同步自动关了」。
        accountPrefs.getString("syncAccountKey", "").orEmpty()
            .takeIf { it.isNotBlank() }
            ?.let { syncKey -> bindSyncAccount(syncKey) }
        viewModelScope.launch {
            // 三项云端数据互不依赖（各自带 credentials 独立建 runtime 请求），
            // 并发拉取把三次串行 runtime+网络压缩成一批，冷启动恢复账号不再等三轮。
            val (profile, favorites, history) = coroutineScope {
                val profileDeferred = async(Dispatchers.IO) { runCatching { jsAccount.profile(credentials) }.getOrNull() }
                val favoritesDeferred = async(Dispatchers.IO) { runCatching { jsAccount.favorites(credentials) }.getOrNull() }
                val historyDeferred = async(Dispatchers.IO) { runCatching { jsAccount.history(credentials) }.getOrNull() }
                Triple(profileDeferred.await(), favoritesDeferred.await(), historyDeferred.await())
            }
            if (profile != null) {
                accountPrefs.edit()
                    .putString("nickname", profile.nickname)
                    .putString("avatar", profile.avatarUrl)
                    .apply()
            }
            // 绑定同步命名空间：传真实 profile.id（可能为空），内部会优先复用上次固化的 key，
            // 都没有才退回设备/cookie 临时片段；临时 key → 真实 id 时自动迁移旧记录。
            bindSyncAccount(profile?.id.orEmpty())
            _state.update {
                it.copy(
                    account = it.account.copy(
                        signedIn = true,
                        busy = false,
                        nickname = profile?.nickname ?: it.account.nickname.ifBlank { "红果用户" },
                        // 接口偶尔返回空头像；此时保留缓存头像，不要因为一次空字段就退回首字。
                        avatar = profile?.avatarUrl?.takeIf { url -> url.isNotBlank() } ?: it.account.avatar,
                        cloudFavorites = favorites?.size ?: it.account.cloudFavorites,
                        cloudHistory = history?.size ?: it.account.cloudHistory,
                        // 云端缓存：登录即把云端收藏/历史完整列表加载到本地，
                        // 仅供账号页数字与海报展示，与本机追剧库、云同步开关无关。
                        cloudCacheFavorites = favorites?.map { fav -> fav.series } ?: it.account.cloudCacheFavorites,
                        cloudCacheHistory = history?.map { it.toMirrorProgress() } ?: it.account.cloudCacheHistory,
                    ),
                )
            }
            // 拉取到最新收藏/历史即落盘；随后预约拉取成功会带着这三者一起再写一次。
            persistCloudCache()
            // 预约按开关决定去向：登录一律强制归关，此刻写云端缓存供账号页展示；
            // 不做"自动续同步"。用户手动开启同步时由 setSyncEnabled 触发 runSync。
            loadCloudReservations(force = true)
            // 该账号此前开着同步：冷启动恢复后立即补一轮收藏/历史。否则首页「接着看」和
            // 追剧三栏会停在关闭 App 前的旧快照上，要干等一个轮询周期才更新。
            if (_state.value.account.syncEnabled) {
                syncIfStale(0)
                startAutoSync()
            }
        }
    }

    // ---------------------------------------------------------------- 首页

    /** 本地片单变化（收藏、历史）后只需要重排书架，不必再拉一次网络。 */
    private fun refreshHomeShelves() {
        if (homeShort.isEmpty() && homeComic.isEmpty() && homeAi.isEmpty()) {
            loadHome()
        } else {
            publishHome(loading = false)
        }
    }

    /**
     * 首页加载。
     *
     * [refresh] 下拉刷新：强制走网络，并显示刷新指示。
     * [deferNetwork] 冷启动专用：只要有缓存就只把缓存上屏，网络请求推迟到
     * 用户离开首页（或 45 秒兜底）再静默补——首屏不占网络、不占 JS 运行时，秒开。
     */
    fun loadHome(refresh: Boolean = false, deferNetwork: Boolean = false) {
        if (!library.isLoaded) return
        val cachedShort = library.cachedHome(ContentType.SHORT)?.items.orEmpty()
        val cachedComic = library.cachedHome(ContentType.COMIC)?.items.orEmpty()
        val cachedAi = library.cachedHome(ContentType.AI)?.items.orEmpty()
        if (homeShort.isEmpty()) homeShort = cachedShort
        if (homeComic.isEmpty()) homeComic = cachedComic
        if (homeAi.isEmpty()) homeAi = cachedAi
        val hasCache = homeShort.isNotEmpty() || homeComic.isNotEmpty() || homeAi.isNotEmpty()
        if (!refresh && hasCache) {
            publishHome(loading = false)
        } else {
            _state.update { it.copy(home = it.home.copy(loading = !hasCache, refreshing = refresh, error = null)) }
        }
        homeJob?.cancel()
        homeDeferJob?.cancel()
        // 冷启动命中缓存：不发请求。用户切到别的页面时由 setHomeVisible(false) 触发，
        // 一直停在首页则由兜底计时器补一次，避免内容永远停在缓存版本。
        if (deferNetwork && !refresh && hasCache) {
            homeRefreshPending = true
            homeDeferJob = viewModelScope.launch {
                delay(HOME_DEFER_FALLBACK_MS)
                if (homeRefreshPending) {
                    homeRefreshPending = false
                    loadHome()
                }
            }
            return
        }
        homeRefreshPending = false
        homeJob = viewModelScope.launch {
            // 大图候选独立并发、不参与首屏等待：货架先出，候选到了再刷新主视觉。
            // 把它塞进下面的 await 里会让首屏多等一整批请求（每类一次脚本运行时 + 网络）。
            val source = HeroSource.fromStored(extras.heroSource)
            heroJob?.cancel()
            heroJob = launch {
                val seed = withContext(Dispatchers.IO) {
                    runCatching { fetchHeroSeed(source) }.getOrDefault(emptyList())
                }
                if (seed.isEmpty()) return@launch
                homeHeroSeed = seed
                homeHeroSeedSource = source
                // 保持当前 loading 状态：货架还没回来时不能因为大图先到就提前收起骨架。
                publishHome(loading = _state.value.home.loading)
            }
            // 三类内容并发拉取：每次脚本调用都是一次独立的运行时 + 网络请求，
            // 串行等于把三个 RTT 相加，首屏要等三倍。
            val (short, comic, ai) = withContext(Dispatchers.IO) {
                coroutineScope {
                    val shortJob = async { runCatching { repository.home(1, ContentType.SHORT) }.getOrNull() }
                    val comicJob = async { runCatching { repository.home(1, ContentType.COMIC) }.getOrNull() }
                    // AI 与短剧/漫剧走同一条发现流（ai_series -> app:discover:ai_playlet），
                    // 不再借用榜单接口：榜单是「按名次排的计划流」，和首页「推荐位」语义不同，
                    // 榜单分组为空时 AI 货架/hero 候选会一起消失。
                    val aiJob = async { runCatching { repository.home(1, ContentType.AI) }.getOrNull() }
                    Triple(shortJob.await(), comicJob.await(), aiJob.await())
                }
            }
            if (short != null) {
                homeShort = short.items
                library.cacheHome(ContentType.SHORT, short.items, short.hasMore)
            }
            if (comic != null) {
                homeComic = comic.items
                library.cacheHome(ContentType.COMIC, comic.items, comic.hasMore)
            }
            if (ai != null) {
                homeAi = ai.items
                library.cacheHome(ContentType.AI, ai.items, ai.hasMore)
            }
            val failed = short == null && comic == null && ai == null
            if (!failed) homeFetchedAt = System.currentTimeMillis()
            publishHome(
                loading = false,
                error = if (failed) "内容加载失败，请检查网络后重试" else null,
            )
        }
    }

    // ---------------------------------------------------------------- 首页大海报

    /**
     * 拉取首页大海报候选，固定取第 2 页。
     *
     * 首页货架固定消费第 1 页（每页 6 部），大图从第 2 页取可以与货架做到零重叠：
     * 首屏既不会出现「大图 + 正下方就是同一部」的重复，也不占用货架的推荐位。
     * 综合模式三类各取 2 部共 6 部；单选模式只取该类 6 部。
     */
    private suspend fun fetchHeroSeed(source: HeroSource): List<Series> = coroutineScope {
        // 「接着看」直接用本地观影记录，不走网络分类取数。记录按更新时间倒序（library.history()），
        // 取最多 6 部且过滤已看完的剧；无记录时回退到「综合」，保证首次安装/未观看时主视觉不空白。
        // 设置值仍是 RESUME，等产生观影记录后由 syncWatchHistory 触发重算，自动切回真实接着看数据。
        if (source == HeroSource.RESUME) {
            val resume = library.history()
                .filterNot { library.watched(it.series.id) }
                .map { it.series }
                .filter { it.cover.isNotBlank() }
                .distinctBy { it.id }
                .take(HERO_TAKE)
            if (resume.isNotEmpty()) return@coroutineScope resume
            // 无观影记录：回退综合取数，下面按 MIXED 继续。
        }
        val effective = if (source == HeroSource.RESUME) HeroSource.MIXED else source
        val types = when (effective) {
            HeroSource.MIXED -> listOf(ContentType.SHORT, ContentType.COMIC, ContentType.AI)
            HeroSource.SHORT -> listOf(ContentType.SHORT)
            HeroSource.COMIC -> listOf(ContentType.COMIC)
            HeroSource.AI -> listOf(ContentType.AI)
            HeroSource.RESUME -> listOf(ContentType.SHORT, ContentType.COMIC, ContentType.AI) // 不可达，兜底
        }
        val perType = if (effective == HeroSource.MIXED) HERO_MIXED_PER_TYPE else HERO_TAKE
        val groups = types.map { type ->
            async {
                runCatching { repository.home(HERO_PAGE, type) }.getOrNull()
                    ?.items
                    ?.filter { it.cover.isNotBlank() }
                    ?.take(perType)
                    .orEmpty()
            }
        }.awaitAll()
        if (effective != HeroSource.MIXED) {
            groups.flatten()
        } else {
            // 综合模式按「真人、漫剧、AI、真人、漫剧、AI」轮转交错，而不是同类排在一起，
            // 横滑时类型分布均匀，不会前半屏全是真人剧、后半屏全是 AI 剧。
            buildList {
                var round = 0
                while (size < HERO_TAKE) {
                    val before = size
                    groups.forEach { group ->
                        if (round < group.size && size < HERO_TAKE) add(group[round])
                    }
                    if (size == before) break
                    round++
                }
            }
        }
    }

    /** 切换首页大海报来源：只重拉大图候选，货架保持不动。 */
    fun setHeroSource(source: HeroSource) {
        if (HeroSource.fromStored(extras.heroSource) == source) return
        extras.heroSource = source.storedValue
        homeHeroSeed = emptyList()
        // 候选未到之前先按货架数据兜底重排一次，画面不会空窗。
        publishHome(loading = _state.value.home.loading)
        toast("首页大海报 · ${source.label}")
        heroJob?.cancel()
        heroJob = viewModelScope.launch {
            val seed = withContext(Dispatchers.IO) {
                runCatching { fetchHeroSeed(source) }.getOrDefault(emptyList())
            }
            if (seed.isEmpty()) return@launch
            homeHeroSeed = seed
            homeHeroSeedSource = source
            publishHome(loading = _state.value.home.loading)
        }
    }

    /**
     * 首页可见性由路由与 tab 共同决定。
     *
     * 启动用缓存顶首屏时，这里负责两件事：
     *  - 切走：稍后静默补一次网络（用户看不到骨架，回来已是新内容）；
     *  - 回来：距上次成功拉取超过 5 分钟才再拉，避免来回切页反复请求。
     */
    fun setHomeVisible(visible: Boolean) {
        homeVisible = visible
        if (visible) {
            // 首页「接着看」读的是本机历史：进来按需补一轮云端，否则看到的是上次
            // 启动/上次同步时的旧进度。但首页首屏（推荐 + 主视觉）和云同步都要抢 JS
            // 运行时（保守档只有 2 路），所以推迟到首屏请求发出之后再跑，不拖慢首屏。
            homeSyncJob?.cancel()
            homeSyncJob = viewModelScope.launch {
                delay(HOME_SYNC_DELAY_MS)
                if (homeVisible) syncIfStale()
            }
            if (homeRefreshPending) return
            val stale = homeFetchedAt == 0L || System.currentTimeMillis() - homeFetchedAt > HOME_STALE_MS
            if (stale) loadHome()
            return
        }
        // 离开首页：取消还没跑的那一轮，别在别的页面上补拉。
        homeSyncJob?.cancel()
        homeSyncJob = null
        if (!homeRefreshPending) return
        homeRefreshPending = false
        viewModelScope.launch {
            // 起播详情页会并发发出详情、系列剧、相关推荐、预取取流四个请求，
            // 让它们先落地再补首页，避免新页面首屏被首页刷新拖慢。
            delay(HOME_BACKGROUND_REFRESH_DELAY_MS)
            if (!homeVisible) loadHome()
        }
    }

    private fun publishHome(loading: Boolean, error: String? = null) {
        val hidden = library.hidden()
        val short = homeShort.filterNot { it.id in hidden }
        val comic = homeComic.filterNot { it.id in hidden }
        val ai = homeAi.filterNot { it.id in hidden }

        // 首页大海报优先用第 2 页候选：首页货架消费第 1 页的 6 部，第 2 页正好与它零重叠，
        // 首屏不会出现「大图 + 正下方就是同一部」的重复，也不占用货架的推荐位。
        // 候选未就绪（冷启动命中缓存）或该分类内容不足时，退回货架第 4 部之后兜底，
        // 保证主视觉永不空窗。
        val heroSource = HeroSource.fromStored(extras.heroSource)
        val heroSeed = homeHeroSeed
            .takeIf { homeHeroSeedSource == heroSource }
            .orEmpty()
            .filterNot { it.id in hidden }
        // 「接着看」模式：只要 seed 有数据（哪怕只有 1 条），就只展示这些观影记录本身，
        // 不再用货架里别的剧补足到 6 部——补足进来的推荐剧是「其它数据」，会冲淡接着看的语义。
        // 只有 seed 完全为空（既无观影记录、综合兜底也没取到）时才用货架补足，避免主视觉空窗。
        val resumeShownAsHero = heroSource == HeroSource.RESUME
        val hero = buildList {
            addAll(heroSeed)
            if (size < HERO_TAKE && !(resumeShownAsHero && heroSeed.isNotEmpty())) {
                addAll(short.drop(3))
                addAll(comic.drop(3))
                addAll(ai.drop(3))
            }
        }.filter { it.cover.isNotBlank() }.distinctBy { it.id }.take(HERO_TAKE)
        // 第 2 页候选未到时，优先沿用上一帧的大图，避免先闪一版货架兜底图、再被候选替换。
        val displayedHero = if (heroSeed.isNotEmpty()) {
            hero.ifEmpty { _state.value.home.hero }
        } else {
            _state.value.home.hero.ifEmpty { hero }
        }
        val shelfShort = short.take(12)
        val shelfComic = comic.take(12)
        val shelfAi = ai.take(12)

        val history = library.history().filterNot { library.watched(it.series.id) }
        val updates = library.favorites().filter { library.favoriteUpdate(it.id)?.hasUpdate == true }
        val later = library.later()
        // 首页大海报已设为「接着看」时，下方「接着看」片单不再重复展示同一批剧。
        // resumeShownAsHero 在上方 hero 组装时已算好，这里直接复用。
        val shelves = buildList {
            if (history.isNotEmpty() && !resumeShownAsHero) {
                add(
                    Shelf(
                        key = "resume",
                        title = "接着看",
                        subtitle = "上次停在的地方",
                        style = ShelfStyle.RESUME,
                        // 本片单只展示第一页的少量条目，「查看全部」按钮已去掉（collection 留空）。
                        entries = history.take(10).map {
                            val done = com.hongguotv.core.WatchState.isSeriesFinished(it)
                            ShelfEntry(
                                series = it.series,
                                label = com.hongguotv.core.ProgressText.line(it.episodeIndex, it.episodeCount, it.position, it.completed),
                                // 竖卡的剧名下方已经有「共 N 集」，第三行只留「看至第 N 集」；
                                // 整部剧看完时第三行留空，状态交给右上角的绿牌。
                                posterLabel = if (done) null else com.hongguotv.core.ProgressText.position(it.episodeIndex, it.position, it.completed),
                                // 已看完的剧没有「看到哪」：不传进度，卡底就不会留一条满格红线。
                                progress = if (it.completed) null else progressOf(it),
                                completed = done,
                            )
                        },
                    ),
                )
            }
            if (updates.isNotEmpty()) {
                add(
                    Shelf(
                        key = "updates",
                        title = "收藏更新",
                        subtitle = "你收藏的剧有新内容",
                        collection = CollectionKind.UPDATES,
                        entries = updates.take(10).map { ShelfEntry(it, library.favoriteLabel(it.id)) },
                    ),
                )
            }
            if (later.isNotEmpty()) {
                add(
                    Shelf(
                        key = "later",
                        title = "稍后看",
                        subtitle = null,
                        collection = CollectionKind.LATER,
                        entries = later.take(10).map { ShelfEntry(it, it.badge.ifBlank { "待看" }) },
                    ),
                )
            }
            if (shelfShort.isNotEmpty()) {
                add(
                    Shelf(
                        key = "hot-short",
                        title = "热门短剧",
                        subtitle = "今天大家都在追",
                        // 本片单只展示第一页的少量条目，「查看全部」按钮已去掉（collection 留空）。
                        entries = shelfShort.take(12).map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) },
                    ),
                )
            }
            if (shelfComic.isNotEmpty()) {
                add(
                    Shelf(
                        key = "hot-comic",
                        title = "热门漫剧",
                        // 本片单只展示第一页的少量条目，「查看全部」按钮已去掉（collection 留空）。
                        entries = shelfComic.take(12).map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) },
                    ),
                )
            }
            if (shelfAi.isNotEmpty()) {
                add(
                    Shelf(
                        key = "hot-ai",
                        title = "AI 剧场",
                        subtitle = "新形态的短剧体验",
                        // 本片单只展示第一页的少量条目，「查看全部」按钮已去掉（collection 留空）。
                        entries = shelfAi.take(12).map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) },
                    ),
                )
            }
        }
        _state.update {
            it.copy(
                home = it.home.copy(
                    loading = loading,
                    refreshing = false,
                    error = error,
                    hero = displayedHero,
                    // 切换大海报来源后条数会变（6 部 → 不足 6 部），把游标收进新范围，避免停在不存在的页。
                    heroIndex = it.home.heroIndex.coerceIn(0, maxOf(0, displayedHero.size - 1)),
                    shelves = shelves,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun setHeroIndex(index: Int) {
        _state.update { it.copy(home = it.home.copy(heroIndex = index)) }
    }

    private fun progressOf(progress: BackupProgress): Float =
        if (progress.duration > 0) (progress.position.toFloat() / progress.duration).coerceIn(0f, 1f) else 0f

    // ---------------------------------------------------------------- 收藏 / 进度

    fun toggleFavorite(series: Series): Boolean {
        if (!library.isLoaded) return false
        val added = library.toggle(series)
        refreshLibraryState()
        _state.update { s ->
            if (s.detail.series?.id == series.id) s.copy(detail = s.detail.copy(favorite = added)) else s
        }
        refreshHomeShelves()
        toast(if (added) "已加入收藏" else "已取消收藏")
        onSyncFavoriteChanged(series, added)
        return added
    }

    fun toggleLater(series: Series) {
        if (!library.isLoaded) return
        val added = library.toggleLater(series)
        refreshLibraryState()
        refreshHomeShelves()
        toast(if (added) "已加入稍后看" else "已从稍后看移除")
    }

    // 云端进度转为账号页缓存所需的本机进度类型；completed 口径与同步引擎一致。
    private fun com.hongguotv.core.CloudProgress.toMirrorProgress() = com.hongguotv.core.BackupProgress(
        series = series,
        episodeId = episodeId,
        episodeIndex = episodeIndex,
        position = position,
        duration = duration,
        // 云端没有 completed 字段，按全站同一套「片尾余量」判据补出来。
        completed = com.hongguotv.core.WatchState.isFinished(position, duration),
        updatedAt = updatedAt,
        episodeCount = episodeCount,
    )

    // ---- 云端缓存落盘 ----
    // 与图片缓存同理：登录期间拉到的云端数据写进本地磁盘，冷启动先读盘上屏（账号页秒显），
    // 网络拉取回来后正常覆盖刷新。仅按 cookie 派生 key 做隔离——cookie 变了就读不到旧缓存，
    // 最多退回"等网络"，绝不串账号数据。

    private fun cacheKeyOf(credentials: com.hongguotv.core.AccountCredentials) =
        "c" + credentials.cookie.hashCode().toString()

    /** 把当前账号缓存（收藏/历史/预约 + 计数）落盘；由各拉取成功的调用点触发。 */
    private fun persistCloudCache() {
        val credentials = currentCredentials() ?: return
        val a = _state.value.account
        runCatching {
            val favs = JSONArray(a.cloudCacheFavorites.map { it.toJson() })
            val hist = JSONArray(a.cloudCacheHistory.map { p ->
                JSONObject()
                    .put("series", p.series.toJson())
                    .put("episodeId", p.episodeId)
                    .put("episodeIndex", p.episodeIndex)
                    .put("position", p.position)
                    .put("duration", p.duration)
                    .put("completed", p.completed)
                    .put("updatedAt", p.updatedAt)
                    .put("episodeCount", p.episodeCount)
            })
            val res = JSONArray(a.cloudCacheReservations.map { r ->
                JSONObject()
                    .put("series", r.series.toJson())
                    .put("online", r.online)
                    .put("publishAt", r.publishAt)
                    .put("publishText", r.publishText)
                    .put("reservationId", r.reservationId)
            })
            val root = JSONObject()
                .put("accountKey", cacheKeyOf(credentials))
                .put("favorites", favs)
                .put("history", hist)
                .put("reservations", res)
                .put("cloudFavorites", a.cloudFavorites)
                .put("cloudHistory", a.cloudHistory)
                .put("cloudReservationCount", a.cloudReservationCount)
            accountPrefs.edit().putString("cloudCacheV1", root.toString()).apply()
        }
    }

    /**
     * 从磁盘恢复账号缓存：仅当缓存归属当前账号时才上屏。返回 null 表示无可用缓存。
     * 计数与列表一起存，避免重启瞬间出现"有海报却显示 0"。
     */
    private fun restoreCloudCacheFromDisk(credentials: com.hongguotv.core.AccountCredentials): com.hongguotv.core.CloudCacheSnapshot? {
        val raw = accountPrefs.getString("cloudCacheV1", null) ?: return null
        return runCatching {
            val root = JSONObject(raw)
            if (root.optString("accountKey") != cacheKeyOf(credentials)) return null
            fun seriesArray(key: String) = runCatching { JSONArray(root.getString(key)) }
                .getOrDefault(JSONArray())
            val favorites = seriesArray("favorites").let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    runCatching { com.hongguotv.core.Series.fromJson(arr.getJSONObject(i)) }.getOrNull()
                }
            }
            val history = seriesArray("history").let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    runCatching {
                        val o = arr.getJSONObject(i)
                        com.hongguotv.core.BackupProgress(
                            com.hongguotv.core.Series.fromJson(o.getJSONObject("series")),
                            o.optString("episodeId"),
                            o.optInt("episodeIndex"),
                            o.optLong("position"),
                            o.optLong("duration"),
                            o.optBoolean("completed"),
                            o.optLong("updatedAt"),
                            o.optInt("episodeCount"),
                        )
                    }.getOrNull()
                }
            }
            val reservations = seriesArray("reservations").let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    runCatching {
                        val o = arr.getJSONObject(i)
                        com.hongguotv.core.CloudReservation(
                            com.hongguotv.core.Series.fromJson(o.getJSONObject("series")),
                            o.optBoolean("online"),
                            o.optLong("publishAt"),
                            o.optString("publishText"),
                            o.optString("reservationId"),
                        )
                    }.getOrNull()
                }
            }
            com.hongguotv.core.CloudCacheSnapshot(
                favorites = favorites,
                history = history,
                reservations = reservations,
                cloudFavorites = root.optInt("cloudFavorites", favorites.size),
                cloudHistory = root.optInt("cloudHistory", history.size),
                cloudReservationCount = root.optInt("cloudReservationCount", reservations.size),
            )
        }.getOrNull()
    }

    /** 清空落盘缓存：退出登录、开同步、切账号时调用。 */
    private fun clearCloudCacheDisk() {
        accountPrefs.edit().remove("cloudCacheV1").apply()
    }

    /**
     * 刷新云端缓存：拉取账号云端收藏/历史的完整列表，写入 AccountState 仅供账号页展示。
     * 与本机追剧库、云同步开关完全无关——缓存素描"账号里有什么"，不参与合并、不改写 library。
     * 进入账号页时调用，这样手机上新增的收藏/进度，回到电视账号页即可看到。
     * 预约缓存由 [loadCloudReservations] 在同步关闭时一并写入，两者互补。
     * 任一态拉取失败就保留上次缓存，不用空列表覆盖（避免网络抖动时海报全空）。
     */
    fun refreshCloudCache() {
        val credentials = currentCredentials() ?: return
        if (cloudCacheJob?.isActive == true) return
        val epoch = accountEpoch
        cloudCacheJob = viewModelScope.launch {
            val (favResult, histResult) = coroutineScope {
                val fav = async(Dispatchers.IO) { runCatching { jsAccount.favorites(credentials) } }
                val hist = async(Dispatchers.IO) { runCatching { jsAccount.history(credentials) } }
                fav.await() to hist.await()
            }
            // 请求期间已退出登录/切换账号：丢弃结果，避免旧账号云端缓存写进新会话。
            if (epoch != accountEpoch) return@launch
            val favList = favResult.getOrNull()
            val histList = histResult.getOrNull()
            if (favList == null && histList == null) return@launch
            _state.update { s ->
                s.copy(
                    account = s.account.copy(
                        cloudFavorites = favList?.size ?: s.account.cloudFavorites,
                        cloudHistory = histList?.size ?: s.account.cloudHistory,
                        cloudCacheFavorites = favList?.map { it.series } ?: s.account.cloudCacheFavorites,
                        cloudCacheHistory = histList?.map { it.toMirrorProgress() } ?: s.account.cloudCacheHistory,
                    ),
                )
            }
            // 拉取成功即落盘，冷启动/断网时这份数据就是账号页的秒显来源。
            persistCloudCache()
        }
    }

    /**
     * 拉取云端预约片单：分「已上线 / 未上线」两态并发请求，合并后写入缓存并刷新追剧页。
     * 取消预约走 [removeReservation] → [cancelReservation] 的回读确认链路，不再只读。
     * 未登录时清空缓存，避免切账号后串数据。
     */
    // ------------------------------------------------------------------ 预约 / 上新日历 ----

    /** 北京时间 yyyyMMdd，日历接口只认这个格式。 */
    private fun todayStamp(): String =
        SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA).apply {
            timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
        }.format(java.util.Date())

    /**
     * 从系列剧的待上线季发起预约（op_type=1）。
     *
     * 与取消预约对称：只凭据 [reservationId]（官方 subscribe_item.item_id）提交，缺 id 不写；
     * 提交成功后按剧集 id 重拉云端预约，确认这条记录真的出现才算成功——官方该接口存在
     * 「code=0 但没真约上」的情况，不能只凭返回值虚报成功。成功后同步刷新预约列表/日历。
     */
    fun reserveSeries(
        series: com.hongguotv.core.Series,
        reservationId: String,
        season: String = "",
    ) {
        val credentials = currentCredentials()
        if (credentials == null) {
            requireLogin("预约需要先登录账号，登录后即可同步到手机端。")
            return
        }
        if (reservationId.isBlank()) {
            toast("这部剧暂不支持预约")
            return
        }
        viewModelScope.launch {
            val submitted = runCatching {
                withContext(Dispatchers.IO) {
                    jsAccount.reserve(
                        credentials,
                        com.hongguotv.core.RelatedWork(
                            series = series, season = season,
                            upcoming = true, reservationId = reservationId,
                        ),
                    )
                }
            }.isSuccess
            if (!submitted) {
                toast("预约失败，请稍后重试")
                return@launch
            }
            // 重新预约同一部剧时解除「刚取消」抑制，避免回读列表被过滤掉。
            reservationCanceledAt.remove(series.id)
            // 回读校验：两态云端预约里出现同一剧集（且 reservationId 对得上）才算真约上。
            val confirmed = withContext(Dispatchers.IO) {
                val online = runCatching { jsAccount.reservations(credentials, true) }.getOrNull()
                val upcoming = runCatching { jsAccount.reservations(credentials, false) }.getOrNull()
                if (online == null || upcoming == null) return@withContext false
                (online + upcoming).any { row ->
                    row.series.id == series.id &&
                        (reservationId.isBlank() || row.reservationId.isBlank() ||
                            row.reservationId == reservationId)
                }
            }
            if (confirmed) {
                // 重拉让「我的预约」与日历按钮状态同步。
                loadCloudReservations(force = true)
                // 日历/新剧预约页的卡片按钮读的是各自 state 里的 subscribed，不会随云端列表自动刷新。
                // 这里按剧集 id 本地回写，让「＋预约」当场变「已预约」，不重新联网、不跳回列表顶部。
                markSubscribedLocally(series.id)
                // 详情页主按钮与季签就地同步切到「已预约」。
                markSeasonSubscribedLocally(series.id, subscribed = true)
                if (_state.value.detail.series?.id == series.id) {
                    _state.update { it.copy(detail = it.detail.copy(reserved = true)) }
                }
                toast("预约成功，上线后会通知你")
            } else {
                // 提交成功但回读没看到：官方 code=0 存在假成功/延迟生效，不虚报成功，
                // 也不本地改成「已预约」——卡片维持未约态，与云端真实状态一致，提示稍后核对。
                toast("已提交预约，请稍后在我的预约里刷新核对")
                loadCloudReservations(force = true)
            }
        }
    }

    /**
     * 详情页主按钮一次点击切换预约态：已预约→取消，未预约→预约。
     * 剧集与预约凭证取当前详情页状态（待上线剧的 reserveId 由 seasons 补正）。
     */
    fun toggleDetailReserve() {
        val detail = _state.value.detail
        val series = detail.series ?: return
        if (detail.reserved) {
            // 取消必须用云端「预约记录 id」(row.item_id)，它可能与剧集 id 不同；
            // 从我的预约里按剧集 id 找出真实凭证，缺失才回退详情页凭证。
            val cloudRid = (cloudReservations + _state.value.account.cloudCacheReservations)
                .firstOrNull { it.series.id == series.id }?.reservationId
            val rid = cloudRid?.takeIf { it.isNotBlank() }
                ?: detail.reserveId.ifBlank { series.id.substringAfterLast(':') }
            cancelReservation(series, rid)
        } else {
            // 预约 item_id 必须是纯数字（JS identity() 拒绝 "hongguo:" 前缀）；
            // 剧集 id 去前缀是官方允许的兜底凭证（seasons 未就绪时也能约）。
            val rid = detail.reserveId.ifBlank { series.id.substringAfterLast(':') }
            reserveSeries(series, rid)
        }
    }

    /**
     * 详情页某个季签的一次点击切换预约态：已预约→取消，未预约→预约。
     * 季签代表同系列的另一部剧，凭证用该季自己的 reservationId；取消时优先用云端预约记录 id。
     */
    fun toggleSeasonReserve(entry: com.hongguotv.core.SeasonEntry) {
        val series = entry.series
        if (isReserved(series.id)) {
            val cloudRid = (cloudReservations + _state.value.account.cloudCacheReservations)
                .firstOrNull { it.series.id == series.id }?.reservationId
            val rid = cloudRid?.takeIf { it.isNotBlank() }
                ?: entry.reservationId.ifBlank { series.id.substringAfterLast(':') }
            cancelReservation(series, rid)
        } else {
            val rid = entry.reservationId.ifBlank { series.id.substringAfterLast(':') }
            reserveSeries(series, rid, entry.label)
        }
    }

    /** 预约成功后把详情页里同一剧集的季签就地标记为已预约（不等云端列表异步回读）。 */
    private fun markSeasonSubscribedLocally(seriesId: String, subscribed: Boolean) {
        _state.update { st ->
            if (st.detail.seasons.none { it.series.id == seriesId }) st
            else st.copy(detail = st.detail.copy(
                seasons = st.detail.seasons.map { entry ->
                    if (entry.series.id == seriesId) entry.copy(subscribed = subscribed) else entry
                },
            ))
        }
    }

    /** 预约成功后把日历/新剧预约两页里同一剧集的卡片就地标记为已预约。 */
    private fun markSubscribedLocally(seriesId: String) {
        _state.update { st ->
            val cal = st.calendar.copy(items = st.calendar.items.map {
                if (it.series.id == seriesId) it.copy(subscribed = true) else it
            })
            val up = st.upcoming.copy(items = st.upcoming.items.map { item ->
                if (item.show.series.id == seriesId) {
                    item.copy(show = item.show.copy(subscribed = true))
                } else item
            })
            st.copy(calendar = cal, upcoming = up)
        }
    }

    /**
     * 从新剧预约（发现）页取消预约（op_type=2）。与 [reserveSeries] 对称。
     * 发现页/日历的剧未必在 [cloudReservations] 里（筛选面板/日历是独立数据源），因此不复用
     * [removeReservation]——后者要先在 cloudReservations 按 series.id 找到目标，否则直接 return。
     */
    fun cancelUpcomingReservation(item: com.hongguotv.core.UpcomingItem) {
        cancelReservation(item.show.series, item.show.reservationId)
    }

    /** 从上新日历页取消预约（op_type=2），与 [cancelUpcomingReservation] 共用同一实现。 */
    fun cancelCalendarReservation(item: com.hongguotv.core.CalendarItem) {
        cancelReservation(item.series, item.reservationId)
    }

    /**
     * 取消预约共用出口：与 TV 端（Go SetReservation / cloudGzipJSON）完全一致——
     * 只 POST `/reading/bookapi/search/uncover_subscribe/v`，`op_type=2`，`item_id` 用预约记录 id。
     *
     * 该接口取消是同步生效的（TV 端点完立刻消失），所以提交成功即刻回写界面，不再做
     * 「提交后回读两态列表确认」的阻塞链路。此前优先走 drama 的 subscribe/delete 批量删除
     * 接口（tab_type=13 + item_ids），真机上它可能返回 code=0 却删不掉，回读永远“未确认”，
     * 用户看到的就是点了取消没反应。提交失败才提示失败；成功后后台重拉对齐云端，
     * 并用 [reservationCanceledAt] 短期抑制旧快照把刚取消的剧盖回来。
     *
     * id 口径：剧集 id（series.id）与预约记录 id（row.item_id）是两个编号，已上线剧两者不同，
     * 取消必须用预约记录 id；缺 id 直接拒绝，绝不回退剧集 id（回退会 code=0 但没删）。
     */
    /** 公开入口：「我的 → 预约」单条取消（严格按预约记录 id 提交）。 */
    fun cancelReservationEntry(entry: com.hongguotv.core.CloudReservation) {
        cancelReservation(entry.series, entry.reservationId)
    }

    /** 「我的 → 预约」批量管理：逐条按 TV 端口径取消，成功一条立即回写一条。 */
    fun cancelReservations(entries: List<com.hongguotv.core.CloudReservation>) {
        // 云同步关闭时「我的」页本机库没有预约，禁止从这里改账号预约（防止残留入口误操作账号数据）。
        if (!_state.value.account.syncEnabled) {
            toast("云同步已关闭，本机没有可取消的预约")
            return
        }
        val credentials = currentCredentials()
        if (credentials == null) {
            requireLogin("取消预约需要先登录账号。")
            return
        }
        val targets = entries.filter { it.reservationId.isNotBlank() }.distinctBy { it.series.id }
        if (targets.isEmpty()) {
            toast("所选预约缺少可取消凭证")
            return
        }
        val runnable = targets.filter { reservationCancelInFlight.add(it.series.id) }
        if (runnable.isEmpty()) {
            toast("正在取消预约，请稍候…")
            return
        }
        toast("正在取消 ${runnable.size} 个预约…")
        val job = viewModelScope.launch {
            val canceled = ArrayList<String>()
            val failed = ArrayList<com.hongguotv.core.CloudReservation>()
            for (entry in runnable) {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        jsAccount.reserve(
                            credentials,
                            com.hongguotv.core.RelatedWork(
                                series = entry.series, season = "",
                                upcoming = false, // false = 取消预约（op_type=2）
                                reservationId = entry.reservationId,
                            ),
                        )
                    }.isSuccess
                }
                if (ok) canceled += entry.series.id else failed += entry
            }
            // 成功几条先落地几条：不等整批回读，界面立即反映。
            if (canceled.isNotEmpty()) {
                applyCanceledLocally(canceled.toSet())
            }
            when {
                failed.isEmpty() -> toast("已取消 ${canceled.size} 个预约")
                canceled.isEmpty() -> toast("取消预约失败，请稍后重试")
                else -> toast("已取消 ${canceled.size} 个，${failed.size} 个失败，请重试")
            }
            if (canceled.isNotEmpty()) loadCloudReservations(force = true)
        }
        job.invokeOnCompletion {
            runnable.forEach { reservationCancelInFlight.remove(it.series.id) }
        }
    }

    private fun cancelReservation(series: com.hongguotv.core.Series, reservationId: String) {
        val credentials = currentCredentials()
        if (credentials == null) {
            requireLogin("取消预约需要先登录账号。")
            return
        }
        if (reservationId.isBlank()) {
            toast("这部剧暂无可取消的预约")
            return
        }
        if (!reservationCancelInFlight.add(series.id)) {
            toast("正在取消预约，请稍候…")
            return
        }
        val rid = reservationId
        toast("正在取消预约…")
        val job = viewModelScope.launch {
            val canceled = withContext(Dispatchers.IO) {
                runCatching {
                    // 只走 uncover_subscribe/v op_type=2（JS reserveUpdate，带 TV 同款写头）。
                    jsAccount.reserve(
                        credentials,
                        com.hongguotv.core.RelatedWork(
                            series = series, season = "",
                            upcoming = false, // false = 取消预约（op_type=2）
                            reservationId = rid,
                        ),
                    )
                }.isSuccess
            }
            if (canceled) {
                applyCanceledLocally(setOf(series.id))
                toast("已取消预约")
                // 后台重拉对齐云端（失败也不影响已完成的取消）。
                loadCloudReservations(force = true)
            } else {
                toast("取消预约失败，请稍后重试")
            }
        }
        job.invokeOnCompletion { reservationCancelInFlight.remove(series.id) }
    }

    /**
     * 取消提交成功后立即回写本地：两处预约集合移除、计数与详情页状态更新、
     * 日历/新剧预约/季签标记回未预约、刷新追剧库。随后真实云端重拉若带回旧快照，
     * 由 [reservationCanceledAt] 短时过滤，保证界面不会「取消后又复活」。
     */
    private fun applyCanceledLocally(seriesIds: Set<String>) {
        if (seriesIds.isEmpty()) return
        val now = System.currentTimeMillis()
        seriesIds.forEach { reservationCanceledAt[it] = now }
        // 顺手清掉过期项，避免这个 map 长期只增不减。
        reservationCanceledAt.entries.removeIf { now - it.value > reservationCanceledTtlMs }
        cloudReservations = cloudReservations.filterNot { it.series.id in seriesIds }
        _state.update { st ->
            val cache = st.account.cloudCacheReservations.filterNot { it.series.id in seriesIds }
            val detail = st.detail
            st.copy(
                account = st.account.copy(
                    cloudCacheReservations = cache,
                    cloudReservationCount = cache.size,
                ),
                detail = if (detail.series?.id in seriesIds) detail.copy(reserved = false) else detail,
            )
        }
        seriesIds.forEach { id ->
            markUnsubscribedLocally(id)
            markSeasonSubscribedLocally(id, subscribed = false)
        }
        refreshLibraryState()
    }

    /** 该剧是否处于「刚取消」的短时抑制窗口内（窗口外自动失效，以云端状态为准）。 */
    private fun isRecentlyCanceledReservation(seriesId: String): Boolean {
        val at = reservationCanceledAt[seriesId] ?: return false
        if (System.currentTimeMillis() - at > reservationCanceledTtlMs) {
            reservationCanceledAt.remove(seriesId)
            return false
        }
        return true
    }

    /** 取消预约成功后把日历/新剧预约两页里同一剧集的卡片就地改回未预约。 */
    private fun markUnsubscribedLocally(seriesId: String) {
        _state.update { st ->
            val cal = st.calendar.copy(items = st.calendar.items.map {
                if (it.series.id == seriesId) it.copy(subscribed = false) else it
            })
            val up = st.upcoming.copy(items = st.upcoming.items.map { item ->
                if (item.show.series.id == seriesId) {
                    item.copy(show = item.show.copy(subscribed = false))
                } else item
            })
            st.copy(calendar = cal, upcoming = up)
        }
    }

    // ---- 「新剧」页：新剧推荐（默认全部口径）+ 上新日历（复用 calendar）----

    /** 切换「新剧」页子标签：0=新剧推荐，1=上新日历，2=新剧预约。 */
    fun setNewDramaSubTab(index: Int) {
        val target = index.coerceIn(0, 2)
        if (_state.value.newDrama.subTab != target) {
            _state.update { it.copy(newDrama = it.newDrama.copy(subTab = target)) }
        }
        // 排行榜同款：切谁只加载谁，不预加载其它标签；各 loadXxx 内部去重，重复切不重复拉。
        ensureNewDramaTabLoaded(target)
    }

    /**
     * 按需加载「当前」子标签（进入新剧页 / 切标签都走这里）。
     * 只拉当前标签的数据，绝不预加载其它两个——对齐排行榜「一次只拉当前榜」。
     */
    fun ensureNewDramaTabLoaded(index: Int = _state.value.newDrama.subTab) {
        when (index) {
            0 -> loadNewSeries()                                   // 内部按 loading/items 去重
            1 -> if (_state.value.calendar.days.isEmpty()) loadCalendar()  // 首次拉默认当天
            2 -> { loadUpcomingPanel(); loadUpcoming() }           // 面板 + 首屏，均内部去重
        }
    }

    /** 当前子标签的错误重试（首屏 ErrorState 的「重试」按所在标签走）。 */
    fun retryCurrentNewDramaTab() {
        when (_state.value.newDrama.subTab) {
            0 -> loadNewSeries(reset = true)
            // 重试保留用户当前选中的日期，不跳回今天。
            1 -> loadCalendar(_state.value.calendar.selectedDate, force = true)
            else -> { loadUpcomingPanel(); loadUpcoming(reset = true) }
        }
    }

    /** 切换新剧推荐受众：0=全部，1=男频，2=女频。切后重新拉首屏。 */
    fun setNewSeriesGender(index: Int) {
        val target = index.coerceIn(0, 2)
        if (_state.value.newDrama.genderIndex == target) return
        _state.update { it.copy(newDrama = it.newDrama.copy(genderIndex = target)) }
        loadNewSeries(reset = true)
    }

    /** 当前性别序号 → 脚本口径（cell_gender：2=全部/1=男频/0=女频）。 */
    private fun currentNewSeriesGender(): com.hongguotv.core.NewSeriesGender = when (_state.value.newDrama.genderIndex) {
        1 -> com.hongguotv.core.NewSeriesGender.MALE
        2 -> com.hongguotv.core.NewSeriesGender.FEMALE
        else -> com.hongguotv.core.NewSeriesGender.ALL
    }

    /** 加载新剧推荐首屏/重试。受众跟随 [NewDramaState.genderIndex]。 */
    fun loadNewSeries(reset: Boolean = false) {
        val current = _state.value.newDrama
        // reset（重试/切受众）必须允许打断上一次仍在飞的加载。
        if (!reset && (current.loading || current.items.isNotEmpty())) return
        val gender = currentNewSeriesGender()
        val generation = ++newSeriesGeneration
        _state.update { it.copy(newDrama = it.newDrama.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { JsContent.required().newSeriesPage(gender, 1) }
            }
            // 重试期间旧请求返回会盖掉新结果，用代号丢弃过期结果。
            if (generation != newSeriesGeneration) return@launch
            result.onSuccess { page ->
                _state.update { st ->
                    if (generation != newSeriesGeneration) st
                    else st.copy(newDrama = st.newDrama.copy(
                        // 新剧推荐接口不下发热度，按账本补（历史/详情里见过的同 id 剧）。
                        loading = false, items = page.items, page = 1,
                        hasMore = page.hasMore, error = null, everLoaded = true,
                    ))
                }
            }.onFailure { error ->
                _state.update { st ->
                    if (generation != newSeriesGeneration) st
                    else st.copy(newDrama = st.newDrama.copy(
                        loading = false, error = error.message ?: "新剧推荐加载失败，请重试",
                    ))
                }
            }
        }
    }

    /** 新剧推荐翻页；游标停滞就不追加。 */
    fun loadMoreNewSeries() {
        val current = _state.value.newDrama
        if (current.loading || current.loadingMore || !current.hasMore || current.items.isEmpty()) return
        val gender = currentNewSeriesGender()
        val nextPage = current.page + 1
        val generation = newSeriesGeneration
        viewModelScope.launch {
            _state.update { it.copy(newDrama = it.newDrama.copy(loadingMore = true)) }
            val result = runCatching {
                withContext(Dispatchers.IO) { JsContent.required().newSeriesPage(gender, nextPage) }
            }
            result.onSuccess { page ->
                _state.update { st ->
                    // 翻页期间若触发了重试：丢弃这一页，避免拼错数据。
                    if (generation != newSeriesGeneration) {
                        st.copy(newDrama = st.newDrama.copy(loadingMore = false))
                    } else {
                        val merged = (st.newDrama.items + page.items).distinctBy { it.id }
                        val stalled = page.items.isEmpty() || merged.size == st.newDrama.items.size
                        st.copy(newDrama = st.newDrama.copy(
                            loadingMore = false, items = merged, page = nextPage,
                            hasMore = page.hasMore && !stalled,
                        ))
                    }
                }
            }.onFailure {
                _state.update { st -> st.copy(newDrama = st.newDrama.copy(loadingMore = false)) }
            }
        }
    }

    /** 加载上新日历（首屏/切日期）。官方日历接口匿名可读，未登录也能拉到日期与当日剧。 */
    fun loadCalendar(date: String = todayStamp(), force: Boolean = false) {
        // 日历页首次进入传空串表示「拉默认当天」，这里归一到今天，别让空 target_date 落到上游。
        val targetDate = date.ifBlank { todayStamp() }
        // 上新日历是公开内容：官方 calendar 接口无需 cookie 即返回 date_list 与当日剧。
        // 未登录时用空 cookie 凭证走同一条链路（JsAccount.call 空 cookie 时不带 Cookie 头）。
        // 「预约」动作仍由 reserveSeries 单独校验登录态，浏览不受影响。
        val credentials = currentCredentials() ?: com.hongguotv.core.AccountCredentials(cookie = "")
        val signedIn = credentials.cookie.isNotBlank()
        val current = _state.value.calendar
        if (!force && current.loading && current.selectedDate == targetDate) return
        // 日历已上线剧没有 contentType/tags，左上角剧种靠账本按 id 回填——
        // 用户可能直接进日历，这里也确保账本预热跑起来（榜单/新剧带剧种）。
        val generation = ++calendarGeneration
        _state.update {
            it.copy(calendar = current.copy(loading = true, error = null, selectedDate = targetDate))
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    jsAccount.calendar(credentials, targetDate, gender = 2)
                }
            }
            // 快速连点日期时只认最后一次请求，旧日期的慢返回不得覆盖当前选中日期。
            if (generation != calendarGeneration) return@launch
            result.onSuccess { page ->
                _state.update { st ->
                    if (generation != calendarGeneration) st
                    else st.copy(calendar = st.calendar.copy(
                        loading = false,
                        // 日期条只在首次/切日期时随响应刷新；空则沿用旧值，避免闪一下空白。
                        days = page.days.ifEmpty { st.calendar.days },
                        // 已上线剧没有 contentType/tags，剧种先按 id 从账本回填（可能预热还没跑完，
                        items = page.items,
                        selectedDate = targetDate,
                        nextOffset = page.nextOffset,
                        subscribeOffset = page.subscribeOffset,
                        sessionId = page.sessionId,
                        hasMore = page.hasMore,
                        signedIn = signedIn,
                    ), newDrama = st.newDrama.copy(everLoaded = true))
                }
            }.onFailure { error ->
                _state.update { st ->
                    if (generation != calendarGeneration) st
                    else st.copy(calendar = st.calendar.copy(
                        loading = false, error = error.message ?: "加载日历失败，请重试",
                    ))
                }
            }
        }
    }

    /** 上新日历加载更多：原样回传官方三游标，游标停滞就不追加。 */
    fun loadMoreCalendar() {
        // 同 loadCalendar：日历公开可读，未登录用空 cookie 凭证翻页，不因登录态拦截。
        val credentials = currentCredentials() ?: com.hongguotv.core.AccountCredentials(cookie = "")
        val current = _state.value.calendar
        if (current.loading || current.loadingMore || !current.hasMore) return
        val date = current.selectedDate.ifBlank { todayStamp() }
        val generation = calendarGeneration
        viewModelScope.launch {
            _state.update { it.copy(calendar = it.calendar.copy(loadingMore = true)) }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    jsAccount.calendar(
                        credentials, date,
                        offset = current.nextOffset,
                        subscribeOffset = current.subscribeOffset,
                        sessionId = current.sessionId,
                    )
                }
            }
            result.onSuccess { page ->
                _state.update { st ->
                    // 翻页期间切了日期：丢弃旧日期的页，避免拼进新日期的列表。
                    if (generation != calendarGeneration) {
                        st.copy(calendar = st.calendar.copy(loadingMore = false))
                    } else {
                        val merged = (st.calendar.items + page.items).distinctBy { it.series.id }
                        val stalled = page.items.isEmpty() ||
                            (page.nextOffset == st.calendar.nextOffset &&
                                page.subscribeOffset == st.calendar.subscribeOffset)
                        st.copy(calendar = st.calendar.copy(
                            loadingMore = false, items = merged,
                            nextOffset = page.nextOffset, subscribeOffset = page.subscribeOffset,
                            sessionId = page.sessionId, hasMore = page.hasMore && !stalled,
                            days = st.calendar.days.ifEmpty { page.days },
                        ))
                    }
                }
            }.onFailure {
                _state.update { st -> st.copy(calendar = st.calendar.copy(loadingMore = false)) }
            }
        }
    }

    // ---- 新剧预约（发现）：官方动态面板 + 三组筛选 + 分页列表 ----

    /**
     * 拉新剧预约面板（三组筛选选项由服务端下发）。
     * 这是公开内容：与上新日历同一端点（subscribe/list/v1/），匿名也能拉到面板与剧列表，
     * 未登录时用空 cookie 走同一条链路；只有「预约/取消预约」动作才在 reserveSeries 里校验登录。
     */
    fun loadUpcomingPanel() {
        // 匿名可拉取：空 cookie 凭证走同一条链路（JsAccount.call 空 cookie 时不带 Cookie 头）。
        val credentials = currentCredentials() ?: com.hongguotv.core.AccountCredentials(cookie = "")
        val signedIn = credentials.cookie.isNotBlank()
        if (_state.value.upcoming.rows.isNotEmpty() || upcomingPanelInFlight) return
        upcomingPanelInFlight = true
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { jsAccount.upcomingPanel(credentials) } }
            upcomingPanelInFlight = false
            result.onSuccess { rows ->
                _state.update { it.copy(upcoming = it.upcoming.copy(rows = rows, signedIn = signedIn, error = null)) }
            }.onFailure { error ->
                _state.update {
                    it.copy(upcoming = it.upcoming.copy(
                        signedIn = signedIn, error = error.message ?: "预约筛选加载失败",
                    ))
                }
            }
        }
    }

    /** 切换某维度筛选：[id] 为选项 id，空串表示「全部」（移除该维度）。换筛选从头加载。 */
    fun selectUpcoming(key: String, id: String) {
        val current = _state.value.upcoming
        val next = if (id.isBlank()) current.selected - key else current.selected + (key to id)
        if (next == current.selected) return
        // 换筛选时保留旧 items：加载红线在转时旧海报不消失、不留空白，
        // 等新一屏数据回来再整体替换（loadUpcoming 的 onSuccess 用 page.items 覆盖）。
        _state.update {
            it.copy(upcoming = it.upcoming.copy(selected = next, hasMore = false))
        }
        loadUpcoming(reset = true)
    }

    /** 拉新剧预约列表首屏/换筛选。公开内容，未登录用空 cookie 匿名拉取，只有预约动作校验登录。 */
    fun loadUpcoming(reset: Boolean = false) {
        val credentials = currentCredentials() ?: com.hongguotv.core.AccountCredentials(cookie = "")
        val signedIn = credentials.cookie.isNotBlank()
        val current = _state.value.upcoming
        // reset（换筛选/重试）必须允许打断上一次仍在飞的加载，否则筛选变了列表却不变。
        if (!reset && (current.loading || current.items.isNotEmpty())) return
        val selected = current.selected
        val generation = ++upcomingGeneration
        _state.update { it.copy(upcoming = current.copy(loading = true, error = null, signedIn = signedIn)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { jsAccount.upcoming(credentials, selected) }
            }
            if (generation != upcomingGeneration) return@launch
            result.onSuccess { page ->
                _state.update { st ->
                    if (generation != upcomingGeneration) st
                    else st.copy(upcoming = st.upcoming.copy(
                        loading = false, items = page.items, nextOffset = page.nextOffset,
                        sessionId = page.sessionId, hasMore = page.hasMore, error = null,
                    ), newDrama = st.newDrama.copy(everLoaded = true))
                }
            }.onFailure { error ->
                _state.update { st ->
                    if (generation != upcomingGeneration) st
                    else st.copy(upcoming = st.upcoming.copy(
                        loading = false, error = error.message ?: "新剧预约加载失败，请重试",
                    ))
                }
            }
        }
    }

    /** 新剧预约加载更多：原样回传 offset/session_id，游标停滞就不追加。匿名同样可翻页。 */
    fun loadMoreUpcoming() {
        val credentials = currentCredentials() ?: com.hongguotv.core.AccountCredentials(cookie = "")
        val current = _state.value.upcoming
        if (current.loading || current.loadingMore || !current.hasMore) return
        val generation = upcomingGeneration
        val selected = current.selected
        val offset = current.nextOffset
        val sessionId = current.sessionId
        _state.update { it.copy(upcoming = current.copy(loadingMore = true)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { jsAccount.upcoming(credentials, selected, offset, sessionId) }
            }
            result.onSuccess { page ->
                _state.update { st ->
                    // 换筛选期间旧页返回：丢弃，避免拼进新筛选的列表。
                    if (generation != upcomingGeneration) {
                        st.copy(upcoming = st.upcoming.copy(loadingMore = false))
                    } else {
                        val merged = (st.upcoming.items + page.items).distinctBy { it.show.series.id }
                        // 停滞 = 服务端没给新项，或去重后没有任何新增（游标可能靠 sessionId 推进，
                        // 不能只看 nextOffset）。原实现的 `(游标相同 && hasMore && items.isEmpty())`
                        // 恒被前半段 items.isEmpty() 覆盖，导致游标停滞后仍反复拉同一页。
                        val stalled = page.items.isEmpty() || merged.size == st.upcoming.items.size
                        st.copy(upcoming = st.upcoming.copy(
                            loadingMore = false, items = merged, nextOffset = page.nextOffset,
                            sessionId = page.sessionId, hasMore = page.hasMore && !stalled,
                        ))
                    }
                }
            }.onFailure {
                _state.update { st -> st.copy(upcoming = st.upcoming.copy(loadingMore = false)) }
            }
        }
    }

    fun loadCloudReservations(force: Boolean = false) {
        val credentials = currentCredentials()
        if (credentials == null) {
            if (cloudReservations.isNotEmpty()) {
                cloudReservations = emptyList()
                refreshLibraryState()
            }
            _state.update { it.copy(account = it.account.copy(cloudReservationCount = 0)) }
            return
        }
        if (!force && cloudReservationsJob?.isActive == true) return
        cloudReservationsJob?.cancel()
        val epoch = accountEpoch
        cloudReservationsJob = viewModelScope.launch {
            // 对齐权威：任一态拉取失败就保留上次成功的预约缓存，绝不用空列表覆盖
            // （旧代码 getOrDefault(emptyList) 会把「网络失败」误判成「没有预约」）。
            val (online, upcoming) = coroutineScope {
                val onlineDeferred = async(Dispatchers.IO) { runCatching { jsAccount.reservationsPage(credentials, true) } }
                val upcomingDeferred = async(Dispatchers.IO) { runCatching { jsAccount.reservationsPage(credentials, false) } }
                onlineDeferred.await() to upcomingDeferred.await()
            }
            if (online.isFailure || upcoming.isFailure) return@launch
            // 请求期间已退出登录/切换账号：丢弃旧账号的预约结果，不能写进当前会话。
            if (epoch != accountEpoch) return@launch
            val onlinePage = online.getOrThrow()
            val upcomingPage = upcoming.getOrThrow()
            // 短时抑制的刚取消条目：服务端快照可能还没删，列表与总数里一起扣除，
            // 避免刚取消完数字还多 1（90 秒后自动失效，以云端真实状态为准）。
            val mergedRows = (onlinePage.items + upcomingPage.items).distinctBy { it.series.id }
            val suppressed = mergedRows.filter { isRecentlyCanceledReservation(it.series.id) }
            val suppressedIds = suppressed.mapTo(HashSet()) { it.series.id }
            val suppressOnline = suppressed.count { it.online }
            val suppressOffline = suppressed.size - suppressOnline
            // 两态总数由两个分页接口任意一侧给出即可（官方两字段通常同时返回）。
            val onlineTotal = (onlinePage.onlineTotalCount ?: upcomingPage.onlineTotalCount)
                ?.let { (it - suppressOnline).coerceAtLeast(0) }
            val offlineTotal = (onlinePage.offlineTotalCount ?: upcomingPage.offlineTotalCount)
                ?.let { (it - suppressOffline).coerceAtLeast(0) }
            _state.update {
                it.copy(account = it.account.copy(
                    reservationOnlineTotal = onlineTotal,
                    reservationOfflineTotal = offlineTotal,
                ))
            }
            // 以云端真实状态为准，两态合并去重。取消预约在提交成功时已即时回写本地；
            // 重拉时若服务端快照还没跟上，过滤掉刚取消的剧，避免界面「取消后复活」。
            val all = mergedRows.filterNot { it.series.id in suppressedIds }
            // 自动轮询每分钟跑一次：只有真实变化才更新状态/落盘/刷新，
            // 否则空跑会反复触发 UI 重组与磁盘写（电视盒子 eMMC 不耐磨）。
            // 签名必须带上 online / publishAt / reservationId：一部剧从「待上线」变「已上线」、
            // 或上线时间被调整时 id 完全不变，只比 id 会漏掉这些变化，追剧页的
            // 「已上线 / 待上线」筛选和详情页的预约按钮就会停在旧状态。
            fun reservationSig(list: List<CloudReservation>) = list.map {
                it.series.id + '\u0001' + (if (it.online) "1" else "0") +
                    '\u0001' + it.publishAt + '\u0001' + it.reservationId
            }
            val sig = reservationSig(all)
            // 云端缓存只在同步关闭（隔离模式）时维护：账号页读缓存的预约计数与海报列表，
            // 避免用户误以为没登录成功。同步开启后账号页改读本机库，缓存已清空，不能再回写。
            var cacheChanged = false
            if (!_state.value.account.syncEnabled) {
                if (reservationSig(_state.value.account.cloudCacheReservations) != sig) {
                    cacheChanged = true
                    _state.update {
                        it.copy(account = it.account.copy(
                            cloudReservationCount = all.size,
                            cloudCacheReservations = all,
                        ))
                    }
                    // 预约拉取成功且确有变化才落盘（连同当前收藏/历史缓存一起写），冷启动可秒显。
                    persistCloudCache()
                }
            }
            // 与收藏/历史同构：仅云同步开启时把云端预约写入本机追剧库；
            // 关闭同步后保留已拉回的预约（不清空），和收藏/历史关闭后仍留在追剧页一致。
            // 只有退出登录/未登录才会清空（见 signOut 与开头的 credentials 判空）。
            val changed = if (_state.value.account.syncEnabled) {
                if (reservationSig(cloudReservations) != sig) {
                    cloudReservations = all
                    true
                } else false
            } else false
            if (changed) {
                refreshLibraryState()
            }
            // 只要预约集合有变化（无论写本机还是只更新缓存），详情页「已预约」态都要刷新。
            if (changed || cacheChanged) {
                // 主按钮据此切换 立即预约/取消预约。
                refreshDetailReserved()
            }
        }
    }

    /** 当前剧是否已预约：本机云端预约与账号页缓存两处都查（云同步关闭时只有缓存有值）。 */
    private fun isReserved(seriesId: String): Boolean =
        !isRecentlyCanceledReservation(seriesId) &&
            (cloudReservations.any { it.series.id == seriesId } ||
                _state.value.account.cloudCacheReservations.any { it.series.id == seriesId })

    /** 供播放器季末弹窗等外部界面查询某剧是否已预约（读云端列表，与详情页/季签同一口径）。 */
    fun isReservedFor(seriesId: String): Boolean = isReserved(seriesId)

    /**
     * 按剧 id + 预约 id 切换预约态（播放器季末弹窗专用：只有 series/reservationId/season，没有 SeasonEntry）。
     * 已约→用云端记录 id 取消，未约→用传入的官方 item_id 预约。
     */
    fun toggleReserveWithId(
        series: com.hongguotv.core.Series,
        reservationId: String,
        season: String = "",
    ) {
        if (isReserved(series.id)) {
            val cloudRid = (cloudReservations + _state.value.account.cloudCacheReservations)
                .firstOrNull { it.series.id == series.id }?.reservationId
            val rid = cloudRid?.takeIf { it.isNotBlank() }
                ?: reservationId.ifBlank { series.id.substringAfterLast(':') }
            cancelReservation(series, rid)
        } else {
            val rid = reservationId.ifBlank { series.id.substringAfterLast(':') }
            reserveSeries(series, rid, season)
        }
    }

    /** 把最新的「已预约」态写回当前详情页，不改变其它字段；同时回填每个季签的订阅态。 */
    private fun refreshDetailReserved() {
        val seriesId = _state.value.detail.series?.id ?: return
        val reserved = isReserved(seriesId)
        _state.update { st ->
            if (st.detail.series?.id != seriesId) st
            else {
                // 季签订阅态按云端预约列表逐季回填（同系列其他季可能已被预约）。
                var seasonsChanged = false
                val seasons = st.detail.seasons.map { entry ->
                    val sub = isReserved(entry.series.id)
                    if (entry.subscribed != sub) { seasonsChanged = true; entry.copy(subscribed = sub) } else entry
                }
                if (st.detail.reserved == reserved && !seasonsChanged) st
                else st.copy(detail = st.detail.copy(reserved = reserved, seasons = seasons))
            }
        }
    }

    /**
     * 从「我的预约」页取消预约：按剧集 id 找到云端预约记录 id，转交共用出口 [cancelReservation]。
     * 取消的提交与回读确认全部由 [cancelReservation] 负责——只在云端确认删除后才回写本地，
     * 官方「返回 code=0 却没真删 / 延迟生效」的情况靠回读校验兜底。
     */
    fun removeReservation(series: com.hongguotv.core.Series) {
        val target = (cloudReservations + _state.value.account.cloudCacheReservations)
            .firstOrNull { it.series.id == series.id }
        // 预约记录 id（官方 row.item_id）优先；缺 id 时用剧集 id 兜底，交回读校验判定真伪。
        val rid = target?.reservationId?.takeIf { it.isNotBlank() }
            ?: series.id.substringAfterLast(':')
        cancelReservation(series, rid)
    }

    // ---------------------------------------------------------------- 云账号同步

    /**
     * 绑定当前账号的同步命名空间。用 profile.id（云端用户 id）而非 cookie——
     * 同一账号换设备登录 cookie 变化，但 id 稳定，开关与墓碑应跟着账号走。
     */
    private fun bindSyncAccount(profileId: String, restoreSavedMode: Boolean = true) {
        // 同步命名空间 key 必须跨登录/换设备稳定：优先云端用户 id 并固化到本地；
        // profile 偶发失败时复用上次固化的值，避免退回随设备变化的 cookie 片段
        // 导致开关与墓碑丢失（表现为同步莫名关闭、删除又被复活）。
        val cachedKey = accountPrefs.getString("syncAccountKey", "").orEmpty()
        val verifiedId = profileId.takeIf { it.isNotBlank() }
        val key = when {
            // 真实 profile.id 最权威。
            verifiedId != null -> verifiedId
            // 冷启动恢复允许复用上次固化的 key（即使这次 profile 拉取失败/离线，也不换命名空间）。
            restoreSavedMode && cachedKey.isNotBlank() -> cachedKey
            // 全新登录且 profile 失败：只能退回凭据里的设备/cookie 片段；随后会固化该临时 key，
            // 下次冷启动先用它恢复开关，等拿到真实 profile.id 再迁移到正式命名空间。
            else -> currentCredentials()?.let { c -> c.deviceId.ifBlank { c.cookie.take(32) } }.orEmpty()
        }
        if (key.isBlank()) return
        // 只在「冷启动恢复」且上次固化 key 与本次解析 key 不同时迁移（临时 key → 真实 profile.id）；
        // 重新登录是新会话，不把上一个账号命名空间的开关搬进新账号。
        if (restoreSavedMode && cachedKey.isNotBlank() && cachedKey != key) {
            syncStore.migrate(cachedKey, key)
        }
        if (key != cachedKey) {
            accountPrefs.edit().putString("syncAccountKey", key).apply()
        }
        syncStore.bindAccount(key)
        // 冷启动恢复该账号上次持久化的开关：mode 非 OFF 说明用户此前主动开过同步，重启保持开启。
        // 但「重新登录」不等于「重启」：登录默认不开启同步（restoreSavedMode=false），
        // 本次登录只把云端数据加载到只读缓存，不动本机片单、不上行，等用户手动开启。
        val savedMode = if (restoreSavedMode) syncStore.record().mode else SyncMode.OFF
        if (!restoreSavedMode) syncStore.setMode(SyncMode.OFF)
        val restoredEnabled = savedMode != SyncMode.OFF
        _state.update {
            // pendingUploads 一并归零：换账号后上一个账号的积压条数不能留给新账号看，
            // 真实值由紧随其后的 worker 刷新（最多 2 秒）。
            it.copy(account = it.account.copy(syncEnabled = restoredEnabled, pendingUploads = 0))
        }
        // 冷启动续传：上次进程被杀/被冻结时，队列里可能还留着没推上去的动作。
        if (restoredEnabled) scheduleOutboxFlush(2_000)
    }

    /**
     * 切换同步开关。开启时由 UI 三选一确认后传入 [mode]；关闭时传 OFF。
     * 这里只落模式，真正的合并/覆盖由 [runSync] 按模式完成。
     */
    fun setSyncEnabled(enabled: Boolean, mode: SyncMode = SyncMode.MERGE) {
        val resolved = if (enabled) mode else SyncMode.OFF
        syncStore.setMode(resolved)
        _state.update {
            it.copy(account = it.account.copy(
                syncEnabled = enabled,
                syncStatus = when {
                    !enabled -> "已关闭，本机与账号数据恢复隔离"
                    resolved == SyncMode.CLOUD_WINS -> "首次同步：正在用云端数据覆盖本机…"
                    resolved == SyncMode.LOCAL_WINS -> "首次同步：正在用本机数据覆盖云端…"
                    else -> "正在合并云端数据…"
                },
            ))
        }
        if (enabled) {
            // 打开同步 = 缓存使命结束：清空云端缓存与计数，账号页此后改读本机库
            // （runSync 合并后的真实数据）。缓存要等下次登录才重新拉取填充。
            _state.update {
                it.copy(account = it.account.copy(
                    cloudFavorites = 0,
                    cloudHistory = 0,
                    cloudReservationCount = 0,
                    cloudCacheFavorites = emptyList(),
                    cloudCacheHistory = emptyList(),
                    cloudCacheReservations = emptyList(),
                ))
            }
            clearCloudCacheDisk()
            // 打通两端：预约片单先拉回本机，再做收藏/历史的双向同步。
            loadCloudReservations(force = true)
            runSync()
            // 合并后队列里可能还留着首次开启前的失败项，补一轮。
            scheduleOutboxFlush(0)
            // 首次合并完成后进入自动双向：前台每 [AUTO_SYNC_INTERVAL_MS] 静默拉云端变化。
            startAutoSync()
        } else {
            // 关闭同步：停掉自动轮询，进入纯隔离模式。
            stopAutoSync()
            // 隔离态不上行：队列里攒的动作作废（再开启时 MERGE 会按本机全集重新补全）。
            syncStore.clearOutbox()
            synchronized(outboxLock) {
                outboxJob?.cancel()
                outboxJob = null
            }
            // 关闭同步 = 数据隔离，但预约与收藏/历史同构：同步开时拉回本机的预约继续留在追剧页，
            // 不清空 cloudReservations。只有退出登录/未登录才清空。
            // 关闭同步 = 数据隔离：立即清掉本机库里的账号预约（账号预约仍留在账号侧缓存，
            // 供账号页只读展示与详情页预约态使用），本机「我的/追剧」页不再残留账号数据。
            refreshLibraryState()
            // 切回隔离模式：立刻重拉云端缓存，账号页恢复展示账号真实数据，无需等下次登录。
            // loadCloudReservations 在同步关分支只维护账号页缓存、不再动本机预约列表。
            refreshCloudCache()
            loadCloudReservations(force = true)
        }
    }

    /**
     * 执行一次完整的双向同步：并发拉云端收藏/历史 → 合并引擎计算 → 写回本机 →
     * 上传待上传项 → 推送收藏删除墓碑 → 更新状态。
     *
     * 任何一步失败都不清空本机数据：合并基于并集，最坏情况是没同步成功，不会丢记录。
     *
     * [silent] 为 true 时用于自动轮询：不占 syncBusy、不弹 toast、不改 syncStatus，
     * 只在确有数据变化时刷一次界面，避免每 30 秒闪一次「同步中」打扰用户。
     * 无论手动还是自动，都用 [syncInFlight] 串行化，二者不会并发。
     */
    fun runSync(silent: Boolean = false) {
        if (syncStore.accountKey.isBlank() || !_state.value.account.signedIn) return
        if (syncInFlight) {
            // 手动点「立即同步」时若正有一轮静默同步在跑：静默同步不占 syncBusy，按钮是亮的，
            // 直接 return 会让用户觉得「点了没反应」。记下意图、给出提示，当前轮结束后补跑。
            if (!silent) {
                pendingManualSync = true
                _state.update {
                    it.copy(account = it.account.copy(syncBusy = true, syncStatus = "正在同步，完成后将立即刷新…"))
                }
                toast("正在同步中，完成后会自动刷新一次")
            }
            return
        }
        val credentials = runCatching {
            com.hongguotv.core.AccountCredentials.fromJson(
                accountPrefs.getString("credentials", null) ?: return
            )
        }.getOrNull() ?: return
        syncInFlight = true
        val epoch = accountEpoch

        if (!silent) {
            _state.update { it.copy(account = it.account.copy(syncBusy = true, syncStatus = "正在同步云端数据…")) }
        }
        viewModelScope.launch {
          try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // 先把积压的增量推完，再做全量合并：否则合并读到的是「旧云端 + 新本机」，
                    // 结果虽然不丢，但会多一轮无谓的上行。这里单独加锁、不与下面的大锁嵌套。
                    runCatching { upstreamMutex.withLock { drainOutbox(credentials) } }
                    upstreamMutex.withLock {
                        // 云端两项互不依赖，并发拉取。
                        // 关键：必须区分「拉取失败」与「云端确实为空」。旧代码用 getOrDefault(emptyList())
                        // 把两者混为一谈——一旦网络/风控/解析抖动导致拉取抛异常，就会得到空列表；
                        // 在 CLOUD_WINS 模式下 cloudWins() 会用这个空列表替换本机，把收藏/历史清空
                        // （表现为「登录/启动一次，收藏和历史就全没了」，而预约走独立路径不受影响）。
                        // 任何一项拉取失败都放弃本次同步，绝不写回本机数据。
                        val cloudFavDeferred = async { runCatching { jsAccount.favorites(credentials) } }
                        val cloudHistDeferred = async { runCatching { jsAccount.history(credentials) } }
                        val favResult = cloudFavDeferred.await()
                        val histResult = cloudHistDeferred.await()
                        if (favResult.isFailure || histResult.isFailure) {
                            val why = favResult.exceptionOrNull()?.message ?: histResult.exceptionOrNull()?.message ?: "未知错误"
                            throw IllegalStateException("云端收藏/历史读取失败，已保留本机数据（$why）")
                        }
                        val cloudFav = favResult.getOrNull().orEmpty()
                        val cloudHist = histResult.getOrNull().orEmpty()

                        // 拉取期间已退出登录/切换账号：绝不能把旧账号云端数据合并进本机库。
                        if (epoch != accountEpoch) throw IllegalStateException("账号已切换，放弃本次同步")
                        val record = syncStore.record()
                        val activeMode = record.mode
                        val merged = SyncEngine.merge(
                            SyncEngine.Input(
                                mode = activeMode,
                                cloudFavorites = cloudFav,
                                cloudHistory = cloudHist,
                                localFavorites = library.favorites(),
                                localHistory = library.history(),
                                record = record,
                            )
                        )

                        // 先写回本机（并集，绝不丢数据）。返回是否真有变化：自动轮询无变化时
                        // 不落盘、不刷 UI，避免每 30 秒空写一次 eMMC + 触发无谓重组。
                        val favChanged = library.replaceFavoritesMerged(merged.mergedFavorites)
                        val histChanged = library.replaceHistoryMerged(merged.mergedHistory)

                        // 上行并发化：这些写操作每一条都是「借一次 JS runtime + 一次官方 HTTP 往返」，
                        // 串行几百条要几分钟。用信号量把在途数限制在 runtime 池默认档位（4）以内，
                        // 既吃到并发加速，又不至于占满池/触发官方风控。四类写操作互不依赖，整体并发跑完。
                        val uploadGate = Semaphore(SYNC_UPSTREAM_PARALLELISM)
                        val uploads = ArrayList<Deferred<Result<Unit>>>()
                        fun submit(block: () -> Unit) {
                            uploads += async(Dispatchers.IO) {
                                uploadGate.withPermit { runCatching(block) }
                            }
                        }
                        // 上传本机独有的收藏。
                        merged.favoritesToUpload.forEach { series ->
                            submit { jsAccount.setFavorite(credentials, series.id, true) }
                        }
                        // 推送收藏删除墓碑到云端。这里不因「接口返回成功」就清墓碑：
                        // 服务端删除有传播延迟，过早清墓碑会让下一轮把仍留在云端的记录拉回来复活。
                        // 墓碑统一由下方「云端确认该项已不在」的逻辑清除。
                        merged.favoriteIdsToRemove.forEach { id ->
                            submit { jsAccount.setFavorite(credentials, id, false) }
                        }
                        // 上传进度（云端缺失或本机更新）。
                        merged.progressToUpload.forEach { cp ->
                            // 优先用本机落盘的总集数（播放时由 PlayerSession 写入）；
                            // 旧备份或从未在本机播过的记录没有这个值，退回「当前集 + 1」，
                            // 避免 0 被接口判为无效导致整条进度上传失败。
                            val storedCount = library.progress(cp.series.id)?.episodeCount ?: 0
                            val episodeCount = storedCount.takeIf { it > 0 }
                                ?: (cp.episodeIndex + 1).coerceAtLeast(1)
                            submit { jsAccount.uploadProgress(credentials, cp, episodeCount) }
                        }
                        // LOCAL_WINS 覆盖 / MERGE 补删：云端有、本机没有的历史（含命中墓碑的项）→ 软删除。
                        // 同样不在这里清墓碑：软删除有传播延迟，统一交给下方云端确认逻辑，
                        // 避免「删了又复活」。LOCAL_WINS 清空队列不会动墓碑，留下来的墓碑由下方
                        // 2600+ 的云端确认清除，不会永久挡住重看。
                        merged.historyToRemove.forEach { cp ->
                            submit {
                                jsAccount.deleteHistory(credentials, cp.series.id, cp.episodeId, cp.updatedAt)
                            }
                        }
                        // 等全部上行结束再进入墓碑清理/状态更新，保持原有「先上传后确认」语义。
                        uploads.awaitAll()
                        // 云端本来就没有的墓碑：删除意图已满足，清掉避免永久挡住后续重新收藏/重看。
                        val cloudFavIds = cloudFav.mapTo(HashSet()) { it.series.id }
                        val cloudHistIds = cloudHist.mapTo(HashSet()) { it.series.id }
                        record.tombstones.forEach { t ->
                            when (t.kind) {
                                SyncTombstone.Kind.FAVORITE ->
                                    if (t.seriesId !in cloudFavIds) syncStore.clearTombstone(t.seriesId, t.kind)
                                SyncTombstone.Kind.HISTORY ->
                                    if (t.seriesId !in cloudHistIds) syncStore.clearTombstone(t.seriesId, t.kind)
                            }
                        }
                        // CLOUD_WINS：以账号为准，本机此前的删除墓碑失效，清空避免下次合并误伤。
                        if (activeMode == SyncMode.CLOUD_WINS) syncStore.clearAllTombstones()
                        // 单向覆盖是一次性动作：成功后降级为 MERGE，之后进入正常双向同步。
                        // 避免每次冷启动重复覆盖（尤其会抹掉隔离期本机新产生的数据）。
                        if (activeMode == SyncMode.CLOUD_WINS || activeMode == SyncMode.LOCAL_WINS) {
                            // 单向覆盖是一次性全量动作：队列里此前积压的增量已被这次覆盖吸收，
                            // 留着只会在下一轮把「刚被覆盖掉的状态」又推回云端。
                            syncStore.clearOutbox()
                            syncStore.setMode(SyncMode.MERGE)
                        }

                        syncStore.setLastSyncAt(System.currentTimeMillis())
                        // 把「是否真有本地变化」带出 IO 块，供外层决定要不要刷 UI。
                        merged to (favChanged || histChanged)
                    }
                }
            }
            // 账号会话已切换/已退出：丢弃本轮结果，不刷新页面状态、不再拉预约。
            if (epoch != accountEpoch) return@launch
            // 收藏/历史合并完，再把预约片单一起拉回本机（syncEnabled 时 loadCloudReservations
            // 才会写本机；关闭态它只更新账号页缓存，符合隔离语义）。它内部已做变化判定，
            // 无变化不落盘不刷新。
            loadCloudReservations(force = true)
            val localChanged = result.getOrNull()?.second ?: false
            // 只有本机收藏/历史确有变化才整体刷新，避免静默轮询每轮空刷。
            if (localChanged) {
                refreshLibraryState()
                refreshHomeShelves()
                // 首页主视觉若是「接着看」，货架更新了 hero 也得跟着换，否则两处内容不一致。
                refreshHomeHeroIfResume()
            }
            result.fold(
                onSuccess = { (m, _) ->
                    val text = if (m.totalChanges == 0) {
                        "已是最新，无需同步"
                    } else {
                        "已同步 · 下载 ${m.downloadedFavorites + m.downloadedHistory} 条 · 上传 ${m.uploadedFavorites + m.uploadedHistory} 条"
                    }
                    _state.update {
                        // 静默轮询不覆盖 syncStatus（避免每轮都刷「已是最新」），
                        // 但确有变化时把 syncBusy 关掉、保持状态干净；无变化也别动 busy 文案。
                        it.copy(account = it.account.copy(
                            syncBusy = if (silent) it.account.syncBusy else false,
                            syncStatus = if (silent) it.account.syncStatus else text,
                            cloudFavorites = it.account.cloudFavorites,
                            cloudHistory = it.account.cloudHistory,
                        ))
                    }
                    if (!silent) toast(text)
                },
                onFailure = { error ->
                    // 静默失败不弹 toast、不改状态条，只在日志层面留痕；下次轮询会再试。
                    _state.update {
                        it.copy(account = it.account.copy(
                            syncBusy = if (silent) it.account.syncBusy else false,
                            syncStatus = if (silent) it.account.syncStatus
                            else "同步失败：${error.message ?: "请稍后重试"}",
                        ))
                    }
                },
            )
          } finally {
            syncInFlight = false
            // 用户手动点过「立即同步」但撞上静默同步被挡回：当前轮结束后补跑一轮兑现它。
            // 先清标志再补跑，避免补跑这轮结束时又递归触发。账号已退出则丢弃这次意图。
            if (pendingManualSync && _state.value.account.signedIn) {
                pendingManualSync = false
                runSync(silent = false)
            }
          }
        }
    }

    /**
     * 自动双向同步：同步开启且在前台时启动。每 [AUTO_SYNC_INTERVAL_MS] 静默跑一轮
     * （收藏 + 历史 + 预约），把云端变化自动带回本机——解决「云端改完要手动点立即同步」。
     *
     * 客户端侧「实时」的边界：官方接口无推送，只能定时轮询；播放中跳过，
     * 避免起 JS runtime 抢取流闸门拖慢起播，退出播放时由 [onAppForeground]/setPlayerVisible 补一次。
     */
    fun startAutoSync() {
        if (autoSyncJob?.isActive == true) return
        if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return
        // 不在展示云端数据的页面上，连轮询都没必要起。
        if (!cloudSyncVisible) return
        autoSyncJob = viewModelScope.launch {
            while (isActive) {
                delay(AUTO_SYNC_INTERVAL_MS)
                if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) break
                if (!appInForeground || playerVisible || !cloudSyncVisible) continue
                runSync(silent = true)
            }
        }
    }

    /**
     * 页面进入时的按需同步（主路径）。
     *
     * 首页「接着看」、追剧三栏、账户镜像读的都是**本机库**，而本机库只有 [runSync] 会写入
     * 云端数据。所以「同步的时机」本质不是定时器，而是**用户即将看到这些数据的那一刻**：
     * 进这三个页面就补一轮，进来看到的才是最新的，而不是最多等一个轮询周期。
     *
     * 阈值 [SYNC_ON_ENTER_MIN_MS] 只防抖（来回切页、详情页往返），不是限制实时性。
     */
    fun syncIfStale(minIntervalMs: Long = SYNC_ON_ENTER_MIN_MS) {
        if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return
        if (!appInForeground || playerVisible || syncInFlight) return
        val last = syncStore.record().lastSyncAt
        if (last > 0 && System.currentTimeMillis() - last < minIntervalMs) return
        runSync(silent = true)
    }

    /**
     * 页面级轮询开关：[cloudSyncVisible] 仅在首页/追剧/账户为 true。
     *
     * 定时轮询只作「人停在这个页面上」的兜底；离开就停，设置页/搜索页/播放页不再空转。
     *
     * [deferSync] 用于首页：首页首屏要发推荐/主视觉请求，同步若同时发会抢 JS 运行时，
     * 所以交给 [setHomeVisible] 的延迟任务去拉；追剧/账户页没有这个冲突，进来就拉。
     */
    fun setCloudSyncVisible(visible: Boolean, deferSync: Boolean = false) {
        if (cloudSyncVisible == visible) return
        cloudSyncVisible = visible
        if (visible) {
            if (!deferSync) syncIfStale()
            startAutoSync()
        } else {
            stopAutoSync()
        }
    }

    fun stopAutoSync() {
        autoSyncJob?.cancel()
        autoSyncJob = null
    }

    /** App 回到前台：只在正停在展示云端数据的页面时补拉；切后台期间云端可能已变。 */
    fun onAppForeground() {
        appInForeground = true
        lan.setBackground(false)
        lan.start()
        if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return
        // 后台期间可能断网或进程被冻结，攒下的动作在这里先补掉。
        scheduleOutboxFlush(0)
        // 停在设置页/播放页时不必拉：等用户切到首页/追剧/账户，由 syncIfStale 接手。
        if (cloudSyncVisible && !playerVisible) syncIfStale(0)
        startAutoSync()
        // 从「允许安装未知应用」设置页返回时，若权限已授予则自动继续拉起局域网收到的 APK 安装器。
        val pending = pendingIncomingApk
        if (pending.isNotBlank() && com.hongguotv.nativeapp.AppUpdateInstaller.canInstall(getApplication<Application>())) {
            _incomingApk.tryEmit(pending)
        }
    }

    /** App 切后台：停掉云端轮询省电，但局域网通道必须常驻，否则切后台传文件/收文件/同步会秒断。 */
    fun onAppBackground() {
        appInForeground = false
        // 刻意不调用 lan.stop()：此前切后台即关闭 UDP 发现、TCP 长连接与在途文件流，
        // 用户一按 Home 就断连，文件根本传不完。后台空闲时由 setBackground 释放多播锁省电，
        // 有连接或在途传输时仍保持 LAN 与传输锁常驻。
        lan.setBackground(true)
        stopAutoSync()
        // 切后台前把队列里没推成的动作再试一次：用户很可能就是去官方 App 看记录，
        // 这一轮成功与否直接决定「那边能不能马上看到」。失败也会落盘，下次回前台再补。
        if (_state.value.account.syncEnabled && _state.value.account.signedIn) scheduleOutboxFlush(0)
    }

    // ---------------------------------------------------------------- 局域网互动（TV ↔ 手机，仅局域网）

    /**
     * 播放页注册/注销当前活跃会话，供 LanHub 读取状态与执行远端播控。
     *
     * 优先级保护：手机端「连接页」会把首页共享会话以 explicit=false 登记，
     * 而「第二层播放页」以 explicit=true 登记；若播放页会话仍有效，
     * 低优先级的共享会话与通用清空都不得覆盖它，否则在播放页点「流转」
     * 会误判成「手机当前未播放」，或把首页 feed 的剧当成正在播的内容。
     */
    fun setActivePlayer(session: com.hongguotv.nativeapp.ui.player.PlayerSession?, explicit: Boolean = false) {
        if (session != null) {
            lastPlayerSession = session
            if (!explicit && activePlayerExplicit && activePlayer?.takeIf { !it.isReleased } != null) return
            activePlayer = session
            activePlayerExplicit = explicit
            return
        }
        if (activePlayerExplicit && activePlayer?.takeIf { !it.isReleased } != null) return
        activePlayer = null
        activePlayerExplicit = false
    }

    /** 仅当当前活跃会话就是 [session] 时才清空，避免旧播放页 dispose 误清掉新会话。 */
    fun clearActivePlayer(session: com.hongguotv.nativeapp.ui.player.PlayerSession?) {
        if (session == null || activePlayer === session) {
            activePlayer = null
            activePlayerExplicit = false
        }
    }

    /** 实际可用的播放会话：优先活跃会话，失效时回退到仍未释放的最近会话。 */
    private fun livePlayer(): com.hongguotv.nativeapp.ui.player.PlayerSession? =
        activePlayer?.takeIf { !it.isReleased }
            ?: lastPlayerSession?.takeIf { !it.isReleased }

    private fun playbackOf(s: com.hongguotv.nativeapp.ui.player.PlayerSession?): com.hongguotv.core.LanModels.Playback? {
        val session = s ?: return null
        if (session.isReleased) return null
        val local = lan.state.value
        return com.hongguotv.core.LanModels.Playback(
            seriesId = session.series.id,
            title = session.series.title,
            cover = session.series.cover,
            episodeId = session.currentEpisodeId,
            episodeIndex = session.index,
            episodeCount = session.episodes.size,
            episodeLabel = "第${session.index + 1}集",
            // 视频流转与 PLAY_STATE 上报取播放器实时位置，不依赖 UI 层 400ms 心跳缓存：
            // 心跳偶发延迟/异常时也不会把旧进度推给电视或拉回手机历史。
            positionMs = runCatching { session.player?.currentPosition }
                .getOrNull()?.coerceAtLeast(0L)?.takeIf { it > 0L } ?: session.position,
            durationMs = runCatching { session.player?.duration }
                .getOrNull()?.coerceAtLeast(0L)?.takeIf { it > 0L } ?: session.duration,
            playing = session.playing,
            episodes = session.episodes,
            senderName = local.deviceName,
            volume = runCatching {
                val am = getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                val max = am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0
                if (max > 0) am!!.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max else -1
            }.getOrDefault(-1),
        )
    }

    /** 播放页直接拿本页会话发起视频流转：不依赖全局活跃会话的注册/释放时序，避免误报「手机当前未在播放」。 */
    fun handoffFromPlayer(session: com.hongguotv.nativeapp.ui.player.PlayerSession) {
        lan.handoff(playbackOf(session))
    }

    private fun buildRecentPlayback(p: com.hongguotv.core.BackupProgress): com.hongguotv.core.LanModels.Playback =
        com.hongguotv.core.LanModels.Playback(
            seriesId = p.series.id,
            title = p.series.title,
            cover = p.series.cover,
            episodeId = p.episodeId,
            episodeIndex = p.episodeIndex,
            episodeCount = p.episodeCount.coerceAtLeast(p.series.episodes.size),
            episodeLabel = "第${p.episodeIndex + 1}集",
            positionMs = p.position,
            durationMs = p.duration,
            playing = false,
            episodes = p.series.episodes,
            senderName = lan.state.value.deviceName,
        )

    fun consumeLanOpen() {
        _state.update { it.copy(lanOpen = null) }
    }

    /** 每次局域网流转开播自增，用于同剧再次流转时强制重建播放会话。 */
    private val lanOpenSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * 已在播放页且同剧同集时直接复用现有会话，按对端进度 seek 并起播：
     * 「从电视接回手机、再手动流转回电视」时电视仍停在同一部剧的播放页（暂停态），
     * 若只重设 Route.Player，两端 remember(series.id) 都不会重建会话，表现为流转不动。
     * 返回 false 时由调用方走重建路由（同剧不同集等场景）。
     */
    fun applyHandoffToActivePlayer(seriesId: String, episodeIndex: Int, positionMs: Long): Boolean {
        val s = livePlayer() ?: return false
        // 必须同时校验剧 ID：只比对集号时，本机正在播 A 剧第 3 集、对端流转 B 剧第 3 集
        // 会误复用 A 剧会话 seek+play，表现为「流转了 B 剧却还在播 A 剧」。
        if (s.series.id != seriesId || s.index != episodeIndex) return false
        activePlayer = s
        s.seekTo(positionMs)
        s.play()
        return true
    }

    private fun installLanHooks() {
        lan.hooks = object : com.hongguotv.nativeapp.LanHub.Hooks {
            override fun currentPlayback(): com.hongguotv.core.LanModels.Playback? = playbackOf(livePlayer())

            override fun explicitPlayback(): com.hongguotv.core.LanModels.Playback? =
                livePlayer().takeIf { activePlayerExplicit }?.let(::playbackOf)

            override fun recentPlayback(): com.hongguotv.core.LanModels.Playback? {
                if (!library.isLoaded) return null
                // 视频流转「最近观看」始终取实时历史第一条：播放中每 5 秒落盘、
                // 暂停/切集/离开即时落盘，不再被开机快照钉死在旧剧旧进度。
                val p = library.history().firstOrNull() ?: return null
                if (p.series.id.isBlank()) return null
                return buildRecentPlayback(p)
            }

            override fun applyCommand(command: com.hongguotv.core.LanModels.Command) {
                if (command.action == com.hongguotv.core.LanProtocol.Action.KEY) {
                    // 注入到当前 Activity：首页、菜单、播放页都能导航，不依赖 activePlayer。
                    val code = command.keyCode
                    if (code != 0) {
                        viewModelScope.launch {
                            val activity = com.hongguotv.nativeapp.ui.LanRemoteActivityHolder.current ?: return@launch
                            val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
                            val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)
                            runCatching {
                                activity.dispatchKeyEvent(down)
                                activity.dispatchKeyEvent(up)
                            }
                        }
                    }
                    return
                }
                val s = livePlayer() ?: return
                if (s.isReleased) return
                when (command.action) {
                    com.hongguotv.core.LanProtocol.Action.PLAY -> s.play()
                    com.hongguotv.core.LanProtocol.Action.PAUSE -> s.pause()
                    com.hongguotv.core.LanProtocol.Action.TOGGLE_PLAY -> s.togglePlay()
                    com.hongguotv.core.LanProtocol.Action.SEEK -> s.seekTo(command.positionMs)
                    com.hongguotv.core.LanProtocol.Action.SEEK_BY -> s.seekBy(command.deltaMs)
                    com.hongguotv.core.LanProtocol.Action.EPISODE -> if (command.episodeIndex >= 0) s.selectEpisode(command.episodeIndex)
                    com.hongguotv.core.LanProtocol.Action.NEXT -> s.next()
                    com.hongguotv.core.LanProtocol.Action.PREV -> s.previous()
                    com.hongguotv.core.LanProtocol.Action.STOP -> {
                        s.pauseAndSave()
                    }
                    com.hongguotv.core.LanProtocol.Action.SERIES -> {
                        val targetId = command.seriesId
                        if (targetId.isBlank() || targetId == s.series.id) return
                        viewModelScope.launch {
                            val seasons = withContext(Dispatchers.IO) {
                                runCatching { repository.seasons(s.series.id) }.getOrDefault(emptyList())
                            }
                            val entry = seasons.firstOrNull { it.series.id == targetId && !it.upcoming }
                            if (s.isReleased) return@launch
                            if (entry != null) {
                                s.selectSeason(entry, command.episodeIndex.coerceAtLeast(0))
                            } else {
                                // 季表尚未覆盖目标时按剧 id 直接拉详情切播。
                                val detail = withContext(Dispatchers.IO) {
                                    runCatching { repository.detail(targetId) }.getOrNull()
                                }
                                if (!s.isReleased && !detail?.episodes.isNullOrEmpty()) {
                                    s.switchSeries(detail.series, detail.episodes)
                                    s.selectEpisode(command.episodeIndex.coerceIn(0, detail.episodes.lastIndex))
                                }
                            }
                        }
                    }
                    com.hongguotv.core.LanProtocol.Action.VOLUME -> {
                        if (command.volume in 0..100) runCatching {
                            val am = getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                            val max = am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0
                            if (am != null && max > 0) {
                                val target = (command.volume * max / 100f).toInt().coerceIn(0, max)
                                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0)
                            }
                        }
                    }
                    // 已在上面提前注入 KeyEvent，不依赖 activePlayer
                    com.hongguotv.core.LanProtocol.Action.KEY -> Unit
                }
            }

            override fun acceptHandoff(playback: com.hongguotv.core.LanModels.Playback) {
                val seed = (if (library.isLoaded) library.favorites().firstOrNull { it.id == playback.seriesId } else null)
                    ?: com.hongguotv.core.Series(
                        id = playback.seriesId,
                        title = playback.title.ifBlank { "正在投播的剧" },
                        cover = playback.cover,
                        episodes = playback.episodes,
                    )
                val episodes = playback.episodes.ifEmpty { seed.episodes }
                if (episodes.isEmpty()) {
                    // 分集列表随视频流转一起发，正常不会为空；空时尝试拉详情兜底。
                    viewModelScope.launch {
                        val detail = runCatching { repository.detail(playback.seriesId) }.getOrNull()
                        val resolved = detail ?: com.hongguotv.core.Detail(seed, emptyList())
                        _state.update {
                            it.copy(
                                lanOpen = LanOpen(
                                    resolved.series, resolved.episodes,
                                    playback.episodeIndex.coerceIn(0, (resolved.episodes.size - 1).coerceAtLeast(0)),
                                    playback.positionMs,
                                    nonce = lanOpenSeq.incrementAndGet(),
                                ),
                            )
                        }
                    }
                } else {
                    _state.update {
                        it.copy(
                            lanOpen = LanOpen(
                                seed.copy(episodes = episodes),
                                episodes,
                                playback.episodeIndex.coerceIn(0, episodes.lastIndex),
                                playback.positionMs,
                                nonce = lanOpenSeq.incrementAndGet(),
                            ),
                        )
                    }
                }
            }

            override fun showRemoteDanmaku(danmaku: com.hongguotv.core.LanModels.Danmaku) {
                livePlayer()?.showRemoteDanmaku(
                    text = danmaku.text,
                    color = danmaku.color,
                    position = danmaku.position,
                    repeat = danmaku.repeat,
                )
            }

            override fun isLibraryReady(): Boolean = library.isLoaded

            override fun runWhenLibraryReady(block: () -> Unit) {
                if (library.isLoaded) block()
                else runCatching { library.loadAsync(onReady = block) }
            }

            override fun buildSyncPayload(): JSONObject? {
                // Library 异步加载完成前 index 为 null，直接读 favorites/history 会抛
                // "Load the local library before accessing it"；返回 null 让 LanHub 等就绪后补发。
                if (!library.isLoaded) return null
                return JSONObject().apply {
                // 供接收端估算两端系统时钟偏移，避免按 updatedAt 合并时旧记录压掉新记录。
                put("sentAt", System.currentTimeMillis())
                val favorites = library.favorites()
                val history = library.history().map { p ->
                    com.hongguotv.core.BackupProgress(
                        p.series, p.episodeId, p.episodeIndex, p.position, p.duration,
                        p.completed, p.updatedAt, p.episodeCount,
                    )
                }
                put("favorites", com.hongguotv.nativeapp.LanSyncCodec.favoritesJson(favorites))
                put("history", com.hongguotv.nativeapp.LanSyncCodec.historyJson(history))
                // 观看统计由「同步观看统计」开关控制：关闭时统计不带进同步包，各端独立记录。
                if (com.hongguotv.nativeapp.LanPrefs.syncWatchStats) {
                    val snapshot = library.watchTime.snapshot()
                    val dayObj = JSONObject()
                    snapshot.days.forEach { (day, bySeries) ->
                        dayObj.put(day, JSONObject().also { inner -> bySeries.forEach { (sid, sec) -> inner.put(sid, sec) } })
                    }
                    put("watchDays", dayObj)
                    // 小时分布同批发送，接收端按 (day, seriesId, hour) 取较大值合并，仍保持幂等。
                    val hoursObj = JSONObject()
                    snapshot.hours.forEach { (day, bySeries) ->
                        val inner = JSONObject()
                        bySeries.forEach { (sid, hours) ->
                            if (hours.isEmpty()) return@forEach
                            inner.put(sid, JSONObject().also { h -> hours.forEach { (hour, sec) -> h.put(hour.toString(), sec) } })
                        }
                        if (inner.length() > 0) hoursObj.put(day, inner)
                    }
                    put("watchHours", hoursObj)
                    put("watchSessions", JSONArray(snapshot.sessions.map { r ->
                        JSONObject().put("id", r.seriesId).put("t", r.title).put("ty", r.type)
                            .put("sa", r.startAt).put("ea", r.endAt).put("s", r.seconds)
                    }))
                    val titles = JSONObject()
                    history.forEach { p ->
                        titles.put(p.series.id, org.json.JSONArray().put(p.series.title).put(p.series.cover).put(p.series.contentType.storedValue))
                    }
                    put("titles", titles)
                }
                }
            }

            override fun applySyncPayload(data: JSONObject): String {
                // 本回调运行在 LanHub 的后台同步线程：JSON 解析与纯计算留在后台避免卡 UI，
                // 但 LibraryIndex 是主线程独占的无锁结构，所有库读写与写回必须切回主线程，
                // 与 UI 刷新同线程，避免与播放主链路/云同步产生数据结构竞态。
                val syncWatchStats = com.hongguotv.nativeapp.LanPrefs.syncWatchStats
                val remoteFav = com.hongguotv.nativeapp.LanSyncCodec.favorites(data)
                // 用包内 sentAt 与本机收到时刻估算两端时钟偏移，把远端 updatedAt 归一化到本机时钟；
                // 小于 5s 的偏差（网络延迟/正常抖动）不校正，避免无谓改写本地历史时间。
                val rawOffset = if (data.has("sentAt")) {
                    lanClockOffset(data.optLong("sentAt"), System.currentTimeMillis())
                } else 0L
                val clockOffset = if (kotlin.math.abs(rawOffset) >= 5_000L) rawOffset else 0L
                val remoteHist = alignRemoteHistory(
                    com.hongguotv.nativeapp.LanSyncCodec.history(data),
                    clockOffset,
                )
                val remoteDays = HashMap<String, Map<String, Long>>()
                val remoteHours = HashMap<String, Map<String, Map<Int, Long>>>()
                val remoteTitles = HashMap<String, Triple<String, String, String>>()
                val remoteSessions = ArrayList<com.hongguotv.core.LanModels.SyncMerge.SessionRow>()
                // 开关关闭时连对端发来的统计也忽略，避免旧端或已开启的对端改写本机统计。
                if (syncWatchStats) {
                    data.optJSONObject("watchDays")?.let { root ->
                        root.keys().forEach { day ->
                            val bySeries = HashMap<String, Long>()
                            root.optJSONObject(day)?.let { inner ->
                                inner.keys().forEach { sid -> runCatching { bySeries[sid] = inner.optLong(sid) } }
                            }
                            if (bySeries.isNotEmpty()) remoteDays[day] = bySeries
                        }
                    }
                    data.optJSONObject("watchHours")?.let { root ->
                        root.keys().forEach { day ->
                            val bySeries = HashMap<String, Map<Int, Long>>()
                            root.optJSONObject(day)?.let { inner ->
                                inner.keys().forEach { sid ->
                                    val hours = HashMap<Int, Long>()
                                    inner.optJSONObject(sid)?.let { h ->
                                        h.keys().forEach { key ->
                                            runCatching { hours[key.toInt()] = h.optLong(key) }
                                        }
                                    }
                                    if (hours.isNotEmpty()) bySeries[sid] = hours
                                }
                            }
                            if (bySeries.isNotEmpty()) remoteHours[day] = bySeries
                        }
                    }
                    data.optJSONObject("titles")?.let { root ->
                        root.keys().forEach { sid ->
                            val arr = root.optJSONArray(sid) ?: return@forEach
                            remoteTitles[sid] = Triple(arr.optString(0), arr.optString(1), arr.optString(2))
                        }
                    }
                    data.optJSONArray("watchSessions")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            remoteSessions += com.hongguotv.core.LanModels.SyncMerge.SessionRow(
                                o.optString("id"), o.optString("t"), o.optString("ty"),
                                o.optLong("sa"), o.optLong("ea"), o.optLong("s"),
                            )
                        }
                    }
                }
                val onMain: (() -> Unit) -> Unit = { block ->
                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
                    else runBlocking(Dispatchers.Main) { block() }
                }
                var libraryReady = false
                onMain {
                    if (!library.isLoaded) return@onMain
                    libraryReady = true
                    val mergedFav = com.hongguotv.core.LanModels.SyncMerge.favorites(library.favorites(), remoteFav)
                    val localHist = library.history().map { p ->
                        com.hongguotv.core.BackupProgress(
                            p.series, p.episodeId, p.episodeIndex, p.position, p.duration,
                            p.completed, p.updatedAt, p.episodeCount,
                        )
                    }
                    val mergedHist = com.hongguotv.core.LanModels.SyncMerge.history(localHist, remoteHist)
                    val favChanged = library.replaceFavoritesMerged(mergedFav)
                    val histChanged = library.replaceHistoryMerged(mergedHist)
                    val watchChanged = if (syncWatchStats) {
                        library.watchTime.mergeRemote(remoteDays, remoteSessions, remoteTitles, remoteHours)
                    } else false
                    if (favChanged || histChanged) {
                        refreshLibraryState()
                        syncWatchHistoryDeferred()
                    } else if (watchChanged) {
                        syncWatchHistoryDeferred()
                    }
                }
                if (!libraryReady) return ""
                val changes = listOfNotNull(
                    if (remoteFav.isNotEmpty()) "收藏 ${remoteFav.size} 部" else null,
                    if (remoteHist.isNotEmpty()) "历史 ${remoteHist.size} 条" else null,
                    if (syncWatchStats && remoteDays.isNotEmpty()) "观看时长" else null,
                )
                return if (changes.isEmpty()) "局域网资料已是最新" else "已与对端同步：${changes.joinToString("、")}"
            }

            override fun incomingTempDir(): java.io.File {
                val dir = java.io.File(getApplication<Application>().cacheDir, "lan-incoming-tmp")
                if (!dir.exists()) dir.mkdirs()
                return dir
            }

            override fun publishIncomingFile(name: String, temp: java.io.File): String? =
                com.hongguotv.nativeapp.LanIncomingFiles.publish(getApplication<Application>(), name, temp)

            override fun onIncomingApk(path: String) {
                val display = path.removePrefix(com.hongguotv.nativeapp.LanIncomingFiles.DISPLAY_DIR + "/")
                val apk = java.io.File(
                    android.os.Environment.getExternalStorageDirectory(),
                    "${com.hongguotv.nativeapp.LanIncomingFiles.DISPLAY_DIR}/$display",
                )
                if (!apk.isFile) return
                pendingIncomingApk = apk.absolutePath
                // 后台收包时不弹安装器，等回到前台再自动拉起，避免打断用户当前操作。
                if (appInForeground) _incomingApk.tryEmit(apk.absolutePath)
            }

            override fun toast(message: String) = this@AppViewModel.toast(message)
        }
    }

    // ---------------------------------------------------------------- 本机 → 云端（落盘队列 + 重试）

    /**
     * 把一个云端写入放进队列，并尽快排空。
     *
     * 与旧实现（`launch { runCatching { ... } }` 一次性发完就忘）的区别：动作先落盘，
     * 失败留在队列里重试。用户「看完一集直接切到官方 App」时，退出播放器那次上传
     * 即使撞上断网/风控也不会丢；进程活着按退避重放，进程被杀则下次启动绑定账号后接着推。
     *
     * @param debounceMs 合并窗口。收藏连点传 250ms，把「收藏→取消→收藏」压成一次请求；
     *   播放进度传 0 —— 每一份进度都代表用户真实停下的位置，压掉只会让「接着看」倒退。
     */
    private fun enqueueUpstream(op: SyncOp, debounceMs: Long = 0L) {
        if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return
        viewModelScope.launch(Dispatchers.IO) {
            // launch 有排队延迟，执行时同步可能已被用户关掉、账号也可能已退出。
            if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return@launch
            syncStore.enqueueOutbox(op)
            refreshPendingUploads()
            scheduleOutboxFlush(debounceMs)
        }
    }

    /**
     * 安排一次排空。已有 worker 在跑时什么都不做 —— worker 自己会循环检查队列，
     * 不会漏掉这期间新入队的动作。这也避免了「worker 正在退避等待时被新动作取消」
     * 或「worker 取消自己」这两类自伤。
     */
    private fun scheduleOutboxFlush(delayMs: Long = 0L) {
        val job = synchronized(outboxLock) {
            // 判据用 isCompleted 而不是 isActive：下面用 LAZY 建 Job，它在 start 之前
            // isActive 也是 false，拿 isActive 判重会让「已占位、还没启动」的 worker 被再建一个。
            if (outboxJob?.isCompleted == false) return
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                if (delayMs > 0) delay(delayMs)
                drainLoop()
            }.also { outboxJob = it }
        }
        // 启动留在锁外：launch 本身不阻塞，但 immediate 分发下协程体会在调用点同步跑到
        // 第一个挂起点，那意味着「持着 outboxLock 去读 prefs」。锁里只留一次字段赋值。
        job.start()
    }

    /**
     * 队列 worker：成功就继续看有没有残留，失败按退避重试，直到清空或同步被关闭。
     *
     * 失败不退出循环 —— 这是「用户切到官方 App 却迟迟看不到记录」的正面修复：
     * 退出播放器那次上传撞上网抖，worker 会在后台 2s/5s/10s/15s 地重试，
     * 而不是像旧实现那样 `runCatching` 吞掉、再也不发。
     */
    private suspend fun drainLoop() {
        var consecutive = 0
        while (true) {
            if (!_state.value.account.syncEnabled || !_state.value.account.signedIn) return
            val credentials = currentCredentials() ?: return
            var allOk = false
            // -1 = 这一轮没拿到准确条数（异常退出），交由 refreshPendingUploads 自己读。
            var remaining = -1
            try {
                val outcome = upstreamMutex.withLock {
                    withContext(Dispatchers.IO) { drainOutbox(credentials) }
                }
                allOk = outcome.first
                remaining = outcome.second
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // worker 跑在 viewModelScope 上：队列读盘、JSON 解析、JS 桥都可能在
                // runCatching 覆盖不到的位置抛出，异常一旦逃出协程就是一次 App 崩溃。
                // 这里统一收敛成「这一轮失败」，让它走退避重试而不是把整个进程带走。
                allOk = false
            }
            // 把 drain 已经数出来的剩余条数直接交给 UI，避免在 Main 线程再解一遍整份 JSON。
            refreshPendingUploads(if (remaining >= 0) remaining else null)
            if (!allOk) {
                consecutive++
                // 连续失败到上限就收手。断网一整天的电视不该每隔 15 秒起一次 JS Runtime 空转；
                // 动作都已经落盘，下次入队 / 回前台 / 进首页 / runSync 都会重新拉起 worker。
                if (consecutive >= maxOutboxAttempts) return
                delay(outboxBackoffMs(consecutive))
                continue
            }
            consecutive = 0
            // 上传耗时期间可能又有新动作入队；没有残留就退出，别空转。
            if (remaining == 0) return
            delay(300)
        }
    }

    /**
     * 真正发请求。返回「是否全部成功」与「发完之后的剩余条数」。
     *
     * 剩余条数顺带带出去，是因为调用方原本要靠 `pendingCount()` 再读一次盘才知道要不要
     * 继续循环，而那个调用发生在 Main 线程上、要把整份队列 JSON 重新解一遍。
     */
    private fun drainOutbox(credentials: com.hongguotv.core.AccountCredentials): Pair<Boolean, Int> {
        // 已发成功的动作先攒着，一轮结束再一次性落盘。中途失败就把已成功那批提交掉，
        // 失败的那条留在队列里等下一轮 —— 顺序不丢，也不做逐条全量序列化。
        val sentOk = ArrayList<SyncOp>()
        // 用户意图优先：收藏/删除排到进度前面。
        // 过去按入队 FIFO 发送，outbox 里积压几百条播放进度时，一条「取消收藏/删除历史」
        // 要等前面几百次串行 HTTP 全发完（还可能中途失败退避 15s）才轮到，用户看到的就是
        // 「本地删了、云端没反应」。进度有 runSync 全量合并兜底、晚发不影响最终一致性，
        // 而收藏/删除是用户当下就想在云端看到的动作，必须先发。
        val ordered = syncStore.outbox().snapshot().sortedWith(
            compareBy {
                when (it) {
                    is SyncOp.Favorite, is SyncOp.HistoryDelete -> 0
                    is SyncOp.Progress -> 1
                }
            }
        )
        for (op in ordered) {
            PlaybackDiagnostics.event("SYNC_UPSTREAM", "send ${op::class.simpleName} key=${op.key}")
            val result = runCatching {
                when (op) {
                    is SyncOp.Favorite -> {
                        jsAccount.setFavorite(credentials, op.seriesId, op.add)
                        // 不在这里清墓碑：接口返回 code=0 只代表「请求被接受」，不代表云端数据
                        // 已从列表里消失（服务端有传播延迟）。过早清墓碑会让下一轮 runSync 把
                        // 「云端仍有、本机已删」的记录当新增拉回来 —— 就是用户看到的「删了又复活」。
                        // 墓碑统一由 runSync 拉到真实云端数据、确认该项确实不在后才清。
                    }

                    is SyncOp.Progress -> {
                        // 队列里只存标量，Series 从本机库补：uploadProgress 的 payload 其实只需要 id，
                        // 但 Kotlin 门面签名要 CloudProgress。本机记录已删（孤儿进度）就直接丢弃。
                        val series = library.progress(op.seriesId)?.series
                        if (series != null) {
                            jsAccount.uploadProgress(
                                credentials,
                                CloudProgress(
                                    series = series,
                                    episodeId = op.episodeId,
                                    episodeIndex = op.episodeIndex,
                                    position = op.position,
                                    duration = op.duration,
                                    updatedAt = op.updatedAt,
                                ),
                                // 队列里带着播放时拿到的真实总集数；旧队列项没有该值时退回「当前集 + 1」。
                                op.episodeCount.takeIf { it > 0 } ?: (op.episodeIndex + 1).coerceAtLeast(1),
                            )
                        }
                    }

                    is SyncOp.HistoryDelete -> {
                        jsAccount.deleteHistory(credentials, op.seriesId, op.videoId, op.updatedAt)
                        // 同收藏：墓碑交给 runSync 云端确认后清，避免软删除传播延迟导致复活。
                    }
                }
            }
            val sent = result.isSuccess
            if (!sent) {
                // 失败原因必须留痕：过去 runCatching{...}.isSuccess 把异常吞掉，
                // 用户只看到「删除没反应」却查不到接口到底报了什么。
                PlaybackDiagnostics.event(
                    "SYNC_UPSTREAM_FAIL",
                    "${op::class.simpleName} key=${op.key} err=${result.exceptionOrNull()?.message}",
                )
                syncStore.removeOutboxAll(sentOk)
                return false to syncStore.outbox().size()
            }
            PlaybackDiagnostics.event("SYNC_UPSTREAM_OK", "${op::class.simpleName} key=${op.key}")
            sentOk += op
        }
        syncStore.removeOutboxAll(sentOk)
        return true to syncStore.outbox().size()
    }

    /**
     * 把队列长度同步到 UI（账号页据此显示「还有 N 条待上传」）。
     *
     * [known] 是调用方手里已有的条数（刚 drain 完时是准确的），传了就不再读盘 ——
     * 这个方法有从 Main 线程调用的路径，而 pendingCount() 要解一整份队列 JSON。
     */
    private fun refreshPendingUploads(known: Int? = null) {
        val n = when {
            !_state.value.account.syncEnabled -> 0
            known != null -> known
            else -> syncStore.pendingCount()
        }
        if (_state.value.account.pendingUploads != n) {
            _state.update { it.copy(account = it.account.copy(pendingUploads = n)) }
        }
    }

    /**
     * 退避：2s → 5s → 10s → 15s 封顶。参数是「已经连续失败几次」。
     *
     * 上限压得比常见指数退避低，是因为 worker 在 delay 里收不到新动作的通知：
     * 退避 60s 意味着用户刚点的收藏要等一分钟才发。15s 是「省电」与「可感知」的折中。
     */
    private fun outboxBackoffMs(attempt: Int): Long = when (attempt) {
        1 -> 2_000L
        2 -> 5_000L
        3 -> 10_000L
        else -> 15_000L
    }

    /**
     * 同步开启时，收藏变化增量上行；取消收藏时记墓碑再入队。关闭态完全不动作。
     *
     * 墓碑必须跟着「用户最后一次意图」走，这条容易漏：
     * 用户先取消收藏（写 FAVORITE 墓碑）、随后又点了收藏。如果这里只入队 `add=true`
     * 而不管墓碑，下一轮 `runSync` 的 `mergeBoth` 会用 `localFavAlive` 按墓碑把这部剧
     * 从本机剔除 —— 用户刚收藏的剧凭空消失，云端那侧还会被推一次取消收藏。
     * 所以 added=true 等价于「撤回之前的删除意图」，墓碑要一起清掉。
     */
    private fun onSyncFavoriteChanged(series: Series, added: Boolean) {
        // 重收即撤回「取消收藏」意图，必须在 syncEnabled 判断之前清墓碑：
        // 否则同步关闭期间重新收藏，下次开 MERGE 会凭旧墓碑把这部剧从本机剔除、还去推云端取消。
        if (added) syncStore.clearTombstone(series.id, SyncTombstone.Kind.FAVORITE)
        if (!_state.value.account.syncEnabled) return
        // 与 library 的改动贴在一起同步完成，尽量缩小「本机已改、墓碑未跟」的窗口。
        if (!added) syncStore.addTombstone(series.id, SyncTombstone.Kind.FAVORITE)
        // 连点合并：250ms 内对同一部剧的多次切换，队列里只剩最后一次状态。
        val op = SyncOp.Favorite(series.id, added, System.currentTimeMillis())
        enqueueUpstream(op, debounceMs = 250L)
        // 取消收藏走快速通道即时删云端；加入收藏仍走 outbox（不影响删除的及时性，
        // 且连点防抖对 add 更有意义）。
        if (!added) deleteNow(op)
    }

    /**
     * 播放器退出节点（暂停/切后台/播完/切集/离开）的进度上报入口。
     * 由 PlayerSession 通过回调触发；心跳不调这里，避免每 5 秒起一个 JS Runtime。
     */
    fun reportPlaybackProgress(progress: BackupProgress) {
        onSyncProgress(progress)
        // 播放退出节点（暂停/切集/离开/播完）且已连接电视、开着自动同步时，
        // 防抖补发一次 LAN 同步，不必等 60 秒周期 tick，让对端最近历史尽快跟上。
        if (com.hongguotv.nativeapp.LanPrefs.autoSync && lan.state.value.connected != null) {
            lanProgressSyncJob?.cancel()
            lanProgressSyncJob = viewModelScope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(600L)
                if (isActive) lan.syncNow(manual = false)
            }
        }
    }

    /** 同步开启时，播放进度增量上行（先落盘队列，再立即尝试发送）。 */
    private fun onSyncProgress(progress: BackupProgress) {
        // 重看即撤回「删除历史」意图：与重新收藏清墓碑对称，且必须在 syncEnabled 判断之前清。
        // 否则删除后重看，旧墓碑仍在，下一轮 mergeBoth 会把新记录按墓碑过滤掉、写回时抹掉本机历史。
        syncStore.clearHistoryTombstone(progress.series.id)
        if (!_state.value.account.syncEnabled) return
        enqueueUpstream(
            SyncOp.Progress(
                seriesId = progress.series.id,
                episodeId = progress.episodeId,
                episodeIndex = progress.episodeIndex,
                // 云端没有 completed 字段，只能按位置推断；本机看完会把位置归零，
                // 直接上行等于告诉别的设备「这一集一帧没看」。补成片尾，
                // 与 SyncEngine.toCloudProgress 同一口径，两条上行路径不再分叉。
                position = if (progress.completed && progress.duration > 0L) progress.duration else progress.position,
                duration = progress.duration,
                updatedAt = progress.updatedAt,
                episodeCount = progress.episodeCount,
            ),
        )
    }

    /** 同步开启时，移除历史先记本机墓碑，再走快速通道即时删云端。 */
    private fun onSyncHistoryRemoved(seriesId: String, videoId: String, updatedAt: Long) {
        if (!_state.value.account.syncEnabled) return
        syncStore.addTombstone(seriesId, SyncTombstone.Kind.HISTORY)
        val op = SyncOp.HistoryDelete(seriesId, videoId, updatedAt)
        enqueueUpstream(op)
        deleteNow(op)
    }

    /**
     * 删除快速通道：取消收藏 / 删历史时立即直达云端，不等 outbox 排队。
     *
     * 背景：删除动作虽会入 outbox 并马上触发 worker，但 worker 与 runSync 共用
     * upstreamMutex。一次全量同步持锁串行上传几百条进度（几十秒），期间用户点的删除
     * 一直拿不到锁 —— 表现就是「本地删了、云端没反应」。这里走独立的 deleteMutex，
     * 不碰那把大锁，删除真正即时。
     *
     * 确认语义（实时确认制）：
     * - 成功（服务端返回 code=0，脚本层已把业务失败抛成异常）：从 outbox 移除该 op，
     *   避免 worker 再发一次；但**不清墓碑** —— 墓碑统一交给 runSync 拉云端确认那条
     *   真的消失后才清，避免「接口返回成功但服务端数据延迟」导致的复活。
     * - 失败：保留墓碑 + outbox（worker 会退避重试），toast 明确提示，用户不再被蒙在鼓里。
     *
     * 墓碑的写入由调用方（onSync*）负责，这里不重复写。
     */
    private fun deleteNow(op: SyncOp) {
        val state = _state.value.account
        if (!state.syncEnabled || !state.signedIn) return
        val credentials = currentCredentials() ?: return
        val epoch = accountEpoch
        val label = when (op) {
            is SyncOp.Favorite -> if (op.add) "加入收藏" else "取消收藏"
            is SyncOp.HistoryDelete -> "删除观看记录"
            is SyncOp.Progress -> return // 进度不走快速通道
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                deleteMutex.withLock {
                    if (epoch != accountEpoch) return@withLock
                    when (op) {
                        is SyncOp.Favorite -> jsAccount.setFavorite(credentials, op.seriesId, op.add)
                        is SyncOp.HistoryDelete ->
                            jsAccount.deleteHistory(credentials, op.seriesId, op.videoId, op.updatedAt)
                        is SyncOp.Progress -> Unit
                    }
                    // 服务端已确认，从队列移除，避免 worker 重复发送。
                    syncStore.removeOutboxAll(listOf(op))
                    refreshPendingUploads()
                }
            }
            if (epoch != accountEpoch) return@launch
            if (result.isSuccess) {
                PlaybackDiagnostics.event("SYNC_DELETE_NOW_OK", "$label key=${op.key}")
            } else {
                PlaybackDiagnostics.event(
                    "SYNC_DELETE_NOW_FAIL",
                    "$label key=${op.key} err=${result.exceptionOrNull()?.message}",
                )
                withContext(Dispatchers.Main) {
                    toast("${label}已记录，联网后自动同步", NoticeKind.ERROR)
                }
            }
        }
    }

    private fun currentCredentials(): com.hongguotv.core.AccountCredentials? {
        val saved = accountPrefs.getString("credentials", null) ?: return null
        return runCatching { com.hongguotv.core.AccountCredentials.fromJson(saved) }.getOrNull()
    }

    fun saveProgress(series: Series, episodeId: String, episodeIndex: Int, position: Long, duration: Long, completed: Boolean = false) {
        if (!library.isLoaded) return
        val progress = BackupProgress(
            series = series,
            episodeId = episodeId,
            episodeIndex = episodeIndex,
            position = position,
            duration = duration,
            completed = completed,
            updatedAt = System.currentTimeMillis(),
        )
        library.save(progress)
        refreshLibraryState()
        onSyncProgress(progress)
    }

    fun removeHistory(id: String) {
        val progress = library.progress(id)
        library.removeHistory(id)
        refreshLibraryState()
        refreshHomeShelves()
        if (progress != null) {
            onSyncHistoryRemoved(id, progress.episodeId, progress.updatedAt)
        }
        toast("已从观看记录移除")
    }

    /** 「我的 → 历史」批量管理：一次移除所选观看记录。 */
    fun removeHistoryMany(ids: Collection<String>) {
        if (!library.isLoaded || ids.isEmpty()) return
        val rows = ids.mapNotNull { id -> library.progress(id)?.let { id to it } }
        if (rows.isEmpty()) return
        rows.forEach { (id, progress) ->
            library.removeHistory(id)
            onSyncHistoryRemoved(id, progress.episodeId, progress.updatedAt)
        }
        refreshLibraryState()
        refreshHomeShelves()
        toast("已移除 ${rows.size} 条观看记录")
    }

    /** 「我的 → 收藏」批量管理：取消所选收藏（同步关闭时仅改本机，开启时记墓碑入队）。 */
    fun removeFavoritesMany(ids: Collection<String>) {
        if (!library.isLoaded || ids.isEmpty()) return
        val idSet = ids.toSet()
        val targets = library.favorites().filter { it.id in idSet }
        if (targets.isEmpty()) return
        val removed = mutableListOf<Series>()
        targets.forEach { series ->
            val added = library.toggle(series)
            if (!added) {
                removed += series
                onSyncFavoriteChanged(series, false)
            }
        }
        if (removed.isEmpty()) return
        val removedIds = removed.mapTo(HashSet()) { it.id }
        _state.update { st ->
            if (st.detail.series?.id in removedIds) st.copy(detail = st.detail.copy(favorite = false)) else st
        }
        refreshLibraryState()
        refreshHomeShelves()
        toast("已取消收藏 ${removed.size} 部")
    }

    fun clearHistory() {
        // 先快照进度，删除后 library.progress() 就取不到了。
        val snapshot = library.history().map { it.series.id to it }
        library.clearHistory()
        refreshLibraryState()
        refreshHomeShelves()
        snapshot.forEach { (id, p) -> onSyncHistoryRemoved(id, p.episodeId, p.updatedAt) }
        toast("观看记录已清空")
    }

    fun refreshLibraryState() {
        if (!library.isLoaded) return
        _state.update {
            // 「稍后看」在电视上和「收藏」是同一个动作，UI 只保留一个入口；
            // 旧的稍后看数据并到收藏列表尾部展示，不丢内容，也不用再让用户二选一。
            val favoriteRows = library.favorites()
            val seen = favoriteRows.mapTo(HashSet()) { row -> row.id }
            val favorites = favoriteRows + library.later().filter { seen.add(it.id) }
            val history = library.history()
            // 同一部剧可能有多条进度，取最新一条判断整剧是否看完。
            // 判据用「最后一集已看完」而不是「这一集看完了」：第 5 集看完就收藏页挂「已看完」是错的。
            val completedIds = history
                .sortedByDescending { it.updatedAt }
                .distinctBy { it.series.id }
                .filter { com.hongguotv.core.WatchState.isSeriesFinished(it) }
                .mapTo(HashSet()) { it.series.id }
            // 数据隔离：云同步关闭时本机库不携带任何账号预约（本机本身没有预约能力），
            // 同步开启才展示 runSync 拉回本机的预约片单。
            val localReservations = if (it.account.syncEnabled) cloudReservations else emptyList()
            it.copy(
                library = LibraryState(
                    favorites = favorites,
                    history = history,
                    later = emptyList(),
                    favoriteLabels = favorites.associate { series -> series.id to library.favoriteLabel(series.id) },
                    completedIds = completedIds,
                    reservations = localReservations,
                    version = it.library.version + 1,
                    groupFilter = it.library.groupFilter,
                ),
            )
        }
        repairFavoriteTypesIfNeeded()
    }

    /**
     * 播放器退出/暂停后把观看记录同步到界面：本地库 → 页面状态 → 首页「接着看」。
     * 之前只在切页时才 refresh，用户回到首页要等下次启动才看得到刚看的剧。
     */
    fun syncWatchHistory() {
        if (!library.isLoaded) return
        refreshLibraryState()
        republishHome()
        // 首页大海报设为「接着看」时，观影记录会改变 hero 内容：
        // 首次观看前是综合兜底，产生记录后要自动切成真实接着看。这里重取一次种子。
        // 只重取 hero，不动货架/网络推荐，避免退出播放页时整页重拉。
        refreshHomeHeroIfResume()
    }

    /**
     * 首页大海报处于「接着看」模式时，按本机历史重取一次 hero。
     *
     * 云端同步（[runSync]）拉回新历史后也要调：否则货架里的「接着看」更新了，
     * 主视觉还停在旧的那部剧，两处内容打架。非「接着看」模式下什么都不做。
     */
    private fun refreshHomeHeroIfResume() {
        if (HeroSource.fromStored(extras.heroSource) != HeroSource.RESUME) return
        heroJob?.cancel()
        heroJob = viewModelScope.launch {
            val seed = withContext(Dispatchers.IO) {
                runCatching { fetchHeroSeed(HeroSource.RESUME) }.getOrDefault(emptyList())
            }
            if (seed.isEmpty()) return@launch
            homeHeroSeed = seed
            homeHeroSeedSource = HeroSource.RESUME
            publishHome(loading = _state.value.home.loading)
        }
    }

    /**
     * 退出播放页时用：先让出一帧再重排首页。
     *
     * 退播放要和「详情页重新上屏」抢同一帧，而重排首页会把全部栏目（接着看、收藏、更新）
     * 连同图片引用一起重建一次。放在同一帧里，观感就是返回之后先顿一下。延后一帧再做，
     * 用户看到的是详情页立刻回来，首页栏目的刷新在下一帧静默完成。
     */
    fun syncWatchHistoryDeferred() {
        viewModelScope.launch {
            delay(32)
            syncWatchHistory()
        }
    }

    /** 只按当前本地数据重排首页栏目，不发起网络请求。 */
    private fun republishHome() {
        if (!library.isLoaded) return
        publishHome(loading = false)
    }

    /** 从播放器回到详情页时，同步最新进度与收藏状态。 */
    fun refreshDetailResume() {
        val id = _state.value.detail.series?.id ?: return
        val progress = library.progress(id)
        val perEpisode = library.episodeProgress(id)
        _state.update { s ->
            val episodes = s.detail.detail?.episodes?.size ?: 0
            s.copy(
                detail = s.detail.copy(
                    favorite = library.favorite(id),
                    resumeIndex = progress?.episodeIndex?.coerceIn(0, (episodes - 1).coerceAtLeast(0)) ?: s.detail.resumeIndex,
                    resumePosition = progress?.position ?: s.detail.resumePosition,
                    resumeProgress = progress?.let { progressOf(it) } ?: s.detail.resumeProgress,
                    // 播完最后一集返回时进度是 completed=true、位置 0：这里必须把「这一集看完了」
                    // 一起带出来，否则主按钮还写着「继续第 N 集」。
                    resumeCompleted = progress?.let { com.hongguotv.core.WatchState.isFinished(it) }
                        ?: s.detail.resumeCompleted,
                    episodeProgress = perEpisode,
                ),
            )
        }
    }

    fun collectionItems(kind: CollectionKind): List<ShelfEntry> {
        // 历史类卡片（查看全部用的网格）口径：整部剧看完时右上角已经有绿色状态牌，
        // 第三行再写一句「已看完」是同一张卡说两遍；没看完才写「看至第 N 集」。
        // 进度条同理——看完的记录位置已归零，画出来只有一条空槽。
        fun resumeEntry(p: com.hongguotv.core.BackupProgress) = ShelfEntry(
            p.series,
            if (com.hongguotv.core.WatchState.isSeriesFinished(p)) null
            else com.hongguotv.core.ProgressText.position(p.episodeIndex, p.position, p.completed),
            if (p.completed) null else progressOf(p),
        )
        return when (kind) {
            CollectionKind.RESUME -> library.history().filterNot { library.watched(it.series.id) }.map(::resumeEntry)
            CollectionKind.UPDATES -> library.favorites()
                .filter { library.favoriteUpdate(it.id)?.hasUpdate == true }
                .map { ShelfEntry(it, library.favoriteLabel(it.id)) }
            CollectionKind.LATER -> library.later().map { ShelfEntry(it, it.badge.ifBlank { "待看" }) }
            CollectionKind.FAVORITES -> library.favorites().map { ShelfEntry(it, library.favoriteLabel(it.id)) }
            CollectionKind.HISTORY -> library.history().map(::resumeEntry)
            CollectionKind.HOT_SHORT -> homeShort.map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) }
            CollectionKind.HOT_COMIC -> homeComic.map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) }
            CollectionKind.HOT_AI -> homeAi.map { ShelfEntry(it, it.badge.ifBlank { it.tags.take(12) }) }
        }
    }

    // ---------------------------------------------------------------- 详情

    /**
     * 「接着看」直连播放：只取剧集列表，不写 detail 状态。
     *
     * 走 openDetail 会在点击的瞬间把路由切到详情页、等数据回来再自动起播，
     * 用户看到的是「详情页闪一下」；这里刻意绕开它，拿到集号就直接进播放器。
     * 失败返回 null，由调用方退回详情页。
     */
    suspend fun playbackDetail(series: Series): Detail? =
        withContext(Dispatchers.IO) { runCatching { repository.detail(series.id) }.getOrNull() }

    /**
     * 首页「接着看」的起播位置：优先上次进度；该集已经看完则从下一集开头开始，
     * 避免从片尾进入、立刻触发一次「本集结束」。
     */
    fun resumePoint(seriesId: String, episodeCount: Int): Pair<Int, Long> {
        val progress = library.progress(seriesId) ?: return 0 to 0L
        return com.hongguotv.core.ResumePolicy.pointOf(
            completed = progress.completed,
            episodeIndex = progress.episodeIndex,
            position = progress.position,
            episodeCount = episodeCount,
        )
    }

    /**
     * 预约榜等「待上线占位剧」的官方详情接口只返回空壳（无封面、标题是「短剧+数字」、无简介），
     * 直接用它渲染详情页会变成无海报/数字名/无背景。这里以官方数据为主，空壳字段用进入详情时
     * 点击的那张榜单卡片数据补齐——榜单卡片已带完整 cover/title/简介，填充后 hero 才正常。
     */
    private fun mergedDetailSeries(official: Series, fallback: Series): Series {
        fun String?.isPlaceholderTitle(): Boolean {
            val t = this?.trim().orEmpty()
            if (t.isEmpty()) return true
            // 纯数字、或「短剧」+数字，都是官方空壳标题。
            if (t.all { it.isDigit() }) return true
            if (t.matches(Regex("短剧\\s*\\d+"))) return true
            return false
        }
        return official.copy(
            title = if (official.title.isPlaceholderTitle()) fallback.title else official.title,
            cover = official.cover.ifBlank { fallback.cover },
            description = official.description.ifBlank { fallback.description },
            badge = official.badge.ifBlank { fallback.badge },
            tags = official.tags.ifBlank { fallback.tags },
            heat = official.heat.ifBlank { fallback.heat },
            rank = if (official.rank > 0) official.rank else fallback.rank,
        )
    }

    fun openDetail(series: Series) {
        val current = _state.value.detail
        if (current.series?.id == series.id && current.detail != null && !current.loading) {
            // 从其他页面重新进入同一部剧时，先恢复当前详情上下文，避免路由 effect
            // 把刚续跑的补充任务当成旧上下文再次取消。
            if (activeDetailId != series.id) {
                detailGeneration++
                detailJob?.cancel()
                activeDetailId = series.id
            }
            refreshDetailResume()
            if (socialJob?.isActive != true) loadDetailSocial(series.id)
            if ((detailSeasonsReadyId != series.id || detailRelatedReadyId != series.id || detailPrefetchAttemptedId != series.id) && detailJob?.isActive != true) {
                val generation = ++detailGeneration
                detailJob = viewModelScope.launch {
                    try {
                        enrichDetail(current.detail, current.resumeIndex, generation)
                    } catch (error: CancellationException) {
                        PlaybackDiagnostics.event("DETAIL_ENRICH_CANCEL", "详情补充任务取消", mapOf("seriesId" to series.id))
                        throw error
                    } catch (error: Throwable) {
                        PlaybackDiagnostics.event("DETAIL_ENRICH_FAIL", "详情补充任务失败", mapOf("seriesId" to series.id, "error" to (error.message ?: error.javaClass.simpleName)))
                    }
                }
            }
            return
        }
        detailJob?.cancel()
        val generation = ++detailGeneration
        activeDetailId = series.id
        detailSeasonsReadyId = null
        detailRelatedReadyId = null
        detailPrefetchAttemptedId = null
        clearDetailSocial()
        _state.update {
            it.copy(detail = DetailState(
                loading = true, series = series,
                favorite = library.favorite(series.id),
                // 待上线剧（预约榜进来的那 1 集占位剧）先按剧 ID 去前缀作预约凭证，随后 seasons 就绪时再校正。
                reserved = isReserved(series.id),
                reserveId = series.id.substringAfterLast(':'),
            ))
        }
        // 详情页要显示准确的「立即预约/取消预约」，进页即拉一次云端预约（`force=false` 由内部去重）。
        loadCloudReservations()
        PlaybackDiagnostics.event("DETAIL_OPEN", "开始打开详情", mapOf("seriesId" to series.id, "generation" to generation))
        detailJob = viewModelScope.launch {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                PlaybackDiagnostics.event("DETAIL_REQUEST_START", "详情接口开始", mapOf("seriesId" to series.id))
                val data = RequestScope().runSuspending {
                    withContext(Dispatchers.IO) { repository.detail(series.id) }
                }
                if (generation != detailGeneration || _state.value.detail.series?.id != series.id) {
                    PlaybackDiagnostics.event("DETAIL_RESULT_STALE", "忽略过期详情结果", mapOf("seriesId" to series.id))
                    return@launch
                }
                val progress = library.progress(series.id)
                val resumeIndex = (progress?.episodeIndex ?: 0)
                    .coerceIn(0, (data.episodes.size - 1).coerceAtLeast(0))
                // 待上线剧详情接口是空壳：用榜单卡片的封面/标题补齐，详情页才有海报、真名和背景。
                val mergedSeries = mergedDetailSeries(data.series, series)
                val mergedData = if (mergedSeries == data.series) data else data.copy(series = mergedSeries)
                _state.update {
                    it.copy(
                        detail = DetailState(
                            loading = false,
                            series = mergedSeries,
                            detail = mergedData,
                            favorite = library.favorite(data.series.id),
                            resumeIndex = resumeIndex,
                            resumePosition = progress?.position ?: 0L,
                            resumeProgress = progress?.let { p -> progressOf(p) },
                            resumeCompleted = progress?.let { com.hongguotv.core.WatchState.isFinished(it) } ?: false,
                            episodeProgress = library.episodeProgress(series.id),
                            reserved = isReserved(data.series.id),
                            reserveId = data.series.id.substringAfterLast(':'),
                        ),
                    )
                }
                PlaybackDiagnostics.event(
                    "DETAIL_REQUEST_READY", "详情首屏数据就绪",
                    mapOf("seriesId" to series.id, "elapsedMs" to (SystemClock.elapsedRealtime() - startedAt), "episodes" to data.episodes.size),
                )
                loadDetailSocial(mergedSeries.id)

                enrichDetail(mergedData, resumeIndex, generation)
            } catch (error: CancellationException) {
                PlaybackDiagnostics.event("DETAIL_CANCEL", "详情任务取消", mapOf("seriesId" to series.id, "generation" to generation))
                throw error
            } catch (error: Throwable) {
                PlaybackDiagnostics.event(
                    "DETAIL_FAIL", "详情请求失败",
                    mapOf("seriesId" to series.id, "elapsedMs" to (SystemClock.elapsedRealtime() - startedAt), "error" to (error.message ?: error.javaClass.simpleName)),
                )
                if (generation == detailGeneration && _state.value.detail.series?.id == series.id) {
                    _state.update { it.copy(detail = it.detail.copy(loading = false, error = error.message ?: "剧集详情加载失败")) }
                }
            } finally {
                if (generation == detailGeneration && _state.value.detail.series?.id == series.id && _state.value.detail.loading) {
                    _state.update { it.copy(detail = it.detail.copy(loading = false, error = "剧集详情加载未完成，请重试")) }
                }
            }
        }
    }

    /**
     * 由路由同步详情生命周期。Route.Player 与 Route.Detail 的同剧 ID 视为同一段生命周期，
     * 这样播放器返回详情不会取消正在补齐的详情数据，也不会清空已显示内容。
     */
    fun setDetailContext(seriesId: String?, fallbackSeries: Series? = null) {
        val detailSnapshot = _state.value.detail
        val stateSnapshot = _state.value
        val needsReload = detailSnapshot.series?.id != seriesId ||
            (detailSnapshot.detail == null && detailJob?.isActive != true) ||
            (activeDetailId != seriesId && (
                detailSeasonsReadyId != seriesId ||
                    detailRelatedReadyId != seriesId ||
                    detailPrefetchAttemptedId != seriesId ||
                    (
                        stateSnapshot.creator.loading ||
                            stateSnapshot.creator.loadingWorks ||
                            stateSnapshot.creator.loadingMore ||
                            stateSnapshot.reviews.loading ||
                            stateSnapshot.reviews.loadingMore
                        ) && socialJob?.isActive != true
                ))
        if (seriesId != null && needsReload && fallbackSeries != null) {
            if (activeDetailId != seriesId) {
                val previous = activeDetailId
                activeDetailId = seriesId
                detailGeneration++
                detailJob?.cancel()
                socialJob?.cancel()
                socialGeneration++
                if (previous != null) PlaybackDiagnostics.event("DETAIL_SCOPE_END", "切换详情生命周期", mapOf("seriesId" to previous))
            }
            openDetail(fallbackSeries)
            return
        }
        if (seriesId == activeDetailId) return
        val previous = activeDetailId
        activeDetailId = seriesId
        if (previous != null && previous != seriesId || seriesId == null) {
            detailGeneration++
            detailJob?.cancel()
            detailJob = null
            socialJob?.cancel()
            socialJob = null
            socialGeneration++
            PlaybackDiagnostics.event("DETAIL_SCOPE_END", "离开当前详情生命周期", mapOf("seriesId" to (previous ?: "")))
        }
    }

    /**
     * 详情补充模块并行、独立提交：分季、相关推荐、播放预取各自完成各自落状态。
     * 单个接口失败只记录自己的失败，不会被当成空数据成功，也不会阻止其他模块上屏。
     * 取消整个详情上下文时，子任务随父协程一起取消；重返详情时只重试未成功模块。
     */
    private suspend fun enrichDetail(data: Detail, resumeIndex: Int, generation: Long) {
        val seriesId = data.series.id
        coroutineScope {
            if (detailSeasonsReadyId != seriesId) launch {
                // 本次详情生命周期内的有限退避重试：网络波动那一次若拿到空季，不当成「成功」
                // 上屏并标记 ready（那样同剧返回/重启前都不会再拉），而是原地重试几次。
                // 空结果既不写入 state.seasons，也不写 JS 缓存、不标记 ready——下一次全新
                // 打开仍可再拉。generation 守卫确保切剧/离开时立即放弃，不污染别的剧。
                var seasons: List<com.hongguotv.core.SeasonEntry>? = null
                var failed = false
                var usedAttempt = 0
                for (attempt in 0..SEASONS_RETRY_TIMES) {
                    usedAttempt = attempt
                    if (generation != detailGeneration || _state.value.detail.series?.id != seriesId) return@launch
                    if (attempt > 0) {
                        PlaybackDiagnostics.event(
                            "DETAIL_SEASONS_EMPTY_RETRY", "系列剧为空，本次退避重试",
                            mapOf("seriesId" to seriesId, "attempt" to attempt),
                        )
                        delay(SEASONS_RETRY_DELAY_MS)
                        if (generation != detailGeneration || _state.value.detail.series?.id != seriesId) return@launch
                    }
                    val fetched = try {
                        RequestScope().runSuspending {
                            withContext(Dispatchers.IO) { repository.seasons(seriesId) }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        PlaybackDiagnostics.event(
                            "DETAIL_SEASONS_FAIL", "系列剧数据加载失败",
                            mapOf("seriesId" to seriesId, "attempt" to attempt, "error" to (error.message ?: error.javaClass.simpleName)),
                        )
                        failed = true
                        null
                    }
                    if (fetched != null && fetched.isNotEmpty()) {
                        seasons = fetched
                        failed = false
                        break
                    }
                }
                // 仅非空成功才落状态 + 标记 ready；空/失败都留空，交给下一次打开重试。
                if (!failed && seasons != null && generation == detailGeneration && _state.value.detail.series?.id == seriesId) {
                    val sameName = seasons.map { it.series }.filter { it.id != seriesId }
                    // 当前剧若就是某个待上线季（预约榜进来的剧普遍如此），用它的官方 item_id 作预约凭证。
                    val currentReserveId = seasons.firstOrNull { it.series.id == seriesId && it.reservable }?.reservationId
                    // 季签订阅态按当前云端预约列表回填：同系列其他待上线季可能已被预约。
                    val seasonsWithSubscribed = seasons.map { entry ->
                        entry.copy(subscribed = isReserved(entry.series.id))
                    }
                    _state.update { currentState ->
                        if (currentState.detail.series?.id != seriesId) currentState
                        else currentState.copy(
                            detail = currentState.detail.copy(
                                detail = currentState.detail.detail?.copy(sameName = sameName),
                                seasons = seasonsWithSubscribed,
                                reserveId = currentReserveId?.takeIf { it.isNotBlank() }
                                    ?: currentState.detail.reserveId,
                            ),
                        )
                    }
                    detailSeasonsReadyId = seriesId
                    PlaybackDiagnostics.event("DETAIL_SEASONS_READY", "系列剧数据就绪", mapOf("seriesId" to seriesId, "count" to seasons.size, "attempts" to usedAttempt))
                }
            }

            if (detailRelatedReadyId != seriesId) launch {
                val related = try {
                    RequestScope().runSuspending {
                        withContext(Dispatchers.IO) { repository.related(seriesId, relatedGenre(data.series), 12) }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    PlaybackDiagnostics.event(
                        "DETAIL_RELATED_FAIL", "相关推荐加载失败",
                        mapOf("seriesId" to seriesId, "error" to (error.message ?: error.javaClass.simpleName)),
                    )
                    null
                }
                if (related != null && generation == detailGeneration && _state.value.detail.series?.id == seriesId) {
                    _state.update { currentState ->
                        if (currentState.detail.series?.id != seriesId) currentState
                        else currentState.copy(
                            detail = currentState.detail.copy(detail = currentState.detail.detail?.copy(related = related)),
                        )
                    }
                    detailRelatedReadyId = seriesId
                    PlaybackDiagnostics.event("DETAIL_RELATED_READY", "相关推荐数据就绪", mapOf("seriesId" to seriesId, "count" to related.size))
                }
            }

            if (detailPrefetchAttemptedId != seriesId) launch {
                RequestScope().runSuspending {
                    withContext(Dispatchers.IO) {
                        prefetchPlayback(seriesId, data.episodes.getOrNull(resumeIndex))
                    }
                }
                if (generation == detailGeneration && _state.value.detail.series?.id == seriesId) {
                    detailPrefetchAttemptedId = seriesId
                    PlaybackDiagnostics.event("DETAIL_PREFETCH_DONE", "详情播放预取已执行", mapOf("seriesId" to seriesId))
                }
            }
        }
    }

    /**
     * 真批量预解析播放地址（走 multi_video_model/preload/v1 接口）：把一批分集 vid
     * 一次性交给脚本，走官方批量接口解析并写进 JS 侧 appVideoModels 缓存（长 TTL）。
     * 这样切剧/切标签时 stream() -> resolveMedia -> oo() 命中缓存，零网络、无感解析。
     *
     * 失败静默：旧脚本没有 preloadVideos 导出时返回 legacy=true，调用方无需关心；
     * 真正播放时若未命中缓存，仍走原来的现场解析路径，不影响可用性。
     */
    private suspend fun batchPreloadVideos(vids: List<String>) = withContext(Dispatchers.IO) {
        if (vids.isEmpty()) return@withContext
        val js = HongguoJsStore.getOrNull(getApplication(), repository.http) ?: return@withContext
        // 预热是尽力而为：导出不存在（旧脚本）/网络失败都静默，不影响真正播放。
        runCatching { js.call("preloadVideos", vids) }
    }

    private var episodeWarmJob: kotlinx.coroutines.Job? = null

    /** 退出播放器时取消尚未完成的剧内批预热，避免后台继续占 JS 闸门。 */
    fun cancelEpisodeWarm() {
        episodeWarmJob?.cancel()
        episodeWarmJob = null
    }

    /**
     * 剧内连播的 5 集批地址预热（对齐 MyDouyin `playbackBatch.pending`）：
     * 起流前触发（不阻塞当前集），优先把 +1 完整地址落进 90s `StreamInfo` 缓存，
     * 再把后续 4 集交给官方 `preloadVideos` 批接口，然后串行铺 +2/+3。
     * 手机/TV 第二层切集共用这条「缓存命中 → 批 model 预热 → 现场解析」回退链；
     * TV 克制体现在第一层暖槽与不提前铺剧，切集取流预加载不减配。
     * 单飞：切集/换剧时取消上一轮，只保留最新一份预热任务。
     */
    fun warmUpcomingEpisodes(seriesId: String, episodeIds: List<String>, currentIndex: Int) {
        if (seriesId.isBlank() || episodeIds.isEmpty()) return
        val upcoming = upcomingEpisodeIds(episodeIds, currentIndex)
        if (upcoming.isEmpty()) return
        episodeWarmJob?.cancel()
        episodeWarmJob = viewModelScope.launch(Dispatchers.IO) {
            // 触发点已前移到 prepare() 起流之前，且走 JsPriority.BACKGROUND，
            // 不抢当前集 INTERACTIVE 闸门；不再额外 delay，让 +1 地址尽早落缓存。
            // +1 是切第 2 集的关键：优先把完整 StreamInfo 落进 90s 缓存，命中即零解析。
            prefetchPlayback(seriesId, upcoming.first())
            if (!isActive) return@launch
            batchPreloadVideos(upcoming)
            // 串行逐集：避免把 JsPriority.BACKGROUND 一次排满而拖慢当前集取流。
            // 手机/TV 第二层切集共用，TV 不再跳过完整地址预热（切集必走取流链路）。
            for (episodeId in upcoming.drop(1).take(2)) {
                if (!isActive) return@launch
                prefetchPlayback(seriesId, episodeId)
            }
            // 上一集地址放在最后预热（手机端上切也走预载缓存，不抢 +1/+2/+3 的优先级）。
            episodeIds.getOrNull(currentIndex - 1)?.let { prevId ->
                if (isActive) prefetchPlayback(seriesId, prevId)
            }
        }
    }

    /**
     * 切剧后滚动预热「附近剧」：批量 model 预热 + 最近两部的**完整播放地址**预取。
     *
     * 为什么必须做完整预取：脚本的 `preloadVideos` 只把 video_model 灌进模型缓存，
     * `stream()` 仍然要走一次完整的 `resolveMedia`（借 runtime、重新 evaluate 500KB
     * 字节码、再签名），切过去照样有几百毫秒的「解析」。这里直接把 StreamInfo 也落进
     * `HongguoJsStreamSource` 的 90 秒缓存，下一次切过去 `stream()` 直接命中，零脚本调用。
     *
     * 三条顺序约束（都是实测踩出来的）：
     *  ① 先作废起播时那批整池预热：它们可能正排在同一把 JS 闸门里，不撤掉就挡在
     *     本次取流前面（现象：刚进播放器就切剧，反而要等好几秒）；
     *  ② 延后几百毫秒再预热：让这一次切剧的 resolveMedia 先拿到 runtime 与连接，
     *     预热是「给下一次用」，绝不能和这一次抢；
     *  ③ 只保留最新一份预热任务：连按切剧时旧目标已过时。
     */
    fun preloadNeighborSeries(series: List<com.hongguotv.core.Series>) {
        // 与手机端共用同一份切剧预热实现：不再维护 TV 专属的「整池 model 预热 + 完整预取」两套逻辑。
        // PlayerScreen 传进来的是已按「下一部→上一部→再往后」排好序的候选；currentPage=-1
        // 让共用实现从 index 0 起取前几部，语义与手机传 pool+页码一致（单飞、延后、BACKGROUND）。
        warmImmersiveNeighbors(series, -1)
    }

    /**
     * 用户在第一层划走某剧：记入去重，3 天内不再出现在推荐 feed 池。
     *
     * 只记录「划过」的历史，**当前不参与任何过滤**（黑名单已按对齐官方的需求移除）。
     * 保留写入是为了将来排查「为什么用户反复看到同一部」时能对得上时间线，
     * 不再影响 feed 池、序号重定位或入口候选。
     */
    fun markSeriesSwiped(seriesId: String) {
        if (seriesId.isNotBlank()) swipedStore.mark(seriesId)
    }

    /**
     * 推荐 feed 的「新鲜度」过滤点。
     *
     * **黑名单已移除**：不再按「3 天内划过」过滤。原因是这套过滤和官方 feed 的语义打架——
     * 官方靠游标一直往前走保证不重复，不需要也不应该再叠一层用户级黑名单；
     * 叠上去反而会把池子滤空，逼出「原池兜底」，看起来像去重失效。
     *
     * 现在重复的防线交给两件事：脚本会话内的 `state.seen`，以及 [feedCursor] 让游标
     * 跨进程只前进、不回到第 1 页。此函数保留为唯一入口，便于将来需要时只改一处。
     */
    private fun freshForFeed(items: List<com.hongguotv.core.Series>): List<com.hongguotv.core.Series> = items

    /** 推荐放映一页结果：items 已过滤到可播；hasMore 供游标到底判断；realPage 是 JS 会话真实页码。 */
    private data class RecommendPage(
        val items: List<com.hongguotv.core.Series>,
        val hasMore: Boolean,
        val realPage: Int,
    )

    /**
     * 「开机推荐放映」「首页信标」「起播后台补齐」三条路径的统一取数入口
     * （main.js API-COMPAT-V2 猜你喜欢接入点）。
     *
     * 三条路径原本都走 feed(page,"startup")，共享 [_startupCandidates] 池与 [feedCursor] 游标——
     * 本质是同一条信息流的三个触发点，必须走同一会话，否则会串页/重复。现在统一到
     * guessFeed(cursor, seen)：脚本内部固定用 "guess" scope + 划过窗口去重，三条路径共用。
     * 旧脚本返回 MISSING_EXPORT 时门面层自动降级到 feed(page,"guess")，行为与接入前一致。
     *
     * 返回 items 已过 [freshForFeed] 并过滤掉空 ID / 无分集的剧（拿不到就能播）。
     */
    private fun recommendPage(page: Int): RecommendPage {
        val slice = recommendSlice(page)
        return RecommendPage(
            freshForFeed(slice.items).filter { it.id.isNotBlank() && it.episodes.isNotEmpty() },
            slice.hasMore,
            slice.realPage,
        )
    }

    /**
     * 推荐流取数核心：开机/信标/后台补齐（[recommendPage]）与无限滑（loadMore）共用，
     * 保证三条路径共享同一段个性化会话，不串页。TV/手机两端都从这里取数。
     *
     * 首选账号个性化流：登录用账号 owner、未登录用固定游客串，二者都走个性化接口；
     * 入参 state 原样回传上一页返回值即可续页。脚本缺导出/失败时门面层自动降级 guessFeed，
     * 这里再兜一层普通 guessFeed / feed，确保无限流不中断。
     *
     * 返回**原始 items**（不过可播过滤）：无限滑需要「继续往下」的重叠页，过滤留到放映入口做。
     */
    /**
     * 一次推荐取数的结果。[realPage] 是 JS 会话本次返回的**真实页码**（不是调用方自算的页码），
     * 调用方必须用它记账（落盘游标 / pager.nextPage），否则会重演「双轨页码错位」。
     */
    private data class RecommendSlice(
        val items: List<com.hongguotv.core.Series>,
        val hasMore: Boolean,
        val realPage: Int,
    )

    /**
     * 推荐流**唯一**取数入口：开机/信标/后台补齐/无限滑全部走这里，共用同一段 JS 个性化会话。
     *
     * 页码真相源只有 JS state（main.js 用 `state.page` + `checkpoint`，并要求请求页 === 已建页+1），
     * 调用方传入的 [pageHint] 只作为降级 guessFeed/feed 的兜底页码，**绝不再覆盖 JS state.page**。
     *
     * 三种起页方式（这是"每次从头刷 / 二次启动加载失败"的根治点）：
     *  - [forceReset]=true（下拉刷新 / 切账号 / 脚本热更新）：`reset=true` 清服务端会话，从第 1 页重来；
     *  - 首屏冷启动（内存 state 空、非 reset）：`restore=true`，JS 用它持久化的 `gfp:state:v2:` checkpoint
     *    断点续页，不再无脑 `reset` 回第 1 页；无 checkpoint（首次安装）时 JS 自然从第 1 页起；
     *  - 续页（内存 state 非空）：`state.page + 1`，并去掉 reset/restore，严格接续会话。
     *
     * 返回值带 [RecommendSlice.realPage]：调用方据此推进游标，与 JS 会话永远同一页。
     */
    private fun recommendSlice(
        pageHint: Int,
        forceReset: Boolean = false,
    ): RecommendSlice {
        val p = pageHint.coerceAtLeast(1)
        val seen = swipedStore.recentIds()
        val owner = currentRecommendOwner()

        var state = ""
        var reset = forceReset
        synchronized(personalizedLock) {
            // 账号切换 / 退出登录 → owner 变化：整段个性化会话重置，从第 1 页重来。
            if (personalizedOwner != owner) {
                personalizedOwner = owner
                personalizedStateJson = ""
                personalizedHasMore = true
                reset = true
            }
            // 下拉刷新 / 脚本热更新置位：消费一次，强制清 JS 持久化会话。
            if (recommendForceReset) {
                reset = true
                recommendForceReset = false
            }
            state = personalizedStateJson
        }

        val toSend = if (reset) {
            initialRecommendState(owner, 1, seen)
        } else if (state.isBlank()) {
            // 冷启动首屏：restore=true 让 JS 从持久化 checkpoint 续页（不从头）。
            JSONObject().apply {
                put("owner", owner)
                put("page", 1)
                put("restore", true)
                put("seen", JSONArray(seen))
            }.toString()
        } else {
            val current = runCatching { JSONObject(state).optInt("page", 0) }.getOrDefault(0)
            runCatching {
                JSONObject(state).apply {
                    put("page", if (current > 0) current + 1 else p)
                    remove("reset")
                    remove("restore")
                }.toString()
            }.getOrDefault(state)
        }
        val personalized = runCatching { repository.guessFeedPersonalized(toSend) }.getOrNull()

        if (personalized != null && (personalized.items.isNotEmpty() || personalized.stateJson.isNotBlank())) {
            val realPage = runCatching {
                JSONObject(personalized.stateJson).optInt("page", 0)
            }.getOrDefault(0).let { if (it > 0) it else personalized.page }
            synchronized(personalizedLock) {
                // 只在 owner 未再变化时才写入，避免并发登录把旧结果写回新会话。
                if (personalizedOwner == owner) {
                    // 流到底就清空 state：下次进入重开一段会话，与 feedCursor.save(1) 同语义。
                    personalizedStateJson = if (personalized.hasMore) personalized.stateJson else ""
                    personalizedHasMore = personalized.hasMore
                }
            }
            return RecommendSlice(personalized.items, personalized.hasMore, realPage)
        }

        // 个性化彻底不可用 → 回落普通 guessFeed（旧行为），保证无限流不中断。
        val result = runCatching { repository.guessFeed(p, seen) }.getOrNull()
        val items = result?.items ?: runCatching { repository.feed(p, "guess") }.getOrNull()?.items ?: emptyList()
        val fallbackPage = result?.page?.takeIf { it > 0 } ?: p
        return RecommendSlice(items, result?.hasMore ?: true, fallbackPage)
    }

    /**
     * 当前推荐会话的 owner：登录用稳定的账号 key（profile.id），未登录用固定游客串。
     * 与账号模块 ownerKey 口径一致——换设备登录 id 不变，退出后立即回到游客串。
     */
    private fun currentRecommendOwner(): String {
        val signedIn = _state.value.account.signedIn
        val key = accountPrefs.getString("syncAccountKey", "").orEmpty()
        return if (signedIn && key.isNotBlank()) "acct:$key" else "guest"
    }

    /** 个性化会话首屏 state：脚本据此起一段新的猜你喜欢会话（owner/page/seen/reset）。 */
    private fun initialRecommendState(owner: String, page: Int, seen: List<String>): String =
        JSONObject().apply {
            put("owner", owner)
            put("page", page)
            put("seen", JSONArray(seen))
            put("reset", true)
        }.toString()

    /**
     * 账号个性化「猜你喜欢」取数入口。登录态用稳定的 owner key 隔离会话，未登录用固定游客串。
     * [stateJson] 原样回传上一页返回的 state 即可跨调用续接；旧脚本自动降级到 guessFeed。
     */
    fun recommendPersonalized(stateJson: String): com.hongguotv.core.GuessFeedPage =
        runCatching { repository.guessFeedPersonalized(stateJson) }.getOrDefault(com.hongguotv.core.GuessFeedPage(emptyList(), false, 1, 0))

    /**
     * 从首页信标「再进放映」时把池旋转到「第一部没看过的剧」打头，看过的整体挪到队尾。
     *
     * 为什么需要它：退到首页不会杀进程，[_startupCandidates] 还是上一轮那一池。若入口直接
     * 从池首返回，用户看到的就是「同一批、同一顺序、同一个第一集」——这正是「退首页再进还是
     * 老样子」的直接原因。开机路径 [consumeStartupRecommendations] 早就用 `swipedStore` 做了
     * 续播定位，只有信标入口漏了这段，两条路径行为不一致。
     *
     * 语义边界：**只调整起点，不删剧**（不是黑名单）。看过的仍留在队尾，滑到底还能回看；
     * 全部看过时返回空列表，交给调用方顺着游标拉新页，而不是把同一批再推一遍。
     */
    private fun resumeOrdered(items: List<com.hongguotv.core.Series>): List<com.hongguotv.core.Series> {
        if (items.size <= 1) return items
        val at = items.indexOfFirst { !swipedStore.isSwiped(it.id) }
        if (at < 0) return emptyList()
        if (at == 0) return items
        return items.drop(at) + items.take(at)
    }

    /** 两份剧单是否同序同内容（按 id 逐个比），用于避免无谓地重写池与缓存。 */
    private fun List<com.hongguotv.core.Series>.sameOrderAs(
        other: List<com.hongguotv.core.Series>,
    ): Boolean {
        if (this === other) return true
        if (size != other.size) return false
        for (i in indices) if (this[i].id != other[i].id) return false
        return true
    }

    /** 预取首集播放地址 + 预热播放域名的 TLS；失败静默，真正播放时会再取一次。 */
    private fun prefetchPlayback(seriesId: String, episodeId: String?) {
        val episode = episodeId?.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val source = getApplication<Application>().playbackStreamSource(repository.http)
            (source as? HongguoJsStreamSource)?.prefetch("$seriesId:$episode", library.maxQuality)
        }
        runCatching { NetworkTuning.warmPlayback(repository.http) }
    }

    /**
     * 暗场首页第一层切剧提速：预热相邻几部剧的首集播放地址到 90 秒缓存。
     *
     * 根因：首页 VerticalPager 只有 settled 的那一页才 playbackDetail + stream() 现解析，
     * 相邻页零预热，每次上滑切剧都要现跑一遍 JS runtime + 签名（几百毫秒到 1~2 秒）。
     * 这里按「下一部 → 上一部 → 再往后」的优先级，对带 episodes（feed 直出）的相邻剧
     * 做完整地址预取，切过去 stream() 直接命中缓存、零解析。
     *
     * 三条约束（实测踩坑）：
     *  ① 后台队列（prefetch→JsPriority.BACKGROUND）跑，绝不抢当前页交互取流的闸门；
     *  ② 单飞 + 延后：连滑时只保留最新一次，且让当前页先起播再预热，避免抢 runtime；
     *  ③ 只处理带 episodes 的剧：分类池剧没有直出分集，预热连 episodeId 都拿不到。
     */
    private var immersiveWarmJob: kotlinx.coroutines.Job? = null
    fun warmImmersiveNeighbors(pool: List<com.hongguotv.core.Series>, currentPage: Int) {
        if (pool.isEmpty()) return
        immersiveWarmJob?.cancel()
        // 下一部优先，其次上一部，再往后铺 2 部；只取带直出分集的剧。
        val targets = com.hongguotv.core.SwitchWarmPolicy.candidates(pool, currentPage, forward = 3, backward = 1)
            .filter { it.episodes.firstOrNull().orEmpty().isNotBlank() }
        if (targets.isEmpty()) return
        immersiveWarmJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(IMMERSIVE_WARM_DELAY_MS) // 让当前页先拿到 runtime 与连接
            if (!isActive) return@launch
            // 分批次：+1 单独先落缓存，其余最多 2 路并发。
            // 一次并行 4 路 BACKGROUND 会把 JS 闸门排满，连切时前台 INTERACTIVE 取流反被压住。
            for (batch in immersiveWarmBatches(targets)) {
                if (!isActive) return@launch
                batch.map { series ->
                    async(Dispatchers.IO) {
                        if (isActive) prefetchPlayback(series.id, series.episodes.firstOrNull())
                    }
                }.awaitAll()
            }
        }
    }

    /** 相关推荐走脚本的推荐位；类型只用于挑分类，猜错最多是推荐位不同。 */
    private fun relatedGenre(series: Series): String {
        val text = (series.tags + " " + series.title).lowercase()
        return when {
            "漫剧" in text || "漫画" in text || "动漫" in text -> "comic_series"
            "ai" in text -> "ai_series"
            else -> "short_play"
        }
    }

    fun toggleSynopsis() {
        _state.update { it.copy(detail = it.detail.copy(synopsisExpanded = !it.detail.synopsisExpanded)) }
    }

    // ------------------------------------------------------------ 演员作品

    /**
     * 打开演员档案弹窗（详情页内弹出，不切页面）。
     *
     * 不清空 [AppState.detail]：弹窗关掉要能原地回到详情页，重新拉一次详情会多等
     * 1~3 秒的脚本运行时。没有合法 celebrity_id 的演员也照样开弹窗——
     * 姓名、本剧角色、头像本身就有信息量，作品区显示「暂无作品」比弹一条 toast 更清楚。
     */
    fun openActor(actor: Actor) {
        actorJob?.cancel()
        if (!actor.worksCapable) {
            actorGeneration++
            _state.update {
                it.copy(actor = ActorState(actor = actor, loading = false, hasMore = false))
            }
            return
        }
        val generation = ++actorGeneration
        _state.update { it.copy(actor = ActorState(actor = actor, loading = true)) }
        actorJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.actorWorks(actor.id, 0, ACTOR_PAGE_SIZE) }
            }
            if (generation != actorGeneration) return@launch
            result.onSuccess { page ->
                _state.update {
                    it.copy(
                        actor = it.actor.copy(
                            items = page.items,
                            total = if (page.totalCount > 0) page.totalCount else page.items.size,
                            nextOffset = page.nextOffset,
                            hasMore = page.hasMore,
                            loading = false,
                            error = null,
                        ),
                    )
                }
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) return@onFailure
                _state.update {
                    it.copy(actor = it.actor.copy(loading = false, error = error.message ?: "演员作品加载失败"))
                }
            }
        }
    }

    fun loadMoreActor() {
        val current = _state.value.actor
        val actor = current.actor ?: return
        if (current.loading || current.loadingMore || !current.hasMore) return
        val generation = actorGeneration
        _state.update { it.copy(actor = it.actor.copy(loadingMore = true)) }
        actorJob = viewModelScope.launch {
            // 游标原样回传：官方按「已消耗行数」推进，用页码反推会漏条目。
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.actorWorks(actor.id, current.nextOffset, ACTOR_PAGE_SIZE) }
            }
            if (generation != actorGeneration) return@launch
            result.onSuccess { page ->
                _state.update { state ->
                    val seen = state.actor.items.mapTo(HashSet()) { it.id }
                    val merged = state.actor.items + page.items.filter { seen.add(it.id) }
                    state.copy(
                        actor = state.actor.copy(
                            items = merged,
                            total = if (page.totalCount > 0) page.totalCount else merged.size,
                            nextOffset = page.nextOffset,
                            hasMore = page.hasMore && page.items.isNotEmpty(),
                            loadingMore = false,
                        ),
                    )
                }
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) return@onFailure
                _state.update {
                    it.copy(actor = it.actor.copy(loadingMore = false, error = error.message ?: "加载更多失败"))
                }
            }
        }
    }

    /**
     * 关闭演员弹窗：取消在途请求，并清掉 [AppState.actor]。
     *
     * 清空是必须的：弹窗显隐由 actor != null 决定，且从弹窗里点作品会跳到另一部剧的详情页，
     * 若不清空，新详情页一进来就会带着上一位演员的弹窗。
     */
    fun closeActor() {
        actorGeneration++
        actorJob?.cancel()
        actorJob = null
        _state.update {
            if (it.actor.actor == null && it.actor.items.isEmpty()) it
            else it.copy(actor = ActorState(actor = null, loading = false, hasMore = false))
        }
    }

    // -------------------------------------------------------- 详情页作者 / 剧评

    /** 同步 JS 数据门面运行在 IO 线程；把导航任务的取消作用域传到底层 OkHttp。 */
    private suspend fun <T> detailIoRequest(block: () -> T): T =
        RequestScope().runSuspending {
            withContext(Dispatchers.IO) { block() }
        }

    /**
     * 详情页「缓存」入口：按用户选择的起止集号（均 1 基、含）入队。
     *
     * [knownEpisodes] 由详情页传入已加载的分集 vid（`detail.episodes`）：
     * - 已知分集时**当场同步入队**并只弹一条结果提示「已将 N 集加入离线缓存」，
     *   不再先弹「正在缓存…」再排队等第二条——避免用户离开页面后几秒才突然冒出提示；
     * - 未知分集时才后台拉详情：开始提示「正在缓存…」，完成后安静入队（只失败报错），
     *   同样不补弹迟到的成功通知。
     */
    fun cacheSeriesRange(
        series: Series,
        fromOneBased: Int,
        toOneBased: Int,
        knownEpisodes: List<String> = emptyList(),
    ) {
        val from = fromOneBased.coerceAtLeast(1)
        val to = toOneBased.coerceAtLeast(from)
        val known = knownEpisodes.ifEmpty { series.episodes }
        if (known.isNotEmpty()) {
            val fromIdx = (from - 1).coerceIn(0, known.lastIndex)
            val toIdx = (to - 1).coerceIn(fromIdx, known.lastIndex)
            val result = downloadManager.enqueue(series, known.subList(fromIdx, toIdx + 1), known.size, fromIdx)
            toast(
                when {
                    result.added > 0 && result.skipped > 0 -> "已加入 ${result.added} 集，跳过 ${result.skipped} 集已缓存"
                    result.added > 0 -> "已将 ${result.added} 集加入离线缓存"
                    result.skipped > 0 -> "所选剧集均已缓存，无需重复下载"
                    else -> "所选剧集已在缓存队列或已完成"
                },
                if (result.added > 0) NoticeKind.SUCCESS else NoticeKind.INFO,
            )
            return
        }
        toast(
            if (from == to) "正在缓存第 $from 集…" else "正在缓存第 $from ~ $to 集…",
            NoticeKind.INFO,
        )
        viewModelScope.launch {
            val detail = runCatching { detailIoRequest { repository.detail(series.id) } }.getOrNull()
            val all = detail?.episodes ?: series.episodes
            if (all.isEmpty()) {
                toast("暂时拿不到《${series.title}》的分集，请稍后重试", NoticeKind.ERROR)
                return@launch
            }
            val fromIdx = (from - 1).coerceIn(0, all.lastIndex)
            val toIdx = (to - 1).coerceIn(fromIdx, all.lastIndex)
            val result = downloadManager.enqueue(series, all.subList(fromIdx, toIdx + 1), all.size, fromIdx)
            if (result.added == 0 && result.skipped > 0) {
                toast("所选剧集均已缓存，无需重复下载", NoticeKind.INFO)
            }
        }
    }

    /**
     * 缓存页「页内选集」入口：按勾选的离散集号（1 基）追加缓存。
     *
     * 缓存页条目只有剧名/封面（没有分集 vid），必须拉详情映射真实集号；因此开始即提示，
     * 完成后安静入队（缓存页本身会显示新任务），失败才报错——不再等网络回来补弹成功通知。
     */
    fun cacheEpisodesByNumbers(series: Series, episodeNumbers: List<Int>) {
        if (episodeNumbers.isEmpty()) return
        toast("正在将所选 ${episodeNumbers.size} 集加入缓存…", NoticeKind.INFO)
        viewModelScope.launch {
            val detail = runCatching { detailIoRequest { repository.detail(series.id) } }.getOrNull()
            val all = detail?.episodes ?: series.episodes
            if (all.isEmpty()) {
                toast("暂时拿不到《${series.title}》的分集，请稍后重试", NoticeKind.ERROR)
                return@launch
            }
            val picked = episodeNumbers.mapNotNull { oneBased ->
                val idx = oneBased - 1
                if (idx in all.indices) idx to all[idx] else null
            }
            if (picked.isEmpty()) {
                toast("所选集号超出范围", NoticeKind.ERROR)
                return@launch
            }
            val result = downloadManager.enqueue(
                series,
                picked.map { it.second },
                all.size,
                indexes = picked.map { it.first },
            )
            if (result.skipped > 0) {
                toast(
                    if (result.added > 0) "已加入 ${result.added} 集，跳过 ${result.skipped} 集已缓存"
                    else "所选剧集均已缓存，无需重复下载",
                    NoticeKind.INFO,
                )
            }
        }
    }

    /**
     * 详情页就绪后并发拉「发布作者」与「剧评」。
     *
     * 两者都走匿名设备签名，未登录可读；失败只影响对应区块，不拖累详情首屏。
     * 用 [socialGeneration] 防止切剧后旧结果覆盖新剧。
     */
    fun loadDetailSocial(seriesId: String) {
        socialJob?.cancel()
        val generation = ++socialGeneration
        _state.update {
            it.copy(
                creator = CreatorState(loading = true),
                reviews = ReviewState(loading = true),
            )
        }
        socialJob = viewModelScope.launch {
            coroutineScope {
                // 作者和剧评分别提交；一边接口慢或失败，不压住另一边先显示。
                launch creator@ {
                    val creators = try {
                        detailIoRequest { jsAccount.creatorList(seriesId) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (generation != socialGeneration) return@creator
                    // 只认出品方（main_creator_user_list，group_type=出品方，relativeType=3）。
                    // 绝不退回列表第一个——那可能是演职员，会把演员错当成「出品方」。
                    val author = creators.firstOrNull { it.relativeType == 3 }
                    if (author == null) {
                        _state.update { it.copy(creator = CreatorState(loading = false)) }
                        return@creator
                    }
                    // 带登录态时再补一次档案；名字和头像仍以出品方列表为准。
                    val profile = try {
                        detailIoRequest { jsAccount.creatorProfile(author.id, credentialsIfSignedIn()) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        null
                    }
                    if (generation != socialGeneration) return@creator
                    val p = profile?.creator
                    val full = if (p == null) author else author.copy(
                        name = author.name.ifBlank { p.name },
                        avatar = author.avatar.ifBlank { p.avatar },
                        description = author.description.ifBlank { p.description },
                        following = p.following ?: author.following,
                        canFollow = author.canFollow || p.canFollow,
                        worksCount = if (author.worksCount > 0) author.worksCount else p.worksCount,
                    )
                    _state.update { it.copy(creator = CreatorState(creator = full, loading = false)) }
                    if (full.worksCapable) loadCreatorWorks(full.id, generation)
                }

                launch reviews@ {
                    val reviews = try {
                        detailIoRequest { jsAccount.commentList(seriesId, "", SOCIAL_PAGE_SIZE) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        com.hongguotv.core.ReviewPage(emptyList(), 0, false, "")
                    }
                    if (generation != socialGeneration) return@reviews
                    _state.update {
                        it.copy(
                            reviews = ReviewState(
                                items = reviews.items,
                                total = reviews.total,
                                cursor = reviews.cursor,
                                hasMore = reviews.hasMore,
                                loading = false,
                            ),
                        )
                    }
                }
            }
        }
    }

    /** 拉作者作品首屏。 */
    private suspend fun loadCreatorWorks(userId: String, generation: Int = socialGeneration) {
        _state.update { it.copy(creator = it.creator.copy(loadingWorks = true)) }
        val result = try {
            detailIoRequest { jsAccount.creatorWorks(userId, "", SOCIAL_PAGE_SIZE) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        if (generation != socialGeneration) return
        if (result == null) {
            _state.update { it.copy(creator = it.creator.copy(loadingWorks = false, error = "作者作品加载失败")) }
            return
        }
        _state.update {
            it.copy(
                creator = it.creator.copy(
                    works = result.items,
                    nextCursor = result.nextCursor,
                    hasMore = result.hasMore,
                    loadingWorks = false,
                    error = null,
                ),
            )
        }
    }

    /** 作者作品翻页：游标原样回传。 */
    fun loadMoreCreatorWorks() {
        val current = _state.value.creator
        val userId = current.creator?.id ?: return
        if (current.loadingMore || !current.hasMore || current.nextCursor.isBlank()) return
        val generation = socialGeneration
        _state.update { it.copy(creator = it.creator.copy(loadingMore = true)) }
        socialJob = viewModelScope.launch {
            val result = try {
                detailIoRequest { jsAccount.creatorWorks(userId, current.nextCursor, SOCIAL_PAGE_SIZE) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
            if (generation != socialGeneration) return@launch
            if (result == null) {
                _state.update { it.copy(creator = it.creator.copy(loadingMore = false)) }
                return@launch
            }
            _state.update { state ->
                val seen = state.creator.works.mapTo(HashSet()) { it.id }
                val merged = state.creator.works + result.items.filter { seen.add(it.id) }
                state.copy(
                    creator = state.creator.copy(
                        works = merged,
                        nextCursor = result.nextCursor,
                        hasMore = result.hasMore && result.items.isNotEmpty(),
                        loadingMore = false,
                    ),
                )
            }
        }
    }

    /**
     * 播放页选集面板第三栏：取一条最热评论文本。
     *
     * [useReview]=true 走整剧剧评（切季/非当前集场景，取 sort=1 第一条即最高赞）；
     * 否则走按集普通评论（当前集场景，取点赞最高的一条）。失败返回空串，面板自动隐藏该行。
     */
    suspend fun loadPanelComment(seriesId: String, vid: String, useReview: Boolean): String {
        if (seriesId.isBlank()) return ""
        return runCatching {
            detailIoRequest {
                if (useReview) {
                    jsAccount.commentList(seriesId, "", 1).items.firstOrNull()?.text.orEmpty()
                } else {
                    if (vid.isBlank()) "" else
                        jsAccount.officialComments(seriesId, vid).items.maxByOrNull { it.likes }?.text.orEmpty()
                }
            }
        }.getOrDefault("")
    }

    /** 按集评论分页：首屏 cursor 传空，翻页原样回传上一页的 nextCursor。 */
    suspend fun officialCommentsPage(seriesId: String, vid: String, cursor: String = ""): OfficialCommentPage {
        if (seriesId.isBlank() || vid.isBlank()) return OfficialCommentPage(emptyList())
        val page = detailIoRequest { jsAccount.officialComments(seriesId, vid, cursor) }
        return page.withOwnCommentsMarked()
    }

    /** 当前登录账号 id（bindSyncAccount 固化的 profile.id）；未登录/未拉资料时为空。 */
    private fun selfAccountId(): String = accountPrefs.getString("syncAccountKey", "").orEmpty()

    /** 官方评论响应不直接下发「是不是我」：按评论作者 userId 与当前账号 id 比对补 own。 */
    private fun OfficialCommentPage.withOwnCommentsMarked(): OfficialCommentPage {
        val selfId = selfAccountId()
        if (selfId.isBlank() || items.isEmpty()) return this
        return copy(items = items.map { c ->
            if (!c.own && c.userId.isNotBlank() && c.userId == selfId) c.copy(own = true) else c
        })
    }

    /** 某条评论下的回复分页：首屏 cursor 传空，翻页原样回传上一页的 nextCursor。 */
    suspend fun officialRepliesPage(
        seriesId: String,
        vid: String,
        commentId: String,
        cursor: String = "",
    ): OfficialCommentPage {
        if (seriesId.isBlank() || vid.isBlank() || commentId.isBlank()) return OfficialCommentPage(emptyList())
        val page = detailIoRequest { jsAccount.officialReplies(seriesId, vid, commentId, cursor) }
        return page.withOwnCommentsMarked()
    }

    /**
     * 回复某条评论 / 回复；调用方需先确认已登录。返回回复 id（脚本未返回时为空串）。
     * [replyId] 非空表示回复的是某条回复（楼中楼中楼）。
     */
    suspend fun replyOfficialComment(
        seriesId: String,
        vid: String,
        commentId: String,
        text: String,
        replyId: String = "",
    ): String {
        if (seriesId.isBlank() || vid.isBlank() || commentId.isBlank()) error("评论信息不完整")
        return detailIoRequest { jsAccount.officialCommentReply(seriesId, vid, commentId, text, replyId) }
    }

    /** 删除本人评论/回复/弹幕；需要登录态。返回是否提交成功（服务端确认）。 */
    suspend fun deleteOfficialComment(commentId: String, kind: String = "comment"): Boolean {
        if (commentId.isBlank()) return false
        val credentials = currentCredentials() ?: return false
        return runCatching {
            detailIoRequest { jsAccount.officialCommentDelete(commentId, kind, credentials) }
        }.isSuccess
    }

    /**
     * 点赞 / 取消点赞某条评论或回复；需要登录态。
     * 服务端 do_action/v1 返回 code=0 即成功，脚本门面记为 {"ok":true}；异常或业务错误都视为失败，
     * 由 UI 侧回滚乐观状态。返回是否提交成功。
     */
    suspend fun setOfficialCommentLiked(commentId: String, liked: Boolean): Boolean {
        if (commentId.isBlank()) return false
        return runCatching {
            detailIoRequest { jsAccount.officialCommentSetLiked("", commentId, liked) }
        }.isSuccess
    }

    // ---- 收藏夹 / 消息中心：供「我的」页扩展入口调用（与 JS 门面同源） ----

    suspend fun favoriteFolders(): List<CloudFavoriteFolder> {
        val credentials = currentCredentials() ?: return emptyList()
        return runCatching { detailIoRequest { jsAccount.favoriteFolders(credentials) } }.getOrDefault(emptyList())
    }

    suspend fun favoriteFolderItems(folderId: String, offset: Int = 0, limit: Int = 20): CloudFavoriteFolderPage {
        val credentials = currentCredentials() ?: return CloudFavoriteFolderPage()
        if (folderId.isBlank()) return CloudFavoriteFolderPage()
        return runCatching { detailIoRequest { jsAccount.favoriteFolderItems(credentials, folderId, offset, limit) } }
            .getOrDefault(CloudFavoriteFolderPage())
    }

    suspend fun createFavoriteFolder(name: String): Boolean {
        val credentials = currentCredentials() ?: return false
        if (name.isBlank()) return false
        return runCatching { detailIoRequest { jsAccount.createFavoriteFolder(credentials, name.trim()) } }.isSuccess
    }

    suspend fun renameFavoriteFolder(folderId: String, name: String): Boolean {
        val credentials = currentCredentials() ?: return false
        if (folderId.isBlank() || name.isBlank()) return false
        return runCatching { detailIoRequest { jsAccount.renameFavoriteFolder(credentials, folderId, name.trim()) } }.isSuccess
    }

    suspend fun deleteFavoriteFolders(folderIds: List<String>): Boolean {
        val credentials = currentCredentials() ?: return false
        if (folderIds.isEmpty()) return false
        return runCatching { detailIoRequest { jsAccount.deleteFavoriteFolders(credentials, folderIds) } }.isSuccess
    }

    suspend fun moveFavoriteToFolder(itemId: String, sourceFolderId: String, targetFolderId: String): Boolean {
        val credentials = currentCredentials() ?: return false
        return runCatching {
            detailIoRequest { jsAccount.moveFavoriteToFolder(credentials, itemId, sourceFolderId, targetFolderId) }
        }.isSuccess
    }

    suspend fun removeFavoriteFromFolder(itemId: String, folderIds: List<String>): Boolean {
        val credentials = currentCredentials() ?: return false
        if (itemId.isBlank() || folderIds.isEmpty()) return false
        return runCatching {
            detailIoRequest { jsAccount.removeFavoriteFromFolder(credentials, itemId, folderIds) }
        }.isSuccess
    }

    suspend fun messageUnread(): CloudMessageCounts {
        val credentials = currentCredentials() ?: return CloudMessageCounts()
        return runCatching { detailIoRequest { jsAccount.messageUnread(credentials) } }.getOrDefault(CloudMessageCounts())
    }

    suspend fun messages(groupType: Int = 10, cursor: String = ""): CloudMessagePage {
        val credentials = currentCredentials() ?: return CloudMessagePage()
        return runCatching { detailIoRequest { jsAccount.messages(credentials, groupType, cursor) } }
            .getOrDefault(CloudMessagePage())
    }

    /** 发表本集评论；调用方需先确认已登录。返回评论 id（脚本未返回时为空串）。 */
    suspend fun publishOfficialComment(seriesId: String, vid: String, text: String): String {
        if (seriesId.isBlank() || vid.isBlank()) error("剧集信息不完整")
        return detailIoRequest { jsAccount.officialCommentPublish(seriesId, vid, text) }
    }

    /**
     * 焦点弹幕的评论来源：当前集普通评论（正文 + 真实点赞数），按点赞从高到低。
     * 点赞数作为热度值由渲染层换算成 ×N；只取脚本首页，避免多次起 JS Runtime；
     * 失败返回空列表（本集不弹评论焦点）。
     */
    suspend fun loadCommentFocusItems(seriesId: String, vid: String): List<com.hongguotv.core.CommentFocusItem> {
        if (seriesId.isBlank() || vid.isBlank()) return emptyList()
        return runCatching {
            detailIoRequest {
                jsAccount.officialComments(seriesId, vid)
                    .items
                    .sortedByDescending { it.likes }
                    .map { com.hongguotv.core.CommentFocusItem(it.text, it.likes) }
            }
        }.getOrDefault(emptyList())
    }

    /** 剧评翻页：游标原样回传。 */
    fun loadMoreReviews() {
        val current = _state.value.reviews
        val seriesId = _state.value.detail.series?.id ?: return
        if (current.loadingMore || !current.hasMore || current.cursor.isBlank()) return
        val generation = socialGeneration
        _state.update { it.copy(reviews = it.reviews.copy(loadingMore = true)) }
        socialJob = viewModelScope.launch {
            val result = try {
                detailIoRequest { jsAccount.commentList(seriesId, current.cursor, SOCIAL_PAGE_SIZE) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
            if (generation != socialGeneration) return@launch
            if (result == null) {
                _state.update { it.copy(reviews = it.reviews.copy(loadingMore = false)) }
                return@launch
            }
            _state.update { state ->
                val seen = state.reviews.items.mapTo(HashSet()) { it.id }
                val merged = state.reviews.items + result.items.filter { seen.add(it.id) }
                state.copy(
                    reviews = state.reviews.copy(
                        items = merged,
                        cursor = result.cursor,
                        hasMore = result.hasMore && result.items.isNotEmpty(),
                        loadingMore = false,
                    ),
                )
            }
        }
    }

    /** 关注 / 取关作者。未登录时提示先登录。 */
    fun toggleCreatorFollow() {
        val creator = _state.value.creator.creator ?: return
        val credentials = credentialsIfSignedIn()
        if (credentials == null) {
            requireLogin("登录账号后可关注作者。")
            return
        }
        val next = !(creator.following ?: false)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    jsAccount.creatorFollow(creator.id, creator.relativeType.coerceIn(2, 3), next, credentials)
                }.isSuccess
            }
            if (!ok) {
                toast("关注失败，请稍后重试")
                return@launch
            }
            _state.update {
                it.copy(creator = it.creator.copy(creator = it.creator.creator?.copy(following = next)))
            }
            toast(if (next) "已关注 ${creator.name}" else "已取消关注")
        }
    }

    /** 当前登录凭证；未登录返回 null。 */
    private fun credentialsIfSignedIn(): com.hongguotv.core.AccountCredentials? =
        currentCredentials()?.takeIf { it.cookie.contains("sessionid") || it.cookie.contains("passport_csrf_token") }

    /** 切剧 / 离开详情时清掉作者与剧评，避免新剧继承旧剧的社交数据。 */
    fun clearDetailSocial() {
        socialJob?.cancel()
        socialGeneration++
        _state.update { it.copy(creator = CreatorState(), reviews = ReviewState()) }
    }

    // -------------------------------------------------------------- 演员榜

    /**
     * 拉演员榜。[board] 为空表示「当前这页重刷」。
     *
     * 切榜会清空旧列表：剧星榜和星光榜只重合 11 人，留着上一榜的名单会让人以为没切换成功。
     * 首屏 [sessionId] 必须留空——脚本靠它区分「第一段」与「翻页段」，带错了直接重放第一页。
     */
    fun loadActorRank(board: ActorRankBoard? = null) {
        val next = board ?: _state.value.actorRank.board
        val generation = ++actorRankGeneration
        actorRankJob?.cancel()
        _state.update {
            it.copy(
                actorRank = it.actorRank.copy(
                    board = next,
                    // 切榜不清空旧列表：否则会整页掉进 loading（连榜签一起销毁、焦点丢失），
                    // 只能给一条流光带作反馈。旧数据由 generation 守卫拦着，不会被慢返回覆盖。
                    items = it.actorRank.items,
                    nextOffset = 0,
                    sessionId = "",
                    hasMore = true,
                    loading = true,
                    loadingMore = false,
                    error = null,
                ),
            )
        }
        actorRankJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.actorRank(next, 0, "") } }
            if (generation != actorRankGeneration) return@launch
            result.onSuccess { page ->
                _state.update {
                    it.copy(
                        actorRank = it.actorRank.copy(
                            items = page.items,
                            nextOffset = page.nextOffset,
                            sessionId = page.sessionId,
                            hasMore = page.hasMore && page.items.isNotEmpty(),
                            loading = false,
                            error = null,
                        ),
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                _state.update {
                    it.copy(
                        actorRank = it.actorRank.copy(
                            loading = false,
                            error = error.message ?: "演员榜加载失败",
                        ),
                    )
                }
            }
        }
    }

    fun loadMoreActorRank() {
        val current = _state.value.actorRank
        if (current.loading || current.loadingMore || !current.hasMore) return
        val generation = actorRankGeneration
        _state.update { it.copy(actorRank = it.actorRank.copy(loadingMore = true)) }
        actorRankJob = viewModelScope.launch {
            // 游标与会话都原样回传：官方按「已消耗行数 + rank_session」推进。
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.actorRank(current.board, current.nextOffset, current.sessionId) }
            }
            if (generation != actorRankGeneration) return@launch
            result.onSuccess { page ->
                _state.update { state ->
                    if (generation != actorRankGeneration || state.actorRank.board != current.board) {
                        return@update state
                    }
                    // 同一演员在两页交界处可能重复出现，按 actorId 去重后再拼。
                    val seen = state.actorRank.items.mapTo(HashSet()) { it.actor.id }
                    val fresh = page.items.filter { it.actor.id.isNotBlank() && seen.add(it.actor.id) }
                    state.copy(
                        actorRank = state.actorRank.copy(
                            items = state.actorRank.items + fresh,
                            nextOffset = page.nextOffset,
                            sessionId = page.sessionId.ifBlank { current.sessionId },
                            hasMore = page.hasMore && page.items.isNotEmpty(),
                            loadingMore = false,
                        ),
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                _state.update { it.copy(actorRank = it.actorRank.copy(loadingMore = false)) }
                toast(error.message ?: "加载更多失败")
            }
        }
    }

    /** 离开演员榜：取消在途请求。列表保留，再进来秒开（榜单本身几分钟内不会变）。 */
    fun closeActorRank() {
        actorRankGeneration++
        actorRankJob?.cancel()
        actorRankJob = null
    }

    // ---------------------------------------------------------------- 剧场

    fun loadTheater(type: ContentType? = null, reset: Boolean = true, comprehensive: Boolean = false) {
        // 本地索引未就绪时不能静默返回：把 loading 收回 false，等页面重新进入时再发起，
        // 否则默认 loading=true 会一直转圈且再也不重试。
        if (!library.isLoaded) {
            _state.update { it.copy(theater = it.theater.copy(loading = false)) }
            return
        }
        // 剧场接口不下发热度，用户可能不经过首页直接进剧场——这里也确保账本预热跑起来。
        val current = _state.value.theater
        val nextType = type ?: current.type
        val selection = if (reset) emptyMap() else current.selection
        val generation = ++theaterGeneration
        theaterJob?.cancel()
        theaterMoreJob?.cancel()
        theaterMoreJob = null
        // 「找剧」综合口径：type 传 null 给脚本，不按剧种过滤（脚本按 null 处理为全部）。
        val effectiveType: ContentType? = if (comprehensive) null else nextType
        _state.update {
            it.copy(
                theater = it.theater.copy(
                    type = nextType,
                    comprehensive = comprehensive,
                    selection = selection,
                    // 不清空旧列表：一旦清空，整页会切到 LoadingState，
                    // 类型 chip 随之被销毁，遥控器焦点直接掉回顶部导航栏。
                    // 旧海报先顶着，新数据回来后整表替换。
                    items = it.theater.items,
                    loading = reset,
                    loadingMore = false,
                    page = 1,
                    hasMore = true,
                    error = null,
                ),
            )
        }
        theaterMoreFailures = 0
        theaterEmptyPages = 0
        theaterJob = viewModelScope.launch {
            // 「综合」tab 走官方 bookmall 找剧首页流（catalogPage 空分类），与真人剧/漫剧/AI剧
            // 的 landpage 筛选流、选剧 tab 是三套不同接口。之前误用 theater(null)=landpage default，
            // 拉到的不是官方综合首页内容；这里改为独立的 homeComprehensive。
            if (comprehensive) {
                val result = withContext(Dispatchers.IO) { runCatching { repository.homeComprehensive(1) } }
                result.onSuccess { catalog ->
                    if (generation != theaterGeneration) return@onSuccess
                    _state.update {
                        it.copy(theater = it.theater.copy(
                            groups = emptyList(), // 综合流无筛选面板
                            items = catalog.items,
                            hasMore = catalog.hasMore,
                            loading = false,
                            page = 1,
                            error = null,
                        ))
                    }
                    if (catalog.hasMore) loadMoreTheater()
                }.onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException || generation != theaterGeneration) return@onFailure
                    _state.update {
                        it.copy(theater = it.theater.copy(loading = false, error = error.message ?: "综合加载失败"))
                    }
                }
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.theater(1, effectiveType, selection) }
            }
            result.onSuccess { page ->
                if (generation != theaterGeneration) return@onSuccess
                _state.update {
                    it.copy(
                        theater = it.theater.copy(
                            groups = page.filters,
                            items = page.catalog.items,
                            hasMore = page.catalog.hasMore,
                            loading = false,
                            page = 1,
                        ),
                    )
                }
                // 首屏只有一页（服务端单页条数不多），用户稍微滑一下就到底。
                // 这里静默把第二页也取回来，第一屏看完时下一页已经在手里。
                if (page.catalog.hasMore) loadMoreTheater()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != theaterGeneration) return@onFailure
                _state.update {
                    it.copy(theater = it.theater.copy(loading = false, error = error.message ?: "剧场加载失败"))
                }
            }
        }
    }

    // ───────────────────────── 手机筛选页（独立接口 / 独立状态，与剧场首页解耦） ────
    // 筛选页走 landpage 筛选接口（固定真人剧口径），一次拿到 groups + 结果。
    // 剧场首页的综合/真人/漫剧/AI tab 只走 theater/homeComprehensive，互不覆盖。

    /** 进入筛选页拉首屏；已拉过则不重复请求。 */
    fun loadFilterPanel() {
        val s = _state.value.filterPanel
        if (s.loaded || s.loading) return
        val generation = ++filterPanelGeneration
        filterPanelJob?.cancel()
        filterPanelMoreJob?.cancel()
        filterPanelMoreJob = null
        filterPanelMoreFailures = 0
        filterPanelEmptyPages = 0
        _state.update {
            it.copy(filterPanel = it.filterPanel.copy(loading = true, loadingMore = false, page = 1, hasMore = true, error = null))
        }
        filterPanelJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.theater(1, ContentType.SHORT, emptyMap()) } }
            result.onSuccess { page ->
                if (generation != filterPanelGeneration) return@onSuccess
                _state.update {
                    it.copy(filterPanel = it.filterPanel.copy(
                        groups = page.filters, items = page.catalog.items,
                        hasMore = page.catalog.hasMore, loading = false, loaded = true, page = 1, error = null,
                    ))
                }
                if (page.catalog.hasMore) loadMoreFilterPanel()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != filterPanelGeneration) return@onFailure
                _state.update {
                    it.copy(filterPanel = it.filterPanel.copy(loading = false, error = error.message ?: "筛选加载失败"))
                }
            }
        }
    }

    /** 筛选页「查看结果 / 重置」：整份草稿一次应用，独立筛选链只发一次请求。 */
    fun applyFilterPanelFilters(selection: Map<String, String>) {
        val clean = selection.filterValues { it.isNotBlank() }
        val applied = clean.count { it.value.isNotBlank() }
        toast(if (applied > 0) "筛选已应用 · $applied 个条件" else "已清空筛选")
        val generation = ++filterPanelGeneration
        filterPanelJob?.cancel()
        filterPanelMoreJob?.cancel()
        filterPanelMoreJob = null
        filterPanelMoreFailures = 0
        filterPanelEmptyPages = 0
        _state.update {
            it.copy(filterPanel = it.filterPanel.copy(
                selection = clean, loading = true, loadingMore = false, page = 1, hasMore = true, error = null,
            ))
        }
        filterPanelJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.theater(1, ContentType.SHORT, clean) } }
            result.onSuccess { page ->
                if (generation != filterPanelGeneration) return@onSuccess
                _state.update {
                    it.copy(filterPanel = it.filterPanel.copy(
                        groups = page.filters, items = page.catalog.items,
                        hasMore = page.catalog.hasMore, loading = false, loaded = true, page = 1, error = null,
                    ))
                }
                if (page.catalog.hasMore) loadMoreFilterPanel()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != filterPanelGeneration) return@onFailure
                _state.update {
                    it.copy(filterPanel = it.filterPanel.copy(loading = false, error = error.message ?: "筛选失败"))
                }
            }
        }
    }

    fun loadMoreFilterPanel() {
        val s = _state.value.filterPanel
        if (s.loading || s.loadingMore || !s.hasMore) return
        val generation = filterPanelGeneration
        val next = s.page + 1
        _state.update { it.copy(filterPanel = it.filterPanel.copy(loadingMore = true)) }
        filterPanelMoreJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.theater(next, ContentType.SHORT, s.selection).catalog }
            }
            if (generation != filterPanelGeneration) return@launch
            result.onSuccess { page ->
                if (generation != filterPanelGeneration) return@onSuccess
                filterPanelMoreFailures = 0
                val empty = page.items.isEmpty()
                filterPanelEmptyPages = if (empty) filterPanelEmptyPages + 1 else 0
                _state.update { state ->
                    if (generation != filterPanelGeneration || state.filterPanel.selection != s.selection ||
                        state.filterPanel.page != s.page
                    ) state else state.copy(filterPanel = state.filterPanel.copy(
                        items = (state.filterPanel.items + page.items).distinctBy { it.id },
                        hasMore = page.hasMore && filterPanelEmptyPages < 2,
                        loadingMore = false, page = next, error = null,
                    ))
                }
                if (empty && page.hasMore && filterPanelEmptyPages < 2 && generation == filterPanelGeneration) loadMoreFilterPanel()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != filterPanelGeneration) return@onFailure
                filterPanelMoreFailures++
                val giveUp = filterPanelMoreFailures >= MAX_LOAD_MORE_RETRIES
                _state.update { state ->
                    if (generation != filterPanelGeneration || state.filterPanel.selection != s.selection ||
                        state.filterPanel.page != s.page
                    ) state else state.copy(filterPanel = state.filterPanel.copy(
                        loadingMore = false, hasMore = !giveUp,
                        error = if (giveUp) "加载更多失败，稍后重试" else state.filterPanel.error,
                    ))
                }
                if (!giveUp && generation == filterPanelGeneration) {
                    kotlinx.coroutines.delay(1_500)
                    if (generation == filterPanelGeneration) loadMoreFilterPanel()
                }
            }
        }
    }

    fun selectTheaterFilter(group: TheaterFilterGroup, optionId: String) {
        val current = _state.value.theater
        val selection = current.selection.toMutableMap()
        if (optionId.isBlank()) selection.remove(group.type) else selection[group.type] = optionId
        loadTheaterWith(selection)
    }

    /** 一次性清空所有筛选条件，避免逐个条件重置触发多次请求。 */
    fun clearTheaterFilters() {
        if (_state.value.theater.selection.isEmpty()) return
        loadTheaterWith(emptyMap())
    }

    private fun loadTheaterWith(selection: Map<String, String>) {
        val type = _state.value.theater.type
        val effectiveType: ContentType? = if (_state.value.theater.comprehensive) null else type
        val applied = selection.count { it.value.isNotBlank() }
        // 即时反馈：无论结果是否变化，先让用户看到「筛选已应用/已清空」，
        // 否则筛选后面板关闭、列表缓慢替换，观感上像点了没反应。
        toast(if (applied > 0) "筛选已应用 · $applied 个条件" else "已清空筛选")
        val generation = ++theaterGeneration
        theaterJob?.cancel()
        theaterMoreJob?.cancel()
        theaterMoreJob = null
        // 新筛选条件必须从零统计，不能继承旧条件的空页/失败次数。
        theaterMoreFailures = 0
        theaterEmptyPages = 0
        // 保留旧结果：筛选面板展开时整页变成 loading 会闪一下，体验上像「页面被重置」。
        _state.update {
            it.copy(theater = it.theater.copy(selection = selection, loading = true, loadingMore = false, page = 1, hasMore = true))
        }
        theaterJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.theater(1, effectiveType, selection) } }
            result.onSuccess { page ->
                if (generation != theaterGeneration) return@onSuccess
                _state.update {
                    it.copy(
                        theater = it.theater.copy(
                            groups = page.filters,
                            items = page.catalog.items,
                            hasMore = page.catalog.hasMore,
                            loading = false,
                            error = null,
                        ),
                    )
                }
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != theaterGeneration) return@onFailure
                _state.update { it.copy(theater = it.theater.copy(loading = false, error = error.message ?: "筛选失败")) }
            }
        }
    }

    fun loadMoreTheater() {
        val s = _state.value.theater
        if (s.loading || s.loadingMore || !s.hasMore) return
        val generation = theaterGeneration
        val next = s.page + 1
        val effectiveType: ContentType? = if (s.comprehensive) null else s.type
        _state.update { it.copy(theater = it.theater.copy(loadingMore = true)) }
        theaterMoreJob = viewModelScope.launch {
            // 综合 tab 翻页走 bookmall 找剧流；其余 tab 走 landpage 筛选流。
            val result = withContext(Dispatchers.IO) {
                if (s.comprehensive) runCatching { repository.homeComprehensive(next) }
                else runCatching { repository.theater(next, effectiveType, s.selection).catalog }
            }
            if (generation != theaterGeneration) return@launch
            result.onSuccess { page ->
                if (generation != theaterGeneration) return@onSuccess
                theaterMoreFailures = 0
                val empty = page.items.isEmpty()
                theaterEmptyPages = if (empty) theaterEmptyPages + 1 else 0
                _state.update { state ->
                    if (generation != theaterGeneration || state.theater.type != s.type ||
                        state.theater.selection != s.selection || state.theater.page != s.page
                    ) state else state.copy(theater = state.theater.copy(
                    items = (state.theater.items + page.items).distinctBy { item -> item.id },
                        hasMore = page.hasMore && theaterEmptyPages < 2,
                        loadingMore = false, page = next, error = null,
                    ))
                }
                if (empty && page.hasMore && theaterEmptyPages < 2 && generation == theaterGeneration) loadMoreTheater()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != theaterGeneration) return@onFailure
                theaterMoreFailures++
                val giveUp = theaterMoreFailures >= MAX_LOAD_MORE_RETRIES
                _state.update { state ->
                    if (generation != theaterGeneration || state.theater.type != s.type ||
                        state.theater.selection != s.selection || state.theater.page != s.page
                    ) state else state.copy(theater = state.theater.copy(
                        loadingMore = false, hasMore = !giveUp,
                        error = if (giveUp) "加载更多失败，稍后重试" else state.theater.error,
                    ))
                }
                if (!giveUp && generation == theaterGeneration) {
                    kotlinx.coroutines.delay(1_500)
                    if (generation == theaterGeneration) loadMoreTheater()
                }
            }
        }
    }

    /**
     * 剧场下拉刷新：穿透脚本侧 host KV 缓存（catalog:page 的 45s 缓存）与宿主 TtlCache，
     * 重新拉当前 tab 首屏。综合 tab 尤其需要——官方找剧流是推荐流，缓存期内下拉应拿到新一屏。
     */
    fun refreshTheater() {
        if (!library.isLoaded) return
        // 清脚本侧剧目页缓存（综合/三剧种/筛选落地页统一前缀），否则下拉还是旧那批。
        installedJs?.clearScriptCachePrefix("catalog:page:v1:")
        installedJs?.clearScriptCachePrefix("theater:")
        // 清宿主侧综合流 TtlCache（90s）。
        installedContentGateway?.clearComprehensiveCache()
        val s = _state.value.theater
        toast("剧场已刷新")
        loadTheater(type = s.type, reset = true, comprehensive = s.comprehensive)
    }

    // ---------------------------------------------------------------- 榜单

    /**
     * 拉榜单。[board] 是内容类型，[kind] 是榜单口径；两者都不传就「当前这页再刷一遍」。
     *
     * 当前类型不在该榜的覆盖范围内时夹到它的默认类型（臻果/预约都只挂在综合），
     * 否则会出现「标题写着某榜、列表却是别的类型」的空页。
     */
    fun loadRanking(board: RankBoard? = null, kind: RankKind? = null, reset: Boolean = true) {
        if (!library.isLoaded) {
            _state.update { it.copy(ranking = it.ranking.copy(loading = false)) }
            return
        }
        val current = _state.value.ranking
        // 榜单页改成「先选剧种、后选榜类型」：剧种是主维度。
        // 点剧种（kind=null）时若当前榜在该剧种下不存在（如漫剧没有臻果榜），
        // 落到该剧种下第一个真实存在的榜，避免空页。点榜时 board=null，用它自己的剧种。
        val nextBoard = board ?: current.board
        val requestedKind = kind ?: current.kind
        val nextKind = if (requestedKind.supports(nextBoard)) requestedKind
            else RankKind.entries.first { it.supports(nextBoard) }
        val generation = ++rankingGeneration
        rankingJob?.cancel()
        rankingMoreJob?.cancel()
        rankingMoreJob = null
        _state.update {
            it.copy(
                ranking = it.ranking.copy(
                    board = nextBoard,
                    kind = nextKind,
                    // 同剧场：切榜不清空旧列表，否则榜单切换条会随整页 loading 一起被销毁，焦点掉回导航栏。
                    items = it.ranking.items,
                    loading = reset,
                    loadingMore = false,
                    page = 1,
                    hasMore = true,
                    error = null,
                    // 换榜才清副标题（描述属于榜，不随内容类型变）：别等接口回来还挂着上一榜的「基于…排序」。
                    updatedText = if (nextKind != current.kind) "" else it.ranking.updatedText,
                ),
            )
        }
        // 切榜要取消上一榜的请求，否则慢返回的旧榜会覆盖新榜。
        rankingMoreFailures = 0
        rankingEmptyPages = 0
        rankingJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.ranking(nextBoard, 1, nextKind) } }
            result.onSuccess { page ->
                if (generation != rankingGeneration) return@onSuccess
                _state.update {
                    it.copy(
                        ranking = it.ranking.copy(
                            items = page.items,
                            loading = false,
                            hasMore = page.hasMore,
                            page = 1,
                            heat = page.ranking?.positions?.mapValues { entry -> entry.value.heat }.orEmpty(),
                            updatedText = page.ranking?.updatedText.orEmpty(),
                        ),
                    )
                }
                // 不再首屏后立刻补页：补页会走脚本「游标重建」，第 2 页实际要重放第 1 页，
                // 一进榜单页就是 3～4 次串行网络请求。改为真正滑到底时由列表滚动监听触发。
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != rankingGeneration) return@onFailure
                _state.update {
                    it.copy(ranking = it.ranking.copy(loading = false, error = error.message ?: "榜单加载失败"))
                }
            }
        }
    }

    fun loadMoreRanking() {
        val s = _state.value.ranking
        if (s.loading || s.loadingMore || !s.hasMore) return
        val generation = rankingGeneration
        val next = s.page + 1
        _state.update { it.copy(ranking = it.ranking.copy(loadingMore = true)) }
        rankingMoreJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.ranking(s.board, next, s.kind) }
            }
            if (generation != rankingGeneration) return@launch
            result.onSuccess { page ->
                if (generation != rankingGeneration) return@onSuccess
                rankingMoreFailures = 0
                val empty = page.items.isEmpty()
                rankingEmptyPages = if (empty) rankingEmptyPages + 1 else 0
                _state.update { state ->
                    if (generation != rankingGeneration || state.ranking.board != s.board ||
                        state.ranking.kind != s.kind || state.ranking.page != s.page
                    ) {
                        state
                    } else state.copy(ranking = state.ranking.copy(
                        items = (state.ranking.items + page.items).distinctBy { item -> item.id },
                        hasMore = page.hasMore && rankingEmptyPages < 2,
                        loadingMore = false, page = next, error = null,
                    ))
                }
                if (empty && page.hasMore && rankingEmptyPages < 2 && generation == rankingGeneration) loadMoreRanking()
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException || generation != rankingGeneration) return@onFailure
                rankingMoreFailures++
                val giveUp = rankingMoreFailures >= MAX_LOAD_MORE_RETRIES
                _state.update { state ->
                    if (generation != rankingGeneration || state.ranking.board != s.board ||
                        state.ranking.kind != s.kind || state.ranking.page != s.page
                    ) {
                        state
                    } else state.copy(ranking = state.ranking.copy(
                        loadingMore = false, hasMore = !giveUp,
                        error = if (giveUp) "加载更多失败，稍后重试" else state.ranking.error,
                    ))
                }
                if (!giveUp && generation == rankingGeneration) {
                    kotlinx.coroutines.delay(1_500)
                    if (generation == rankingGeneration) loadMoreRanking()
                }
            }
        }
    }

    // ---------------------------------------------------------------- 投播

    private var castServer: PhoneInputServer? = null
    private var castJob: Job? = null
    private var castRevision = 0

    /** 固定端口方便老用户手动输地址；被占用时退回系统分配，功能优先于「好记」。 */
    private val castPort = 3309

    private fun castForm() = PhoneForm(
        heading = "投播到电视",
        description = "把红果短剧或抖音的分享文案整段粘贴进来，电视会自动识别剧名与集数。",
        fields = listOf(
            PhoneField(
                key = "share",
                label = "分享文案 / 链接",
                hint = "长按输入框选择「粘贴」，支持整段分享文案……",
                maxLength = 10000,
                required = true,
                multiline = true,
            ),
        ),
        submitLabel = "发送到电视",
        doneMessage = "已发送到电视",
        doneHint = "电视正在识别，匹配成功会自动开始播放。可以返回继续发送下一条。",
        invalidMessage = "请粘贴 1—10000 字的分享内容",
    )

    /** 局域网 IPv4：只接受 Wi-Fi / 网线，移动数据下的地址手机根本连不到。 */
    private fun castLocalAddress(): String? {
        val manager = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = manager.activeNetwork ?: return null
        val caps = manager.getNetworkCapabilities(network) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return null
        }
        return runCatching {
            manager.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    /** 打开投播页即开启通道；页面关闭时由 stopCastServer 释放端口。 */
    fun startCastServer() {
        if (castServer != null) return
        _state.update {
            it.copy(cast = it.cast.copy(phase = CastPhase.STARTING, message = "正在开启投播通道…", detail = null))
        }
        val address = castLocalAddress()
        if (address == null) {
            _state.update {
                it.copy(
                    cast = it.cast.copy(
                        phase = CastPhase.FAILED,
                        url = "",
                        port = 0,
                        message = "没有可用的局域网地址",
                        detail = "请让电视连上 Wi-Fi 或网线，再重新打开投播。",
                    ),
                )
            }
            return
        }
        fun open(fixedPort: Int): PhoneInputServer {
            lateinit var session: PhoneInputServer
            session = PhoneInputServer(
                address = address,
                form = castForm(),
                onSubmit = { values ->
                    viewModelScope.launch(Dispatchers.Main) {
                        if (castServer === session) acceptCastShare(values["share"].orEmpty())
                    }
                },
                ttlMillis = 0,
                fixedPort = fixedPort,
                tokenRequired = false,
                singleUse = false,
            )
            return session
        }
        val server = runCatching { open(castPort) }
            .recoverCatching { problem -> if (problem is java.net.BindException) open(0) else throw problem }
            .getOrElse { problem ->
                _state.update {
                    it.copy(
                        cast = it.cast.copy(
                            phase = CastPhase.FAILED,
                            url = "",
                            port = 0,
                            message = "投播通道启动失败",
                            detail = problem.message ?: "请检查网络设置后重试。",
                        ),
                    )
                }
                return
            }
        castServer = server
        val port = server.url.substringAfterLast(':').substringBefore('/').toIntOrNull() ?: 0
        _state.update {
            it.copy(
                cast = it.cast.copy(
                    phase = CastPhase.READY,
                    url = server.url,
                    port = port,
                    message = "投播通道已开启",
                    detail = "手机与电视连同一个 Wi-Fi，扫码后粘贴分享文案",
                    candidates = emptyList(),
                ),
            )
        }
    }

    fun stopCastServer() {
        castRevision++
        castJob?.cancel()
        castJob = null
        castServer?.close()
        castServer = null
        // 保留尚未消费的跳转请求：页面销毁与「打开详情」可能发生在同一帧。
        _state.update { it.copy(cast = CastState(open = it.cast.open)) }
    }

    fun restartCastServer() {
        stopCastServer()
        startCastServer()
    }

    fun dismissCastCandidates() {
        _state.update {
            it.copy(
                cast = it.cast.copy(
                    candidates = emptyList(),
                    message = if (it.cast.running) "投播通道已开启" else it.cast.message,
                    detail = if (it.cast.running) "可以继续扫码投下一条。" else it.cast.detail,
                ),
            )
        }
    }

    fun consumeCastOpen() {
        _state.update { it.copy(cast = it.cast.copy(open = null)) }
    }

    fun pickCastCandidate(series: Series) {
        _state.update {
            it.copy(
                cast = it.cast.copy(
                    candidates = emptyList(),
                    message = "正在打开《${series.title}》…",
                    detail = "已按你的选择进入剧集。",
                    open = CastOpen(series),
                ),
            )
        }
        openDetail(series)
    }

    private class CastResolution(
        val direct: Detail? = null,
        val directEpisodeId: String? = null,
        val exact: Series? = null,
        val candidates: List<Series> = emptyList(),
        val titles: List<String> = emptyList(),
        val failures: List<String> = emptyList(),
    )

    /**
     * 手机发来的内容在这里变成「哪部剧、第几集」。
     * 红果链接能直接拿到剧目/分集 ID，走精确路径；抖音只能先识别短剧名，再走搜索，
     * 命中多部时交回界面让用户选，绝不按近似标题直接开播。
     */
    private fun resolveCast(shares: List<PushShareItem>): CastResolution {
        val candidates = mutableListOf<Series>()
        val failures = mutableListOf<String>()
        val verified = mutableListOf<String>()
        var directDetail: Detail? = null
        var directEpisodeId: String? = null

        shares.take(4).forEach { share ->
            var resolved = false
            var searchTitle = share.title
            when (share.source) {
                "抖音" -> if (share.url.isNotBlank()) {
                    runCatching { DouyinShareResolver.resolve(share.url) }
                        .onSuccess { info ->
                            searchTitle = info.title
                            if (info.title.isNotBlank()) verified += info.title
                        }
                        .onFailure { problem ->
                            failures += "抖音链接识别失败：" + (problem.message ?: "未知错误")
                            // 「某某的作品」是作者标签，不是剧名，拿去搜索会误播。
                            if (searchTitle.contains("的作品") || searchTitle == "作品") searchTitle = ""
                        }
                }
                "抖音短剧" -> if (share.url.isNotBlank()) {
                    runCatching {
                        val playletId = Regex("/share/playlet/detail/(\\d{8,25})")
                            .find(URI(share.url).path.orEmpty())?.groupValues?.getOrNull(1)
                            ?: throw java.io.IOException("抖音短剧地址里没有 playlet_id")
                        DouyinPlayletResolver.resolveTitle(playletId)
                    }.onSuccess { title ->
                        searchTitle = title
                        if (title.isNotBlank()) verified += title
                    }.onFailure { failures += "抖音短剧识别失败：" + (it.message ?: "未知错误") }
                }
                else -> if (share.title.isNotBlank()) verified += share.title
            }
            if (share.source == "红果" && share.url.isNotBlank()) {
                runCatching {
                    val ids = RedShareResolver.resolve(share.url)
                    val seriesId = ids.seriesId
                    if (seriesId.isNullOrBlank()) return@runCatching
                    val detail = repository.detail(seriesId)
                    val index = ids.videoId?.let { detail.episodes.indexOf(it) } ?: -1
                    if (ids.videoId.isNullOrBlank() || index >= 0) {
                        if (directDetail == null) {
                            directDetail = detail
                            directEpisodeId = ids.videoId
                        }
                        resolved = true
                    } else {
                        failures += "红果链接已解析剧目，但分集 ID 不在该剧中"
                    }
                }.onFailure { failures += "红果链接解析失败：" + (it.message ?: "未知错误") }
            }
            if (!resolved) {
                val queries = if (share.source == "抖音" && searchTitle == share.title) {
                    share.titleCandidates.ifEmpty { listOf(searchTitle) }
                } else {
                    listOf(searchTitle)
                }
                queries.filter { it.isNotBlank() }.distinct().forEach { query ->
                    runCatching { repository.searchCombined(query, 1).items.take(12) }
                        .onSuccess { items ->
                            items.forEach { series ->
                                if (candidates.none { it.id == series.id }) candidates += series
                            }
                        }
                        .onFailure { failures += "${share.source}《$query》搜索失败：" + (it.message ?: "") }
                }
            }
        }

        val titles = verified.ifEmpty {
            shares.flatMap { it.titleCandidates.ifEmpty { listOf(it.title) } }
                .filter { it.isNotBlank() }
                .distinct()
        }
        val ranked = candidates.distinctBy { it.id }
            .sortedByDescending { pushTitleScore(it.title, titles) }
            .take(12)
        val exact = ranked.firstOrNull { pushTitleScore(it.title, titles) >= 1000 }
        val unique = exact != null && ranked.size == 1 && shares.size == 1
        return CastResolution(
            direct = directDetail,
            directEpisodeId = directEpisodeId,
            exact = exact.takeIf { unique },
            candidates = if (unique) emptyList() else ranked,
            titles = titles,
            failures = failures,
        )
    }

    private fun acceptCastShare(raw: String) {
        val shares = PushShareParser.parse(raw)
        if (shares.isEmpty()) {
            _state.update {
                it.copy(
                    cast = it.cast.copy(
                        phase = CastPhase.READY,
                        message = "没有识别到分享内容",
                        detail = "请粘贴红果或抖音的完整分享文案（要带链接）。",
                    ),
                )
            }
            return
        }
        val revision = ++castRevision
        castJob?.cancel()
        _state.update {
            it.copy(
                cast = it.cast.copy(
                    phase = CastPhase.RECEIVING,
                    received = it.cast.received + shares.size,
                    message = "收到 ${shares.size} 条分享",
                    detail = "正在识别来源并匹配剧集…",
                    candidates = emptyList(),
                ),
            )
        }
        castJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { resolveCast(shares) } }
            if (revision != castRevision) return@launch
            val resolved = result.getOrNull()
            if (resolved == null) {
                _state.update {
                    it.copy(
                        cast = it.cast.copy(
                            phase = CastPhase.FAILED,
                            message = "识别失败",
                            detail = result.exceptionOrNull()?.message ?: "请重试或换一条分享文案。",
                        ),
                    )
                }
                return@launch
            }
            val direct = resolved.direct
            val exact = resolved.exact
            when {
                direct != null -> {
                    val episodeLabel = resolved.directEpisodeId
                        ?.let { id -> direct.episodes.indexOf(id).takeIf { it >= 0 }?.let { "第 ${it + 1} 集" } }
                        .orEmpty()
                    prepareDetailForCast(direct, resolved.directEpisodeId)
                    _state.update {
                        it.copy(
                            cast = it.cast.copy(
                                phase = CastPhase.READY,
                                message = "已找到《${direct.series.title}》",
                                detail = if (episodeLabel.isBlank()) "正在从第 1 集开始播放…" else "已定位 $episodeLabel，正在播放…",
                                lastTitle = direct.series.title,
                                candidates = emptyList(),
                                open = CastOpen(direct.series, resolved.directEpisodeId, episodeLabel),
                            ),
                        )
                    }
                }
                exact != null -> {
                    openDetail(exact)
                    _state.update {
                        it.copy(
                            cast = it.cast.copy(
                                phase = CastPhase.READY,
                                message = "已匹配《${exact.title}》",
                                detail = "正在打开剧集…",
                                lastTitle = exact.title,
                                candidates = emptyList(),
                                open = CastOpen(exact),
                            ),
                        )
                    }
                }
                resolved.candidates.isNotEmpty() -> {
                    _state.update {
                        it.copy(
                            cast = it.cast.copy(
                                phase = CastPhase.READY,
                                message = "找到 ${resolved.candidates.size} 部可能匹配的剧集",
                                detail = "请在弹窗里选一部，避免误播。",
                                candidates = resolved.candidates,
                                lastTitle = resolved.titles.firstOrNull().orEmpty(),
                            ),
                        )
                    }
                }
                else -> {
                    _state.update {
                        it.copy(
                            cast = it.cast.copy(
                                phase = CastPhase.FAILED,
                                message = "没有找到匹配剧集",
                                detail = resolved.failures.take(2).joinToString("；")
                                    .ifBlank { "为避免误播，未开始播放。可以换一条更完整的分享文案再试。" },
                            ),
                        )
                    }
                }
            }
        }
    }

    /** 投播直连时详情已经在手，先填好状态再跳转，省一次网络往返。 */
    private fun prepareDetailForCast(detail: Detail, episodeId: String?) {
        val index = episodeId?.let { detail.episodes.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        _state.update {
            it.copy(
                detail = DetailState(
                    loading = false,
                    series = detail.series,
                    detail = detail,
                    favorite = library.favorite(detail.series.id),
                    resumeIndex = index,
                    resumePosition = 0L,
                    episodeProgress = library.episodeProgress(detail.series.id),
                    reserved = isReserved(detail.series.id),
                    reserveId = detail.series.id.substringAfterLast(':'),
                ),
            )
        }
        viewModelScope.launch {
            val seasons = withContext(Dispatchers.IO) {
                runCatching { repository.seasons(detail.series.id) }.getOrDefault(emptyList())
            }
            _state.update {
                if (it.detail.detail === detail) it.copy(detail = it.detail.copy(seasons = seasons)) else it
            }
        }
    }

    // ---------------------------------------------------------------- 手机端「识别」

    private val _identify = MutableStateFlow(IdentifyState())
    val identify = _identify.asStateFlow()
    private var identifyJob: Job? = null
    private var identifyRevision = 0

    /** 进入「识别」页时重置上一轮结果，避免残留候选或打开请求。 */
    fun resetIdentify() {
        identifyRevision++
        identifyJob?.cancel()
        identifyJob = null
        _identify.value = IdentifyState()
    }

    /**
     * 手机端「识别」：复用 TV 投播的分享文案解析与匹配（[resolveCast]），
     * 区别只是输入来自应用内输入框而不是扫码后的网页表单。
     */
    fun identifyShareText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) {
            _identify.value = IdentifyState(
                error = true,
                message = "请先粘贴分享文案或链接",
                detail = "支持红果短剧、抖音短剧的整段分享文案。",
            )
            return
        }
        val shares = PushShareParser.parse(text)
        if (shares.isEmpty()) {
            _identify.value = IdentifyState(
                error = true,
                message = "没有识别到分享内容",
                detail = "请粘贴红果或抖音的完整分享文案（要带链接）。",
            )
            return
        }
        val revision = ++identifyRevision
        identifyJob?.cancel()
        _identify.value = IdentifyState(
            busy = true,
            message = "正在识别…",
            detail = "正在解析来源并匹配剧集…",
        )
        identifyJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { resolveCast(shares) } }
            if (revision != identifyRevision) return@launch
            val resolved = result.getOrNull()
            if (resolved == null) {
                _identify.value = IdentifyState(
                    error = true,
                    message = "识别失败",
                    detail = result.exceptionOrNull()?.message ?: "请重试或换一条分享文案。",
                )
                return@launch
            }
            val direct = resolved.direct
            val exact = resolved.exact
            when {
                direct != null -> {
                    val episodeLabel = resolved.directEpisodeId
                        ?.let { id -> direct.episodes.indexOf(id).takeIf { it >= 0 }?.let { "第 ${it + 1} 集" } }
                        .orEmpty()
                    prepareDetailForCast(direct, resolved.directEpisodeId)
                    _identify.value = IdentifyState(
                        message = "已找到《${direct.series.title}》",
                        detail = if (episodeLabel.isBlank()) "正在打开剧集…" else "已定位 $episodeLabel，正在打开剧集…",
                        lastTitle = direct.series.title,
                        open = IdentifyOpen(direct.series, resolved.directEpisodeId, episodeLabel),
                    )
                }
                exact != null -> {
                    openDetail(exact)
                    _identify.value = IdentifyState(
                        message = "已匹配《${exact.title}》",
                        detail = "正在打开剧集…",
                        lastTitle = exact.title,
                        open = IdentifyOpen(exact),
                    )
                }
                resolved.candidates.isNotEmpty() -> {
                    _identify.value = IdentifyState(
                        message = "找到 ${resolved.candidates.size} 部可能匹配的剧集",
                        detail = "请选择一部，避免误播。",
                        candidates = resolved.candidates,
                        lastTitle = resolved.titles.firstOrNull().orEmpty(),
                    )
                }
                else -> {
                    _identify.value = IdentifyState(
                        error = true,
                        message = "没有找到匹配剧集",
                        detail = resolved.failures.take(2).joinToString("；")
                            .ifBlank { "为避免误播，未自动打开。可以换一条更完整的分享文案再试。" },
                    )
                }
            }
        }
    }

    fun pickIdentifyCandidate(series: Series) {
        openDetail(series)
        _identify.update {
            it.copy(
                candidates = emptyList(),
                error = false,
                message = "正在打开《${series.title}》…",
                detail = "已按你的选择进入剧集。",
                open = IdentifyOpen(series),
            )
        }
    }

    fun consumeIdentifyOpen() {
        _identify.update { it.copy(open = null) }
    }

    // ---------------------------------------------------------------- 搜索

    fun openSearch() {
        // 每次进入搜索都从干净状态开始：上次的关键词、结果、提交态都不该留到下一次。
        // 只保留「大家在搜」缓存和本地搜索历史，避免重复请求。
        val hot = _state.value.search.hot
        _state.update {
            it.copy(
                search = SearchState(
                    history = library.searches(),
                    hot = hot,
                    hotLoading = hot.isEmpty(),
                ),
            )
        }
        if (hot.isEmpty()) loadHot()
    }

    fun updateQuery(value: String) {
        // 改词即退出「已提交」态：重新显示联想词 / 历史，而不是继续挂着上一轮结果。
        _state.update { it.copy(search = it.search.copy(query = value, error = null, submitted = false)) }
        suggestJob?.cancel()
        if (value.isBlank()) {
            _state.update { it.copy(search = it.search.copy(suggestions = emptyList())) }
            return
        }
        suggestJob = viewModelScope.launch {
            // 150ms 足够滤掉连打，又不会让联想显得迟钝；真正的去重由脚本门面的 TTL 缓存兜住，
            // 同一个前缀在 5 分钟内不会再发第二次请求。
            delay(150)
            val words = withContext(Dispatchers.IO) { runCatching { repository.suggest(value.trim()) }.getOrDefault(emptyList()) }
            if (_state.value.search.query == value) {
                _state.update { it.copy(search = it.search.copy(suggestions = words.take(8))) }
            }
        }
    }

    fun submitSearch(query: String = _state.value.search.query, type: ContentType? = _state.value.search.type) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        library.rememberSearch(clean, type ?: ContentType.SHORT)
        _state.update {
            it.copy(
                search = it.search.copy(
                    query = clean,
                    type = type,
                    submitted = true,
                    searching = true,
                    keyboardVisible = false,
                    results = emptyList(),
                    page = 1,
                    hasMore = true,
                    error = null,
                    suggestions = emptyList(),
                    history = library.searches(),
                ),
            )
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (type == null) repository.searchCombined(clean, 1) else repository.search(clean, 1, type)
                }
            }
            result.onSuccess { page ->
                _state.update {
                    it.copy(search = it.search.copy(results = page.items, hasMore = page.hasMore, searching = false))
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(search = it.search.copy(searching = false, error = error.message ?: "搜索失败，请重试"))
                }
            }
        }
    }

    fun loadMoreSearch() {
        val s = _state.value.search
        if (s.searching || !s.hasMore || s.results.isEmpty()) return
        _state.update { it.copy(search = it.search.copy(searching = true)) }
        viewModelScope.launch {
            val next = s.page + 1
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (s.type == null) repository.searchCombined(s.query, next) else repository.search(s.query, next, s.type)
                }
            }
            result.onSuccess { page ->
                _state.update {
                    it.copy(
                        search = it.search.copy(
                            results = (it.search.results + page.items).distinctBy { item -> item.id },
                            hasMore = page.hasMore,
                            searching = false,
                            page = next,
                        ),
                    )
                }
            }.onFailure {
                _state.update { it.copy(search = it.search.copy(searching = false, hasMore = false)) }
            }
        }
    }

    fun setSearchType(type: ContentType?) {
        _state.update { it.copy(search = it.search.copy(type = type)) }
        if (_state.value.search.query.isNotBlank()) submitSearch(_state.value.search.query, type)
    }

    fun toggleKeyboard() {
        _state.update { it.copy(search = it.search.copy(keyboardVisible = !it.search.keyboardVisible)) }
    }

    fun clearSearch() {
        _state.update { it.copy(search = SearchState(history = library.searches(), hot = it.search.hot, hotLoading = false)) }
    }

    fun clearSearchHistory() {
        library.clearSearches()
        _state.update { it.copy(search = it.search.copy(history = emptyList())) }
        toast("搜索历史已清空")
    }

    fun removeSearchHistory(query: String) {
        library.removeSearch(query)
        _state.update { it.copy(search = it.search.copy(history = library.searches())) }
    }

    fun loadHot() {
        viewModelScope.launch {
            val hot = withContext(Dispatchers.IO) {
                runCatching {
                    // 短剧榜与漫剧榜并行，进搜索页时「大家在搜」不再等两轮榜单。
                    val (real, comic) = coroutineScope {
                        val realJob = async { runCatching { repository.ranking(RankBoard.REAL, 1) }.getOrNull() }
                        val comicJob = async { runCatching { repository.ranking(RankBoard.COMIC, 1) }.getOrNull() }
                        realJob.await() to comicJob.await()
                    }
                    val mixed = mutableListOf<Series>()
                    repeat(maxOf(real?.items?.size ?: 0, comic?.items?.size ?: 0)) { index ->
                        // 不再强塞 badge="短剧"/"漫剧"：那会让无数字热度的剧在海报第二行
                        // 冒出一枚暗角标，和剧场口径不一致。剧种改由 contentType 数字解析，
                        // 在左上角用 category chip 显示；集数由 Series.fromJson 从榜单字段补齐。
                        real?.items?.getOrNull(index)?.let { mixed += it }
                        comic?.items?.getOrNull(index)?.let { mixed += it }
                    }
                    mixed.distinctBy { it.id }
                }.getOrDefault(emptyList())
            }
            _state.update { it.copy(search = it.search.copy(hot = hot, hotLoading = false)) }
        }
    }

    // ---------------------------------------------------------------- 设置

    // ---- 顶栏布局：次序 / 显隐 / 直达 ----

    private fun commitNavLayout(next: com.hongguotv.nativeapp.ui.nav.NavLayout) {
        _navLayout.value = next
        navLayoutStore.save(next)
    }

    /** 把某个 key 在次序里上移（-1）或下移（+1）。 */
    fun moveNavKey(key: String, delta: Int) {
        val layout = _navLayout.value
        val keys = layout.orderedKeys().toMutableList()
        val from = keys.indexOf(key)
        val to = from + delta
        if (from < 0 || to < 0 || to >= keys.size) return
        java.util.Collections.swap(keys, from, to)
        commitNavLayout(layout.copy(order = keys))
    }

    /** 切换内置项显隐。首页与设置是防呆项，永不隐藏。 */
    fun setNavHidden(key: String, hidden: Boolean) {
        if (key in com.hongguotv.nativeapp.ui.nav.NavLayout.LOCKED_KEYS) {
            toast("首页与设置不能隐藏")
            return
        }
        val layout = _navLayout.value
        val next = layout.hidden.toMutableSet().apply { if (hidden) add(key) else remove(key) }
        commitNavLayout(layout.copy(hidden = next))
    }

    /** 新增直达项，返回新 id 供回焦；失败（达到上限或包名重复）返回 null。 */
    fun addShortcut(label: String, packageName: String): String? {
        val layout = _navLayout.value
        val pkg = packageName.trim()
        if (pkg.isBlank()) return null
        if (layout.shortcuts.size >= com.hongguotv.nativeapp.ui.nav.NavLayout.MAX_SHORTCUTS) {
            toast("直达最多 ${com.hongguotv.nativeapp.ui.nav.NavLayout.MAX_SHORTCUTS} 个")
            return null
        }
        if (layout.shortcuts.any { it.packageName.equals(pkg, ignoreCase = true) }) {
            toast("这个应用已经在直达里了")
            return null
        }
        val item = com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut(
            id = "s" + System.currentTimeMillis().toString(36),
            label = label.trim().ifBlank { pkg.substringAfterLast('.') },
            packageName = pkg,
        )
        commitNavLayout(layout.copy(
            shortcuts = layout.shortcuts + item,
            order = layout.order + item.key,
        ))
        toast("已添加直达 · ${item.label}")
        return item.id
    }

    fun removeShortcut(id: String) {
        val layout = _navLayout.value
        val key = "shortcut:$id"
        commitNavLayout(layout.copy(
            shortcuts = layout.shortcuts.filterNot { it.id == id },
            order = layout.order.filterNot { it == key },
            hidden = layout.hidden - key,
        ))
        toast("已移除直达")
    }

    fun setShortcutEnabled(id: String, enabled: Boolean) {
        val layout = _navLayout.value
        commitNavLayout(layout.copy(
            shortcuts = layout.shortcuts.map { if (it.id == id) it.copy(enabled = enabled) else it },
        ))
    }

    fun renameShortcut(id: String, label: String) {
        val layout = _navLayout.value
        commitNavLayout(layout.copy(
            shortcuts = layout.shortcuts.map { if (it.id == id) it.copy(label = label.trim().ifBlank { it.label }) else it },
        ))
    }

    /** 设备上可启动的应用（label → 包名），供「导航直达」选择面板展示。 */
    fun launchableApps(): List<Pair<String, String>> {
        val ctx = getApplication<Application>()
        val pm = ctx.packageManager
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<Pair<String, String>>()
        // 同时收集桌面与电视两类启动入口，避免只声明 LEANBACK 的应用被漏掉。
        listOf(
            android.content.Intent.CATEGORY_LAUNCHER,
            android.content.Intent.CATEGORY_LEANBACK_LAUNCHER,
        ).forEach { category ->
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(category)
            pm.queryIntentActivities(intent, 0).forEach { info ->
                val pkg = info.activityInfo.packageName
                if (pkg == ctx.packageName || pkg in seen) return@forEach
                val label = runCatching { info.loadLabel(pm).toString().trim() }.getOrNull().takeUnless { it.isNullOrBlank() } ?: return@forEach
                seen += pkg
                result += label to pkg
            }
        }
        return result.sortedBy { it.first }
    }

    /** 启动直达应用；未安装时给出提示，当前页面保持不变。 */
    fun launchShortcut(packageName: String, label: String) {
        val ctx = getApplication<Application>()
        val pm = ctx.packageManager
        val launch = pm.getLaunchIntentForPackage(packageName)
            ?: run {
                // 只声明电视入口的应用拿不到默认启动 Intent，显式取其 LEANBACK 入口。
                val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .setPackage(packageName)
                pm.queryIntentActivities(intent, 0).firstOrNull()?.let { info ->
                    android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .setClassName(info.activityInfo.packageName, info.activityInfo.name)
                }
            }
        if (launch == null) {
            toast("未安装 $label")
            return
        }
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(launch) }.onFailure { toast("无法打开 $label") }
    }

    fun settingsSnapshot(): SettingsSnapshot = SettingsSnapshot(
        quality = library.maxQuality,
        speed = library.playbackSpeed,
        autoNext = library.autoNext,
        autoSeason = library.autoSeason,
        danmaku = library.danmaku,
        showClock = library.showClock,
        frameMode = library.frameMode.name,
        screenRotation = library.screenRotation.name,
        rotationScope = library.rotationScope.name,
        danmakuOpacity = library.danmakuOpacity,
        danmakuFont = library.danmakuFont,
        danmakuSpeed = library.danmakuSpeed,
        danmakuRows = library.danmakuRows,
        danmakuMergeRepeat = library.danmakuMergeRepeat,
        danmakuShowN = library.danmakuShowN,
        danmakuFocus = library.danmakuFocus,
        danmakuWindowSec = library.danmakuWindowSec,
        danmakuFocusThreshold = library.danmakuFocusThreshold,
        danmakuHoldSteps = library.danmakuHoldSteps,
        danmakuCommentFocus = library.danmakuCommentFocus,
        danmakuFocusScale = library.danmakuFocusScale,
        danmakuFocusSlots = library.danmakuFocusSlots,
        danmakuFocusPosition = library.danmakuFocusPosition,
        danmakuFocusFontColor = library.danmakuFocusFontColor,
        danmakuFocusBg = library.danmakuFocusBg,
        danmakuFocusBgAlpha = library.danmakuFocusBgAlpha,
        controlFollowRotation = library.controlFollowRotation,
        danmakuColor = extras.danmakuColorMode,
        blockedWords = extras.blockedWords.sorted(),
        startupTarget = extras.startupTarget,
        autoPictureInPicture = extras.autoPictureInPicture,
        backgroundPlayback = extras.backgroundPlayback,
        portraitHideStatusBar = extras.portraitHideStatusBar,
        longPressSpeed = extras.longPressSpeed,
        playerGestures = extras.playerGestures,
        tapGestures = extras.tapGestures,
        autoDowngradeNonAligned = library.autoDowngradeNonAligned,
        seekStepSeconds = extras.seekStepSeconds,
        uiScale = library.uiScale,
        posterColumns = extras.posterColumns,
        heroSource = extras.heroSource,
        videoInfoMode = library.videoInfoMode,
        showNetworkSpeed = library.showNetworkSpeed,
        persistentProgress = library.persistentProgress,
        showScreenBack = library.showScreenBack,
        remoteUp = extras.remoteUpAction,
        remoteDown = extras.remoteDownAction,
        remoteMenu = extras.remoteMenuAction,
        homeIndicatorAction = extras.homeIndicatorAction,
        dnsProvider = DnsSettings.provider().key,
        dnsCustom = DnsSettings.customText(),
        jsConcurrency = JsConcurrencySettings.get().key,
    )

    fun setQuality(value: Int) {
        library.maxQuality = value
        toast("清晰度 · ${PlaybackQuality.label(value)}")
    }

    fun setSpeed(value: Float) {
        library.playbackSpeed = PlaybackSpeed.normalize(value)
        toast("默认倍速 · ${PlaybackSpeed.label(library.playbackSpeed)}")
    }

    /** 倍速滑块拖动时的静默实时预览：只落盘，不弹 toast，避免逐档刷屏。 */
    fun previewSpeed(value: Float) {
        library.playbackSpeed = PlaybackSpeed.normalize(value)
    }

    /** 倍速滑块关闭时刷新设置页快照 + 弹一次确认 toast。 */
    fun commitSpeed() {
        _state.update { it.copy(settingsRevision = it.settingsRevision + 1) }
        toast("默认倍速 · ${PlaybackSpeed.label(library.playbackSpeed)}")
    }

    /**
     * 数值滑块（不透明度/字号/时间窗等）关闭时统一刷新设置页快照。
     * 逐档预览走各 setter 的 silent=true，只落盘不刷 toast；关闭时刷新一次，
     * 让 SettingRow 右侧数值显示更新为最新档位（滑块内部已实时显示 format，无需逐档重组）。
     */
    fun commitSliderSetting() {
        touchSettings()
    }

    fun setAutoNext(value: Boolean) {
        library.autoNext = value
        toast(if (value) "自动连播已开启" else "自动连播已关闭")
    }

    fun setAutoSeason(value: Boolean) {
        library.autoSeason = value
        toast(if (value) "跨季连播已开启" else "跨季连播已关闭")
    }

    fun setDanmaku(value: Boolean) {
        library.danmaku = value
        toast(if (value) "弹幕已开启" else "弹幕已关闭")
    }

    fun setDanmakuMergeRepeat(value: Boolean) {
        library.danmakuMergeRepeat = value
        touchSettings()
        toast(if (value) "合并弹幕已开启" else "合并弹幕已关闭")
    }

    fun setDanmakuShowN(value: Boolean) {
        library.danmakuShowN = value
        touchSettings()
        toast(if (value) "滚动弹幕 ×N 已开启" else "滚动弹幕 ×N 已关闭，焦点仍显示条数")
    }

    fun setDanmakuFocus(value: Boolean) {
        library.danmakuFocus = value
        touchSettings()
        toast(if (value) "焦点弹幕已开启" else "焦点弹幕已关闭")
    }

    /** [silent] 用于滑块逐档预览：只落盘不弹 toast，关闭滑块时由 [commitSliderSetting] 统一刷新。 */
    fun setDanmakuWindowSec(value: Int, silent: Boolean = false) {
        library.danmakuWindowSec = value
        if (!silent) {
            touchSettings()
            toast("统计时间窗 · ${value} 秒")
        }
    }

    fun setDanmakuFocusThreshold(value: Int, silent: Boolean = false) {
        library.danmakuFocusThreshold = value
        if (!silent) {
            touchSettings()
            toast("焦点触发 · ${DanmakuPrefs.focusThresholdLabel(value)}")
        }
    }

    fun setDanmakuHoldSteps(value: Int, silent: Boolean = false) {
        library.danmakuHoldSteps = value
        if (!silent) {
            touchSettings()
            toast("定格时长 · ${DanmakuPrefs.holdLabel(value)}")
        }
    }

    fun setDanmakuCommentFocus(value: Boolean) {
        library.danmakuCommentFocus = value
        touchSettings()
        toast(if (value) "剧集评论参与互动已开启" else "剧集评论参与互动已关闭")
    }

    fun setDanmakuFocusScale(value: Int, silent: Boolean = false) {
        library.danmakuFocusScale = value
        if (!silent) {
            touchSettings()
            toast("焦点字号 · ${DanmakuPrefs.focusScaleLabel(value)}")
        }
    }

    fun setDanmakuFocusSlots(value: Int, silent: Boolean = false) {
        library.danmakuFocusSlots = value
        if (!silent) {
            touchSettings()
            toast("同屏焦点 · ${DanmakuPrefs.focusSlotsLabel(value)}")
        }
    }

    fun setDanmakuFocusPosition(value: Int) {
        library.danmakuFocusPosition = value
        touchSettings()
        toast("焦点位置 · ${DanmakuPrefs.focusPositionLabel(value)}")
    }

    fun setDanmakuFocusFontColor(value: Int) {
        library.danmakuFocusFontColor = value
        touchSettings()
        toast("焦点字体色 · ${DanmakuPrefs.FOCUS_FONT_COLOR_LABELS.getOrElse(DanmakuPrefs.focusFontColor(value)) { "默认" }}")
    }

    fun setDanmakuFocusBg(value: Int) {
        library.danmakuFocusBg = value
        touchSettings()
        toast("焦点底色 · ${DanmakuPrefs.FOCUS_BG_LABELS.getOrElse(DanmakuPrefs.focusBg(value)) { "默认" }}")
    }

    fun setDanmakuFocusBgAlpha(value: Int, silent: Boolean = false) {
        library.danmakuFocusBgAlpha = value
        if (!silent) {
            touchSettings()
            toast("背景透明度 · ${DanmakuPrefs.focusBgAlphaLabel(value)}")
        }
    }

    fun setControlFollowRotation(value: Boolean) {
        library.controlFollowRotation = value
        touchSettings()
        toast(if (value) "播控跟随画面旋转已开启" else "播控跟随画面旋转已关闭")
    }

    fun setShowClock(value: Boolean) {
        library.showClock = value
        touchSettings()
    }

    fun setFrameMode(mode: VideoFrameMode) {
        library.frameMode = mode
        toast("画面模式 · ${mode.label}")
    }

    fun setScreenRotation(rotation: VideoRotation) {
        // 横竖范围下不允许停在 90/180（罗盘置灰项），兜底归 0°。
        val safe = if (library.rotationScope == RotationScope.HORIZONTAL_VERTICAL &&
            rotation != VideoRotation.R0 && rotation != VideoRotation.R270) VideoRotation.R0 else rotation
        library.screenRotation = safe
        toast("画面旋转 · ${safe.label}")
    }

    fun setRotationScope(scope: RotationScope) {
        library.rotationScope = scope
        // 横竖模式没有 90/180，若当前默认角度落在其中则归 0°。
        if (scope == RotationScope.HORIZONTAL_VERTICAL &&
            library.screenRotation != VideoRotation.R0 && library.screenRotation != VideoRotation.R270) {
            library.screenRotation = VideoRotation.R0
        }
        touchSettings()
        toast("旋转范围 · ${scope.label}")
    }

    fun resetPlaybackPreferences() {
        library.resetPlaybackPreferences()
        toast("播放偏好已恢复默认")
    }

    /** 重置设备身份：清掉持久化的 device_register 结果（同步落盘），随后重启进程，让新身份立即生效。 */
    fun resetDeviceIdentity() {
        val app = getApplication<Application>()
        HongguoJsStore.resetDeviceIdentity(app)
        toast("设备身份已重置，正在重启应用…")
        // 内存里若还有旧 runtime 缓存着旧 device 身份，必须杀进程才能彻底清掉；
        // 留一点时间让 toast 显示、让同步落盘完成，再拉起新进程。
        viewModelScope.launch {
            delay(800)
            runCatching {
                val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                if (launch != null) app.startActivity(launch)
            }
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /** 手动轮换设备身份：远端 6 线路拉取云端设备身份池，随机抽一台未用过的写入并重启生效。 */
    fun rotateDeviceIdentity() {
        // 防止重复点击：上一次还在拉取时直接忽略。
        if (_rotationProgress.value is RotationProgress.Loading) return
        viewModelScope.launch {
            _rotationProgress.value = RotationProgress.Loading
            val r = DeviceRotation.rotate(getApplication(), repository.http)
            if (r.identity != null) {
                val app = getApplication<Application>()
                _rotation.value = RotationState(
                    used = DeviceRotation.usedCount(app),
                    last = DeviceRotation.lastIdentity(app),
                )
                // 成功态显示「完成(N)」倒计时：用户可提前点完成，不点则 5 秒后自动重启。
                _rotationProgress.value = RotationProgress.Success(r.message)
                startRotationRestartCountdown()
            } else {
                // 拉取失败不重启，弹窗留在「失败」态，用户可重试或关闭。
                _rotationProgress.value = RotationProgress.Failure(r.message)
            }
        }
    }

    /** 成功后启动 5 秒重启倒计时：每秒递减，到 0 自动重启；用户点「完成」可提前触发。 */
    private fun startRotationRestartCountdown() {
        rotationCountdownJob?.cancel()
        rotationCountdownJob = viewModelScope.launch {
            for (sec in 5 downTo 0) {
                if (_rotationProgress.value !is RotationProgress.Success) return@launch
                _rotationRestartCountdown.value = sec
                if (sec == 0) break
                delay(1000)
            }
            restartForRotation()
        }
    }

    /** 重启进程让新身份在新建 runtime 时注入生效。点「完成」与倒计时到 0 都走这里，只执行一次。 */
    fun restartForRotation() {
        if (_rotationProgress.value !is RotationProgress.Success) return
        if (_rotationRestartCountdown.value < 0) return // 已触发过，防重复重启
        _rotationRestartCountdown.value = -1 // 置 -1 作已重启标记，屏蔽后续重复调用
        rotationCountdownJob?.cancel()
        val app = getApplication<Application>()
        runCatching {
            val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            if (launch != null) app.startActivity(launch)
        }
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** 关闭轮换弹窗时把进度复位，下次打开从「确定」态重新开始。 */
    fun resetRotationProgress() {
        rotationCountdownJob?.cancel()
        _rotationRestartCountdown.value = 0
        _rotationProgress.value = RotationProgress.Idle
    }

    /** 清空轮换「已用」记录，让池里的身份重新全部可抽（不改当前身份、不重启）。 */
    fun resetDeviceRotation() {
        val app = getApplication<Application>()
        DeviceRotation.clearUsed(app)
        _rotation.value = RotationState(used = 0, last = DeviceRotation.lastIdentity(app))
        toast("轮换记录已重置，全部身份重新可用")
    }

    /**
     * 清除缓存：只删可自动重建的临时文件——更新下载包与 JS 字节码缓存。
     * 收藏/历史/设置/账号/脚本本体全部保留，重启后 bytecode 会自动重编译。
     */
    fun clearCache() {
        val app = getApplication<Application>()
        var bytes = 0L
        runCatching {
            File(app.cacheDir, "updates").let { if (it.exists()) { bytes += dirSize(it); it.deleteRecursively() } }
            File(app.filesDir, "js-bytecode").let { if (it.exists()) { bytes += dirSize(it); it.deleteRecursively() } }
        }
        toast(if (bytes > 0) "已清除缓存 ${formatBytes(bytes)}" else "暂无缓存可清理")
    }

    /**
     * 等待本地持久化队列完成后，交由 Android 系统清除整个应用数据目录。
     * 覆盖偏好、数据库、缓存、私有文件和诊断日志，不再维护手工清理名单。
     * APK 保留安装；下次启动按首次启动流程重新初始化并下载脚本。
     */
    fun clearAllData() {
        val app = getApplication<Application>()
        toast("正在保存尚未保存完成的数据，请稍候…")
        viewModelScope.coroutineContext[Job]?.cancel()

        Thread({
            fun restartWithoutClearing() {
                // shutdownAndAwait 会关闭当前 Library；失败时重启进程以恢复全新的数据访问层。
                runCatching {
                    val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                    if (launch != null) app.startActivity(launch)
                }
                android.os.Process.killProcess(android.os.Process.myPid())
            }

            if (!library.shutdownAndAwait(timeoutSeconds = 30)) {
                // 无法确认写入队列已落盘时绝不清除，保留原数据并重启恢复访问层。
                toast("数据暂未保存完成，未执行清除；正在恢复应用…")
                restartWithoutClearing()
                return@Thread
            }

            toast("数据已保存，正在调用系统清除应用数据…")
            val cleared = runCatching {
                app.getSystemService(android.app.ActivityManager::class.java)
                    ?.clearApplicationUserData() == true
            }.getOrDefault(false)

            if (!cleared) {
                // 系统拒绝执行时不退回手工删除，避免产生半清理状态。
                toast("系统未能清除应用数据，原有数据已保留；正在重启…")
                restartWithoutClearing()
            }
        }, "hongguotv-clear-all-data").apply {
            isDaemon = false
            start()
        }
    }

    private fun dirSize(dir: File): Long =
        runCatching { dir.walkTopDown().filter { it.isFile }.map { it.length() }.sum() }.getOrDefault(0L)

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "${bytes / 1024 / 1024} MB"
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

    // ---- 弹幕细化 ----

    /** 滑块逐档预览：只落盘不弹 toast，关闭滑块时由 [commitSliderSetting] 统一刷新快照。 */
    fun setDanmakuOpacity(value: Int, silent: Boolean = false) {
        library.danmakuOpacity = value
        if (!silent) toast("弹幕不透明度 · ${library.danmakuOpacity}%")
    }

    fun setDanmakuFont(value: Int, silent: Boolean = false) {
        library.danmakuFont = value
        if (!silent) toast("弹幕字号 · ${DanmakuPrefs.fontLabel(library.danmakuFont)}")
    }

    fun setDanmakuSpeed(value: Int, silent: Boolean = false) {
        library.danmakuSpeed = value
        if (!silent) toast("弹幕速度 · ${DanmakuPrefs.speedLabel(library.danmakuSpeed)}")
    }

    fun setDanmakuRows(value: Int, silent: Boolean = false) {
        library.danmakuRows = value
        if (!silent) toast("弹幕行数 · ${library.danmakuRows} 行")
    }

    fun setDanmakuColor(value: Int) {
        extras.danmakuColorMode = value
        touchSettings()
        toast("弹幕颜色已更新")
    }

    fun addBlockedWord(word: String) {
        val next = word.trim()
        if (next.isEmpty()) return
        extras.blockedWords = extras.blockedWords + next
        touchSettings()
        toast("已屏蔽「$next」")
    }

    fun removeBlockedWord(word: String) {
        extras.blockedWords = extras.blockedWords - word
        touchSettings()
        toast("已取消屏蔽「$word」")
    }

    fun resetDanmakuPreferences() {
        library.danmakuOpacity = DanmakuPrefs.OPACITY_DEFAULT
        library.danmakuFont = DanmakuPrefs.FONT_DEFAULT
        library.danmakuSpeed = DanmakuPrefs.SPEED_DEFAULT
        library.danmakuRows = DanmakuPrefs.ROWS_DEFAULT
        library.danmakuMergeRepeat = true
        library.danmakuShowN = true
        library.danmakuFocus = true
        library.danmakuWindowSec = DanmakuPrefs.WINDOW_SEC_DEFAULT
        library.danmakuFocusThreshold = DanmakuPrefs.FOCUS_THRESHOLD_DEFAULT
        library.danmakuHoldSteps = DanmakuPrefs.HOLD_STEPS_DEFAULT
        library.danmakuCommentFocus = DanmakuPrefs.COMMENT_FOCUS_DEFAULT
        library.danmakuFocusScale = DanmakuPrefs.FOCUS_SCALE_DEFAULT
        library.danmakuFocusSlots = DanmakuPrefs.FOCUS_SLOTS_DEFAULT
        library.danmakuFocusPosition = DanmakuPrefs.FOCUS_POSITION_DEFAULT
        library.danmakuFocusFontColor = DanmakuPrefs.FOCUS_FONT_COLOR_DEFAULT
        library.danmakuFocusBg = DanmakuPrefs.FOCUS_BG_DEFAULT
        library.danmakuFocusBgAlpha = DanmakuPrefs.FOCUS_BG_ALPHA_DEFAULT
        library.controlFollowRotation = true
        extras.danmakuColorMode = 0
        touchSettings()
        toast("弹幕效果已恢复默认")
    }

    // ---- 播放增强 ----

    fun setStartupTarget(value: String) {
        extras.startupTarget = value
        toast("启动页面 · ${startupTargetLabel(value)}")
    }

    /** 启动页选项的显示文案；外部应用目标从其快捷方式标签取。 */
    fun startupTargetLabel(target: String): String = when {
        target == com.hongguotv.nativeapp.PlaybackExtras.STARTUP_RECOMMEND -> "推荐放映"
        target == com.hongguotv.nativeapp.PlaybackExtras.STARTUP_SEARCH -> "搜索"
        target == com.hongguotv.nativeapp.PlaybackExtras.STARTUP_CAST -> "互联"
        target.startsWith(com.hongguotv.nativeapp.PlaybackExtras.STARTUP_SHORTCUT_PREFIX) -> {
            val id = target.removePrefix(com.hongguotv.nativeapp.PlaybackExtras.STARTUP_SHORTCUT_PREFIX)
            navLayout.value.shortcuts.firstOrNull { it.id == id }?.label ?: "已移除的应用"
        }
        else -> com.hongguotv.nativeapp.ui.nav.Tab.entries.firstOrNull { it.name == target }?.label ?: "首页"
    }

    fun setAutoPictureInPicture(value: Boolean) {
        extras.autoPictureInPicture = value
        touchSettings()
        toast(if (value) "已开启返回桌面自动进入画中画" else "已关闭自动画中画")
    }

    fun setBackgroundPlayback(value: Boolean) {
        extras.backgroundPlayback = value
        touchSettings()
        toast(if (value) "已开启后台播放（息屏听剧）" else "已关闭后台播放")
    }

    fun setPortraitHideStatusBar(value: Boolean) {
        extras.portraitHideStatusBar = value
        touchSettings()
        toast(if (value) "已开启竖屏隐藏状态栏" else "已关闭竖屏隐藏状态栏")
    }

    /** 长按加速倍率（2×/3×）：只影响长按/下滑锁定，不改写默认倍速。 */
    fun setLongPressSpeed(value: Float) {
        extras.longPressSpeed = value
        touchSettings()
        toast("长按加速 · ${com.hongguotv.core.PlaybackSpeed.label(value)}")
    }

    fun setLandscapeVerticalGesture(zone: com.hongguotv.nativeapp.GestureZone, gesture: com.hongguotv.nativeapp.LandscapeVerticalGesture) {
        extras.setPlayerGestures(extras.playerGestures.withVertical(zone, gesture))
        touchSettings()
        toast("${zoneLabel(zone)}上下滑动 · ${gesture.label}")
    }

    fun setLandscapeHorizontalGesture(gesture: com.hongguotv.nativeapp.LandscapeHorizontalGesture) {
        extras.setPlayerGestures(extras.playerGestures.copy(horizontal = gesture))
        touchSettings()
        toast("横向左右滑动 · ${gesture.label}")
    }

    /** 单击画面的动作：暂停/播放 或 唤醒播控/关闭播控。 */
    fun setSingleTapGesture(action: com.hongguotv.nativeapp.TapGestureAction) {
        extras.setTapGestures(extras.tapGestures.copy(singleTap = action))
        touchSettings()
        toast("单击 · ${action.label}")
    }

    /** 双击画面的动作：暂停/播放 或 唤醒播控/关闭播控。 */
    fun setDoubleTapGesture(action: com.hongguotv.nativeapp.TapGestureAction) {
        extras.setTapGestures(extras.tapGestures.copy(doubleTap = action))
        touchSettings()
        toast("双击 · ${action.label}")
    }

    private fun zoneLabel(zone: com.hongguotv.nativeapp.GestureZone): String = when (zone) {
        com.hongguotv.nativeapp.GestureZone.LEFT -> "左侧"
        com.hongguotv.nativeapp.GestureZone.MIDDLE -> "中间"
        com.hongguotv.nativeapp.GestureZone.RIGHT -> "右侧"
    }

    fun setAutoDowngradeNonAligned(value: Boolean) {
        library.autoDowngradeNonAligned = value
        touchSettings()
    }

    fun setSeekStep(seconds: Int) {
        extras.seekStepSeconds = seconds
        toast("快进步长 · $seconds 秒")
    }

    /** 快进步长滑块静默预览：只落盘，关闭时再 toast。 */
    fun previewSeekStep(seconds: Int) {
        extras.seekStepSeconds = seconds
        _state.update { it.copy(settingsRevision = it.settingsRevision + 1) }
    }

    /** 快进步长滑块关闭时确认：按当前落盘值 toast，避免用点击时捕获的旧快照值回退预览。 */
    fun commitSeekStep() {
        toast("快进步长 · ${extras.seekStepSeconds} 秒")
    }

    /** 启动自动播放只消费一次：一次开机内返回首页不会重播。 */
    private var startupConsumed = false

    /**
     * 后台补齐的 seed。等首集真正进播放器后再触发 [notifyStartupPlaybackReady]，
     * 避免补齐 5 页 feed 抢占首集 resolveMedia 的全局串行 runtime，
     * 否则首集会出现「正在解析播放地址」长时间等待。
     */
    private var startupBackfillSeed: List<Series> = emptyList()

    /**
     * 启动选剧层的候选（feed 信息流直出）。
     *
     * feed 的 discovery 响应本身带每部剧的全集 vid（JS 侧顺手解析进 details），
     * feed() 把它映射进 [Series.episodes]，拉一次就拿到「剧 + 分集」，起播与切剧
     * 都不再逐部拉 detail。
     *
     * 落盘策略：上一次拉到的剧单以 [StartupFeedSnapshot] 快照存盘（含分集 vid，
     * 不含签名播放地址）。下次冷启动缓存命中即零网络、零等待起播；同时后台拉最新
     * feed 覆盖缓存，所以剧单最终还是最新的，不会一直播同一批旧剧。脚本切换会清
     * 快照，避免新旧脚本的剧 ID / 分集对不上。缓存未命中或坏数据才走实时拉取。
     *
     * 只保留带分集的剧（旧脚本/异常没带 vid 的跳过），保证拿到就能播。
     * 冷启动只等首屏 STARTUP_FIRST_PAGE_TAKE 部即起播（feed 一页通常就够），
     * 剩余剧种由后台 Job 补齐成均衡池，不占门控时间。
     * 只消费一次：取到内容才落 [startupConsumed]，失败留给重组重试。
     */
    suspend fun consumeStartupRecommendations(): List<Series> = withContext(Dispatchers.IO) {
        if (startupConsumed) return@withContext emptyList()
        if (extras.startupTarget != com.hongguotv.nativeapp.PlaybackExtras.STARTUP_RECOMMEND) {
            startupConsumed = true
            return@withContext emptyList()
        }

        // 任务并发完全走用户设置档位（默认均衡 4 路）：不再为冷启动临时提到 8 路。

        // ① 首屏来源按「续播优先」三段：
        //   a) 缓存里**上次没滑到**的那一段——不重复，也不跳过中间内容；
        //   b) 整段都滑过（上次看完了）→ 用后台预取的下一页，保证是新的；
        //   c) 都没有 → 走 ② 从游标拉。
        // 为什么不是无脑用「下一页」：当前池里可能还有用户没滑到的剧，
        // 直接拿下一页当首屏会把它们整段跳过，用户再想看就没有入口了。
        val cachedAll = library.cachedStartupFeed()
            .filter { it.id.isNotBlank() && it.episodes.isNotEmpty() }
        val resumeAt = cachedAll.indexOfFirst { !swipedStore.isSwiped(it.id) }
        val resumePool = if (resumeAt >= 0) cachedAll.drop(resumeAt) else emptyList()
        val nextScreen = if (resumePool.isEmpty()) {
            nextScreenStore.load().filter { it.id.isNotBlank() && it.episodes.isNotEmpty() }
        } else emptyList()
        val firstScreenPool = resumePool.ifEmpty { nextScreen }
        if (firstScreenPool.isNotEmpty()) {
            if (nextScreen.isNotEmpty()) nextScreenStore.clear()
            startupConsumed = true
            _startupCandidates.value = firstScreenPool
            library.cacheStartupFeed(firstScreenPool)
            val firstPage = firstScreenPool.take(STARTUP_FIRST_PAGE_TAKE)
            // 先同步预取首集取流地址：把「解析播放地址」的 runtime/签名网络开销
            // 提到跳播放器之前，播放器起播时直接命中缓存。必须在后台补齐之前做，
            // 否则补齐的 5 页 feed 会先占住串行 runtime，首集解析反而排队。
            prefetchStartupFirstEpisode(firstPage, onlyFirst = true)
            // 后台拉最新覆盖缓存与切剧池，推迟到首集起播后再启动（见 notifyStartupPlaybackReady）。
            startupBackfillSeed = firstScreenPool
            return@withContext firstPage
        }

        // ② 缓存未命中：从**落盘游标**继续翻，不固定从第 1 页起。
        // 脚本里 page===1 会重置整段分页会话，每次开机都回第 1 页 = 每次都给同一批。
        // 这里顺着上次的位置往下走，拉完把游标推进并落盘。
        val collected = LinkedHashMap<String, Series>()
        var page = feedCursor.load()
        val startPage = page
        var emptyPages = 0
        var reachedEnd = false
        while (
            collected.size < STARTUP_FIRST_PAGE_TAKE &&
            page < startPage + CONSUME_FEED_MAX_PAGES
        ) {
            // 开机推荐放映同样接入 guessFeed，与信标/后台补齐共用同一会话。
            val result = recommendPage(page)
            result.items.forEach { collected.putIfAbsent(it.id, it) }
            emptyPages = if (result.items.isEmpty()) emptyPages + 1 else 0
            reachedEnd = !result.hasMore
            page = if (result.realPage > 0) result.realPage + 1 else page + 1
            if (emptyPages >= 2 || reachedEnd) break
        }
        if (reachedEnd) feedCursor.save(1) else feedCursor.save(page)
        val usable = collected.values.toList()
        // 首屏只取 STARTUP_FIRST_PAGE_TAKE 部：一拿到能播的剧就立即起播，不让解析/去重拖慢门控。
        var firstCandidates = usable.take(STARTUP_FIRST_PAGE_TAKE)
        if (firstCandidates.isEmpty()) {
            // 连续空页：游标可能停在脚本已不存在的深页。重置回第 1 页，下次重开会话。
            feedCursor.save(1)
            // 开机场景宁可先播缓存里的剧，也不能卡在启动态或直接跳首页——那会让用户以为「自动播放坏了」。
            firstCandidates = library.cachedStartupFeed()
                .filter { it.id.isNotBlank() && it.episodes.isNotEmpty() }
                .take(STARTUP_FIRST_PAGE_TAKE)
        }
        if (firstCandidates.isEmpty()) {
            // 真正无内容（全新安装且网络失败）：放行到首页，重进时由 recommendForIndicator 再拉。
            return@withContext emptyList()
        }
        startupConsumed = true
        _startupCandidates.value = firstCandidates
        // 首屏这几部先落盘兜底：即使后台拉失败，下次启动也有得播。
        library.cacheStartupFeed(firstCandidates)
        // 同样先同步预取首集，再让后台补齐排队；seed 推迟到首集起播后才启用。
        prefetchStartupFirstEpisode(firstCandidates, onlyFirst = true)
        startupBackfillSeed = usable
        firstCandidates
    }

    /**
     * 首页信标「开启推荐放映」用：取当前 feed 候选池，可反复调用，不受开机一次性消费约束。
     *
     * 两条硬约束（对应实测「点击后没反应/隔一会儿打开几个」）：
     *  1) **单飞**：连点多次只跑一个任务，其余调用 join 同一结果。否则每次点击一个协程，
     *     各自等待几十秒后依次提交 route，看起来就是「隔一会儿打开几个」。
     *  2) **入口不长时间阻塞**：池命中直接返回；只有内存池为空（首次安装）才从游标翻页，
     *     且最多 [INDICATOR_FEED_MAX_PAGES] 页。不重复由「游标跨进程只前进」保证，
     *     不靠进入时过滤——过滤会把池子滤空，反而逼出「原池兜底」，看起来像去重失效。
     */
    suspend fun recommendForIndicator(): List<Series> = withContext(Dispatchers.IO) {
        val running = indicatorEntryJob?.takeIf { it.isActive }
        if (running != null) {
            return@withContext runCatching { running.await() }.getOrDefault(emptyList())
        }
        val job = viewModelScope.async(Dispatchers.IO) { loadIndicatorCandidates() }
        indicatorEntryJob = job
        val result = runCatching { job.await() }.getOrDefault(emptyList())
        if (indicatorEntryJob === job) indicatorEntryJob = null
        result
    }

    private suspend fun loadIndicatorCandidates(): List<Series> {
        val rawPool = _startupCandidates.value
            .filter { it.id.isNotBlank() && it.episodes.isNotEmpty() }
        // ① 池命中：**从第一部没看过的剧起播**，而不是从池首原样再来一遍。
        // 退到首页不杀进程，池一直在；入口若不看「看过记录」，就永远同一批同一顺序。
        // resumeOrdered 只旋转起點、不删剧，看过的仍在队尾可回看。
        val ready = resumeOrdered(rawPool)
        if (ready.isNotEmpty()) {
            if (!ready.sameOrderAs(_startupCandidates.value)) {
                _startupCandidates.value = ready
                library.cacheStartupFeed(ready)
            }
            // 只同步预取第一部：入口的可感知等待就是这一部取流的时间。
            // 之前把首屏 6 部全串行预取，弱网下点一下要等十几秒才提交 route，
            // 看起来就是「点了没反应」。其余邻剧由起播后的后台任务补。
            prefetchStartupFirstEpisode(ready, onlyFirst = true)
            return ready
        }
        val cached = resumeOrdered(
            library.cachedStartupFeed().filter { it.id.isNotBlank() && it.episodes.isNotEmpty() }
        )
        if (cached.isNotEmpty()) {
            _startupCandidates.value = cached
            prefetchStartupFirstEpisode(cached, onlyFirst = true)
            return cached
        }
        // ② 池与缓存都被滤空（近期内容基本看完了）：**顺着已有游标往后翻，不回第 1 页**。
        // 官方 feed 的「不重复」不靠黑名单，靠游标只前进（cell_id + offset + session_id + seen）；
        // 每次从 page 1 发起会重置分页会话，服务端从流头重新给，拿回来还是最早那批。
        // 也必须与 refreshStartupFeedInBackground 共用 "startup" 这个 scope：
        // 早前用 "indicator" 另起一个会话，等于把同一条信息流从头再拉一遍，内容天然重叠。
        val pager = categoryPagers.getOrPut(StartupCategory.RECOMMEND) {
            // 冷启动时内存里没有 pager，用落盘游标接着上次的位置；没有记录或已过期（>2h）才回 1。
            // 绝不能无条件从 1 开始——脚本里 page===1 会重置整个分页会话，等于每次开机都从流头重来。
            FeedPager(nextPage = feedCursor.load())
        }
        // 后台补齐与信标可能并发：补齐推进的是落盘游标，内存 pager 可能是旧的。
        // 游标只前进，这里对齐到两者较大值，避免用旧 pager 把已消费的页再拉一遍（内容重复）。
        pager.nextPage = maxOf(pager.nextPage, feedCursor.load())
        val collected = LinkedHashMap<String, Series>()
        var page = pager.nextPage.coerceAtLeast(1)
        val startPage = page
        var emptyPages = 0
        var reachedEnd = false
        while (
            collected.size < STARTUP_TARGET_CANDIDATES &&
            page < startPage + INDICATOR_FEED_MAX_PAGES
        ) {
            // 推荐放映接入 main.js guessFeed（猜你喜欢），与开机/后台补齐共用同一 guess 会话。
            val result = recommendPage(page)
            result.items.forEach { collected.putIfAbsent(it.id, it) }
            // 用 JS 会话真实页码推进，不再自算 page++：冷启动时首屏 restore 会从持久化
            // checkpoint 续页，realPage 才是会话真实位置。落盘与之一致才不会二次启动从头刷。
            page = if (result.realPage > 0) result.realPage + 1 else page + 1
            // 空页不立即判死：偶发空页不代表到底，连续两页真空才停。
            emptyPages = if (result.items.isEmpty()) emptyPages + 1 else 0
            reachedEnd = !result.hasMore
            if (emptyPages >= 2 || reachedEnd) break
        }
        if (reachedEnd) {
            // 流到底：下次必须重新开一个会话（脚本此时会换一批内容），游标回到 1。
            pager.nextPage = 1
            feedCursor.save(1)
        } else {
            // 游标只前进，并落盘：下次冷启动接着这一段，而不是回第 1 页重置会话。
            pager.nextPage = page
            feedCursor.save(page)
        }
        pager.emptyStreak = 0
        val fresh = collected.values.take(STARTUP_TARGET_CANDIDATES)
        if (fresh.isNotEmpty()) {
            _startupCandidates.value = fresh
            library.cacheStartupFeed(fresh)
            prefetchStartupFirstEpisode(fresh, onlyFirst = true)
            return fresh
        }
        // ③ 首次安装、内存池为空：这是唯一允许从流头发起的场景；拉完把游标推到第 2 页，
        // 下次进来就接着往下走，不会再从头重置会话。
        val firstPage = recommendPage(1).items.distinctBy { it.id }
        if (firstPage.isNotEmpty()) {
            pager.nextPage = 2
            feedCursor.save(2)
        }
        return firstPage
    }

    /**
     * 首集进播放器前同步调用：预热首集取流地址（脚本 runtime + 签名网络 + 播放域名 TLS）。
     * 走 [HongguoJsStreamSource] 的 companion 静态缓存，播放器内 stream() 直接命中，
     * 省掉「正在解析播放地址」那一段等待。失败静默，真正播放时会再取一次。
     */
    private fun prefetchStartupFirstEpisode(candidates: List<Series>, onlyFirst: Boolean = false) {
        // 开机门控只同步预取第一部：不让第二部的 resolveMedia + 签名网络拖住进入播放器。
        // 第二部首集地址由首帧后的后台整池（refreshStartupFeedInBackground）并发预取覆盖，
        // 上下键切到第 2 部仍能命中缓存。信标进入不走那条后台链路，故传 onlyFirst=false
        // 在进播放器前把首屏几部都预取掉，避免上下切剧撞冷路径。
        val targets = if (onlyFirst) candidates.take(1) else candidates
        targets.forEach { series -> prefetchPlayback(series.id, series.episodes.firstOrNull()) }
    }

    /**
     * 首集已进播放器（Route.Player 已提交）后由 UI 调用：此刻再启动后台补齐 5 页 feed，
     * 不会和首集 resolveMedia 抢全局串行 runtime，首屏几部剧的绝对优先不受影响。
     * 只触发一次；失败路径（无 seed / 用户已按返回放行）什么都不做。
     */
    fun notifyStartupPlaybackReady() {
        // 对齐手机端：首帧出画后不再铺「三剧种首部 + feed 补齐 + 下一页预取 + 整池地址」那一坨
        // 集中预热——它集中抢 JS 闸门，是 TV 起播后卡顿的根因。手机端没有这一层，切剧种/下一集/
        // 深跳都按需现场解析。TV 的开机门控 consumeStartupRecommendations 不受影响（门控不算）。
        // 保留函数签名避免改 HongguoApp.kt 的调用点，仅清掉本轮 seed。
        startupBackfillSeed = emptyList()
    }

    /**
     * 起播后后台拉齐最新 feed：拉到的剧单覆盖落盘缓存并刷新切剧池。
     * 全网失败时保留现有缓存与候选，不动它们——不能让一次网络抖动清掉能播的快照。
     * [seed] 是已有的候选（缓存命中时的缓存 / 未命中时的首屏页），用于补位避免切剧池缩水。
     */
    private fun refreshStartupFeedInBackground(seed: List<Series>, warmJob: Job?) {
        startupFillJob?.cancel()
        startupFillJob = viewModelScope.launch(Dispatchers.IO) {
            // 等剧种首部预热落缓存后再补整池：两批同时起会塞满 JS 闸门，
            // 把「切标签命中缓存」的时间往后推。预热是独立 job 不被本 job cancel，
            // join 可取消，不会死锁；预热失败/被取消也照常继续补池。
            if (warmJob != null && warmJob.isActive) runCatching { warmJob.join() }
            if (!isActive) return@launch
            // 从落盘游标继续拉，不回到第 1 页：第 1 页会重置脚本的分页会话，
            // 每次开机都拿回流头那批。这里的 out 同时负责把游标推进到本次消费之后。
            val fresh = LinkedHashMap<String, Series>()
            var nextPage = feedCursor.load()
            val startPage = nextPage
            var emptyPages = 0
            var reachedEnd = false
            while (
                fresh.size < STARTUP_TARGET_CANDIDATES &&
                nextPage < startPage + STARTUP_FEED_PAGES
            ) {
                if (!isActive) return@launch
                // 后台补齐同样走 guessFeed，与开机/信标共享会话与去重窗口。
                val result = recommendPage(nextPage)
                val items: List<Series> = result.items
                items.forEach { if (it.id.isNotBlank() && it.episodes.isNotEmpty()) fresh.putIfAbsent(it.id, it) }
                emptyPages = if (items.isEmpty()) emptyPages + 1 else 0
                reachedEnd = !result.hasMore
                nextPage = if (result.realPage > 0) result.realPage + 1 else nextPage + 1
                if (emptyPages >= 2 || reachedEnd) break
            }
            // 预取「下一页」供**下次冷启动**做首屏。
            // 关键：这一页不进当前池（池里只有上面拉的 2 页），用户本轮滑不到它，
            // 所以下次开机看到的第一屏一定是他没见过的。代价是 1 次 feed + 最多 6 次 detail，
            // 全部在后台跑，不影响当前播放，也不占起播门控。
            if (!reachedEnd && isActive) {
                val peekRaw = recommendPage(nextPage).items
                if (peekRaw.isNotEmpty()) {
                    val targets = peekRaw
                        .filter { it.id.isNotBlank() }
                        .distinctBy { it.id }
                        .take(STARTUP_FIRST_PAGE_TAKE)
                    val filled = coroutineScope {
                        targets.map { s ->
                            async(Dispatchers.IO) {
                                val eps = if (s.episodes.isNotEmpty()) s.episodes
                                else runCatching { repository.detail(s.id).episodes }.getOrDefault(emptyList())
                                if (eps.isEmpty()) null else s.copy(episodes = eps)
                            }
                        }.awaitAll().filterNotNull()
                    }
                    if (filled.isNotEmpty() && isActive) {
                        nextScreenStore.save(filled)
                        // 游标**不推进**：这一页还没真正消费（没进池），下次起播会从它开始拉，
                        // 脚本侧命中 state.pages 缓存，零网络；推进了就等于把它跳过。
                    }
                }
            }
            if (reachedEnd) feedCursor.save(1) else feedCursor.save(nextPage)
            // 信标/无限滑可能已经建好内存 pager：落盘游标推到哪，内存 pager 就跟到哪（只前进不后退），
            // 否则下一次从信标进入会用旧页码把刚消费的几页重拉一遍。
            if (!reachedEnd) {
                categoryPagers[StartupCategory.RECOMMEND]?.let { existing ->
                    if (existing.nextPage < nextPage) existing.nextPage = nextPage
                }
            }
            if (fresh.isEmpty()) {
                // 连续空页：多半是脚本会话已丢（清缓存 / 热更新）而游标还停在深处。
                // 把游标重置回第 1 页，下次重新建立会话；否则会一直在深页拉空。
                feedCursor.save(1)
                return@launch
            }
            // 候选池：最新在前、seed 补位；落盘只用最新剧单，保证下次启动是最新一批。
            val pool = LinkedHashMap<String, Series>()
            fresh.values.forEach { pool.putIfAbsent(it.id, it) }
            // seed 只补位、不过滤：重复的防线是游标只前进与脚本侧 seen，不再有用户级黑名单。
            // 若整池为空（本轮没拉到新剧、seed 也为空），保持现状直接结束。
            freshForFeed(seed).forEach { pool.putIfAbsent(it.id, it) }
            if (pool.isEmpty()) return@launch
            // 均衡候选池：推荐/真人/漫剧/AI 各取 STARTUP_PER_CATEGORY_TAKE 部。
            // feed 是混合信息流、不保证每个剧种都出现，因此三个剧种走各自 catalogPage + detail
            // 补齐（复用 loadStartupCategory 的缓存池）；首屏 2 部推荐已在 consume 起播，
            // 这里在后台补整池，不占起播门控。
            val ranked = buildBalancedCandidates(pool.values.toList())
                .take(STARTUP_TARGET_CANDIDATES)
            // **只追加、不重排**：用户此刻可能已经在第一层上下滑了若干部，
            // 直接 `_startupCandidates.value = ranked` 会整体换序，当前剧的序号瞬间跳到
            // 新池里的位置（实测「5/5 一加载成功就变成 17/24」）。
            // 保留现有池的顺序，新拉到的剧追加在后面，总数只增长、光标不动。
            // 下次从信标/开机进入放映时，由 recommendForIndicator / consume 从「没看过的那部」起播。
            val existingPool = _startupCandidates.value
            _startupCandidates.value =
                com.hongguotv.core.StartupPoolPolicy.mergeKeepingOrder(existingPool, ranked)
            // 各剧种的初始可切池：直接用 loadStartupCategory 已发布的「精确 catalogPage 池」，
            // 不再从 ranked 按 contentType 过滤——ranked 含推荐段（feed 剧 contentType 一律
            // fallback 成 SHORT），过滤会把推荐剧塞进真人剧池（现象：真人剧第一部真、
            // 后面却跟推荐页一样）。catalog 池在 buildBalancedCandidates 里已按精确分类拉取。
            for (category in listOf(StartupCategory.SHORT, StartupCategory.COMIC, StartupCategory.AI)) {
                val subset = categoryPools[category]
                if (!subset.isNullOrEmpty()) publishCategoryPool(category, subset)
                categoryPagers.putIfAbsent(category, FeedPager())
            }
            // 推荐翻页从**本次实际消费到的下一页**起，避免重复拉刚才那几页。
            categoryPagers.putIfAbsent(
                StartupCategory.RECOMMEND,
                FeedPager(nextPage = if (reachedEnd) 1 else nextPage, hasMore = !reachedEnd),
            )
            // 落盘缓存 = 「用户还没滑到的尾部」，而不是只存本次新拉的 12 部。
            // 只存 fresh 会把上次没看完的那几部丢掉，下次冷启动接不上，只能从头给一遍。
            // 用户把整池都滑过时尾部为空，cacheStartupFeed 会早退保留旧快照，
            // 下次启动走「预取下一页」分支。
            val unconsumedTail = _startupCandidates.value.dropWhile { swipedStore.isSwiped(it.id) }
            if (unconsumedTail.isNotEmpty()) {
                library.cacheStartupFeed(unconsumedTail.take(30))
            }

            // 切剧无解析：候选池就绪后，把前 N 部的首集播放地址并行预取进
            // HongguoJsStreamSource 的静态缓存。此刻首集已进播放器（本方法由
            // notifyStartupPlaybackReady 触发），不再抢占起播门控；上下切剧时 stream()
            // 直接命中缓存，省掉「签名网络取 model + 解析地址」那一段等待。
            // 只预取首集、失败静默、受 isActive 约束，用户离开时随 startupFillJob 一起取消。
            val neighbors = ranked.take(STARTUP_PREFETCH_NEIGHBORS)
            // 先走真批量预解析（preload/v1 接口）：一次请求把 vid 灌进 JS model 缓存。
            // 关键：缓存是跨 js.call 持久的（脚本侧 host.cache 桥），预热结果这次真的能活到
            // 下一次 resolveMedia。composition 分两块：
            //  ① 当前正在播的首部剧「前 N 集」——解决「下一集也要加载好久」（连播命中缓存）；
            //  ② 其余邻剧首集——解决上下切剧秒开。
            // 总数不超过缓存上限，失败静默，旧脚本无导出时降级到下面的逐个 prefetch。
            if (isActive) {
                val batchVids = LinkedHashSet<String>()
                // ① 首部剧前 N 集（下一集预热）
                ranked.firstOrNull()?.episodes?.take(STARTUP_SAME_SERIES_PRELOAD)
                    ?.filter { it.isNotBlank() }?.let { batchVids.addAll(it) }
                // ② 邻剧首集，凑到缓存上限；warmedVids 去重，避免与无限滑翻页预热重复请求。
                for (series in neighbors) {
                    if (batchVids.size >= STARTUP_MODEL_CACHE_LIMIT) break
                    series.episodes.firstOrNull()?.takeIf { it.isNotBlank() && warmedVids.add(it) }
                        ?.let { batchVids.add(it) }
                }
                batchPreloadVideos(batchVids.toList())
            }
            // 完整地址预取放到**独立 Job**、且并发限 2：早前这里是 12 部一次性
            // `async` 全铺开，4 个 JS 许可瞬间被占满并排队，用户一进来按上下键切剧，
            // 自己的 resolveMedia 排在十几条预热后面，表现就是「切剧要解析好几秒」。
            // 现在只预取最近 4 部、每次 2 路，且切剧时会被 [preloadNeighborSeries] 取消。
            startupWarmJob?.cancel()
            startupWarmJob = viewModelScope.launch(Dispatchers.IO) {
                val targets = neighbors.take(STARTUP_FULL_PREFETCH)
                targets.chunked(STARTUP_WARM_PARALLEL).forEach { chunk ->
                    if (!isActive) return@launch
                    chunk.map { series ->
                        async(Dispatchers.IO) {
                            if (isActive) prefetchPlayback(series.id, series.episodes.firstOrNull())
                        }
                    }.awaitAll()
                }
            }
        }
    }

    /**
     * 构建首屏均衡候选池：推荐 / 真人剧 / 漫剧 / AI 剧各取 [STARTUP_PER_CATEGORY_TAKE] 部。
     *
     * feed 是混合信息流，一页里可能全是同一剧种，单靠它凑不出「各两部」。所以真人/漫剧/AI
     * 走各自 catalogPage（[loadStartupCategory]，内部补 detail 拿分集、命中 categoryPools 缓存），
     * 推荐直接用 feed 快照。按「推荐在前、其余按剧种顺序」拼接，去重保序；某个剧种拉不到时
     * 用 feed 里同剧种的剧顶上，实在没有就少几部，不影响其余剧种。
     */
    private suspend fun buildBalancedCandidates(feedPool: List<Series>): List<Series> {
        val out = LinkedHashMap<String, Series>()
        // ① 推荐段：feed 前 STARTUP_PER_CATEGORY_TAKE 部。
        feedPool.take(STARTUP_PER_CATEGORY_TAKE).forEach { out.putIfAbsent(it.id, it) }
        // ② 真剧/漫剧/AI：各自目录页取前 N 部。
        // 不再用 feed 补位：官方 discovery/feed 响应普遍不带 contentType（客户端读到 0，
        // 一律 fallback 成 SHORT），用 feed 按类型补位会把漫剧/AI 混进真人剧池——
        // 这正是「真人剧里还有漫剧」的根因。每个栏目只用自己精确分类页的剧，宁可少几部也保持纯净。
        //
        // 这里**不能复用 loadStartupCategory**：它会拉满 8 部并逐部补 detail，
        // 而均衡池每类只用 2 部——等于白烧 6 次 detail，还抢前台切剧/翻页的 JS 闸门
        // （用户实测「现在拉取数据这么慢」）。改成只取 2 部、只补这 2 部的分集。
        for (category in listOf(StartupCategory.SHORT, StartupCategory.COMIC, StartupCategory.AI)) {
            // 已有带分集的剧就直接用：每次起播都重拉 3 个 catalog + 最多 6 次 detail，
            // 会长时间占住 JS 串行闸门，用户这时切栏目/翻页就是在排队等它。
            // 池里已经够 2 部时零网络复用，起播后台只补真正缺的那一类。
            val ready = categoryPools[category].orEmpty()
                .filter { it.episodes.isNotEmpty() }
                .take(STARTUP_PER_CATEGORY_TAKE)
            if (ready.size >= STARTUP_PER_CATEGORY_TAKE) {
                ready.forEach { out.putIfAbsent(it.id, it) }
                continue
            }
            val picked = freshForFeed(
                runCatching { collectFreshCategory(category, STARTUP_PER_CATEGORY_TAKE, 2) }
                    .getOrDefault(CategoryFetch(emptyList(), 0)).items
            ).take(STARTUP_PER_CATEGORY_TAKE)
            if (picked.isEmpty()) continue
            val filled = coroutineScope {
                picked.map { series ->
                    async(Dispatchers.IO) {
                        val episodes = if (series.episodes.isNotEmpty()) {
                            series.episodes
                        } else {
                            runCatching { repository.detail(series.id).episodes }.getOrDefault(emptyList())
                        }
                        if (episodes.isEmpty()) null else series.copy(episodes = episodes)
                    }
                }.awaitAll().filterNotNull()
            }
            filled.forEach { out.putIfAbsent(it.id, it) }
        }
        return out.values.toList()
    }

    /**
     * 独立预热三个剧种（真人/漫剧/AI）首部：
     *  ① 填 detail 到 categoryPools（loadCategoryFirst 内部缓存），左右键切标签首部零等待；
     *  ② 首集 vid 批量预解析进 JS model 缓存（batchPreloadVideos）；
     *  ③ 首集播放地址 prefetchPlayback 灌进 HongguoJsStreamSource 静态缓存——
     *     这样切标签后 stream() 连签名网络都省掉，直接命中地址缓存秒开。
     * 用独立 job 避免被 feed 刷新 cancel。
     *
     * 三个剧种并发铺开、不再 delay + 串行：本 job 由首帧真正出画后触发，首集 resolveMedia
     * 已完成，不存在抢闸门；并发让 categoryPools 与地址缓存尽早填满，用户开机后立刻连切
     * 标签也能命中缓存，而不是撞上还没轮到的冷剧种。
     */
    private fun warmStartupCategories(): Job? {
        categoryWarmJob?.cancel()
        categoryWarmJob = viewModelScope.launch(Dispatchers.IO) {
            val targets = listOf(StartupCategory.SHORT, StartupCategory.COMIC, StartupCategory.AI)
            // ① 三剧种首部并发拉。单飞任务保证：即便用户此刻正在切标签，预热与首切也只发
            // 一次 home+detail，不会重复请求互相挤占 4 路 JS 闸门（那是「切过去无内容」的根因）。
            // 这里只 await 独立 async 任务、不 join 本 job，因此不存在父等子的自等死锁。
            val firsts = coroutineScope {
                targets.map { category ->
                    async(Dispatchers.IO) {
                        category to runCatching { loadCategoryFirst(category) }.getOrNull()
                    }
                }.awaitAll()
            }
            if (!isActive) return@launch
            val valid = firsts.mapNotNull { (_, first) -> first }
            val categoryFirstVids = valid.mapNotNull { it.episodes.firstOrNull()?.takeIf { vid -> vid.isNotBlank() } }
            // ③ 首集地址并发灌进静态缓存：切标签 stream() 直接命中，零现场解析。
            // 单个失败不能拖垮整段预热（否则后面 batchPreload 也跑不到）。
            coroutineScope {
                valid.forEach { first ->
                    val firstVid = first.episodes.firstOrNull()?.takeIf { it.isNotBlank() }
                    if (firstVid != null) launch(Dispatchers.IO) {
                        runCatching { prefetchPlayback(first.id, firstVid) }
                    }
                }
            }
            // ② 首集 vid 批量预解析，供连播/切集命中。
            if (isActive && categoryFirstVids.isNotEmpty()) batchPreloadVideos(categoryFirstVids)
        }
        return categoryWarmJob
    }

    /**
     * 第一层左右键切剧种：取目标类型**第一部可播的剧**（避开 [excludeId]，即当前正在播的那部）。
     *
     * 关键设计（此前两版都错在这里）：
     *  - 不再「轮询等预热 8 秒」。预热和首切各自发 home+detail，等于用两次重复请求去抢同一把
     *    4 路 JS 闸门，谁都没跑完，于是「切过去无内容、视频不切」。改为**单飞**：两边 join
     *    同一个 [categoryFirstJobs] 任务，只发一次请求，结果共享。
     *  - 首部返回**前 2 部**（各带分集），撞上当前正在播的剧时能顺延到第 2 部，而不是
     *    switchSeries 因同 ID 直接忽略、画面不动、序号却变成 1/1。
     *  - 失败重试一轮（换新任务，重新发请求）。仍失败才返回 null，由 UI 显示可重试提示。
     */
    suspend fun loadCategoryFirst(category: StartupCategory, excludeId: String? = null): Series? = withContext(Dispatchers.IO) {
        fun pick(pool: List<Series>): Series? =
            pool.firstOrNull { it.episodes.isNotEmpty() && it.id != excludeId }
                ?: pool.firstOrNull { it.episodes.isNotEmpty() }

        if (category == StartupCategory.RECOMMEND) {
            return@withContext pick(_startupCandidates.value)
        }
        // ① 已有池（预热先完成 / 上次切过）：直接命中并发布。
        // 会话内**绝不能过滤**这个池：当前正在播的剧通常刚被记成「看过」，
        // 一过滤就会从池里消失——序号重定位到别的剧、画面与序号对不上，
        // 极端时整池被滤空还会误报「无内容」。重复由 feed 游标只前进保证，会话期间池稳定。
        categoryPools[category]?.takeIf { it.isNotEmpty() }?.let { pool ->
            publishCategoryPool(category, pool)
            pick(pool)?.let { return@withContext it }
        }
        // ② 单飞：预热与首切共享同一次 home+detail，杜绝重复请求互相挤闸门。
        var pool = awaitCategoryFirst(category)
        // ③ 失败重试一轮：不缓存空页后这里大概率能拿到（上一版空结果会被缓存 90 秒）。
        if (pool.isEmpty()) {
            delay(250)
            pool = awaitCategoryFirst(category)
        }
        if (pool.isEmpty()) return@withContext null
        pick(pool)
    }

    /**
     * 取（或复用）某剧种的首部单飞任务并等结果。
     *
     * avoidWarm 只在预热 job 内部使用——预热自己调用时若去等「自己所在 job 派生的旧任务」
     * 会形成自等；不过在单飞模型下不再需要这个开关，这里保留统一入口便于扩展。
     */
    private suspend fun awaitCategoryFirst(
        category: StartupCategory,
    ): List<Series> {
        var job = categoryFirstJobs[category]
        if (job == null || !job.isActive) {
            val created = viewModelScope.async(Dispatchers.IO) { fetchCategoryFirst(category) }
            val existing = categoryFirstJobs.putIfAbsent(category, created)
            job = when {
                existing == null -> created
                // 竞态：别的协程先插入了，丢掉自己多建的任务，别让它在后台白跑一次请求。
                existing.isActive -> { created.cancel(); existing }
                else -> { categoryFirstJobs[category] = created; created }
            }
        }
        val target = job
        val result = runCatching { target.await() }.getOrDefault(emptyList())
        // 无论成功失败都移除：失败了下一次调用会重新发起，成功了下一次走池命中。
        categoryFirstJobs.remove(category, target)
        return result
    }

    /**
     * 真正的首部加载：catalogPage 第 1 页 → 前 2 部各补 detail。
     *
     * 只取 2 部：既保证「撞当前剧能顺延」，又把切标签的等待压在一次 home + 两次 detail 内。
     * 整池补全仍由 [loadStartupCategory] 负责（9 部），不受这里影响。
     */
    /** 分类页一次多页拉取的结果：items 为剧单，lastPage 为**实际消费到的页码**。 */
    private data class CategoryFetch(
        val items: List<Series>,
        val lastPage: Int,
    )

    /**
     * 按剧种分类页拉多页，凑够 [target] 部或翻满 [maxPages]。
     *
     * **这里不过滤看过的剧**（会话内不删池）：分类页是固定排序，一旦把「看过」的整页
     * 滤空，调用方会把它当成「接口没数据」，翻页游标就会把 hasMore 判死——
     * 表现正是「一直等不到新的加载」。App 侧已不按观看记录过滤，重复靠游标只前进控制。
     *
     * 返回值带上 [CategoryFetch.lastPage]：调用方据此把翻页游标推到「已拉过的页之后」，
     * 否则整池补全拉了 1~3 页、翻页游标却从默认第 2 页开始，会重复拉 2/3 页
     * 并因整页重复而累计空页，再次把无限滑卡死。
     */
    private suspend fun collectFreshCategory(
        category: StartupCategory,
        target: Int,
        maxPages: Int,
    ): CategoryFetch {
        val type = category.contentType ?: return CategoryFetch(emptyList(), 0)
        val out = LinkedHashMap<String, Series>()
        var consumedPage = 0
        for (page in 1..maxPages) {
            if (out.size >= target) break
            var items = runCatching { repository.home(page, type).items }.getOrDefault(emptyList())
            if (items.isEmpty() && page == 1) {
                delay(220)
                items = runCatching { repository.home(page, type).items }.getOrDefault(emptyList())
            }
            if (items.isEmpty()) {
                if (page > 1) break else continue
            }
            consumedPage = page
            items.filter { it.id.isNotBlank() }
                .forEach { out.putIfAbsent(it.id, it) }
        }
        return CategoryFetch(out.values.take(target), consumedPage)
    }

    private suspend fun fetchCategoryFirst(category: StartupCategory): List<Series> {
        // 多页：前 CATEGORY_FIRST_FETCH_COUNT 部不够时继续往后拿（首部要保证能切得动）。
        val fetched = collectFreshCategory(
            category = category,
            target = CATEGORY_FIRST_FETCH_COUNT,
            maxPages = CATEGORY_FETCH_MAX_PAGES,
        )
        val picked = fetched.items
        if (picked.isEmpty()) return emptyList()
        val filled = coroutineScope {
            picked.map { series ->
                async(Dispatchers.IO) {
                    val episodes = if (series.episodes.isNotEmpty()) {
                        series.episodes
                    } else {
                        runCatching { repository.detail(series.id).episodes }.getOrDefault(emptyList())
                    }
                    // detail 失败保留剧本身，不让整池因一次抖动变空（切剧时再现场补分集）。
                    if (episodes.isEmpty()) series else series.copy(episodes = episodes)
                }
            }.awaitAll()
        }
        if (filled.isEmpty()) return emptyList()
        // 只写「首部池」，不标记 complete：整池仍由 loadStartupCategory 补全。
        // 并发保护：若整池已在此刻补全（池更大），绝不能用这 2 部把它覆盖回去（池会缩水）。
        // 未补全时也只允许「追加」，不能覆盖用户已经滑出来的页。
        if (category !in categoryPoolsComplete) {
            val existing = categoryPools[category].orEmpty()
            val merged = com.hongguotv.core.StartupPoolPolicy.mergeKeepingOrder(existing, filled)
            categoryPools[category] = merged
            publishCategoryPool(category, merged)
        }
        return filled
    }

    /**
     * 第一层左右键切剧种：按类型拿候选池（每部都带分集，拿到即可起播）。
     *
     * - 推荐：直接用 feed 的 [startupCandidates]（已带分集），零网络。
     * - 真人/漫剧/AI：走 [repository.home]（catalogPage，官方分类页）拿剧单。分类页不下发
     *   分集 vid，所以对每部用 [playbackDetail] 补 episodes——与「接着看」同一套详情接口。
     *   只取前 [STARTUP_CATEGORY_POOL_SIZE] 部，避免切一次标签就拉十几次 detail。
     * 结果按类型缓存，来回切标签命中缓存即零网络；失败返回空由 UI 提示，不破坏当前播放。
     */
    suspend fun loadStartupCategory(category: StartupCategory): List<Series> = withContext(Dispatchers.IO) {
        if (category == StartupCategory.RECOMMEND) {
            return@withContext _startupCandidates.value
        }
        // 只有「已补齐整池」才直接命中。首部池只有 2 部占位，用 size>1 判断会让
        // 上下滑永远停在 2 部（现象：切过去能播，但往下刷不动）。
        if (category in categoryPoolsComplete) {
            categoryPools[category]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        // 分类页固定排序且不含分集：多页拉取 + 去重 + 并发补 detail。
        // 拉取本身不去重（见 collectFreshCategory 注释），避免整页被滤空后被误判到底。
        val fetched = collectFreshCategory(category, STARTUP_CATEGORY_POOL_SIZE, CATEGORY_FETCH_MAX_PAGES)
        val raw = fetched.items
        // 拉取失败 / 一页都没拿到时，用已有旧池兜底，别让已能播的池被一次抖动清空。
        if (raw.isEmpty()) return@withContext categoryPools[category].orEmpty()
        // 首部阶段已经补过分集的剧直接复用，避免对同一部重复拉 detail（首部池有 2 部）。
        val known = categoryPools[category].orEmpty().associateBy { it.id }
        // 分类页不带分集：分批并发补 detail（与「接着看」同源），**每批完成即发布**。
        // 8 部一次性 await 可能要好几秒，用户切过来只看到 2 部、以为「没有新内容」；
        // 按 4 部一批发布，池变长的反馈能提前一半时间，滑动的感觉是连续的。
        val added = ArrayList<Series>()
        for (chunk in raw.chunked(CATEGORY_DETAIL_BATCH)) {
            if (!isActive) break
            val part = coroutineScope {
                chunk.map { series ->
                    async(Dispatchers.IO) {
                        val cached = known[series.id]
                        val episodes = when {
                            cached != null && cached.episodes.isNotEmpty() -> cached.episodes
                            series.episodes.isNotEmpty() -> series.episodes
                            else -> runCatching { repository.detail(series.id).episodes }.getOrDefault(emptyList())
                        }
                        // detail 补集失败不再丢弃整部剧：否则一次 JS/网络抖动就让整池变空，
                        // 用户看到「暂时没有可刷的内容」。保留无分集剧，切剧时再现场补。
                        if (episodes.isNotEmpty()) series.copy(episodes = episodes) else series
                    }
                }.awaitAll()
            }
            if (part.isEmpty()) continue
            added += part
            // 已有池在前、新剧追加在后：只增长、不重排。分母变大，光标位置不动
            // （5/5 → 5/24，而不是 17/24）。
            val existing = categoryPools[category].orEmpty()
            val merged = com.hongguotv.core.StartupPoolPolicy.mergeKeepingOrder(existing, added)
            categoryPools[category] = merged
            publishCategoryPool(category, merged)
        }
        val finalPool = categoryPools[category].orEmpty()
        if (finalPool.isEmpty()) return@withContext finalPool
        categoryPoolsComplete.add(category)
        // 翻页游标必须推到「本次已拉过的页之后」。否则默认从第 2 页开始，
        // 会重复拉 2/3 页 → 整页都在池里 → 连续空页 → hasMore 被判死，
        // 表现就是「滑到某处后再也等不到新的加载」。
        val pager = categoryPagers.getOrPut(category) { FeedPager() }
        pager.nextPage = com.hongguotv.core.StartupPoolPolicy
            .nextPageAfterConsumed(pager.nextPage, fetched.lastPage)
        pager.emptyStreak = 0
        pager.hasMore = true
        finalPool
    }

    /** 把剧种池写进对应 StateFlow，供第一层无限滑订阅。 */
    private fun publishCategoryPool(category: StartupCategory, list: List<Series>) {
        when (category) {
            StartupCategory.SHORT -> _shortPool.value = list
            StartupCategory.COMIC -> _comicPool.value = list
            StartupCategory.AI -> _aiPool.value = list
            StartupCategory.RECOMMEND -> Unit // 推荐池复用 startupCandidates
        }
    }

    /**
     * 完成一次推荐页消费后落盘游标：还有下一页就记页码，到底了就回 1（下次重开新会话）。
     * 只对推荐（feed）有意义，分类页走的是固定排序的 home 接口，不需要跨进程续页。
     */
    private fun saveRecommendCursor(pager: FeedPager) {
        if (pager.hasMore) {
            feedCursor.save(pager.nextPage)
        } else {
            pager.nextPage = 1
            feedCursor.save(1)
        }
    }

    /**
     * 第一层无限滑：滑到池尾时拉下一页，追加去重后更新剧种池。
     * 未开始加载/已到底/正在加载时直接返回，UI 侧可安全高频调用。
     * 真人/漫剧/AI 走 home(page,type)；推荐走 feed(page,"startup")。
     * 翻页拉取的剧没有分集，逐部并发补 detail（命中 warmedVids 的跳过预热去重）。
     */
    fun loadMoreStartupCategory(category: StartupCategory) {
        val pager = categoryPagers.getOrPut(category) {
            // 推荐走 feed，必须接着落盘游标走；分类页是固定排序，从第 2 页起即可。
            if (category == StartupCategory.RECOMMEND) FeedPager(nextPage = feedCursor.load())
            else FeedPager()
        }
        if (!pager.hasMore) return
        // 翻页在途时又收到池尾滑动请求：不吞，记为 pending，本轮拉完自动补拉。
        // 这样「滑到池尾按了没反应、得往回滑一格」的卡死消失（TV 边界键 / 手机 nearEnd 同理）。
        val prior = categoryLoadJobs[category]
        if (pager.loading || prior?.isActive == true) {
            pager.pending = true
            return
        }
        pager.loading = true
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                // 单次触发内连续翻页，直到「拿到新剧（池增长）」或「官方到底 / 连续空页到底」。
                // 根因：feed 分页大量重叠，某一页可能全是已见过的剧（fresh 为空）→ 池不增长 →
                // 手机端 UI 的 nearEnd/items.size 不变、用户又已滑到池尾无法再触发 → 永久卡死
                // （实测停在 30/53 部）。TV 端是靠每次按键主动翻页所以不复现。这里在 VM 侧把
                // 重复页一次性连续翻过去，等价于 TV 端的连续翻页体验。
                // 上限 STARTUP_MAX_CONSECUTIVE_PAGES 防止一次占用 JS 串行闸门太久。
                var gained = false
                var pagesThisCall = 0
                while (isActive && !gained && pager.hasMore && pagesThisCall < STARTUP_MAX_CONSECUTIVE_PAGES) {
                    pagesThisCall++
                    val page = pager.nextPage
                    // 翻页**不做去重过滤**：无限滑是「继续往下」的语义，把看过的页滤空会让
                    // hasMore 被误判到底（用户实测「一直等不到新的加载」）。
                    // 去重只在进入放映时统一做，会话内保持翻页顺畅。
                    var raw: List<com.hongguotv.core.Series>
                    var hasMore: Boolean
                    // 下一页游标：推荐必须用 JS 会话真实页码推进（realPage+1），
                    // 绝不用调用方自算的 page+1——那正是双轨错位、二次启动加载失败的根源。
                    var nextPage = page + 1
                    if (category == StartupCategory.RECOMMEND) {
                        // 推荐走个性化猜你喜欢（登录账号 / 未登录游客），与开机/信标/后台补齐
                        // 共用 recommendSlice 同一会话；无限滑保留原始 items 不做可播过滤
                        // （翻页语义是「继续往下」），去重与可播过滤留到放映入口统一做。
                        val slice = recommendSlice(page)
                        raw = slice.items
                        hasMore = slice.hasMore
                        if (slice.realPage > 0) nextPage = slice.realPage + 1
                    } else {
                        val type = category.contentType ?: break
                        val pageData = runCatching { repository.home(page, type) }.getOrNull()
                        raw = pageData?.items ?: emptyList()
                        hasMore = pageData?.hasMore ?: false
                    }
                    if (!isActive) break
                    if (raw.isEmpty()) {
                        // 空页不直接判死：计入连续空页，官方 hasMore 仍为真时继续翻，
                        // 避免官方偶发返回空页就把无限滑卡在半路。
                        pager.nextPage = nextPage
                        pager.emptyStreak += 1
                        pager.hasMore = hasMore && pager.emptyStreak < 3
                        if (category == StartupCategory.RECOMMEND) saveRecommendCursor(pager)
                        continue
                    }
                    // 并发补分集，按 id 去重（含已有池）。
                    val existing = if (category == StartupCategory.RECOMMEND) {
                        _startupCandidates.value
                    } else categoryPools[category].orEmpty()
                    val seen = HashSet(existing.map { it.id })
                    val fresh = coroutineScope {
                        // 分块补分集：整页 10 部一起并发会把 JS 串行闸门塞满，
                        // 正在播的取流、切栏目的首部都在后面排队（用户感知就是「一滑就卡」）。
                        // 4 路一组既能压住总耗时，又给前台留出闸门。
                        raw.chunked(DETAIL_FILL_CONCURRENCY).flatMap { chunk ->
                            chunk.mapNotNull { series ->
                                if (series.id.isBlank() || !seen.add(series.id)) return@mapNotNull null
                                async(Dispatchers.IO) {
                                    val episodes = if (series.episodes.isNotEmpty()) series.episodes
                                    else runCatching { repository.detail(series.id).episodes }.getOrDefault(emptyList())
                                    if (episodes.isNotEmpty()) series.copy(episodes = episodes) else null
                                }
                            }.awaitAll().filterNotNull()
                        }
                    }
                    if (!isActive) break
                    pager.nextPage = nextPage
                    // fresh 为空只说明「这一页的剧都见过了」，不代表官方没下一页 → 继续翻下一页。
                    // 拿到新剧才写回池并停止本轮；这样 UI 侧 items.size 变化会自然驱动下一次翻页。
                    if (fresh.isEmpty()) {
                        // fresh 为空只说明「这一页的剧都见过了」，不代表官方没下一页。
                        // 本地重复绝不判死 pager.hasMore——否则又会卡在池中途（实测 30/53 部）。
                        // 只有上面 raw 真正为空（服务端返回空）才累计空页判到底。游标照常推进，继续翻。
                        if (category == StartupCategory.RECOMMEND) saveRecommendCursor(pager)
                        continue
                    }
                    // 分类频道（真人/漫剧/AI）：loadStartupCategory 会在后台分批并发补 detail 并写同一个池。
                    // 若这里用翻页 IO「之前」读的 existing 快照写回，IO 期间新补的剧会被覆盖丢失，
                    // 更糟的是两路各自按不同快照去重，会让同一 id 进池两次 → VerticalPager key 重复 → 闪退。
                    // 推荐频道不走 loadStartupCategory（直接 return），所以从来不复现。
                    // 修复：分类分支写回时以「此刻最新池」为基准重新去重合并，杜绝重复与覆盖。
                    val merged = if (category == StartupCategory.RECOMMEND) {
                        existing + fresh
                    } else {
                        com.hongguotv.core.StartupPoolPolicy.mergeKeepingOrder(
                            categoryPools[category].orEmpty(),
                            fresh,
                        )
                    }
                    if (category == StartupCategory.RECOMMEND) {
                        _startupCandidates.value = merged
                    } else {
                        categoryPools[category] = merged
                        publishCategoryPool(category, merged)
                    }
                    pager.emptyStreak = 0
                    pager.hasMore = hasMore
                    if (category == StartupCategory.RECOMMEND) saveRecommendCursor(pager)
                    // 新拉到的剧首集预热：按距离无关（都是更靠后的剧），批量灌缓存。
                    val newVids = fresh.mapNotNull { it.episodes.firstOrNull() }
                        .distinct().filter { warmedVids.add(it) }.take(STARTUP_MODEL_CACHE_LIMIT)
                    if (newVids.isNotEmpty()) batchPreloadVideos(newVids)
                    gained = true
                }
            } finally {
                pager.loading = false
                // 同一剧种同时只允许一个翻页 job，按 key 移除即可，无需自引用 job 变量。
                categoryLoadJobs.remove(category)
                // 补拉：本轮在途期间用户又滑到池尾（pending=true），且官方还有下一页——
                // 立即再拉一轮，避免那次请求被吞导致「53/53 滑不动、得往回滑」。
                // 先清 pending 再调度，防用户连按叠加成无限补拉；新 job 由下一行赋值覆盖。
                if (pager.pending && pager.hasMore) {
                    pager.pending = false
                    loadMoreStartupCategory(category)
                }
            }
        }
        categoryLoadJobs[category] = job
    }

    /** 清空剧种候选池缓存：脚本热更新后剧 ID / 分集可能变，避免用到旧数据。 */
    fun clearStartupCategoryPools() {
        immersiveRecommendRotated = false
        categoryPools.clear()
        categoryPoolsComplete.clear()
        categoryFirstJobs.values.forEach { it.cancel() }
        categoryFirstJobs.clear()
        categoryPagers.clear()
        // 预热任务一起停：池都换了，预热旧池的目标没有意义，还会白占 JS 闸门。
        startupWarmJob?.cancel()
        // 脚本热更新后分页会话也会失效，落盘游标必须一起清，否则会请求一个脚本里不存在的页码。
        feedCursor.clear()
        // 个性化 state 同样绑定旧脚本会话，一并重置（owner 保留，下次按当前账号重新起段）。
        synchronized(personalizedLock) {
            personalizedStateJson = ""
            personalizedHasMore = true
            // 让下一次首屏带 reset=true，清掉 JS 侧 gfp:state 持久化会话；否则 restore
            // 会从旧断点续页，下拉刷新/热更新后看到的还是旧那批。
            recommendForceReset = true
        }
        warmedVids.clear()
        _shortPool.value = emptyList()
        _comicPool.value = emptyList()
        _aiPool.value = emptyList()
    }

    // ---- 画面 ----

    fun setUiScale(value: Int) {
        library.uiScale = value
        // 同步进 state：主题层订阅 state.uiScale 即时重组整棵视图树。
        _state.update { it.copy(uiScale = value) }
        toast("界面缩放 · $value%")
    }

    /** 滑块拖动时的静默实时预览：只更新 state 并落盘，不弹 toast，避免逐档刷屏。 */
    fun previewUiScale(value: Int) {
        library.uiScale = value
        _state.update { it.copy(uiScale = value) }
    }

    /** 滑块关闭时刷新设置页快照，让「界面缩放」那一行的数值显示更新为最新值。 */
    fun commitUiScale() {
        _state.update { it.copy(settingsRevision = it.settingsRevision + 1) }
    }

    fun setPosterColumns(value: Int, silent: Boolean = false) {
        extras.posterColumns = value
        if (!silent) toast(if (value == 0) "海报列数 · 自动" else "海报列数 · 每行 $value 部")
    }

    fun setVideoInfoMode(value: Int) {
        library.videoInfoMode = value
        toast("播放信息 · ${videoInfoLabel(value)}")
    }

    fun setShowNetworkSpeed(value: Boolean) {
        library.showNetworkSpeed = value
        touchSettings()
    }

    fun setPersistentProgress(value: Boolean) {
        library.persistentProgress = value
        touchSettings()
    }

    fun setShowScreenBack(value: Boolean) {
        library.showScreenBack = value
        touchSettings()
    }

    // ---- 按键 ----

    fun setRemoteAction(key: RemoteKey, value: String) {
        when (key) {
            RemoteKey.UP -> extras.remoteUpAction = value
            RemoteKey.DOWN -> extras.remoteDownAction = value
            RemoteKey.CONFIRM -> extras.remoteConfirmAction = value
            RemoteKey.MENU -> extras.remoteMenuAction = value
        }
        toast("按键已更新")
    }

    fun setHomeIndicatorAction(value: String) {
        extras.homeIndicatorAction = value
        touchSettings()
        toast("首页指示灯 · ${PlaybackExtras.homeIndicatorLabel(value)}")
    }

    // ---- 接口指示器 ----

    /** 检测四项接口；onlyKey 非空时只重测其中一项。 */
    fun refreshApiStatus(onlyKey: String? = null) {
        if (_apiStatus.value.running) return
        val targets = if (onlyKey == null) ApiStatusState().probes.map { it.key } else listOf(onlyKey)
        _apiStatus.update { st ->
            st.copy(
                running = true,
                probes = st.probes.map { probe ->
                    if (probe.key in targets) probe.copy(status = ApiProbeStatus.CHECKING, detail = "检测中…", elapsedMs = 0)
                    else probe
                },
            )
        }
        viewModelScope.launch {
            // 四项并发，避免播放探针把首页/搜索的结果一起拖慢。
            val results = withContext(Dispatchers.IO) { targets.map { key -> async { key to runProbe(key) } }.awaitAll() }
            _apiStatus.update { st ->
                st.copy(running = false, probes = st.probes.map { probe -> results.firstOrNull { it.first == probe.key }?.second ?: probe })
            }
        }
    }

    private fun runProbe(key: String): ApiProbe {
        val label = when (key) {
            "home" -> "首页"
            "search" -> "搜索"
            "play" -> "播放"
            else -> "剧场"
        }
        val started = SystemClock.elapsedRealtime()
        return try {
            val detail = when (key) {
                "home" -> "返回 ${repository.home(1, ContentType.SHORT).items.size} 条内容"
                "search" -> "返回 ${repository.search("修仙", 1, ContentType.SHORT).items.size} 条结果"
                "play" -> {
                    // 探测的是「播放地址接口通不通」，不该绑死在「有没有观看历史」上：
                    // 全新安装没播过 → 原本直接 UNKNOWN，播放那片叶子永远不亮。
                    // 依次取一部带 vid 的剧：历史最近一部 → 内存候选池 → 磁盘缓存；
                    // 剧卡的 Series.episodes 与历史的 episodeId 同为去前缀纯 vid，stream() 一律按
                    // seriesId:videoId 解析，格式一致可直接复用。三者都没有才 UNKNOWN。
                    val probeId = library.history().maxByOrNull { it.updatedAt }
                        ?.takeIf { it.episodeId.isNotBlank() }
                        ?.let { "${it.series.id}:${it.episodeId}" }
                        ?: (_startupCandidates.value + library.cachedStartupFeed())
                            .asSequence()
                            .mapNotNull { s ->
                                s.episodes.firstOrNull()?.takeIf { it.isNotBlank() && s.id.isNotBlank() }
                                    ?.let { vid -> "${s.id}:$vid" }
                            }
                            .firstOrNull()
                    if (probeId == null) {
                        return ApiProbe(key, label, ApiProbeStatus.UNKNOWN, "暂无可用剧集，无法验证播放地址", 0L, System.currentTimeMillis())
                    }
                    val stream = getApplication<Application>().playbackStreamSource(repository.http)
                        .stream(probeId, library.maxQuality)
                    "已获取播放地址 · ${stream.quality}"
                }
                else -> "返回 ${repository.probeTheater()} 个剧场条目"
            }
            ApiProbe(key, label, ApiProbeStatus.OK, detail, SystemClock.elapsedRealtime() - started, System.currentTimeMillis())
        } catch (problem: Exception) {
            val reason = if (!hasValidatedInternet()) "网络已断开"
            else (problem.message ?: problem.javaClass.simpleName).take(80)
            ApiProbe(key, label, ApiProbeStatus.FAILED, reason, SystemClock.elapsedRealtime() - started, System.currentTimeMillis())
        }
    }

    private fun hasValidatedInternet(): Boolean = runCatching {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
            ?: return@runCatching false
        val network = cm.activeNetwork ?: return@runCatching false
        cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)

    // ---- 检查更新 ----

    /**
     * 根据安装包名选择更新通道，防止测试版读取正式版更新清单。
     * 正式版保持原有 AppDownload 更新配置。
     */
    private fun createAppUpdateRepository(): AppUpdateRepository {
        return if (getApplication<Application>().packageName == AppUpdate.BETA_PACKAGE) {
            AppUpdateRepository(
                expectedPackageName = AppUpdate.BETA_PACKAGE,
                releaseRepository = AppUpdate.BETA_REPOSITORY,
                releaseTagPrefix = AppUpdate.BETA_TAG_PREFIX,
                latestManifestUrl = AppUpdate.BETA_LATEST_MANIFEST,
                apkFilePrefix = "HongguoTV-",
            )
        } else {
            AppUpdateRepository()
        }
    }

    fun openUpdateDialog() {
        _update.update { it.copy(visible = true, error = null, notice = null) }
        val current = _update.value
        if (current.phase == UpdatePhase.IDLE || (current.phase == UpdatePhase.ERROR && current.update == null)) checkUpdates()
    }

    fun dismissUpdateDialog() {
        // 下载中关闭只收起弹窗，不中断后台下载。
        _update.update { it.copy(visible = false) }
    }

    /** 启动后的一次静默检查：只有发现新版才弹窗，已是最新时完全不打扰。 */
    fun autoCheckUpdates() {
        if (_update.value.phase != UpdatePhase.IDLE || _update.value.visible) return
        _update.update { it.copy(phase = UpdatePhase.CHECKING, update = null, error = null, notice = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { createAppUpdateRepository().use { it.latest() } }
            }
            result.onSuccess { info ->
                val installed = BuildConfig.VERSION_CODE.toLong()
                if (info.newerThan(installed, Build.VERSION.SDK_INT)) {
                    _update.update { it.copy(update = info, phase = UpdatePhase.AVAILABLE, visible = true) }
                } else {
                    _update.update { it.copy(phase = UpdatePhase.IDLE) }
                }
            }.onFailure {
                _update.update { it.copy(phase = UpdatePhase.IDLE) }
            }
        }
    }

    fun checkUpdates() {
        val phase = _update.value.phase
        if (phase == UpdatePhase.CHECKING || phase == UpdatePhase.DOWNLOADING || phase == UpdatePhase.VERIFYING) return
        _update.update { it.copy(phase = UpdatePhase.CHECKING, update = null, error = null, notice = null, progress = 0, apkPath = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { createAppUpdateRepository().use { it.latest() } }
            }
            result.onSuccess { info ->
                val installed = BuildConfig.VERSION_CODE.toLong()
                val newer = info.newerThan(installed, Build.VERSION.SDK_INT)
                val tooNewSdk = !newer && info.versionCode > installed && info.minSdk > Build.VERSION.SDK_INT
                _update.update {
                    it.copy(
                        update = info,
                        phase = if (newer) UpdatePhase.AVAILABLE else UpdatePhase.UP_TO_DATE,
                        notice = if (tooNewSdk) "新版需要 Android API ${info.minSdk}，当前设备暂不支持" else null,
                    )
                }
            }.onFailure { problem ->
                _update.update {
                    it.copy(phase = UpdatePhase.ERROR, error = "检查更新失败：${problem.message ?: "网络不可用"}")
                }
            }
        }
    }

    fun downloadUpdate() {
        val info = _update.value.update ?: return
        if (_update.value.phase == UpdatePhase.DOWNLOADING || _update.value.phase == UpdatePhase.VERIFYING) return

        val generation = ++updateGeneration
        val previousJob = updateJob
        // Cancel the actual blocking OkHttp calls before asking the old coroutine to stop.
        activeUpdateRepository?.cancel()
        previousJob?.cancel()

        val app = getApplication<Application>()
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "HongGuoTV-${info.versionName}-${info.versionCode}.apk")
        _update.update { it.copy(phase = UpdatePhase.DOWNLOADING, progress = 0, speedBytesPerSecond = 0, error = null, notice = null, apkPath = null) }

        updateJob = viewModelScope.launch {
            // The previous receive() finally block deletes the shared .part file.
            // Wait for it to finish before the next task touches that file.
            previousJob?.join()
            if (generation != updateGeneration) return@launch

            val repo = createAppUpdateRepository()
            activeUpdateRepository = repo
            try {
                withContext(Dispatchers.IO) {
                    repo.download(
                        update = info,
                        file = target,
                        progress = { percent ->
                            if (generation == updateGeneration) {
                                _update.update { if (it.phase == UpdatePhase.DOWNLOADING) it.copy(progress = percent) else it }
                            }
                        },
                        mirrorIndex = _update.value.mirrorIndex,
                        sourceIndex = null,
                        speed = { bytesPerSecond ->
                            if (generation == updateGeneration) {
                                _update.update { if (it.phase == UpdatePhase.DOWNLOADING) it.copy(speedBytesPerSecond = bytesPerSecond) else it }
                            }
                        },
                    )
                }
                if (generation != updateGeneration) return@launch
                _update.update { it.copy(phase = UpdatePhase.VERIFYING) }
                withContext(Dispatchers.IO) { AppUpdateInstaller.validate(app, target, info) }
                if (generation != updateGeneration) return@launch
                _update.update {
                    it.copy(
                        phase = UpdatePhase.READY,
                        progress = 100,
                        speedBytesPerSecond = 0,
                        apkPath = target.absolutePath,
                        notice = "下载完成，已通过 SHA-256 与签名校验",
                    )
                }
            } catch (cancelled: CancellationException) {
                if (generation == updateGeneration) {
                    _update.update { it.copy(phase = UpdatePhase.AVAILABLE, progress = 0, speedBytesPerSecond = 0, notice = "下载已取消") }
                }
            } catch (problem: Exception) {
                if (generation == updateGeneration) {
                    _update.update {
                        it.copy(phase = UpdatePhase.ERROR, error = problem.message ?: "下载失败，请重试", progress = 0, speedBytesPerSecond = 0)
                    }
                }
            } finally {
                runCatching { repo.close() }
                if (activeUpdateRepository === repo) activeUpdateRepository = null
            }
        }
    }

    fun cancelUpdateDownload() {
        // Invalidate callbacks first; a late response from the cancelled task cannot
        // overwrite the state or progress of a subsequent download.
        updateGeneration++
        activeUpdateRepository?.cancel()
        updateJob?.cancel()
        // Keep the cancelled Job reference so a rapid retry can join it before
        // opening the same .part file. The next download replaces this reference.
        _update.update { it.copy(phase = UpdatePhase.AVAILABLE, progress = 0, speedBytesPerSecond = 0, notice = "下载已取消") }
    }

    fun setUpdateMirror(index: Int?) {
        _update.update { it.copy(mirrorIndex = index) }
    }

    /** 更新弹窗内的即时提示（安装授权、安装器异常），比底部 toast 更不容易被弹窗遮住。 */
    fun notifyUpdate(message: String) {
        _update.update { it.copy(notice = message) }
    }

    // ---------------------------------------------------------------- 手机验证码登录

    private var countdownJob: Job? = null

    fun switchLoginMode(mode: LoginMode) {
        PlaybackDiagnostics.event("ACCOUNT_UI", "switchLoginMode mode=$mode")
        if (_state.value.account.mode == mode) return
        _state.update { it.copy(account = it.account.copy(mode = mode, message = null, phoneError = null)) }
        // 切回扫码且还没有二维码时补一张，避免用户看到空卡片。
        if (mode == LoginMode.QR && _state.value.account.qrBitmap == null && !_state.value.account.qrLoading) {
            startQrLogin()
        }
    }

    fun setLoginPhone(value: String) {
        // 国内 11 位；国际区号放宽到 15 位（与脚本 formatPhone 的 5-15 位一致）。
        val max = if (_state.value.account.countryCode == "+86") 11 else 15
        val digits = value.filter { it.isDigit() }.take(max)
        _state.update { it.copy(account = it.account.copy(phone = digits, phoneError = null)) }
    }

    /**
     * 设置区号：支持列表预设与手动输入。
     * 允许 "+数字(1-4位)" 或纯数字；留空 / "+" / "+86" 一律归一为默认 "+86"。
     * 区号变化后号码清空，避免国内号被误当国际号。
     */
    fun setCountryCode(code: String) {
        val normalized = normalizeCountryCode(code)
        if (_state.value.account.countryCode == normalized) return
        _state.update {
            it.copy(
                account = it.account.copy(
                    countryCode = normalized,
                    phone = "",
                    phoneError = null,
                ),
            )
        }
    }

    /** 区号归一：去掉非数字，留空/+86 回默认，其余补 "+"；最多 4 位数字。 */
    private fun normalizeCountryCode(raw: String): String {
        val digits = raw.filter { it.isDigit() }.take(4)
        if (digits.isEmpty() || digits == "86") return "+86"
        return "+$digits"
    }

    fun setLoginCode(value: String) {
        val digits = value.filter { it.isDigit() }.take(8)
        _state.update { it.copy(account = it.account.copy(code = digits, phoneError = null)) }
    }

    fun sendLoginCode() {
        val account = _state.value.account
        PlaybackDiagnostics.event("ACCOUNT_UI", "sendLoginCode 进入 phoneValid=${account.phoneValid} sending=${account.sending}")
        if (account.sending || account.countdown > 0) return
        if (!account.phoneValid) {
            val hint = if (account.countryCode == "+86") "请输入 11 位手机号" else "请输入 5-15 位手机号"
            _state.update { it.copy(account = it.account.copy(phoneError = hint)) }
            return
        }
        _state.update { it.copy(account = it.account.copy(sending = true, phoneError = null, message = null)) }
        viewModelScope.launch {
            // +86 传纯 11 位（脚本自动补 +86 并剥前缀）；其它区号传「+区号 号码」走国际通道。
            // 号码格式（含去前导 0）与频控冷却均由 JS 脚本统一处理，Kotlin 侧不再重复。
            val number = if (account.countryCode == "+86") account.phone else "${account.countryCode} ${account.phone}"
            val result = withContext(Dispatchers.IO) { runCatching { jsAccount.sendPhoneCode(number) } }
            PlaybackDiagnostics.event("ACCOUNT_UI", "sendPhoneCode 返回 success=${result.isSuccess} err=${result.exceptionOrNull()?.message}")
            result.onSuccess { sent ->
                _state.update {
                    it.copy(
                        account = it.account.copy(
                            sending = false,
                            codeSent = true,
                            phoneMasked = sent.maskedMobile,
                            countdown = sent.retrySeconds.coerceIn(30, 600),
                            message = "验证码已发送",
                        ),
                    )
                }
                startCodeCountdown()
            }.onFailure { error ->
                _state.update {
                    it.copy(account = it.account.copy(sending = false, phoneError = error.message ?: "验证码发送失败，请重试"))
                }
            }
        }
    }

    private fun startCodeCountdown() {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            while (_state.value.account.countdown > 0) {
                delay(1_000)
                _state.update { it.copy(account = it.account.copy(countdown = (it.account.countdown - 1).coerceAtLeast(0))) }
            }
        }
    }

    fun verifyLoginCode() {
        val account = _state.value.account
        PlaybackDiagnostics.event("ACCOUNT_UI", "verifyLoginCode 进入 codeValid=${account.codeValid}")
        if (account.verifying) return
        if (!account.codeValid) {
            _state.update { it.copy(account = it.account.copy(phoneError = "请输入收到的验证码")) }
            return
        }
        _state.update { it.copy(account = it.account.copy(verifying = true, phoneError = null, message = null)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { jsAccount.verifyPhoneCode(account.code) } }
            PlaybackDiagnostics.event("ACCOUNT_UI", "verifyPhoneCode 返回 success=${result.isSuccess} err=${result.exceptionOrNull()?.message}")
            result.onSuccess { credentials ->
                _state.update { it.copy(account = it.account.copy(verifying = false, code = "")) }
                finishLogin(credentials)
            }.onFailure { error ->
                _state.update {
                    it.copy(account = it.account.copy(verifying = false, phoneError = error.message ?: "登录失败，请重试"))
                }
            }
        }
    }

    /** 返回上一步改号码：清掉验证码与倒计时。 */
    fun resetLoginPhone() {
        countdownJob?.cancel()
        _state.update {
            it.copy(
                account = it.account.copy(
                    codeSent = false,
                    code = "",
                    countdown = 0,
                    phoneError = null,
                    phoneMasked = "",
                ),
            )
        }
    }

    fun startQrLogin() {
        PlaybackDiagnostics.event("ACCOUNT_UI", "startQrLogin 进入 qrLoading=${_state.value.account.qrLoading}")
        if (_state.value.account.qrLoading) return
        _state.update { it.copy(account = it.account.copy(qrLoading = true, message = null, qrHint = "正在获取二维码…")) }
        accountPoll?.cancel()
        accountPoll = viewModelScope.launch {
            // 登录请求/解析全部走热更新脚本；app 只把扫码链接编码成图片。
            val qr = withContext(Dispatchers.IO) { runCatching { jsAccount.qr() } }
            PlaybackDiagnostics.event(
                "ACCOUNT_UI",
                "qr() 返回 success=${qr.isSuccess} urlBlank=${qr.getOrNull()?.qrUrl?.isBlank()}",
            )
            qr.onSuccess { code ->
                val image = withContext(Dispatchers.Default) { qrPngBytes(code.qrUrl) }
                if (image == null) {
                    failLogin("二维码生成失败")
                    return@launch
                }
                _state.update {
                    it.copy(account = it.account.copy(qrBitmap = image, qrLoading = false, qrHint = "使用红果 App 扫码登录"))
                }
                val deadline = System.currentTimeMillis() + (code.expiresIn.coerceAtLeast(60) * 1000L)
                while (System.currentTimeMillis() < deadline) {
                    delay(2000)
                    val checked = withContext(Dispatchers.IO) { runCatching { jsAccount.poll() } }
                    if (checked.isSuccess && checked.getOrDefault(false)) {
                        val credentials = withContext(Dispatchers.IO) { runCatching { jsAccount.credentials() } }.getOrNull()
                        if (credentials != null) finishLogin(credentials) else failLogin("登录态获取失败")
                        return@launch
                    }
                    if (checked.isFailure) {
                        val message = checked.exceptionOrNull()?.message.orEmpty()
                        if (message.contains("过期")) {
                            _state.update { it.copy(account = it.account.copy(qrBitmap = null, qrHint = "二维码已过期，点按刷新")) }
                            return@launch
                        }
                    }
                }
                _state.update { it.copy(account = it.account.copy(qrBitmap = null, qrHint = "二维码已过期，点按刷新")) }
            }.onFailure { error ->
                failLogin(error.message ?: "二维码获取失败")
            }
        }
    }

    private fun finishLogin(credentials: com.hongguotv.core.AccountCredentials) {
        // 登录开启新的账号会话：代号自增，旧会话遗留的同步/缓存响应一律作废。
        accountEpoch += 1
        val epoch = accountEpoch
        // 换账号：先清掉上一个账号的落盘缓存，避免冷启动误读到旧数据（accountKey 校验也会兜底）。
        clearCloudCacheDisk()
        accountPrefs.edit().putString("credentials", credentials.toJson()).apply()
        _state.update { it.copy(account = it.account.copy(signedIn = true, qrBitmap = null, busy = true, qrHint = "登录成功")) }
        viewModelScope.launch {
            // 与启动恢复一致：三项云端数据并发拉取，登录后的同步等待更短。
            val (profile, favorites, history) = coroutineScope {
                val profileDeferred = async(Dispatchers.IO) { runCatching { jsAccount.profile(credentials) }.getOrNull() }
                val favoritesDeferred = async(Dispatchers.IO) { runCatching { jsAccount.favorites(credentials) }.getOrNull() }
                val historyDeferred = async(Dispatchers.IO) { runCatching { jsAccount.history(credentials) }.getOrNull() }
                Triple(profileDeferred.await(), favoritesDeferred.await(), historyDeferred.await())
            }
            // 拉取期间已退出登录或换了新会话：丢弃本次登录的收尾，避免把旧凭据的资料写回。
            if (epoch != accountEpoch) return@launch
            // 只在拿到真实资料时落盘：失败不写"红果用户"，免得把上次的头像/昵称缓存冲掉。
            if (profile != null) {
                accountPrefs.edit()
                    .putString("nickname", profile.nickname)
                    .putString("avatar", profile.avatarUrl)
                    .apply()
            }
            bindSyncAccount(
                profile?.id.orEmpty(),
                restoreSavedMode = false,
            )
            _state.update { current ->
                // 对齐冷启动恢复的兜底：profile 失败时保留上一份正确资料（state + 缓存），
                // 绝不用「红果用户」+空头像覆盖——那是「登录瞬间对、几秒后错」的直接元凶。
                // profile 成功但头像为空时也保留旧头像，昵称同理。
                val keepNickname = current.account.nickname
                val keepAvatar = current.account.avatar
                current.copy(
                    // 登录成功即关账号面板并清登录门控：否则登录是在 MobileSheet 内扫码完成，
                    // finishLogin 不关面板 → MobileSheet 的全屏半透明遮罩持续盖在底层「我的」页上，
                    // 遮罩 .clickable(onDismiss) 吞掉点击，表现为「未登录能点、登录后分区标签/卡片点不动」。
                    // 登录成功回到原页即可；想配置云同步再点头像进来，行为与 TV 端一致。
                    accountSheetOpen = false,
                    loginRequired = 0,
                    loginMessage = "",
                    account = current.account.copy(
                        signedIn = true,
                        busy = false,
                        // 登录默认不开启云同步：只读加载云端数据（收藏/历史/预约缓存），
                        // 不合并/不覆盖本机片单、不上行；用户需要时在账号页手动开启。
                        syncEnabled = false,
                        syncBusy = false,
                        syncStatus = "",
                        nickname = profile?.nickname?.takeIf { n -> n.isNotBlank() }
                            ?: keepNickname.ifBlank { "红果用户" },
                        avatar = profile?.avatarUrl?.takeIf { url -> url.isNotBlank() }
                            ?: keepAvatar,
                        cloudFavorites = favorites?.size ?: current.account.cloudFavorites,
                        cloudHistory = history?.size ?: current.account.cloudHistory,
                        // 云端缓存：登录即加载云端收藏/历史完整列表，供账号页展示。
                        cloudCacheFavorites = favorites?.map { fav -> fav.series } ?: current.account.cloudCacheFavorites,
                        cloudCacheHistory = history?.map { it.toMirrorProgress() } ?: current.account.cloudCacheHistory,
                        message = "已登录，云端数据已加载，同步功能未开启",
                    ),
                )
            }
            // 拉取到最新收藏/历史即落盘；预约拉取成功会带着这三者一起再写一次。
            persistCloudCache()
            // 预约按开关决定去向：登录强制归关，写云端缓存供账号页展示；不做自动同步。
            loadCloudReservations(force = true)
            // 明确告知用户：登录只加载了云端数据，同步开关默认关闭（不会动本机片单）。
            toast("已登录，云端数据已加载，同步功能未开启")
            if (_state.value.account.syncEnabled) syncIfStale(0)
            startAutoSync()
        }
    }

    private fun failLogin(message: String) {
        PlaybackDiagnostics.event("ACCOUNT_UI", "failLogin msg=$message")
        _state.update { it.copy(account = it.account.copy(qrLoading = false, busy = false, qrHint = message, message = message)) }
    }

    fun signOut() {
        accountEpoch += 1
        accountPoll?.cancel()
        countdownJob?.cancel()
        stopAutoSync() // 退出账号即停自动轮询，避免拿新凭证之外的空窗继续请求
        // 取消所有账号数据请求，防止退出后旧账号的响应回来把缓存/本机库写脏。
        cloudReservationsJob?.cancel()
        cloudCacheJob?.cancel()
        cloudCacheJob = null
        synchronized(outboxLock) {
            outboxJob?.cancel()
            outboxJob = null
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { jsAccount.signOut() } }
            accountPrefs.edit().clear().apply()
            syncStore.unbind() // 解绑命名空间；墓碑/游标按账号保留，下次登录默认关闭并由用户重新开启
            cloudReservationsJob?.cancel()
            cloudReservations = emptyList()
            _state.update {
                it.copy(
                    account = AccountState(),
                    // 退出登录只清账号侧数据；本机收藏/历史是用户设备上的本地库，保留不动。
                    library = it.library.copy(reservations = emptyList()),
                )
            }
            toast("已退出账号")
        }
    }

    // ------------------------------------------------------------ 脚本热更新

    /**
     * 启动即检查，之后每 3 小时静默巡检一次。
     *
     * 检查与下载都在后台完成（只占网络，不占 JS 运行时）；新脚本通过四道校验后**立即切换**：
     * 重建脚本实例与两个门面、清掉取流缓存，后续请求立刻用新脚本。
     * 唯一的例外是播放中——取流和连播队列挂在旧脚本上，这时只做标记，
     * 用户一退回主界面就换上，不需要重启 App。
     */
    private fun startScriptAutoUpdate() {
        viewModelScope.launch {
            delay(SCRIPT_FIRST_DELAY_MS)
            // 引导页刚下载完的那次不再重复检查，否则启动路径会连发两轮清单竞速。
            val fresh = System.currentTimeMillis() - scriptUpdater.installedAt() < SCRIPT_FRESH_INSTALL_MS
            if (!fresh) runScriptCheck(force = true)
            while (true) {
                delay(SCRIPT_CHECK_INTERVAL_MS)
                runScriptCheck(force = false)
            }
        }
    }

    private suspend fun runScriptCheck(force: Boolean): ScriptUpdateOutcome {
        if (_scriptUpdate.value.checking) return ScriptUpdateOutcome.Skipped
        _scriptUpdate.update { it.copy(checking = true) }
        val outcome = scriptUpdater.check(force)
        _scriptUpdate.update {
            it.copy(
                checking = false,
                pendingVersion = scriptUpdater.pendingVersion(),
                checkedAt = scriptUpdater.lastCheckedAt(),
                installedAt = scriptUpdater.installedAt(),
                lastError = scriptUpdater.lastError().ifBlank { null },
            )
        }
        if (outcome is ScriptUpdateOutcome.Installed) {
            applyInstalledScript()
        }
        return outcome
    }

    /**
     * 手动检测脚本更新：设置页「接口版本」栏点击触发。
     * 结果临时显示在该栏后方，几秒后自动恢复成版本号；后台正在检查时不重复触发。
     */
    fun checkScriptUpdateManually() {
        viewModelScope.launch {
            val seq = _scriptUpdate.value.manualHintSeq + 1
            _scriptUpdate.update { it.copy(manualHint = "检查中…", manualHintSeq = seq) }
            val outcome = runScriptCheck(force = true)
            val hint = when (outcome) {
                ScriptUpdateOutcome.UpToDate -> "已是最新版本"
                is ScriptUpdateOutcome.Installed -> "已更新到新版本"
                is ScriptUpdateOutcome.Failed -> "检查失败：${outcome.message}"
                ScriptUpdateOutcome.Skipped -> null
            }
            // 后台已在检查时，清掉刚显示的「检查中…」，不抢占它的状态。
            if (hint == null) {
                _scriptUpdate.update { st ->
                    if (st.manualHintSeq == seq) st.copy(manualHint = null) else st
                }
                return@launch
            }
            _scriptUpdate.update { it.copy(manualHint = hint, manualHintSeq = seq) }
            delay(MANUAL_SCRIPT_HINT_MS)
            _scriptUpdate.update { st ->
                if (st.manualHintSeq == seq) st.copy(manualHint = null) else st
            }
        }
    }

    /** 新脚本已落盘：当前能切就立刻切，播放中则挂起，等下一集开始或退回主界面再切。 */
    private suspend fun applyInstalledScript() {
        if (playerVisible) {
            scriptSwitchPending = true
            return
        }
        // 首屏还在请求时稍等一下，避免在首页并发取数的中途重建运行时。
        withTimeoutOrNull(SCRIPT_SWITCH_WAIT_MS) {
            while (_state.value.home.loading) delay(150)
        }
        if (playerVisible) {
            scriptSwitchPending = true
            return
        }
        switchToInstalledScript()
    }

    /**
     * 就地切换到刚落盘的新脚本。
     *
     * [HongguoJsStore.reload] 会丢弃旧实例并清空播放地址缓存；重新 get 时走
     * 「在线版（含摘要校验）→ 上一版 → 内置」的既有降级链，所以这里不需要再做校验。
     * 重建失败时保留旧门面继续用，下一次取流会重新走降级链，不会把应用打死。
     */
    private suspend fun switchToInstalledScript() {
        if (scriptSwitching) return
        scriptSwitching = true
        try {
            performScriptSwitch()
        } finally {
            scriptSwitching = false
        }
    }

    private suspend fun performScriptSwitch() {
        val context = getApplication<Application>()
        val js = withContext(Dispatchers.IO) {
            runCatching {
                HongguoJsStore.reload()
                HongguoJsStore.get(context, repository.http)
            }.getOrNull()
        } ?: return
        scriptUpdater.clearPending()
        installScriptGateways(js)
        // 首页列表是旧脚本拉的，静默重拉一遍（已有数据时不会出骨架），
        // 免得新旧脚本的 ID / 分类对不上，点进详情才报错。
        loadHome()
        // 启动 feed 快照也是旧脚本拉的：剧 ID / 分集 vid 可能对新脚本失效，
        // 清掉，下次启动走实时拉取重建，避免拿旧 vid 起播失败。
        library.clearStartupFeed()
        // 第一层剧种候选池同理，避免旧脚本的分集 vid 混进新脚本。
        clearStartupCategoryPools()
    }

    /** 播放页可见性由路由驱动：播放中不切脚本，退出后补一次。 */
    fun setPlayerVisible(visible: Boolean) {
        playerVisible = visible
        if (!visible && scriptSwitchPending) {
            scriptSwitchPending = false
            viewModelScope.launch { switchToInstalledScript() }
        }
        // 播放期间自动轮询被跳过；退出播放页立即补一轮，把手机端这期间的改动拉回来。
        if (!visible && _state.value.account.syncEnabled && _state.value.account.signedIn) {
            runSync(silent = true)
        }
    }

    /**
     * 换集时（下一集已开始取流）把挂起的新脚本切上。
     *
     * 用户在播放页连看时不会主动退出，若只靠 setPlayerVisible 兜底，脚本会一直挂起，
     * 表现为「接口版本不自动更新」。换集是天然的切换窗口：新集的流已交给播放器，
     * 切脚本只重建 JS 门面、清缓存、重拉首页，不碰 ExoPlayer，当前集不中断。
     *
     * 延迟 SCRIPT_SWITCH_EPISODE_DELAY_MS 让下一集 resolveMedia 先进入 JS 闸门、
     * 首帧稳定后再切，避免切脚本的 loadHome 抢闸门拖慢换集。
     * 用脚本切换开始时捕获的 token 防止「刚切完又来一次换集回调」重复切换。
     */
    fun flushPendingScriptOnEpisode() {
        if (!scriptSwitchPending || scriptSwitching) return
        viewModelScope.launch {
            delay(SCRIPT_SWITCH_EPISODE_DELAY_MS)
            // 这期间可能已退出播放页被 setPlayerVisible 切掉，或又在切别的：不再重复。
            if (!scriptSwitchPending || scriptSwitching) return@launch
            if (!playerVisible) {
                // 已退出播放页：交给 setPlayerVisible 那条路径，避免两处竞态。
                return@launch
            }
            scriptSwitchPending = false
            switchToInstalledScript()
        }
    }

    // ---------------------------------------------------------------- 定时关闭

    /**
     * 设置定时。分钟模式启动 1 秒 ticker 轮询；集数模式只靠播放器推进集数时回调 [onEpisodeEnded]。
     * 重复设置会覆盖旧定时。切剧/跨季连播不调用这里，所以定时器能跨剧存活。
     */
    fun setSleep(mode: SleepMode, value: Int, action: SleepAction) {
        when (mode) {
            SleepMode.MINUTES -> sleepTimer.afterMinutes(value)
            SleepMode.EPISODES -> sleepTimer.afterEpisodes(value)
            SleepMode.OFF -> { cancelSleep(); return }
        }
        val next = SleepTimerUiState(mode = mode, value = value, action = action, active = true)
        _sleepState.value = next.copy(
            summaryText = sleepSummaryText(next),
            countdownText = sleepCountdownText(next),
            remainingText = sleepRemainingText(next),
        )
        sleepJob?.cancel()
        if (mode == SleepMode.MINUTES) {
            sleepJob = viewModelScope.launch {
                while (sleepTimer.active) {
                    delay(1_000)
                    // 面板剩余全程实时刷新；右上角徽章只在临界阶段刷新（sleepCountdownText 内部已处理空串）。
                    _sleepState.update {
                        it.copy(countdownText = sleepCountdownText(), remainingText = sleepRemainingText())
                    }
                    if (sleepTimer.poll()) { fireSleep(); break }
                }
            }
        }
        toast("定时已设置：${sleepSummaryText()}")
    }

    /** 切换计时方式时只改到点动作，不重置正在计的时。 */
    fun setSleepAction(action: SleepAction) {
        _sleepState.update {
            val changed = it.copy(action = action)
            changed.copy(summaryText = sleepSummaryText(changed))
        }
    }

    fun cancelSleep() {
        sleepJob?.cancel()
        sleepJob = null
        sleepTimer.cancel()
        _sleepState.value = SleepTimerUiState()
    }

    /** 播放器一集播完推进到下一集时调用：集数模式递减，到点则触发动作。 */
    fun onEpisodeEnded() {
        // 换集窗口：把播放中挂起的新脚本切上（放在定时判断前，任何定时模式都触发）。
        flushPendingScriptOnEpisode()
        if (!sleepTimer.active || _sleepState.value.mode != SleepMode.EPISODES) return
        if (sleepTimer.episodeEnded()) fireSleep()
        else _sleepState.update { it.copy(countdownText = sleepCountdownText(), remainingText = sleepRemainingText()) }
    }

    /** 面板底部/无障碍朗读的完整描述。 */
    private fun sleepSummaryText(s: SleepTimerUiState = _sleepState.value): String {
        return when (s.mode) {
            SleepMode.MINUTES -> "${s.value} 分钟后${if (s.action == SleepAction.EXIT) "退出应用" else "暂停播放"}"
            SleepMode.EPISODES -> "再播 ${s.value} 集 · ${if (s.action == SleepAction.EXIT) "退出应用" else "暂停播放"}"
            SleepMode.OFF -> ""
        }
    }

    /**
     * 右上角临界倒计时：只有进入最后阶段才返回文案，平时空串（不常驻）。
     * 分钟态剩余<=60s 逐秒「59 秒」到「0 秒」；集数态剩余<=3 集「3 集」到「1 集」。
     */
    private fun sleepCountdownText(s: SleepTimerUiState = _sleepState.value): String {
        return when (s.mode) {
            SleepMode.MINUTES -> sleepTimer.remainingMillis()?.let { ms ->
                if (ms <= 60_000) "${(ms + 999) / 1_000} 秒" else ""
            } ?: ""
            SleepMode.EPISODES -> {
                val left = sleepTimer.episodesLeft
                if (left in 1..3) "$left 集" else ""
            }
            SleepMode.OFF -> ""
        }
    }

    /**
     * 定时面板里的实时剩余文案（全程可见，与右上角「临界才出现」的徽章口径不同）。
     * 分钟态显示「X 分 Y 秒」/ 不足 1 分钟显示「X 秒」；集数态显示「还剩 N 集」。
     */
    private fun sleepRemainingText(s: SleepTimerUiState = _sleepState.value): String {
        return when (s.mode) {
            SleepMode.MINUTES -> sleepTimer.remainingMillis()?.let { ms ->
                val totalSec = (ms + 999) / 1_000
                if (totalSec >= 60) "${totalSec / 60} 分 ${totalSec % 60} 秒" else "$totalSec 秒"
            } ?: ""
            SleepMode.EPISODES -> {
                val left = sleepTimer.episodesLeft
                if (left > 0) "还剩 $left 集" else ""
            }
            SleepMode.OFF -> ""
        }
    }

    private fun fireSleep() {
        val action = _sleepState.value.action
        sleepJob?.cancel()
        sleepJob = null
        _sleepState.value = SleepTimerUiState()
        _sleepFire.tryEmit(action)
    }

    // ---------------------------------------------------------------- 提示

    /**
     * 统一提示通道（全局唯一出口）。
     *
     * 所有短暂反馈都经过这里：入队 → 逐条展示 → 到点自动消失，后一条不会覆盖前一条；
     * 文案自动区分信息/成功/失败（也可显式传 [kind]）。界面只按 state.toast / toastKind 渲染，
     * 不再各自计时或 clearToast，避免「东一个提示、西一个提示」。
     */
    private val noticeQueue = ArrayDeque<Pair<String, NoticeKind>>()
    private val noticeLock = Any()
    private var noticeJob: Job? = null

    fun toast(message: String, kind: NoticeKind? = null) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        val resolved = kind ?: inferNoticeKind(clean)
        synchronized(noticeLock) {
            // 当前正在显示或队列里已有同一句：忽略重复，避免连点刷屏。
            if (_state.value.toast == clean || noticeQueue.any { it.first == clean }) return
            if (noticeQueue.size >= 4) noticeQueue.removeFirst()
            noticeQueue.addLast(clean to resolved)
        }
        pumpNotices()
    }

    /** 文案兜底分类：明显失败标红，明显成功标绿，其余中性。调用方可显式传 kind 覆盖。 */
    private fun inferNoticeKind(message: String): NoticeKind = when {
        listOf("失败", "错误", "异常", "不可用", "已失效", "无法", "不能", "未授予").any { message.contains(it) } ->
            NoticeKind.ERROR
        listOf("成功", "已加入", "已取消", "已删除", "已保存", "已复制", "已创建", "已切换", "已重命名", "已移出", "已移动").any { message.contains(it) } ->
            NoticeKind.SUCCESS
        else -> NoticeKind.INFO
    }

    private fun noticeDuration(message: String, kind: NoticeKind): Long = when {
        // 清理全部数据可能耗时几十秒：进度提示留到任务结束，别让界面像卡死。
        message.startsWith("正在保存尚未保存完成的数据") -> 45_000L
        kind == NoticeKind.ERROR -> 3600L
        kind == NoticeKind.SUCCESS -> 3000L
        else -> 2400L
    }

    private fun pumpNotices() {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            val next = synchronized(noticeLock) {
                if (noticeJob?.isActive == true) return@launch
                noticeQueue.removeFirstOrNull() ?: return@launch
            }
            _state.update {
                it.copy(
                    toast = next.first,
                    toastKind = next.second,
                    settingsRevision = it.settingsRevision + 1,
                )
            }
            val job = viewModelScope.launch {
                delay(noticeDuration(next.first, next.second))
                _state.update { if (it.toast == next.first) it.copy(toast = null) else it }
            }
            synchronized(noticeLock) { noticeJob = job }
            job.invokeOnCompletion {
                synchronized(noticeLock) { if (noticeJob === job) noticeJob = null }
                pumpNotices()
            }
        }
    }

    /**
     * 触发全局「需要登录」弹窗（去登录/返回）。计数器自增，连续触发也能让 UI 重新弹出。
     * 所有需要登录才能执行的动作统一走这里，不再各写各的 toast。
     */
    fun requireLogin(message: String = "请先登录账号后再继续。") {
        PlaybackDiagnostics.event("ACCOUNT_UI", "requireLogin msg=$message")
        _state.update {
            it.copy(
                loginRequired = it.loginRequired + 1,
                loginMessage = message,
                accountSheetOpen = true,
            )
        }
    }

    /** 打开全局账号面板。状态在 VM，跨 tab 重建稳定，不再用 UI 局部 remember。 */
    fun openAccountSheet() {
        PlaybackDiagnostics.event("ACCOUNT_UI", "VM openAccountSheet")
        _state.update { it.copy(accountSheetOpen = true) }
    }

    /** 关闭账号面板并清除登录诉求。 */
    fun closeAccountSheet() {
        PlaybackDiagnostics.event("ACCOUNT_UI", "VM closeAccountSheet")
        _state.update { it.copy(accountSheetOpen = false, loginRequired = 0, loginMessage = "") }
    }

    fun clearLoginRequired() {
        _state.update { it.copy(loginRequired = 0, loginMessage = "") }
    }

    private fun touchSettings() {
        _state.update { it.copy(settingsRevision = it.settingsRevision + 1) }
    }

    /** 立即清空全部提示（含排队中的）；正常展示由统一队列自动计时，无需界面调用。 */
    fun clearToast() {
        synchronized(noticeLock) {
            noticeQueue.clear()
            noticeJob?.cancel()
            noticeJob = null
        }
        _state.update { it.copy(toast = null) }
    }

    override fun onCleared() {
        detailJob?.cancel()
        lanProgressSyncJob?.cancel()
        lanProgressSyncJob = null
        cancelEpisodeWarm()
        immersiveWarmJob?.cancel()
        immersiveWarmJob = null
        // ViewModel.onCleared() itself does not cancel viewModelScope; ViewModel.clear()
        // closes its registered scope after this callback returns. Cancel it here first so
        // active JS/OkHttp requests receive cancellation before global gateways are detached.
        viewModelScope.coroutineContext[Job]?.cancel()
        super.onCleared()
        castRevision++
        listOfNotNull(
            castJob, homeJob, homeDeferJob, theaterJob, rankingJob,
            theaterMoreJob, rankingMoreJob, searchJob, suggestJob,
            accountPoll, scriptBootstrapJob, updateJob, countdownJob, sleepJob,
        ).forEach { it.cancel() }
        castServer?.close()
        castServer = null

        // Do not leave process-global gateways pointing at a cleared ViewModel.
        // Identity checks protect a replacement ViewModel that has already installed new ones.
        if (JsContent.gateway === installedContentGateway) JsContent.gateway = null
        if (JsAccount.gateway === installedAccountGateway) JsAccount.gateway = null
        installedContentGateway = null
        installedAccountGateway = null

        // QuickJS runtimes are per-call and close in JsScriptRunner.finally. Release only
        // this ViewModel's cached facade; a newer session may already own the process store.
        installedJs?.let(HongguoJsStore::release)
        installedJs = null
        library.flush()
        library.close()
    }
}

/** 分页失败重试上限：网络连续失败三次才判定「到底」，避免一次抖动锁死列表。 */
private const val MAX_LOAD_MORE_RETRIES = 3

/** 暗场首页切剧后启动相邻地址预热的延迟：够当前页先拿到 JS 闸门，又不拖慢连切。 */
private const val IMMERSIVE_WARM_DELAY_MS = 80L

/**
 * 剧内 5 集批预热的后续集合：当前集 + 返回的 4 集 = 5 集批（对齐 MyDouyin playbackBatchSize）。
 * 当前集已在播放/预载中，这里只取它之后的 [limit] 集；超出范围或负索引都安全收敛。
 */
internal fun upcomingEpisodeIds(episodeIds: List<String>, currentIndex: Int, limit: Int = 4): List<String> {
    val from = (currentIndex + 1).coerceIn(0, episodeIds.size)
    return episodeIds.drop(from).take(limit.coerceAtLeast(0))
}

/** 估算对端与本机系统时钟偏移（remoteSentAt - localReceivedAt）；超过一天视为异常，按 0 处理。 */
internal fun lanClockOffset(remoteSentAt: Long, localReceivedAt: Long): Long {
    val offset = remoteSentAt - localReceivedAt
    return if (offset in -86_400_000L..86_400_000L) offset else 0L
}

/** 把远端历史时间戳归一化到本机时钟，避免两端时钟差让旧记录按 updatedAt 压掉新记录。 */
internal fun alignRemoteHistory(rows: List<BackupProgress>, clockOffset: Long): List<BackupProgress> {
    if (clockOffset == 0L) return rows
    return rows.map { it.copy(updatedAt = (it.updatedAt - clockOffset).coerceAtLeast(0L)) }
}

/** 暗场首页地址预热调度：+1 单独优先，后续两两成批，最多 2 路并发，给前台取流让出闸门。 */
internal fun immersiveWarmBatches(targets: List<Series>): List<List<Series>> {
    val first = targets.take(1)
    val rest = targets.drop(1).take(3)
    return buildList {
        if (first.isNotEmpty()) add(first)
        var i = 0
        while (i < rest.size) {
            add(rest.subList(i, kotlin.math.min(i + 2, rest.size)))
            i += 2
        }
    }
}

/** 引导页刚装完脚本的宽限期：这期间启动检查直接跳过。 */
private const val SCRIPT_FRESH_INSTALL_MS = 60_000L

/** 首次安装的脚本下载：自动重试次数与退避基数。 */
private const val SCRIPT_BOOTSTRAP_RETRIES = 2
private const val SCRIPT_BOOTSTRAP_RETRY_MS = 4_000L

/** 冷启动用缓存顶首屏时的兜底：用户一直停在首页，也要在 45 秒后静默补一次。 */
private const val HOME_DEFER_FALLBACK_MS = 45_000L
/** 回首页时距上次成功拉取超过 5 分钟才再拉，避免来回切页反复请求。 */
private const val HOME_STALE_MS = 5 * 60 * 1000L
/** 切走首页后稍等再补网络：让目标页的首屏请求先占用脚本运行时。 */
private const val HOME_BACKGROUND_REFRESH_DELAY_MS = 1_200L
/**
 * 进首页后延迟发起的云同步：首页首屏要发推荐/主视觉请求，云同步（收藏+历史+预约）
 * 也是 4 个请求，同时发会互相排队、拖慢首屏。等首屏请求出去后再拉云端。
 */
private const val HOME_SYNC_DELAY_MS = 1_500L

/**
 * 演员作品每页条数：8 列 × 3 行。
 * 不能调小——官方上游默认只回 40 条，页大小太小时脚本会用不到 offset，
 * 每页都从第 0 条开始（实测 pageSize=8 时四页全是同一批 8 部）。
 */
private const val ACTOR_PAGE_SIZE = 24
private const val SOCIAL_PAGE_SIZE = 20

/**
 * 首页大海报的取数页：固定第 2 页。
 * 货架消费第 1 页（每页 6 部），第 2 页与之零重叠，大图不会和正下方的货架撞车。
 */
private const val HERO_PAGE = 2
/** 大海报总张数，与原来保持一致。 */
private const val HERO_TAKE = 6
/** 综合模式每个分类取几部：三类 × 2 部 = 6 部。 */
private const val HERO_MIXED_PER_TYPE = 2

/** 脚本热更新：首屏请求发出去之后再开始，清单只有几百字节，不会抢带宽。 */
private const val SCRIPT_FIRST_DELAY_MS = 1_500L
/** 使用中静默巡检：长时间开机的电视盒子也能拿到新脚本，全程不打断。 */
private const val SCRIPT_CHECK_INTERVAL_MS = 3 * 60 * 60 * 1000L
/**
 * 「人停在展示云端数据的页面上」时的兜底轮询间隔。
 *
 * 主路径是进页即拉（[syncIfStale]），这里只在用户停留时补漏，所以不必太密：
 * 60 秒既能让另一台设备上的改动在一分钟内回流，又不会频繁起 JS runtime。
 */
private const val AUTO_SYNC_INTERVAL_MS = 60_000L
/**
 * 同步上行并发度：单个写操作 = 借一次 runtime + 一次 HTTP 往返。默认 4，
 * 与 runtime 池均衡档位的许可数一致——再高也只是抢同一池子，边际收益递减且更易触发风控。
 */
private const val SYNC_UPSTREAM_PARALLELISM = 4
/**
 * 进页按需同步的最小间隔：只用来防抖（来回切页、详情页往返），
 * 不是限制实时性——超过这个间隔再进页面就立刻拉一轮。
 */
private const val SYNC_ON_ENTER_MIN_MS = 15_000L
/** 手动检测后，检测结果在该栏停留多久再恢复成版本号。 */
private const val MANUAL_SCRIPT_HINT_MS = 2_500L
/** 新脚本就绪时等首屏收尾的上限；超时就直接切，不等首页。 */
private const val SCRIPT_SWITCH_WAIT_MS = 20_000L
/**
 * 播放中挂起的新脚本，在换集后延迟多久切。给下一集的取流/首帧先让路：
 * 切脚本会 reload 并重新 loadHome（又一次 JS 调用），太早会和下一集的 resolveMedia
 * 抢同一把 JS 并发闸门，拖慢换集。800ms 足够下一集取流进闸门，又不至于让版本号久等。
 */
private const val SCRIPT_SWITCH_EPISODE_DELAY_MS = 800L

/**
 * 启动播放候选：第 1 页只等 1 次运行时 + 网络即起播（约 2 部、都带分集）；
 * 第 2..N 页由 VM 后台补齐切剧池。单页常只有 2 条带分集的剧，故凑前几页到一屏。
 */
/**
 * 起播后后台补 feed 的页数。
 * 取 2（不是 5）：feed 一页就有 10+ 部，2 页足够凑满 12 部候选池。
 * 旧值 5 页会在首帧后长时间占满 4 路 JS 闸门，把前台的切剧/翻页/解析全挤到后面，
 * 用户体感就是「拉取数据特别慢、一直等不到新的加载」。
 */
private const val STARTUP_FEED_PAGES = 2
private const val STARTUP_TARGET_CANDIDATES = 12
/**
 * 首屏起播快照取 6 部：feed 一页自带分集，多留几部让第一层一进来就有得滑，
 * 不必等后台补池（旧值 2 部时首屏太单薄、滑两下就到头）。预取仍只做第一部
 * （onlyFirst=true），起播开销不变；episodes 已在 feed 里带出，切剧可立即播。
 * 后台再补成「推荐/真人/漫剧/AI 各 2 部」的均衡池，不占门控时间。
 */
private const val STARTUP_FIRST_PAGE_TAKE = 6
/** 首屏均衡候选池：每个剧种取几部（推荐/真人/漫剧/AI 各 2 部，共 8 部）。 */
private const val STARTUP_PER_CATEGORY_TAKE = 2
/**
 * 切栏目时首部优先拉的剧数。
 *
 * 取 2 部（不是 1 部）：该剧种第一部很可能正是当前正在播的那部热剧，只拉 1 部时
 * switchSeries 会因同 ID 直接忽略，用户看到的是「切了标签画面没变」。拉 2 部就能顺延。
 * 再多会显著拉长切标签等待（每部一次 detail），2 部是「一定切得动」与「切得快」的折中。
 */
private const val CATEGORY_FIRST_FETCH_COUNT = 2
/**
 * 分类页被去重滤空时，最多向后翻几页补位。
 * 分类页是固定排序，用户看过的前几页会被整页滤掉，必须能继续往后翻，
 * 否则真人/漫剧/AI 栏目会显示「暂无内容」或只剩一两部。
 */
private const val CATEGORY_FETCH_MAX_PAGES = 3
/**
 * 栏目整池补 detail 的批大小：每批完成即发布一次池。
 * 取 4：与 JS 4 路并发对齐，一批刚好一轮闸门；用户能看到池从 2 部 →
 * 6 部 → 8 部持续变长，而不是干等所有 detail 完成后一次性跳出来。
 */
private const val CATEGORY_DETAIL_BATCH = 4
/** 推荐入口池被去重滤空时，最多向后翻几页凑「没看过的」剧（一页通常 6~12 部）。 */
/**
 * 推荐入口池被去重滤空时，最多快速翻几页凑「没看过的」剧。
 * 取 3（不是 6）：入口要的是「马上能进」，翻页越多越像「点了没反应」；
 * 拉不到就直接放旧池进去，下一次进入再试。
 */
private const val INDICATOR_FEED_MAX_PAGES = 2

/**
 * 一次无限滑触发内，最多连续翻几页去找「有新剧的那一页」。
 * feed 分页大量重叠，中间可能夹着若干整页重复的旧剧；必须一次连续翻过去，池才会增长，
 * 否则手机端滑到池尾后 UI 不再触发翻页就永久卡死（实测停在 30/53 部）。
 * 上限取 12：足够跨过 JS feed 的重复重放区（原判死阈值 6 太小），又不至于一次占满闸门太久；
 * 翻到新剧立即停止本轮，正常情形远用不到上限。
 */
private const val STARTUP_MAX_CONSECUTIVE_PAGES = 12

/** 翻页补分集时的并发档位：整页并发会塞满 JS 串行闸门，挤压正在播的取流。 */
private const val DETAIL_FILL_CONCURRENCY = 4

/**
 * 详情选季在本生命周期内的空结果重试次数（不含首次）。网络抖动偶发返回空季时，
 * 首次 + 最多 3 次退避重试，覆盖秒级抖动；只在这一种异常情形下多拉几次。
 * 每次都受 generation 守卫，切剧/离开即停，不会积压到 JS 串行闸门。
 */
private const val SEASONS_RETRY_TIMES = 3
private const val SEASONS_RETRY_DELAY_MS = 1_000L

/** 开机自动播放缓存被去重滤空时，最多翻几页凑首屏。 */
private const val CONSUME_FEED_MAX_PAGES = 2
/**
 * 启动候选池就绪后，后台预取完整播放地址的部数。
 *
 * 早前是 12 部（= 整池）一次性 `async` 全铺开：4 个 JS 许可瞬间占满，用户一进播放器
 * 就切剧时，自己的 resolveMedia 排在十几条预热后面，看起来就是「切剧要解析好几秒」。
 * 现在只预取最近 4 部、每次 2 路，其余交给每次切剧后的滚动预热补上。
 */
private const val STARTUP_FULL_PREFETCH = 4
/** 启动整池预热的并发：与前台的 4 路许可错开，留足余量给真正要播的那一路。 */
private const val STARTUP_WARM_PARALLEL = 2
private const val STARTUP_PREFETCH_NEIGHBORS = STARTUP_TARGET_CANDIDATES
/**
 * 当前播放剧「前 N 集」的批量预热数量，解决「下一集也要加载好久」。
 * 与邻剧首集、剧种首部共用一个 model 缓存；取前若干集覆盖连播深度。
 * TV 连播是主场景，保留 4 集（规模不大，且直接对应「下一集慢」）。
 */
private const val STARTUP_SAME_SERIES_PRELOAD = 4
/** JS 侧跨调用 model 缓存上限（appVideoModels 16 条 LRU）。预热总数不超过它，避免相互淘汰。 */
private const val STARTUP_MODEL_CACHE_LIMIT = 16

/**
 * 第一层按剧种切标签时，每类候选池最多准备多少部（每部都要补一次 detail 拿分集）。
 * 取 8：够上下键连切一阵，又把切标签时的 detail 请求数控制在可接受范围。
 */
private const val STARTUP_CATEGORY_POOL_SIZE = 8

/** 手机号区号循环列表：首项 +86 为默认，其余为常用国际区号。 */
private val COUNTRY_CODES = listOf("+86", "+852", "+886", "+1", "+44", "+81", "+82")
