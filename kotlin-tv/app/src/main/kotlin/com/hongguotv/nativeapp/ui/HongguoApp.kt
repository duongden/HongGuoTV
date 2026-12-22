// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.nativeapp.AppUpdateInstaller
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.BuildConfig
import com.hongguotv.nativeapp.PlaybackExtras
import com.hongguotv.nativeapp.ui.components.AmbientBackground
import com.hongguotv.nativeapp.ui.components.ApiStatusDialog
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.LoginPromptDialog
import com.hongguotv.nativeapp.ui.components.ToastHost
import com.hongguotv.nativeapp.ui.components.UpdateDialog
import com.hongguotv.nativeapp.ui.components.TopBar
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LoginMode
import com.hongguotv.nativeapp.ui.data.StartupCategory
import com.hongguotv.nativeapp.ui.nav.CollectionKind
import com.hongguotv.nativeapp.ui.nav.Route
import com.hongguotv.nativeapp.ui.nav.Tab
import com.hongguotv.nativeapp.ui.player.PlayerSession
import com.hongguotv.nativeapp.ui.screens.AccountScreen
import com.hongguotv.nativeapp.ui.screens.ActorRankScreen
import com.hongguotv.nativeapp.ui.screens.ConnectScreen
import com.hongguotv.nativeapp.ui.screens.CollectionScreen
import com.hongguotv.nativeapp.ui.screens.DetailScreen
import com.hongguotv.nativeapp.ui.screens.HomeScreen
import com.hongguotv.nativeapp.ui.screens.LibraryScreen
import com.hongguotv.nativeapp.ui.screens.NewDramaScreen
import com.hongguotv.nativeapp.ui.screens.LibraryTab
import com.hongguotv.nativeapp.ui.screens.PlayerScreen
import com.hongguotv.nativeapp.ui.screens.RankingScreen
import com.hongguotv.nativeapp.ui.screens.ScriptBootstrapScreen
import com.hongguotv.nativeapp.ui.screens.SearchScreen
import com.hongguotv.nativeapp.ui.screens.SettingsScreen
import com.hongguotv.nativeapp.ui.screens.TheaterScreen
import java.io.File
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HongguoApp(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    val navLayout by vm.navLayout.collectAsStateWithLifecycle()
    val navEntries = remember(navLayout) { navLayout.visibleEntries() }
    /** 直达项的焦点锚点：随可见项派生，保证每个直达项都有稳定 requester。 */
    val shortcutAnchors = remember(navEntries) {
        navEntries.filterIsInstance<com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut>()
            .associate { it.id to FocusRequester() }
    }
    // 冷启动落地目标：五个内置 tab（Tab.name）/ 推荐放映 / 搜索 / 投播 / 外部应用（shortcut:<id>）。
    // 一次性读入并固定：旋转/重组不再重判，改设置在下次冷启动生效。
    val startupTarget = remember { vm.extras.startupTarget }
    val startupIsRecommend = startupTarget == PlaybackExtras.STARTUP_RECOMMEND
    var tab by rememberSaveable {
        mutableStateOf(Tab.entries.firstOrNull { it.name == startupTarget && it.inTopBar } ?: Tab.HOME)
    }
    val topBarAnchored = tab == Tab.ACCOUNT || navEntries.any { entry ->
        entry is com.hongguotv.nativeapp.ui.nav.NavEntry.Builtin && entry.tab == tab
    }
    // 搜索/投播作为启动页时直接落在对应路由；外部应用目标仍停 Main（页面在首页，跳转走 startActivity）。
    var route by remember {
        mutableStateOf<Route>(
            when (startupTarget) {
                PlaybackExtras.STARTUP_SEARCH -> Route.Search
                PlaybackExtras.STARTUP_CAST -> Route.Cast
                else -> Route.Main
            }
        )
    }
    // 启动门控：仅「推荐放映」目标需要——feed 就绪前显示启动态而不是首页——满足「打开就播 feed、不闪首页」。
    // feed 拿到后直接进播放器；失败则放行到首页。一次开机只判定一次，返回首页不会重播。
    var startupGate by remember { mutableStateOf(startupIsRecommend) }
    // 启动返回保护：推荐放映这次开机，第一次按返回只回首页、不退出 app。
    // 覆盖三个阶段：门控期间（feed 加载中）、启动播放器、feed 为空已放行。
    // 用掉后置 false，之后在首页按返回才正常退出，符合标准返回栈。
    var startupBackGuard by remember { mutableStateOf(startupIsRecommend) }
    // 焦点是否在顶栏：内容区按返回先把光标钉回导航栏（不切页、不退出），
    // 已在导航栏再按返回才回首页/退出。由 TopBar 的 onFocusChanged 实时上报。
    var navFocused by remember { mutableStateOf(true) }
    // 焦点从内容区回到顶栏时递增：当前 tab 的列表据此滚回顶部初始位置，
    // 让下次从顶栏按下能落到页面最上方、首屏完整显示（首页 hero / 剧场榜首等）。
    // 用 navFocused 的 false→true 边沿覆盖所有回顶路径（按上到顶栏、内容区按返回），
    // 对所有主 tab 一视同仁，不再只限首页。
    var contentReturnTick by remember { mutableStateOf(0) }
    var prevNavFocused by remember { mutableStateOf(true) }
    LaunchedEffect(navFocused, tab, route) {
        if (!prevNavFocused && navFocused && route == Route.Main) {
            contentReturnTick++
        }
        prevNavFocused = navFocused
    }
    var clock by remember { mutableStateOf("") }
    // 云同步自动轮询的前后台开关：回前台补拉一轮并恢复轮询，切后台停掉省电。
    // 与播放器自身的 ON_START/ON_STOP（在 PlayerRoute 内）互不影响。
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.onAppForeground() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onAppBackground() }
    var showApiStatus by remember { mutableStateOf(false) }
    // 「接着看」直连播放：取剧集列表期间拦住重复点击，避免叠出多次跳转。
    var resumingSeriesId by remember { mutableStateOf<String?>(null) }
    val appScope = rememberCoroutineScope()
    val context = LocalContext.current
    val apiStatus by vm.apiStatus.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    // 启动选剧池的后台补齐在 PlayerRoute 内单独订阅（filledStartupCandidates）；
    // 切剧索引与换剧逻辑已下沉到 PlayerScreen / PlayerSession，顶层不再需要这份快照。
    val snapshot = remember(state.library.version, state.settingsRevision) { runCatching { vm.settingsSnapshot() }.getOrNull() }

    // 首页信标点按：按用户配置分流——默认看链路状态，或即刻进入推荐放映。
    // 推荐放映走 recommendForIndicator（复用候选池、池空才按需拉一页），可反复进入，不等开机门控。
    // 进入防重：连点多次只处理第一次（route 提交后其余点击自然失效），
    // 否则慢网络下会排队多次提交，看起来像「隔一会儿连开好几个」。
    var indicatorOpening by remember { mutableStateOf(false) }
    // 失败冷却：池空/网络抖动时点一次已经打过几页请求，立刻再点只会再打一轮。
    // 1.5 秒内忽略点击，配合 indicatorOpening 既防并发也防连点刷网络。
    var indicatorCooldownUntil by remember { mutableLongStateOf(0L) }
    val routeNow by rememberUpdatedState(route)
    val onHomeIndicatorClick: () -> Unit = {
        if (snapshot?.homeIndicatorAction == PlaybackExtras.INDICATOR_RECOMMEND) {
            if (!indicatorOpening && System.currentTimeMillis() >= indicatorCooldownUntil) {
                indicatorOpening = true
                appScope.launch {
                    // 慢路径（近期内容都看过、需要翻页找新剧）才弹提示：
                    // 700ms 内打开完不成才提示，正常命中池时不打扰。
                    val slowHint = launch {
                        delay(700)
                        vm.toast("正在获取推荐，请稍候…")
                    }
                    try {
                        val candidates = vm.recommendForIndicator()
                        slowHint.cancel()
                        if (candidates.isEmpty()) {
                            indicatorCooldownUntil = System.currentTimeMillis() + 1500L
                            vm.toast("推荐暂未就绪，请稍后再试")
                        } else if (routeNow == Route.Main) {
                            val first = candidates.first()
                            route = Route.Player(
                                series = first,
                                episodes = first.episodes,
                                episodeIndex = 0,
                                startupCandidates = candidates,
                                startupIndex = 0,
                            )
                        }
                    } finally {
                        slowHint.cancel()
                        indicatorOpening = false
                    }
                }
            }
        } else {
            showApiStatus = true
        }
    }

    // 全新安装没有内置脚本：先下载再进主界面，避免空门面渲染出一堆错误态。
    if (state.scriptSetup.active) {
        ScriptBootstrapScreen(
            state = state.scriptSetup,
            versionName = BuildConfig.VERSION_NAME,
            onRetry = vm::retryScriptBootstrap,
        )
        return
    }

    // 每个主页面第一个可聚焦元素的锚点：导航栏选中项按下、返回首页、冷启动都靠它定位光标。
    val homeEntry = remember { FocusRequester() }
    val theaterEntry = remember { FocusRequester() }
    val rankEntry = remember { FocusRequester() }
    val newDramaEntry = remember { FocusRequester() }
    val libraryEntry = remember { FocusRequester() }
    val settingsEntry = remember { FocusRequester() }
    val accountEntry = remember { FocusRequester() }
    fun entryOf(target: Tab): FocusRequester? = when (target) {
        Tab.HOME -> homeEntry
        Tab.THEATER -> theaterEntry
        Tab.RANK -> rankEntry
        Tab.NEW_DRAMA -> newDramaEntry
        Tab.LIBRARY -> libraryEntry
        Tab.SETTINGS -> settingsEntry
        Tab.ACCOUNT -> accountEntry
    }
    // 导航项各自的锚点。切页、返回首页时把光标钉在「下划线所在的那一项」上，
    // 而不是散落在上一页残留的位置——这是「红线到首页、光标还在设置」的修法。
    val tabAnchors = remember { Tab.entries.associateWith { FocusRequester() } }
    // 内容区是否已经有可聚焦元素。没有时不要把导航项的「下」指过去，
    // 否则会指向一个尚未 attach 的 requester，焦点移动直接抛异常。
    val contentReady = when (tab) {
        // HomeScreen 在 Hero 有数据时把入口挂在 Hero 浏览锚点；没有 Hero 才挂到第一排片单。
        // 空错误态则把同一个入口挂到「重新加载」按钮；纯加载态没有可聚焦目标。
        Tab.HOME -> {
            val emptyLoading = state.home.loading && state.home.shelves.isEmpty()
            val emptyError = state.home.error != null && state.home.shelves.isEmpty()
            !emptyLoading && (
                emptyError || state.home.hero.isNotEmpty() || state.home.visibleShelves.isNotEmpty()
            )
        }
        // 剧场/榜单的加载态没有焦点控件；数据空错误态则可进入重新加载按钮。
        Tab.THEATER -> state.theater.items.isNotEmpty() ||
            (state.theater.error != null && !state.theater.loading)
        Tab.RANK -> state.ranking.items.isNotEmpty() ||
            (state.ranking.error != null && !state.ranking.loading)
        // 新剧页首屏整页「正在获取新剧」时 header（子标签 chip）不在组合树，entryFocus 尚未 attach；
        // 必须等任一标签加载完成（everLoaded / 有数据）标签出来后才放行焦点，否则按「下」会送空、
        // 意图被清、焦点卡导航栏。错误态则放行——此时页面把 entryFocus 挂到重试按钮上。
        Tab.NEW_DRAMA -> {
            val pageReady = state.newDrama.everLoaded || state.newDrama.items.isNotEmpty() ||
                state.calendar.items.isNotEmpty() || state.upcoming.items.isNotEmpty()
            val currentErr = when (state.newDrama.subTab) {
                0 -> state.newDrama.error
                1 -> state.calendar.error
                else -> state.upcoming.error
            }
            pageReady || (currentErr != null && !state.newDrama.loading && !state.calendar.loading && !state.upcoming.loading)
        }
        // 追剧页即使历史/收藏为空，也始终显示「观看历史 / 我的收藏」标签，
        // entryFocus 就挂在「观看历史」标签上，不应依赖列表数据量。
        Tab.LIBRARY -> true
        // 设置页是静态布局，只要有快照就一定有可聚焦项（分类导轨）。
        Tab.SETTINGS -> snapshot != null
        // 账号页始终有入口：未登录时是登录方式标签，已登录时是退出登录按钮。
        Tab.ACCOUNT -> true
    }

    LaunchedEffect(Unit) {
        while (true) {
            clock = runCatching { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date()) }.getOrDefault("")
            delay(15_000)
        }
    }

    // 启动页=外部应用：脚本就绪后拉起一次。navEntries 此时已含用户配置的快捷方式。
    // 目标被移除给提示；未安装/打不开由 vm.launchShortcut 内部兜底 toast，本 app 始终停在首页不黑屏。
    var startupShortcutFired by remember { mutableStateOf(false) }
    LaunchedEffect(state.booted, startupTarget) {
        if (!state.booted || startupShortcutFired) return@LaunchedEffect
        if (!startupTarget.startsWith(PlaybackExtras.STARTUP_SHORTCUT_PREFIX)) return@LaunchedEffect
        startupShortcutFired = true
        val id = startupTarget.removePrefix(PlaybackExtras.STARTUP_SHORTCUT_PREFIX)
        val entry = navEntries.filterIsInstance<com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut>()
            .firstOrNull { it.id == id && it.enabled }
        if (entry != null) vm.launchShortcut(entry.packageName, entry.label)
        else vm.toast("启动应用已移除，已回到首页")
    }

    // 定时关闭·退出应用：到点在顶层落到 Activity，彻底退出回桌面。
    // 暂停动作由 PlayerRoute 单独收集，避免顶层拿不到播放器会话。
    LaunchedEffect(Unit) {
        vm.sleepFire.collect { action ->
            if (action == com.hongguotv.nativeapp.ui.data.SleepAction.EXIT) {
                (context as? android.app.Activity)?.finishAffinity()
                kotlin.system.exitProcess(0)
            }
        }
    }

    // 启动后静默检查一次更新：只有发现新版才弹窗，且不在播放页打扰。
    LaunchedEffect(state.booted, route) {
        if (!state.booted || route != Route.Main) return@LaunchedEffect
        delay(6_000)
        vm.autoCheckUpdates()
    }

    // 启动时播放推荐：进入播放器的「选剧第一层」，上下键切剧、确定键进完整控制层、返回键回首页。
    // feed 直出分集：拉一次信息流就拿到「剧 + 分集」，起播不再逐部 detail、不落磁盘缓存。
    // 门控期间显示启动态而非首页；拿到候选直接进播放器，失败/关闭才放行到首页。
    // 一次开机只消费一次（VM 内 startupConsumed 保证），返回首页不会重播。
    // 用户在 feed 加载期间按了返回（startupBackGuard 已消费）：不再跳播放器，放行首页。
    LaunchedEffect(state.booted, route) {
        if (!state.booted) return@LaunchedEffect
        if (!startupIsRecommend) {
            startupGate = false
            startupBackGuard = false
            return@LaunchedEffect
        }
        val current = route
        // 已在启动播放器里（首次进入后 route 变化重跑）：只确保门控已放行，不覆盖播放。
        if (current is Route.Player && current.startupCandidates.isNotEmpty()) {
            startupGate = false
            return@LaunchedEffect
        }
        if (current != Route.Main) return@LaunchedEffect
        // 用户已按返回表达「回首页」：即使此刻 feed 到达也不再起播。
        if (!startupBackGuard) {
            startupGate = false
            return@LaunchedEffect
        }

        // 门控超时：启动页改默认为推荐放映后，网络烂/断网时 feed 的最坏耗时是
        // callTimeout 30s × 重试，用户会一直盯着「正在准备推荐…」。缓存命中是瞬时的，
        // 未命中正常 1~2 秒，所以 6 秒还没有结果就放行到首页，不让开机卡死。
        val candidates = withTimeoutOrNull(6_000) { vm.consumeStartupRecommendations() }
        if (candidates == null) {
            startupGate = false
            return@LaunchedEffect
        }
        if (candidates.isEmpty()) {
            // feed 不可用：放行到首页，不让用户卡在启动态。
            startupGate = false
            return@LaunchedEffect
        }
        // consume 期间用户可能按了返回，拿到候选后再核对一次。
        if (!startupBackGuard) {
            startupGate = false
            return@LaunchedEffect
        }
        val first = candidates.first()
        if (first.episodes.isNotEmpty()) {
            route = Route.Player(
                series = first,
                episodes = first.episodes,
                episodeIndex = 0,
                startupCandidates = candidates,
                startupIndex = 0,
            )
            // 剧种预热 + feed 补齐推迟到「首集真正出画」后触发（见 PlayerRoute 的
            // firstFrameReady 监听），不再在 route 提交这一刻抢首集 resolveMedia 的闸门。
        }
        startupGate = false
    }

    // 启动选剧第一层的上下切剧现在由 PlayerScreen 直接调用 session.switchSeries 在会话内完成：
    // 不再重建 Route.Player（原来会触发整页 fade/slide 转场 + 全新播放器从零取流导致黑屏闪一下）。
    // 候选池由 PlayerRoute 里的 effectiveCandidates 提供（后台补齐的 filledCandidates 优先），
    // 切剧索引与画面高亮由 PlayerScreen 的本地 currentStartupIndex 维护。

    // 首页可见性：冷启动用缓存顶首屏，切走后静默补网络，回来就是新内容。
    // feed 绝对优先：启动门控期间（startupGate=true，feed 未起播）不把首页标记为可见，
    // 首页数据保持未加载，不与之并发抢运行时/网络。起播后 route 切到 Player，
    // 或 feed 失败/用户按返回放行到首页（startupGate=false、route 仍 Main），
    // 这里会随依赖变化重算：真正落到首页时才 setHomeVisible(true) 触发加载。
    LaunchedEffect(tab, route, state.booted, startupGate) {
        vm.setHomeVisible(state.booted && !startupGate && tab == Tab.HOME && route == Route.Main)
    }

    // 云同步轮询的开关跟着「当前页面是否展示云端数据」走：
    // 首页（接着看）、追剧（看过/收藏/预约）、账户（镜像）三个页面才需要；
    // 设置、搜索、剧场、排行榜、播放页一律停掉，避免在没人看的地方空跑 JS runtime。
    // 首页的「进来就拉」交给 setHomeVisible 的延迟任务（让首屏推荐先占运行时），
    // 这里传 deferSync 避免同一刻又发一轮。
    LaunchedEffect(tab, route) {
        vm.setCloudSyncVisible(
            route == Route.Main && (tab == Tab.HOME || tab == Tab.LIBRARY || tab == Tab.ACCOUNT),
            deferSync = tab == Tab.HOME,
        )
    }

    // 脚本热更新与详情任务生命周期由同一路由驱动。
    // Route.Player 与 Route.Detail 的同剧 ID 保持同一详情上下文，确保播放返回时不丢详情。
    LaunchedEffect(route) {
        vm.setPlayerVisible(route is Route.Player)
        when (val current = route) {
            is Route.Detail -> vm.setDetailContext(current.seriesId, current.seed)
            is Route.Player -> vm.setDetailContext(current.series.id)
            else -> vm.setDetailContext(null)
        }
    }

    // 从播放器退回详情时，把播放器刚写进本地库的进度同步到详情页。
    LaunchedEffect(route) {
        if (route is Route.Detail) vm.refreshDetailResume()
    }

    // 进入详情且请求了「自动播放」时，等详情就绪后直接进播放器。
    LaunchedEffect(route, state.detail.loading) {
        val current = route
        if (current is Route.Detail && current.autoplay && !state.detail.loading) {
            val detail = state.detail.detail
            if (detail != null && detail.episodes.isNotEmpty()) {
                route = Route.Player(
                    series = detail.series,
                    episodes = detail.episodes,
                    episodeIndex = state.detail.resumeIndex.coerceIn(0, detail.episodes.lastIndex),
                    positionMs = state.detail.resumePosition,
                )
            }
        }
    }

    // 投播匹配成功后只留一个跳转请求：消费后立刻清空，避免重组时重复进详情。
    LaunchedEffect(state.cast.open) {
        val open = state.cast.open ?: return@LaunchedEffect
        vm.consumeCastOpen()
        route = Route.Detail(open.series.id, open.series, autoplay = true)
    }

    // 局域网甩屏接力：一次性开播请求，消费后立即清空，避免重组重复进播放页。
    LaunchedEffect(state.lanOpen) {
        val open = state.lanOpen ?: return@LaunchedEffect
        vm.consumeLanOpen()
        route = Route.Player(open.series, open.episodes, open.episodeIndex, open.positionMs)
    }
    // 一起看对端退出播放：本端也退出播放页返回主界面。
    LaunchedEffect(state.lanExitPlaybackSeq) {
        if (state.lanExitPlaybackSeq > 0 && route is Route.Player) {
            route = Route.Main
        }
    }

    // 冷启动、切换 Tab、从详情/搜索返回时，把光标带回「下划线所在的导航项」。
    // 之前这里请求的是内容区第一个元素，一旦数据没就绪/未 attach 就整段失败，
    // 表现为下划线已经跳到首页、光标还赖在设置上，再按一次确定又回设置页。
    var pendingFocus by remember { mutableStateOf<Tab?>(null) }
    // 非当前导航项按「下」：先切页，等这一页的内容落点 attach 后再把焦点交过去。
    var pendingContent by remember { mutableStateOf<Tab?>(null) }
    // 切季后希望光标落在新季的季签上，连按左右就能换季；详情页请求一次后回清。
    var pendingSeasonFocus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tab, route, state.booted) {
        // 从导航项按下进内容时由 pendingContent 接管光标，不在成功进入后拉回导航栏。
        if (route == Route.Main && state.booted && pendingContent == null) pendingFocus = tab
    }
    LaunchedEffect(pendingFocus, route, state.booted) {
        val target = pendingFocus ?: return@LaunchedEffect
        if (route != Route.Main || !state.booted) return@LaunchedEffect
        val requester = tabAnchors[target] ?: return@LaunchedEffect
        repeat(20) {
            if (requester.tryRequestFocus()) {
                pendingFocus = null
                return@LaunchedEffect
            }
            withFrameNanos { }
        }
    }

    // 导航栏按「下」只进入当前选中页，不根据焦点所在的导航项切页。
    // 即时请求失败或页面尚未就绪时，保留意图并在入口 attach 后重试，
    // 避免几何搜索把焦点送到其他页面。
    LaunchedEffect(pendingContent, tab, route, state.booted, contentReady) {
        val target = pendingContent ?: return@LaunchedEffect
        if (route != Route.Main) {
            // 用户已离开主页面（搜索、详情、投播等）：取消旧的「进入内容」意图，
            // 避免返回主页面时无缘无故自动跳进之前的列表。
            pendingContent = null
            return@LaunchedEffect
        }
        if (!state.booted) return@LaunchedEffect
        if (tab != target) {
            // 用户已切到别的页：旧的进入意图作废，并把焦点同步到新选中页导航项。
            pendingContent = null
            pendingFocus = tab
            return@LaunchedEffect
        }
        val requester = entryOf(target)
        if (requester == null) {
            // 这一页本来就没有内容落点（设置/账号）：停在导航项，清掉意图。
            tabAnchors[target]?.tryRequestFocus()
            pendingContent = null
            return@LaunchedEffect
        }
        if (!contentReady) {
            // 有落点但内容还在加载：保持 pendingContent，等 contentReady 变 true 后
            // 本 effect 会因依赖变化重启，再把焦点精确送进去。此时绝不动焦点、也不清除意图。
            return@LaunchedEffect
        }
        // 内容就绪：落点可能刚 attach，多试几帧确保成功。
        var moved = false
        var attempts = 0
        while (!moved && attempts < 30) {
            moved = requester.tryRequestFocus()
            if (!moved) withFrameNanos { }
            attempts++
        }
        // 极端情况仍未 attach：停在导航项，绝不让焦点掉进别的页面。
        if (!moved) tabAnchors[target]?.tryRequestFocus()
        pendingContent = null
    }

    BackHandler(enabled = route != Route.Main) {
        route = when (val current = route) {
            // 启动选剧模式：系统返回键与界面返回按钮一致，直接回首页、不绕详情页。
            is Route.Player -> if (current.startupCandidates.isNotEmpty()) {
                startupBackGuard = false
                Route.Main
            } else Route.Detail(current.series.id, current.series)
            // 详情页记着来源：从演员榜点进作品，返回要回演员榜（列表还在，秒开）。
            is Route.Detail -> current.from ?: Route.Main
            is Route.ActorRank -> {
                vm.closeActorRank()
                Route.Main
            }
            else -> Route.Main
        }
    }

    // 第一次进演员榜：列表为空才拉，返回再进来直接用上次的名单。
    LaunchedEffect(route) {
        if (route == Route.ActorRank && state.actorRank.items.isEmpty() && !state.actorRank.loading) {
            vm.loadActorRank()
        }
    }

    // 主页面统一分层返回（弹窗/浮层由各自更深的 BackHandler 先消费，不会走到这里）：
    //   ① 焦点在内容区（任意 tab）→ 先把光标钉回该页导航项 + 列表回顶，不切页、不退出；
    //   ② 焦点已在导航栏、但不在首页 → 这一层才回首页 tab；
    //   ③ 已经在首页导航栏 → 退出 app。
    // 这样任意主 tab 都遵循「内容 → 本页导航 → 首页 → 退出」的层序，不再一步跳回首页。
    BackHandler(enabled = route == Route.Main) {
        // 启动播放模式下第一次按返回：放行到首页、不退出 app。
        // 门控期间（startupGate=true）与 feed 空已放行（gate=false）都走这里，
        // 统一做到「不管能不能读到 feed，开机按返回都回首页而不是回桌面」。
        if (startupBackGuard) {
            startupBackGuard = false
            startupGate = false
        } else if (!navFocused) {
            // ① 焦点还在内容区（hero/海报/榜单/设置项等）：先钉回当前页导航项。
            // navFocused 只由 TopBar 的 onFocusChanged 按真实焦点回置：焦点成功回到
            // 顶栏后变 true 并经边沿递增 contentReturnTick 让本页列表回顶，再按一次
            // 才进入下一层；请求失败则保持 false，下次返回继续尝试，绝不越级。
            tabAnchors[tab]?.tryRequestFocus()
        } else if (tab != Tab.HOME) {
            // ② 焦点已在导航栏但当前不是首页：回首页 tab。
            // 切页后 pendingFocus 会把光标钉到首页导航项，停留在本层等待下一次返回。
            tab = Tab.HOME
        } else {
            // ③ 已在首页导航栏：退出 app。
            (context as? Activity)?.finish()
        }
    }

    AmbientBackground {
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                (fadeIn(androidx.compose.animation.core.tween(260)) + slideInHorizontally { it / 24 })
                    .togetherWith(fadeOut(androidx.compose.animation.core.tween(180)))
            },
            label = "route",
        ) { target ->
            when (target) {
                Route.Main -> if (startupGate) {
                    // 启动播放门控：feed 就绪前显示启动态，不闪首页、不加载首页数据。
                    LoadingState(label = "正在准备推荐…")
                } else Box(Modifier.fillMaxSize()) {
                    MainTabContent(
                        tab = tab,
                        vm = vm,
                        state = state,
                        snapshot = snapshot,
                        onTab = { tab = it },
                        onDetail = { series -> vm.openDetail(series); route = Route.Detail(series.id, series) },
                        onPlay = { series -> vm.openDetail(series); route = Route.Detail(series.id, series, autoplay = true) },
                        onResume = { series ->
                            if (resumingSeriesId == null) {
                                resumingSeriesId = series.id
                                vm.toast("正在打开上次进度…")
                                appScope.launch {
                                    val detail = vm.playbackDetail(series)
                                    resumingSeriesId = null
                                    if (detail != null && detail.episodes.isNotEmpty()) {
                                        val (index, position) = vm.resumePoint(series.id, detail.episodes.size)
                                        route = Route.Player(detail.series, detail.episodes, index, position)
                                    } else {
                                        // 取不到剧集列表时退回详情页，这条路用户至少能重试。
                                        vm.toast("暂时无法获取剧集，已打开详情页")
                                        vm.openDetail(series)
                                        route = Route.Detail(series.id, series)
                                    }
                                }
                            }
                        },
                        onSearch = { vm.openSearch(); route = Route.Search },
                        onCollection = { kind -> route = Route.Collection(kind) },
                        onActorRank = { route = Route.ActorRank },
                        // 「我的预约」分区入口 → 新剧 Tab 的「新剧预约」子标签（已并回新剧页）。
                        onCalendar = {
                            // setNewDramaSubTab(2) 内部已按 subTab=2 拉面板，别再显式调 loadUpcomingPanel
                            // （重复触发登录弹窗 / 重复 panel 请求）。
                            vm.setNewDramaSubTab(2)
                            tab = Tab.NEW_DRAMA
                            route = Route.Main
                            // 从追剧页快捷入口进来也必须走「内容落点」路径：把进入意图交给
                            // pendingContent，待首屏到位、entryFocus attach 后精确送到「新剧预约」chip，
                            // 绝不被 pendingFocus 钉回导航栏（那正是「焦点跑首页/顶部」的老毛病）。
                            pendingContent = Tab.NEW_DRAMA
                        },
                        onApiStatus = { showApiStatus = true },
                        homeEntry = homeEntry,
                        theaterEntry = theaterEntry,
                        rankEntry = rankEntry,
                        newDramaEntry = newDramaEntry,
                        libraryEntry = libraryEntry,
                        settingsEntry = settingsEntry,
                        accountEntry = accountEntry,
                        // 顶栏锚点被隐藏时该 requester 从未 attach；传下去会被内容区「上」键
                        // 当作焦点目标，落到悬空 requester 直接闪退。不可见时传 null 降级几何搜索。
                        upFocus = tabAnchors[tab].takeIf { topBarAnchored },
                        contentReturnTick = contentReturnTick,
                    )
                    TopBar(
                        current = tab,
                        onSelect = { selected -> tab = selected },
                        navEntries = navEntries,
                        onSelectEntry = { entry -> vm.launchShortcut(entry.packageName, entry.label) },
                        shortcutFocus = shortcutAnchors,
                        onSearch = { vm.openSearch(); route = Route.Search },
                        onCast = { route = Route.Cast },
                        elevated = false,
                        clock = if (snapshot?.showClock == true) clock else "",
                        accountName = state.account.nickname.takeIf { state.account.signedIn },
                        accountAvatar = state.account.avatar.takeIf { state.account.signedIn }.orEmpty(),
                        onAccount = {
                            tab = Tab.ACCOUNT
                            if (!state.account.signedIn && state.account.mode == LoginMode.QR &&
                                state.account.qrBitmap == null
                            ) {
                                vm.startQrLogin()
                            }
                        },
                        apiStatus = apiStatus,
                        onApiStatus = onHomeIndicatorClick,
                        contentEntry = entryOf(tab)?.takeIf { contentReady },
                        tabFocus = tabAnchors,
                        onNavFocusChanged = { navFocused = it },
                        onEnterContent = { selected ->
                            // 仅记录当前选中页的进入意图；不因焦点所在的导航项切换页面。
                            // 即使即时 requestFocus 失败，也由 pendingContent 等待 attach 后重试。
                            if (selected == tab) pendingContent = selected
                        },
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }

                // 「互联」页：投播（分享文案识别播放）与手机互动（与手机配对互动）两页可切换，
                // 顶栏一个入口、启动页一个入口，两处都进这里；两页互不混排、互不串味。
                is Route.Cast, is Route.Lan -> ConnectScreen(
                    vm = vm,
                    state = state.cast,
                    onBack = { route = Route.Main },
                    showBack = snapshot?.showScreenBack == true,
                    onStart = vm::startCastServer,
                    onRestart = vm::restartCastServer,
                    onStop = vm::stopCastServer,
                    onDismissCandidates = vm::dismissCastCandidates,
                    onPick = vm::pickCastCandidate,
                )

                is Route.Search -> SearchScreen(
                    state = state.search,
                    posterColumns = snapshot?.posterColumns ?: 0,
                    onQuery = vm::updateQuery,
                    onSubmit = { vm.submitSearch(it) },
                    onType = vm::setSearchType,
                    onKeyboard = vm::toggleKeyboard,
                    onLoadMore = vm::loadMoreSearch,
                    onClearHistory = vm::clearSearchHistory,
                    onClear = vm::clearSearch,
                    // 最近搜索只保留纯关键词，点击统一走综合搜索：当初综合搜人名被强制记成短剧，
                    // 若带上 type 回去就会退化成只搜短剧而搜不到演员名。
                    onHistory = { q -> vm.submitSearch(q, null) },
                    onDetail = { series -> vm.openDetail(series); route = Route.Detail(series.id, series) },
                    onBack = { route = Route.Main },
                )

                is Route.Detail -> DetailScreen(
                    state = state.detail,
                    // 页内返回箭头与遥控器返回键走同一条路：从演员榜点进来的作品，回演员榜。
                    onBack = { route = target.from ?: Route.Main },
                    focusSeasonId = pendingSeasonFocus,
                    onSeasonFocusConsumed = { pendingSeasonFocus = null },
                    onPlay = { index, position ->
                        val detail = state.detail.detail
                        if (detail != null && detail.episodes.isNotEmpty()) {
                            route = Route.Player(detail.series, detail.episodes, index, position)
                        }
                    },
                    onNextEpisode = {},
                    onFavorite = { state.detail.series?.let { vm.toggleFavorite(it) } },
                    onSeries = { series ->
                        // 从季签切换时把光标留在新季上；从相关推荐进来则按常规落在播放键。
                        pendingSeasonFocus = series.id
                        vm.openDetail(series)
                        route = Route.Detail(series.id, series)
                    },
                    onReserve = { entry -> vm.toggleSeasonReserve(entry) },
                    reserved = state.detail.reserved,
                    onReserveToggle = { vm.toggleDetailReserve() },
                    onActor = vm::openActor,
                    onActorClose = vm::closeActor,
                    onActorDetail = { series ->
                        // 先关弹窗再切路由：否则新详情页会继承上一位演员的弹窗状态。
                        vm.closeActor()
                        vm.openDetail(series)
                        route = Route.Detail(series.id, series)
                    },
                    onActorLoadMore = vm::loadMoreActor,
                    onActorRetry = { state.actor.actor?.let(vm::openActor) },
                    actor = state.actor,
                    onExpandSynopsis = vm::toggleSynopsis,
                    showBack = snapshot?.showScreenBack == true,
                    creator = state.creator,
                    reviews = state.reviews,
                    onCreatorFollow = vm::toggleCreatorFollow,
                    onCreatorLoadMoreWorks = vm::loadMoreCreatorWorks,
                    onReviewLoadMore = vm::loadMoreReviews,
                )

                is Route.Player -> PlayerRoute(
                    route = target,
                    vm = vm,
                    clock = clock,
                    // 启动选剧模式下返回直接回首页；普通播放返回详情。
                    onBack = {
                        if (target.startupCandidates.isNotEmpty()) {
                            // 启动选剧层返回首页：用掉保护，下次在首页按返回才退出。
                            startupBackGuard = false
                            route = Route.Main
                        } else route = Route.Detail(target.series.id, target.series)
                    },
                    // 切剧已在 PlayerScreen 内通过 session.switchSeries 完成，无需外层重建 route。
                    onSwitchSeries = {},
                )

                is Route.Collection -> CollectionScreen(
                    title = target.kind.title,
                    entries = vm.collectionItems(target.kind),
                    onDetail = { series -> vm.openDetail(series); route = Route.Detail(series.id, series) },
                    onBack = { route = Route.Main },
                )

                is Route.ActorRank -> ActorRankScreen(
                    state = state.actorRank,
                    actorState = state.actor,
                    onBoard = { board -> vm.loadActorRank(board) },
                    onActor = vm::openActor,
                    onActorClose = vm::closeActor,
                    onActorDetail = { series ->
                        // 先关弹窗再切路由：否则详情页一进来就带着上一位演员的档案。
                        vm.closeActor()
                        vm.openDetail(series)
                        route = Route.Detail(series.id, series, from = Route.ActorRank)
                    },
                    onActorLoadMore = vm::loadMoreActor,
                    onActorRetry = { state.actor.actor?.let(vm::openActor) },
                    onLoadMore = vm::loadMoreActorRank,
                    onRetry = { vm.loadActorRank(state.actorRank.board) },
                )
            }
        }

        ToastHost(
            message = state.toast,
            kind = state.toastKind,
            modifier = Modifier.align(Alignment.BottomCenter).background(androidx.compose.ui.graphics.Color.Transparent),
        )
    }

    // 手机发起的一起看邀请：电视拥有最终决定权，任何页面都能弹出同意/拒绝。
    val partyInvite = lanState.partyInvite
    if (partyInvite != null) {
        WatchPartyInviteDialog(
            invite = partyInvite,
            onAccept = { vm.lan.respondWatchPartyInvite(true) },
            onReject = { vm.lan.respondWatchPartyInvite(false) },
        )
    }

    if (showApiStatus) {
        ApiStatusDialog(
            state = apiStatus,
            onRefresh = { key -> vm.refreshApiStatus(key) },
            onDismiss = { showApiStatus = false },
        )
    }
    // 全局统一的「需要登录」弹窗：任何需要登录的动作触发 loginRequired 后弹出去登录/返回。
    if (state.loginRequired > 0) {
        LoginPromptDialog(
            message = state.loginMessage,
            onGoLogin = {
                vm.clearLoginRequired()
                // 弹窗可能在详情页/播放器等非 Main 路由上触发；必须先回 Main 再切账号页，
                // 否则账号页（属于 Route.Main 的 MainTabContent）不会渲染，点了「去登录」像没反应。
                tab = Tab.ACCOUNT
                route = Route.Main
            },
            onDismiss = { vm.clearLoginRequired() },
        )
    }
    UpdateDialog(
        state = update,
        onDownload = vm::downloadUpdate,
        onCancelDownload = vm::cancelUpdateDownload,
        onInstall = {
            val info = update.update
            val path = update.apkPath
            val activity = context as? Activity
            if (info != null && path != null && activity != null) {
                runCatching { AppUpdateInstaller.install(activity, File(path), info) }
                    .onSuccess { launched ->
                        if (!launched) vm.notifyUpdate("已在系统中打开安装权限页，允许后返回再点「立即安装」")
                    }
                    .onFailure {
                        vm.notifyUpdate(it.message ?: "无法启动安装，请稍后重试")
                    }
            }
        },
        onRetry = {
            if (update.update != null && update.phase == com.hongguotv.nativeapp.ui.data.UpdatePhase.ERROR) vm.downloadUpdate()
            else vm.checkUpdates()
        },
        onDismiss = vm::dismissUpdateDialog,
        onPickMirror = vm::setUpdateMirror,
        onOpenWeb = { url ->
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching { context.startActivity(intent) }.isSuccess
            if (!opened) {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("下载地址", url))
                vm.toast("无法打开浏览器，下载地址已复制")
            }
        },
    )
}

@Composable
private fun PlayerRoute(
    route: Route.Player,
    vm: AppViewModel,
    clock: String,
    onBack: () -> Unit,
    onSwitchSeries: (Int) -> Unit,
) {
    val sleepState by vm.sleepState.collectAsStateWithLifecycle()
    // 启动选剧池：首屏是第 1 页快照（已够起播），后续页在 VM 后台补齐后这里会跟着变长。
    // 这样冷启动不必等 5 页 feed 拉齐才放行，切剧列表稍后自动丰富。
    val filledCandidates by vm.startupCandidates.collectAsStateWithLifecycle()
    // 无限滑：三个非推荐剧种各自的可切池，翻页时实时变长；推荐复用 startupCandidates。
    val shortPool by vm.shortPool.collectAsStateWithLifecycle()
    val comicPool by vm.comicPool.collectAsStateWithLifecycle()
    val aiPool by vm.aiPool.collectAsStateWithLifecycle()
    val effectiveCandidates = if (route.startupCandidates.isNotEmpty()) {
        filledCandidates.ifEmpty { route.startupCandidates }
    } else route.startupCandidates
    // 放映刷剧模式：未播完整集不写接着看/历史，切剧按历史进度续播。
    // 锁定进入时的判断，切栏目/翻页时候选池瞬时为空也不改模式（与 PlayerScreen 一致）。
    val startupMode = remember(route.series.id) { route.startupCandidates.isNotEmpty() }
    val session = remember(route.series.id) {
        PlayerSession(
            context = vm.getApplication(),
            repository = vm.repository,
            library = vm.library,
            extras = vm.extras,
            // 退出播放节点上报进度到云端（心跳不触发），换设备续播更及时。
            onProgressReport = vm::reportPlaybackProgress,
            // 焦点弹幕的评论来源：当前集普通评论按点赞降序，VM 走 JS 门面拉取。
            loadCommentFocus = { seriesId, vid -> vm.loadCommentFocusItems(seriesId, vid) },
            initialSeries = route.series,
            initialEpisodes = route.episodes,
            initialIndex = route.episodeIndex,
            initialPositionMs = route.positionMs,
            startupMode = startupMode,
            // 首页视频流记入历史策略：实时读 VM 状态，设置页「视频流记录历史」改完立即生效。
            // 此前 TV 未注入 → 固定走 LEGACY（只记播完的集）；现与手机端第一层口径一致。
            feedHistoryPolicyProvider = { vm.feedHistoryPolicy.value },
        )
    }
    // 无人观看三阶段：播放中（含缓冲）持续上报活跃，Activity 据此刷新空闲计时；
    // 播完/暂停/停在预约弹窗都算停下来。用 snapshotFlow 观察而不是直接读状态，
    // 避免播放状态每次变化都把整个 PlayerRoute 重组一遍。
    LaunchedEffect(session) {
        snapshotFlow { session.playing || session.buffering }
            .collect { vm.setPlaybackActive(it) }
    }
    DisposableEffect(session) {
        vm.setActivePlayer(session)
        onDispose {
            // 一起看时本机退出播放页，立刻通知对端一起退出。
            vm.lan.notifyPlaybackClosed()
            vm.setActivePlayer(null)
            // 离开播放页即视为「停下来」，不必等下一次空闲检测 tick。
            vm.setPlaybackActive(false)
            // 先落盘再刷新首页：否则「接着看」要等下次启动才出现。
            session.release()
            // 首页栏目重排延后一帧：别和「详情页重新上屏」抢同一帧的主线程。
            vm.syncWatchHistoryDeferred()
        }
    }
    // 启动选剧第一层：等首集「真正出画」后才铺剧种预热与 feed 补齐。
    // 用 firstFrameReady（onRenderedFirstFrame 置位）而不是 ready/route 提交——后者在首集
    // 还在解析地址时就已成立，预热会挤进同一把 JS 闸门，正是「标签切过去视频跟不上」的根因。
    // 带 startupCandidates 才算启动放映；普通点剧进来不触发。只烧一次，避免切剧/换集重跑。
    var startupWarmed by remember(route.series.id) { mutableStateOf(false) }
    LaunchedEffect(session.firstFrameReady) {
        if (!startupWarmed && session.firstFrameReady && route.startupCandidates.isNotEmpty()) {
            startupWarmed = true
            vm.notifyStartupPlaybackReady()
        }
    }
    // 切后台暂停、回前台恢复：Activity 不随 Compose 页面 dispose，切后台时播放器会继续播。
    // 只在切后台前正在播时才恢复，不覆盖用户此前的手动暂停。
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.onAppBackground() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { session.onAppForeground() }
    // 定时关闭·暂停播放：到点落到当前播放器会话（切剧/跨季后这里会指向新 session）。
    LaunchedEffect(Unit) {
        vm.sleepFire.collect { action ->
            if (action == com.hongguotv.nativeapp.ui.data.SleepAction.PAUSE) {
                session.pause()
                vm.toast("定时到点，已暂停播放")
            }
        }
    }
    PlayerScreen(
        session = session,
        settings = remember { vm.settingsSnapshot() },
        onBack = onBack,
        onPlaybackToggled = { playing -> vm.lan.notifyPlaybackToggle(playing) },
        clock = clock,
        startupCandidates = effectiveCandidates,
        startupIndex = route.startupIndex,
        onSwitchSeries = onSwitchSeries,
        // 切剧后滚动预热附近剧首集：每次播放预解析附近一批，越切越有缓存。
        onPreloadNeighbors = vm::preloadNeighborSeries,
        // 第一层划到某剧：记入去重，3 天内不再出现在推荐 feed 池。
        onSeriesSwiped = { id -> vm.markSeriesSwiped(id) },
        // 第一层演员胶囊：与手机端首页同源，取 detail.actors 前 2 名。
        onActors = { id ->
            withContext(Dispatchers.IO) {
                runCatching { vm.repository.detail(id).actors }
                    .getOrDefault(emptyList())
                    .filter { it.name.isNotBlank() }
                    .take(2)
                    .joinToString(" ") { it.name }
            }
        },
        // 第一层左右键切剧种：首部优先立即播，其余后台补全（VM 内缓存，来回切零网络）。
        onLoadCategory = { cat -> vm.loadStartupCategory(cat) },
        onLoadCategoryFirst = { cat, excludeId -> vm.loadCategoryFirst(cat, excludeId) },
        // 无限滑：按剧种取实时池 + 池尾翻页。推荐用已补齐的候选池，其余用各自 StateFlow 池。
        poolForCategory = { cat ->
            when (cat) {
                com.hongguotv.nativeapp.ui.data.StartupCategory.RECOMMEND -> effectiveCandidates
                com.hongguotv.nativeapp.ui.data.StartupCategory.SHORT -> shortPool
                com.hongguotv.nativeapp.ui.data.StartupCategory.COMIC -> comicPool
                com.hongguotv.nativeapp.ui.data.StartupCategory.AI -> aiPool
            }
        },
        onLoadMoreCategory = { cat -> vm.loadMoreStartupCategory(cat) },
        sleepState = sleepState,
        onSetSleep = { mode, value, action -> vm.setSleep(mode, value, action) },
        onSleepAction = { action -> vm.setSleepAction(action) },
        onCancelSleep = { vm.cancelSleep() },
        onEpisodeAdvanced = { vm.onEpisodeEnded() },
        // 进入推荐放映时开 VIP 预留位：取流优先于后台预热，切剧不再排在十几条预热后面。
        onStartupReserve = { active -> vm.setStartupGateReserve(active) },
        // 跨季连播到头、下一季待上线：按当前订阅态切换预约（与详情页/日历同一条链路）。
        onToggleNextSeasonReserve = { series, reservationId, season ->
            vm.toggleReserveWithId(series, reservationId, season)
        },
        isSeriesReserved = { seriesId -> vm.isReservedFor(seriesId) },
    )
}

@Composable
private fun MainTabContent(
    tab: Tab,
    vm: AppViewModel,
    state: com.hongguotv.nativeapp.ui.data.AppState,
    snapshot: com.hongguotv.nativeapp.ui.data.SettingsSnapshot?,
    onTab: (Tab) -> Unit,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onSearch: () -> Unit,
    onCollection: (CollectionKind) -> Unit,
    /** 排行榜页的「演员榜」入口：换的是对象（人）而不是榜单口径，所以走独立路由。 */
    onActorRank: () -> Unit,
    /** 追剧页「我的预约」里的上新日历入口。 */
    onCalendar: () -> Unit,
    onApiStatus: () -> Unit = {},
    homeEntry: FocusRequester? = null,
    theaterEntry: FocusRequester? = null,
    rankEntry: FocusRequester? = null,
    newDramaEntry: FocusRequester? = null,
    libraryEntry: FocusRequester? = null,
    settingsEntry: FocusRequester? = null,
    accountEntry: FocusRequester? = null,
    upFocus: FocusRequester? = null,
    /** 焦点回顶栏的边沿计数，透传给当前 tab 列表做回顶滚动。 */
    contentReturnTick: Int = 0,
) {
    val favoriteIds = remember(state.library.version) { state.library.favorites.map { it.id }.toSet() }
    val progressById = remember(state.library.version) { state.library.history.associateBy { it.series.id } }
    // 账号中心点「我的收藏 / 观看历史」时的一次性分区请求：追剧页消费后立刻清空，
    // 否则下次从顶栏进追剧会被旧值反复劫持。
    var libraryTarget by remember { mutableStateOf<LibraryTab?>(null) }
    // 进入页面即按需加载：不依赖顶栏点击路径，冷启动或从其它页返回都能自愈。
    LaunchedEffect(tab, state.booted, state.account.signedIn) {
        if (!state.booted) return@LaunchedEffect
        when (tab) {
            Tab.THEATER -> if (state.theater.items.isEmpty() && !state.theater.loading) {
                // 与手机端一致：剧场默认进「综合」（官方 bookmall 找剧首页流）。
                vm.loadTheater(null, comprehensive = true)
            }
            Tab.RANK -> if (state.ranking.items.isEmpty() && !state.ranking.loading)
                vm.loadRanking(state.ranking.board, state.ranking.kind)
            Tab.NEW_DRAMA -> {
                // 排行榜同款：进入页面只确保「当前子标签」加载，不预加载其它两个标签。
                // 从追剧页入口进来时 subTab 已是 2，这里就只拉预约；默认进来则只拉新剧推荐。
                vm.ensureNewDramaTabLoaded(state.newDrama.subTab)
            }
            Tab.LIBRARY -> {
                // 追剧页三栏（看过/收藏/预约）读本机库：进页先按需拉一轮云端，
                // 进来看到的就是最新的，而不是等定时器。
                vm.syncIfStale()
                vm.refreshLibraryState()
                // 预约纳入数据隔离：进入追剧页按需拉取（未登录 / 云同步关闭时内部自动跳过）。
                vm.loadCloudReservations()
            }
            // 已登录进账号中心要看到真实的收藏/历史数量，先把本地库映射进页面状态；
            // 未登录则维持原来的「进页即出扫码」行为。
            Tab.ACCOUNT -> if (state.account.signedIn) {
                // 同步开启时账号页镜像读本机库，同样要进来先补一轮。
                vm.syncIfStale()
                vm.refreshLibraryState()
                // 同步关闭（隔离模式）才刷新云端缓存：账号页读缓存，手机端新增内容回电视即可见。
                // 同步开启时账号页读本机库（runSync 结果），绝不能再刷缓存——否则会把开同步时
                // 清空的缓存重新填回并落盘，违背"开同步清缓存、等下次登录再填充"。
                if (!state.account.syncEnabled) vm.refreshCloudCache()
                // 预约无条件刷新：函数内部按开关决定写缓存（关）还是本机库（开），保持预约最新。
                vm.loadCloudReservations(force = true)
            } else if (state.account.mode == LoginMode.QR && state.account.qrBitmap == null) {
                vm.startQrLogin()
            }
            else -> Unit
        }
    }
    when (tab) {
        Tab.HOME -> HomeScreen(
            state = state.home,
            posterColumns = snapshot?.posterColumns ?: 0,
            favoriteIds = favoriteIds,
            progressById = progressById,
            onPlay = onPlay,
            onDetail = onDetail,
            onResume = onResume,
            onFavorite = { vm.toggleFavorite(it) },
            onCollection = onCollection,
            onRefresh = { vm.loadHome(refresh = true) },
            onHeroIndex = vm::setHeroIndex,
            entryFocus = homeEntry,
            upFocus = upFocus,
            returnToTopTick = contentReturnTick,
        )

        Tab.THEATER -> TheaterScreen(
            state = state.theater,
            posterColumns = snapshot?.posterColumns ?: 0,
            // 综合走官方 bookmall 找剧首页流（无筛选面板）；真人剧/漫剧/AI剧走 landpage 筛选流。
            onType = { type -> vm.loadTheater(type, comprehensive = (type == null)) },
            onFilter = { group, option -> vm.selectTheaterFilter(group, option) },
            onResetFilters = vm::clearTheaterFilters,
            onLoadMore = vm::loadMoreTheater,
            onDetail = onDetail,
            onRetry = {
                vm.loadTheater(
                    if (state.theater.comprehensive) null else state.theater.type,
                    comprehensive = state.theater.comprehensive,
                )
            },
            entryFocus = theaterEntry,
            upFocus = upFocus,
            returnToTopTick = contentReturnTick,
        )

        Tab.RANK -> RankingScreen(
            state = state.ranking,
            onKind = { kind -> vm.loadRanking(kind = kind) },
            onBoard = { board -> vm.loadRanking(board = board) },
            onActorRank = onActorRank,
            onDetail = onDetail,
            onLoadMore = vm::loadMoreRanking,
            onRetry = { vm.loadRanking(board = state.ranking.board, kind = state.ranking.kind) },
            entryFocus = rankEntry,
            upFocus = upFocus,
            returnToTopTick = contentReturnTick,
        )

        Tab.NEW_DRAMA -> NewDramaScreen(
            state = state,
            posterColumns = snapshot?.posterColumns ?: 0,
            entryFocus = newDramaEntry,
            upFocus = upFocus,
            returnToTopTick = contentReturnTick,
            onSubTab = vm::setNewDramaSubTab,
            onDetail = onDetail,
            onLoadMore = vm::loadMoreNewSeries,
            onRetry = { vm.retryCurrentNewDramaTab() },
            onSelectDate = { date -> vm.loadCalendar(date, force = true) },
            onOpenCalendarItem = { item -> onDetail(item.series) },
            onReserve = { item ->
                if (item.reservationId.isNotBlank()) {
                    vm.reserveSeries(item.series, item.reservationId)
                } else {
                    vm.toast("这部剧暂不支持预约")
                }
            },
            onLoadMoreCalendar = vm::loadMoreCalendar,
            onRequireLogin = { msg -> vm.requireLogin(msg) },
            onCancelCalendarReserve = { item -> vm.cancelCalendarReservation(item) },
            // 新剧预约子标签
            onSelectUpcoming = { key, id -> vm.selectUpcoming(key, id) },
            onLoadUpcoming = { vm.loadUpcoming() },
            onLoadMoreUpcoming = vm::loadMoreUpcoming,
            onOpenUpcomingItem = { item -> onDetail(item.show.series) },
            onReserveUpcoming = { item ->
                if (item.show.reservationId.isNotBlank()) {
                    vm.reserveSeries(item.show.series, item.show.reservationId)
                } else {
                    vm.toast("这部剧暂不支持预约")
                }
            },
            onCancelUpcomingReserve = { item -> vm.cancelUpcomingReservation(item) },
        )

        Tab.LIBRARY -> LibraryScreen(
            state = state.library,
            posterColumns = snapshot?.posterColumns ?: 0,
            onDetail = onDetail,
            // 片单页的「继续观看」与首页「接着看」同一行为：直接续播，不进详情页。
            onResume = { progress -> onResume(progress.series) },
            onRemoveHistory = vm::removeHistory,
            onToggleFavorite = { vm.toggleFavorite(it) },
            onRemoveReservation = vm::removeReservation,
            onGoTheater = { onTab(Tab.THEATER) },
            onGoNewReservations = onCalendar,
            version = state.library.version,
            initialTab = libraryTarget,
            onInitialTabConsumed = { libraryTarget = null },
            entryFocus = libraryEntry,
            upFocus = upFocus,
            returnToTopTick = contentReturnTick,
        )

        Tab.SETTINGS -> if (snapshot != null) {
            SettingsScreen(
                vm = vm,
                snapshot = snapshot,
                versionName = BuildConfig.VERSION_NAME,
                onApiStatus = onApiStatus,
                entryFocus = settingsEntry,
                upFocus = upFocus,
            )
        }

        Tab.ACCOUNT -> AccountScreen(
            state = state.account,
            library = state.library,
            posterColumns = snapshot?.posterColumns ?: 0,
            onLogin = vm::startQrLogin,
            onSignOut = vm::signOut,
            onSwitchMode = vm::switchLoginMode,
            onPhone = vm::setLoginPhone,
            onCode = vm::setLoginCode,
            onSendCode = vm::sendLoginCode,
            onVerify = vm::verifyLoginCode,
            onResetPhone = vm::resetLoginPhone,
            onCountryCode = vm::setCountryCode,
            onOpenLibrary = { target ->
                libraryTarget = target
                onTab(Tab.LIBRARY)
            },
            onDetail = onDetail,
            onResume = { series -> onResume(series) },
            onToggleSync = { enabled, mode -> vm.setSyncEnabled(enabled, mode) },
            onSyncNow = vm::runSync,
            entryFocus = accountEntry,
            upFocus = upFocus,
        )
    }
}

/** 电视端「一起看」邀请弹窗：手机只能发起邀请，必须电视点同意才开始同步。 */
@Composable
private fun WatchPartyInviteDialog(
    invite: com.hongguotv.core.LanModels.Playback,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    val acceptFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { acceptFocus.requestFocus() }
    Dialog(onDismissRequest = onReject) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF1B1F2A),
            modifier = Modifier.width(520.dp).focusable(),
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "手机邀请你一起看",
                    color = Gold.Core,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    buildString {
                        append("《").append(invite.title.ifBlank { "正在播放的剧" }).append("》")
                        if (invite.episodeLabel.isNotBlank()) append(" ").append(invite.episodeLabel)
                        append("\n同意后以电视为主端同步播放，手机进度将跟随电视。")
                    },
                    color = Paper.Primary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(onClick = onAccept, modifier = Modifier.focusRequester(acceptFocus).weight(1f)) {
                        Text("同意一起看")
                    }
                    Button(onClick = onReject, modifier = Modifier.weight(1f)) {
                        Text("拒绝")
                    }
                }
            }
        }
    }
}
