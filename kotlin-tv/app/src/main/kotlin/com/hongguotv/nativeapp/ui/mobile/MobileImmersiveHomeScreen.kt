// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.Coil
import coil.request.ImageRequest
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.ContentType
import com.hongguotv.core.ResumePolicy
import com.hongguotv.core.Series
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.ui.components.HeatChip
import com.hongguotv.nativeapp.ui.components.OfficialBadge
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.components.heatLabel
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.StartupCategory
import com.hongguotv.nativeapp.ui.player.FeedWarmupHolder
import com.hongguotv.nativeapp.ui.player.FeedWarmupPool
import com.hongguotv.nativeapp.ui.player.PlayerSession
import com.hongguotv.nativeapp.ui.player.WarmSlotFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot

private enum class ImmersiveChannel(val label: String) {
    RECOMMEND("推荐"),
    REAL("真人剧"),
    COMIC("漫剧"),
    AI("AI剧"),
}

/**
 * 频道 → TV 端第一层剧种池。四个频道共用 TV 端那套无限滑候选池：
 * 推荐走 startupCandidates，其余走各剧种池，翻页由 loadMoreStartupCategory 续上。
 */
private val ImmersiveChannel.startupCategory: StartupCategory
    get() = when (this) {
        ImmersiveChannel.RECOMMEND -> StartupCategory.RECOMMEND
        ImmersiveChannel.REAL -> StartupCategory.SHORT
        ImmersiveChannel.COMIC -> StartupCategory.COMIC
        ImmersiveChannel.AI -> StartupCategory.AI
    }

/** VM 里存的是 data 层 StartupCategory，这里反解回 UI 频道标签（一一对应）。 */
private fun immersiveChannelOf(category: StartupCategory): ImmersiveChannel = when (category) {
    StartupCategory.RECOMMEND -> ImmersiveChannel.RECOMMEND
    StartupCategory.SHORT -> ImmersiveChannel.REAL
    StartupCategory.COMIC -> ImmersiveChannel.COMIC
    StartupCategory.AI -> ImmersiveChannel.AI
}

/** 推荐频道首屏取数：guessFeed 个性化会话冷启动偶发未就绪，空结果最多再试这么多次（不含首次）。 */
internal const val RECOMMEND_LOAD_MAX_ATTEMPTS = 3
internal const val RECOMMEND_LOAD_RETRY_DELAY_MS = 900L

/** 切到下一部剧后，全屏海报「看一眼」的停留时长；之后暖帧才淡入补位，不拖慢切剧。 */
internal const val IMMERSIVE_POSTER_HOLD_MS = 150L

/** 当前页停稳后需要预取的封面：往后 1~3 部，去空去重（对齐 MyDouyin `prefetchArtwork`）。 */
internal fun immersiveCoverPrefetchUrls(items: List<Series>, index: Int): List<String> {
    if (index !in items.indices) return emptyList()
    val seen = HashSet<String>()
    return (index + 1..index + 3)
        .mapNotNull { items.getOrNull(it)?.cover?.takeIf { url -> url.isNotBlank() } }
        .filter { seen.add(it) }
}

/**
 * 推荐频道首屏取数拿到空结果时是否再试一次。
 *
 * 只有推荐（guessFeed 个性化会话，冷启动 JS/网络时序敏感）需要重试；真人/漫剧/AI 走稳定的
 * 分类页接口，取数即来，不重试。之前首拉空就直接锁死错误态，而 LaunchedEffect 的 key 只有
 * channel，用户只能靠「切走再切回」间接重新取数才恢复——本函数让空结果自愈，无需手动干预。
 *
 * [attempt] 从 1 起，表示刚完成的是第几次取数；[loadedEmpty] 本次是否拿到空；
 * [poolNonEmpty] 池是否已被后台补齐/其他路径填上（填上即视为成功，不必再拉）；
 * [stillCurrent] 用户是否仍停留在该频道（切走了就别再为旧频道刷网络）。
 */
internal fun shouldRetryRecommendLoad(
    category: StartupCategory,
    attempt: Int,
    loadedEmpty: Boolean,
    poolNonEmpty: Boolean,
    stillCurrent: Boolean,
): Boolean =
    category == StartupCategory.RECOMMEND &&
        attempt < RECOMMEND_LOAD_MAX_ATTEMPTS &&
        loadedEmpty &&
        !poolNonEmpty &&
        stillCurrent

/**
 * 沉浸暗场主题首页：整屏竖滑刷剧。
 *
 * 一屏一部剧：全屏封面 + 底部信息与「立即播放」、右侧追剧/选集/详情操作列，
 * 上滑进入下一部；顶部可切换 推荐 / 真人剧 / 漫剧 / AI剧 频道。画面层始终深色，
 * 与外观模式无关，保证播放器级的沉浸观感。
 */
@Composable
fun MobileImmersiveHomeScreen(
    state: AppState,
    vm: AppViewModel,
    navBarStyle: MobileNavBarStyle,
    onDetail: (Series) -> Unit,
    onResume: (Series, Long) -> Unit,
    onSearch: () -> Unit,
    onOpenComments: (MobileCommentTarget) -> Unit = {},
    // 暗场 feed 的共享播放器（TV 端单播放器同构）。由上层跨 route 持有：
    // 停住页切剧时在此 switchSeries，进播放页时同一个实例交接过去，零重新缓冲。
    sharedSession: PlayerSession? = null,
    onActivateSession: (PlayerSession, Series) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    // 首帧预热池与共享会话同生命周期（进程级持有），路由切换/组合重建不释放解码器。
    // 池按硬件并发解码数与运行时成败逐级回退（+2 → +1 → 0），不创建多余 ExoPlayer。
    // 必须等本地库加载完成（state.booted）再读 vm.library.maxQuality：手机端已去掉冷启动
    // 整页门，首帧组合就会进这里；未加载时 library.state() 会抛
    // "Load the local library before accessing it" 导致冷启动/重启直接闪退，报告来不及弹。
    val warmPool = remember(vm, state.booted) {
        if (!state.booted) null
        else FeedWarmupHolder.getOrCreate(appContext, vm.repository.http, vm.library.maxQuality)
    }
    // 频道状态提升到 VM：切底部 tab（剧场/我的）再回来时本 Composable 会被 dispose 再重进，
    // 局部 rememberSaveable 在同一 Activity 内不保留 → 频道退回「推荐」。VM 持有则跨重建稳定。
    val channelCategory by vm.immersiveHomeChannel.collectAsStateWithLifecycle()
    val channel = immersiveChannelOf(channelCategory)
    val category = channelCategory

    // 四个频道共用 TV 端第一层那套无限滑候选池：翻页时列表实时变长，滑到池尾由
    // loadMoreStartupCategory 续下一页（内置去重 / 空页容错 / 单飞），不再受首页货架固定条数限制。
    val recommendPool by vm.startupCandidates.collectAsStateWithLifecycle()
    val shortPool by vm.shortPool.collectAsStateWithLifecycle()
    val comicPool by vm.comicPool.collectAsStateWithLifecycle()
    val aiPool by vm.aiPool.collectAsStateWithLifecycle()

    val items: List<Series> = when (category) {
        StartupCategory.RECOMMEND -> recommendPool
        StartupCategory.SHORT -> shortPool
        StartupCategory.COMIC -> comicPool
        StartupCategory.AI -> aiPool
    }

    // 加载中标记按「哪个频道在加载」记，而不是一个全局布尔：
    // 之前共用 channelLoading，切频道时旧频道的加载还没结束（true），新频道 loadChannel 会被
    // 早退守卫拦下永不发请求；旧请求结束后又把 loading 清掉而不报错 → 新频道永远停在
    // 「暂时没有可刷的内容」且不加载。改为记录 loadingCategory，按频道判定/清理。
    var loadingCategory by remember { mutableStateOf<StartupCategory?>(null) }
    var channelError by remember { mutableStateOf<String?>(null) }

    // 首屏：池为空才拉第一页（推荐走 feed 游标，其余走分类页 + 并发补分集），都复用 TV 端方法。
    // 推荐频道即使池非空也要走一次：recommendForIndicator 内部 resumeOrdered 会把池 rotate 到
    // 第一个没 swiped 的剧。开机已填好池，若这里因 items 非空直接 return，就永远从池首开始——
    // 那正是「每次打开都是这几部」。该函数幂等（已 rotate 后再调不会再变），内部单飞不重复拉网络。
    fun loadChannel(force: Boolean = false) {
        val target = category
        val needsRecommendRotate =
            target == StartupCategory.RECOMMEND && items.isNotEmpty() && !vm.immersiveRecommendRotated
        if (!force && !needsRecommendRotate && (items.isNotEmpty() || loadingCategory == target)) return
        loadingCategory = target
        channelError = null
        scope.launch {
            var attempt = 0
            var loaded: List<Series> = emptyList()
            while (true) {
                attempt++
                loaded = try {
                    withContext(Dispatchers.IO) {
                        if (target == StartupCategory.RECOMMEND) vm.recommendForIndicator()
                        else vm.loadStartupCategory(target)
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    if (loadingCategory == target) loadingCategory = null
                    throw cancel
                } catch (_: Throwable) {
                    // 任何意外异常都不能让 loadingCategory 卡在 target 上（会永久停在加载态/空态）。
                    emptyList()
                }
                if (target == StartupCategory.RECOMMEND) vm.immersiveRecommendRotated = true
                // 池可能已被后台补齐/其他路径填上：读实时 StateFlow，不依赖本协程捕获的陈旧 items。
                val poolNonEmpty = when (target) {
                    StartupCategory.RECOMMEND -> vm.startupCandidates.value.isNotEmpty()
                    StartupCategory.SHORT -> vm.shortPool.value.isNotEmpty()
                    StartupCategory.COMIC -> vm.comicPool.value.isNotEmpty()
                    StartupCategory.AI -> vm.aiPool.value.isNotEmpty()
                }
                val stillCurrent = vm.immersiveHomeChannel.value == target
                // 拿到内容或池非空即成功收尾；空结果按策略决定是否再试一次。
                if (loaded.isNotEmpty() || poolNonEmpty ||
                    !shouldRetryRecommendLoad(target, attempt, loaded.isEmpty(), poolNonEmpty, stillCurrent)
                ) {
                    break
                }
                // 冷启动时序：JS 会话/网络尚未就绪，退避后重试。期间用户切走则不再为旧频道刷网络。
                delay(RECOMMEND_LOAD_RETRY_DELAY_MS * attempt)
                if (vm.immersiveHomeChannel.value != target) break
            }
            if (loadingCategory == target) loadingCategory = null
            // 只在「仍是同一频道」且实时池确实为空时落错误态，避免旧频道的失败把新频道打成错误页。
            val poolEmptyNow = when (target) {
                StartupCategory.RECOMMEND -> vm.startupCandidates.value.isEmpty()
                StartupCategory.SHORT -> vm.shortPool.value.isEmpty()
                StartupCategory.COMIC -> vm.comicPool.value.isEmpty()
                StartupCategory.AI -> vm.aiPool.value.isEmpty()
            }
            if (vm.immersiveHomeChannel.value == target && loaded.isEmpty() && poolEmptyNow) {
                channelError = "内容加载失败"
            }
        }
    }

    LaunchedEffect(channel) { loadChannel() }

    val loading = loadingCategory == category && items.isEmpty()
    val error = channelError?.takeIf { items.isEmpty() }

    // 单一 PagerState（pageCount 是动态 lambda）。切频道/池骤缩时，务必把 currentPage 钳回
    // 合法范围——这是切剧种闪退的根因：切频道瞬间 items.size 骤减，旧 currentPage 越界，
    // VerticalPager 布局时抛越界异常。TV 端第一层用 currentStartupIndex.coerceIn 钳制索引，
    // 手机端这里等价地对 pagerState 做归零 + 钳制，不再用 key(channel) 重建（重建与重组有竞争窗口）。
    // 页码按频道存 VM（savedImmersiveChannelPage）：跨 dispose / 跨频道切换都稳定。
    // 局部 rememberSaveable(channel) 以频道为 key，切走再切回时旧 state 被销毁归零，
    // 各频道的刷剧位置（第几部）留不住；放 VM 后切回来直接落回离开前那一部。

    // ── 闪退根治：pageCount 在滚动 measure 阶段骤缩导致 getKey 越界 ──────────
    // 真机栈：VerticalPager measure → PagerLazyLayoutItemProvider.getKey(Index 4, size 4) 越界。
    // 日志佐证：pool 8→4→8、剧 id 连续变化（切频道）。根因是 pageCount={items.size} 随池
    // 骤缩，而 Pager 正在用旧 currentPage(高位) 预布局 beyondViewport 页；钳制在异步
    // LaunchedEffect 里赶不上同步 measure，于是按 index=4 取 key 时 provider 只剩 4 项 → 崩。
    // 对策：
    //  1) pageCount 用「稳定单调」的 count：同一频道内只增不减（分类池本来就只 append，
    //     去重不会缩），避免任何中途抖动；切频道时随 key 重建而重置到新池 size。
    //  2) key(channel) 绑定整个 PagerState：切频道时 state 连同旧 currentPage 一起销毁，
    //     新 state 以 initialPage=0 从新池重新布局，measure 阶段 pageCount 与 provider 恒一致。
    //  3) 页面内容仍用 items.getOrNull(page) 兜底，极端越界只显示空白不崩。
    val stablePageCount = remember(channel) { mutableIntStateOf(items.size) }
    LaunchedEffect(channel, items.size) {
        if (items.size > stablePageCount.intValue) stablePageCount.intValue = items.size
    }
    val pagerState = key(channel) {
        // 从第二层/详情页返回时本组件重建。用「共享会话正在播的剧」在池中的位置当初始页，
        // 而不是纯数字保存页码：离开期间池可能被后台 loadMore/去重 rotate 改过顺序，
        // 按旧页码取到的 items[page] 已不是当前剧，切剧 effect 会据此把会话切走——
        // 现象就是「进第二层再返回，剧变了」。会话即真相源，对齐 TV 端第一层/第二层
        // 共用 session、返回不切剧的语义。找不到（剧不在本池）才退回该频道保存的页码。
        val playingId = sharedSession?.series?.id
        val bySession = if (playingId.isNullOrBlank()) -1 else items.indexOfFirst { it.id == playingId }
        val wanted = if (bySession >= 0) bySession else vm.savedImmersiveChannelPage(category)
        val initial = wanted.coerceIn(0, (stablePageCount.intValue - 1).coerceAtLeast(0))
        rememberPagerState(initialPage = initial, pageCount = { stablePageCount.intValue })
    }
    // 停稳时把当前页写回 VM（按频道），供切频道切回 / 离开返回后恢复。
    LaunchedEffect(pagerState.settledPage) { vm.saveImmersiveChannelPage(category, pagerState.settledPage) }
    // 只在「真正切换频道」时做一次暂停；首次组合必须跳过——从第二层返回第一层时本组件被移出又重组，
    // 这里不能误触发。页码不再归零：pagerState 按 key(channel) 重建时已从 VM 读取该频道保存的页码，
    // 切回来直接落在离开前那一部（用户要的「38/50 切走再切回还是 38/50」）。
    var lastChannel by rememberSaveable { mutableStateOf(channel) }
    LaunchedEffect(channel) {
        if (channel == lastChannel) return@LaunchedEffect
        lastChannel = channel
        // 切频道先无条件暂停并落盘上一部：按当前「视频流记入历史」策略决定是否写入，
        // 再交给新剧池就绪后的切剧 effect 起播。
        sharedSession?.pauseAndSave()
    }
    LaunchedEffect(items.size) {
        // 池骤缩（切频道 / 去重后变短）：把越界的 currentPage 钳到最后一页。
        val last = (items.size - 1).coerceAtLeast(0)
        if (items.isNotEmpty() && pagerState.currentPage > last) {
            pagerState.scrollToPage(last)
        }
    }

    // items 来自 StateFlow（非 snapshot），derivedStateOf 捕获的是首次组合的旧 list，
    // 翻页追加后 items.size 变化它感知不到，nearEnd 会卡在旧值 → 无限滑不再触发。
    // 直接用当前重组读到的 items.size + currentPage（后者是 snapshot state，会驱动重组）。
    // currentPage 先钳制再比较，杜绝 items 骤变瞬间的越界读取。
    val safeCurrentPage = pagerState.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val nearEnd = items.isNotEmpty() && safeCurrentPage >= items.size - 3
    // 无限滑：滑到倒数第 3 部就提前拉下一页，用户连续上滑时下一批已在路上（等同 TV 端第一层）。
    // key 必须含「当前停稳页」：nearEnd 是 boolean，一旦变 true 就不再变化。若只用
    // nearEnd/items.size 当 key，拉回的整页都是重复剧时池不增长、size 不变，LaunchedEffect
    // 再也不触发，用户滑到池尾就永久卡死（实测停在 30/53 部）。改用 settledPage 后，每停稳
    // 到新的尾部页都会再次尝试翻页，对齐 TV 端「每次切剧接近池尾都翻」的事件驱动方式。
    LaunchedEffect(pagerState.settledPage, category, items.size) {
        if (!nearEnd || items.isEmpty()) return@LaunchedEffect
        vm.loadMoreStartupCategory(category)
    }

    fun refreshChannel() {
        channelError = null
        vm.clearStartupCategoryPools()
        loadChannel(force = true)
    }

    val settledPage = pagerState.settledPage
    val pagerScrolling = pagerState.isScrollInProgress

    // ══ 第一层切剧：与 TV 端 switchStartupSeries 一一对应 ════════════════════
    // TV 端是事件驱动：用户按键/滑动 → 直接 session.switchSeries(目标剧) + 更新序号，
    // 没有「观察 settledPage 再反向定位 pager」这一层。手机端把 Pager 停稳页当成那次
    // 切剧事件：停稳在某页就直接 switchSeries 该页的剧，其余交给 session.prepare。
    // 划过标记、邻居预热、无限刷分别在下面各自的 effect 里做，和 TV 端拆法一致。
    //
    // 上版自创的 hasLocated/locating/lastCutPage 三把锁偏离 TV 端、且引入回归：
    // locating 初值为 true，定位找不到剧就一直冻结切剧（最长 8s）→ 刷不动、旧剧仍在播
    // 造成双声音。已删除。页码恢复交给 VM 的 saveImmersiveChannelPage（按频道保存，
    // 与 TV 端 currentStartupIndex 对应），切频道切回 / 进详情第二层返回都自动落回原剧。
    val hasItems = items.isNotEmpty()
    // 切频道（推荐/真人/漫剧/AI）必须立即停旧剧、切到新频道首部：TV 端 switchCategory
    // 是事件驱动、零延迟 session.switchSeries。这里把 channel 纳入 key——否则切频道后
    // pagerState 虽按 key(channel) 重建，但 settledPage 仍是同一个数字时本 effect 不重跑，
    // 旧剧就一直播着（「切过去还在播放之前的」）。channel 一变即触发，switchSeries 内部
    // discardQueue + prepare 会立刻停掉旧剧并起播新剧。
    // 关键：pagerScrolling 必须进 key。之前漏了它——快速滑动时 settledPage 先变、当时
    // 还在滚动中被 early-return 跳过，停稳后 key 不再变化，切剧 effect 永远不重跑：
    // 首页显示新剧封面，共享会话却一直播着上一部（声音在播、画面定格封面）。
    // 停稳那一刻必须重跑一次，把会话切到当前页并起播。
    val settledSeriesKey = items.getOrNull(settledPage)?.id
    // 记录上一次处理切剧时的停稳页（按频道隔离）：用来区分「用户真的翻页了」和
    // 「池顺序被后台改了（recommend 旋转/分批补全/去重），页码没动但该页换成了另一部剧」。
    var lastSwitchPage by remember(channel) { mutableStateOf(settledPage) }
    LaunchedEffect(settledPage, settledSeriesKey, sharedSession, hasItems, channel, pagerScrolling) {
        val s = sharedSession ?: return@LaunchedEffect
        if (pagerScrolling) return@LaunchedEffect
        val active = items.getOrNull(settledPage) ?: return@LaunchedEffect
        if (s.isReleased) return@LaunchedEffect
        // 切频道时先 pauseAndSave() 挂起了异步起播（pauseAfterAsyncReady=true）。
        // 若新频道首部剧恰好和暂停前是同一部，下面的 switchSeries 守卫（同剧不切）会跳过，
        // 于是没有任何地方清这个标志 → 卡在暂停态、显示「继续播放」。这里同剧但确实处于
        // 暂停态时主动 play() 起播：play() 会清 pauseAfterAsyncReady 并恢复播放。
        // 注意只针对「本次 effect 由 channel 变化触发、且确实没在播」的情况，不影响用户主动暂停。
        if (s.series.id == active.id) {
            lastSwitchPage = settledPage
            if (!s.playing) s.play()
            return@LaunchedEffect
        }
        val pageChanged = settledPage != lastSwitchPage
        val playingIdx = items.indexOfFirst { it.id == s.series.id }
        // 不是翻页、且共享会话正在播的剧仍在当前池里：说明是池顺序变了（不是用户选剧）。
        // 以会话为真相源，把 pager 拉回正在播的那一部；绝不能按旧的页码把会话切到别的剧——
        // 这正是「进入全屏再返回，视频有概率变了」的根因（返回瞬间池被旋转，同页码指向另一部）。
        if (!pageChanged && playingIdx >= 0) {
            if (playingIdx != settledPage) pagerState.scrollToPage(playingIdx)
            return@LaunchedEffect
        }
        lastSwitchPage = settledPage
        CrashReporter.log(
            "FEED",
            "切剧 page=$settledPage ${s.series.id}->${active.id} eps=${active.episodes.size} pool=${items.size}",
        )
        if (active.episodes.isNotEmpty()) {
            s.switchSeries(active, active.episodes)
            onActivateSession(s, active)
        } else {
            val filled = withContext(Dispatchers.IO) {
                runCatching { vm.playbackDetail(active)?.episodes }.getOrNull()
            }
            if (!filled.isNullOrEmpty() && !s.isReleased && pagerState.settledPage == settledPage) {
                val ready = active.copy(episodes = filled)
                s.switchSeries(ready, filled)
                onActivateSession(s, ready)
            }
        }
    }
    // 划走标记：把「已经滑过去的剧」记入 swipedStore，供 resumeOrdered 定位下一轮起点。
    // 之前从没在这里 mark，导致每次进 feed resumeOrdered 都判定「全部没看过」→ 从池首开始，
    // 现象就是「每次打开都是这几部」。只在停稳、非滑动、且确实换了剧时记录上一部。
    var lastSettledId by remember { mutableStateOf<String?>(null) }
    // key 用「当前停住剧的 id」而非 items：分类池后台分批 publish 时 items 反复变，
    // 若以 items 为 key，本 effect 会在滑动途中反复重启、和切剧抢 JS 闸门。
    val settledId = items.getOrNull(settledPage)?.id
    LaunchedEffect(settledId, sharedSession) {
        if (pagerScrolling || settledId == null) return@LaunchedEffect
        val previous = lastSettledId
        lastSettledId = settledId
        if (previous != null && previous != settledId) {
            vm.markSeriesSwiped(previous)
        }
    }

    // 第一层切剧提速：当前页停稳后，后台预热相邻几部首集地址（下 1 → 上 1 → 再往后），
    // 滑过去时 stream() 直接命中 90s 缓存，不再现跑 JS runtime + 签名。
    // key 用当前剧 id：只在停稳切到新剧时预热一次，池 publish 不重启（连滑由 VM 单飞取消旧任务）。
    // 抬手开始滑动就提前铺下一个目标的地址，别等完全停稳才启动；
    // 只在当前页已出首帧时触发，避免抢它自己的取流闸门。单飞由 warmImmersiveNeighbors 保证。
    LaunchedEffect(pagerScrolling) {
        if (pagerScrolling && settledId != null && items.isNotEmpty() &&
            sharedSession?.firstFrameReady == true
        ) {
            vm.warmImmersiveNeighbors(items, settledPage)
        }
    }
    LaunchedEffect(settledId, pagerScrolling) {
        if (pagerScrolling || settledId == null || items.isEmpty()) return@LaunchedEffect
        vm.warmImmersiveNeighbors(items, settledPage)
        // 封面 +1…+3 预取：暖帧尚未解出或设备不启用预热池时，上滑先看到已缓存的封面而非空白。
        val loader = runCatching { Coil.imageLoader(appContext) }.getOrNull()
        if (loader != null) {
            immersiveCoverPrefetchUrls(items, settledPage).forEach { url ->
                runCatching { loader.enqueue(ImageRequest.Builder(appContext).data(url).build()) }
            }
        }
    }
    // 切剧瞬间先完整展示全屏海报，等海报停留窗口过去才允许暖帧淡入；
    // 这样预热池只负责消除海报之后的主会话空窗，不抢走用户喜欢的那一张海报。
    var warmOverlayAllowed by remember(channel) { mutableStateOf(false) }
    LaunchedEffect(settledId, pagerScrolling, channel) {
        if (pagerScrolling || settledId == null) {
            warmOverlayAllowed = false
            return@LaunchedEffect
        }
        delay(IMMERSIVE_POSTER_HOLD_MS)
        if (isActive && !pagerScrolling && vm.immersiveHomeChannel.value == category) {
            warmOverlayAllowed = true
        }
    }
    // 首帧预热池：只消费 warmImmersiveNeighbors 落进 90s 缓存的 StreamInfo，给 +1 页解出第 0 帧。
    // 地址缓存晚于停稳事件就绪（220ms 延迟 + 后台取流），所以低频补触发直到 +1 槽建立或超时；
    // 主播放器尚未出视频轨或硬件不支持并发解码时 activate 直接返回 false，不空转。
    LaunchedEffect(settledId, pagerScrolling, sharedSession) {
        val pool = warmPool ?: return@LaunchedEffect
        val s = sharedSession ?: return@LaunchedEffect
        if (pagerScrolling || settledId == null || items.isEmpty()) return@LaunchedEffect
        fun liveItems(): List<Series> = when (category) {
            StartupCategory.RECOMMEND -> vm.startupCandidates.value
            StartupCategory.SHORT -> vm.shortPool.value
            StartupCategory.COMIC -> vm.comicPool.value
            StartupCategory.AI -> vm.aiPool.value
        }
        fun activateOnce(): Boolean {
            val page = settledPage.coerceIn(0, (liveItems().size - 1).coerceAtLeast(0))
            return pool.activate(
                page,
                liveItems(),
                s.player?.videoFormat?.sampleMimeType,
                s.videoWidth,
                s.videoHeight,
            )
        }
        if (!activateOnce()) return@LaunchedEffect
        var tries = 0
        while (isActive && tries < 8 && pool.slotFor(settledPage + 1) == null) {
            delay(500L)
            tries++
            if (pagerScrolling || vm.immersiveHomeChannel.value != category) break
            if (!activateOnce()) break
        }
    }
    // 每部剧的本地观看进度：用于「继续播放 · 第 N 集」按钮文案与暖色描边。
    val historyById = remember(state.library.history) {
        state.library.history.associateBy { it.series.id }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF08080A)),
    ) {
        if (items.isNotEmpty()) {
            VerticalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                // 分类频道（真人/漫剧/AI）会并发分批往池里追加/去重，items 在滑动途中骤变：
                // 用 series.id 当 key 时，同一 page 的 id 会随池重排而跳变，page 越界瞬间又回落到
                // Int 页码，key 类型在 String/Int 间跳变且可能与相邻页重复 → VerticalPager 内部
                // key 冲突直接抛异常闪退。推荐频道池稳定所以不复现。改用稳定纯索引，彻底消除
                // key 跳变/重复，切剧重组由 settledPage + previewActive 驱动，与 key 无关。
                key = { page -> page },
            ) { page ->
                val series = items.getOrNull(page)
                if (series != null) {
                    ImmersiveSeriesPage(
                        series = series,
                        vm = vm,
                        navBarStyle = navBarStyle,
                        // 我们独有的「第几部/共几部」切剧指示：热评下方的小号 1/N + 扫光动画。
                        seriesIndex = page + 1,
                        seriesTotal = items.size,
                        previewActive = page == settledPage && !pagerScrolling,
                        // 画面层绑定只看「是否为停稳页」，不含 !pagerScrolling：
                        // 滑动途中 settledPage 不变，当前页画面层保持 attach，不随滑动反复
                        // 创建/销毁 AndroidView（对齐 TV 端固定画面层，根治 attach/detach 风暴）。
                        previewSettled = page == settledPage,
                        watched = historyById[series.id],
                        favorite = state.library.favorites.any { it.id == series.id },
                        onResume = { positionMs -> onResume(series, positionMs) },
                        onDetail = { onDetail(series) },
                        onToggleFavorite = { vm.toggleFavorite(series) },
                        onOpenComments = onOpenComments,
                        sharedSession = sharedSession,
                        warmSlot = warmPool?.slotFor(page),
                        warmOverlayAllowed = warmOverlayAllowed,
                    )
                }
            }
        } else if (loading) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Color(0xFFFF6B52), strokeWidth = 2.6.dp, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(12.dp))
                Text("正在加载剧集…", color = Color(0x99FFFFFF), fontSize = 12.5.sp)
            }
        } else if (error != null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("内容加载失败", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(error, color = Color(0x99FFFFFF), fontSize = 12.5.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(18.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(22.dp))
                        .clickable { refreshChannel() }
                        .padding(horizontal = 22.dp, vertical = 11.dp),
                ) {
                    Text("重新加载", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        } else {
            Text(
                "暂时没有可刷的内容",
                color = Color(0x99FFFFFF),
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // 顶部：频道切换（无搜索框，频道组整体居中）
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ImmersiveChannel.entries.forEach { item ->
                    val selected = item == channel
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            // 写回 VM 单例：切 tab dispose 首页再回来，频道不丢失。
                            .clickable { vm.setImmersiveHomeChannel(item.startupCategory) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            item.label,
                            fontSize = if (selected) 17.sp else 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) Color.White else Color(0xB3FFFFFF),
                        )
                        Spacer(Modifier.height(3.dp))
                        Box(
                            Modifier
                                .width(if (selected) 18.dp else 0.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (selected) Color.White else Color.Transparent),
                        )
                    }
                }
            }
        }

        // 观看完整横条自身的进度条已表达"当前剧在播放"，不再叠加导览条的扫光槽——
        // 那处只剩扫光、没有数字的槽位与热评下方的 1/N 指示器重复，已移除。
    }
}

@Composable
private fun ImmersiveSeriesPage(
    series: Series,
    vm: AppViewModel,
    navBarStyle: MobileNavBarStyle,
    seriesIndex: Int,
    seriesTotal: Int,
    previewActive: Boolean,
    previewSettled: Boolean,
    watched: BackupProgress?,
    favorite: Boolean,
    onResume: (Long) -> Unit,
    onDetail: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenComments: (MobileCommentTarget) -> Unit,
    sharedSession: PlayerSession? = null,
    warmSlot: FeedWarmupPool.Slot? = null,
    warmOverlayAllowed: Boolean = false,
) {
    // 集数：badge 里的「全 N 集」优先；推荐池 feed 直出全集 vid（badge 常为空），
    // 这时用 episodes.size，供底部「观看完整 · 全 N 集」一行使用。
    val totalCount = remember(series.id) {
        series.badgeEpisodeCount().takeIf { it > 0 } ?: series.episodes.size
    }
    // 底部「观看完整」按当前剧的真实剧种实时显示：真人剧 / 漫剧 / AI剧。
    // 推荐栏此前因脚本 feed 不下发剧种、contentType 恒 0 被兜底成真人剧，才一度写死「短剧」；
    // 脚本已下钻补出 content_type/ai_usage_type 剧种后，这里直接跟随 series.contentType 即可。
    val categoryLabel = when (series.contentType) {
        ContentType.COMIC -> "漫剧"
        ContentType.AI -> "AI剧"
        else -> "真人剧"
    }
    // 运营角标（爆剧/新剧）、热度提到函数级：既要在底部 1/N 那一行显示，
    // 又要在信息区判断题材行是否还有内容，两处共用同一份解析结果。
    val official = series.badgeInfo.takeIf { it.isUsable }
    val heatText = remember(series.id) { series.heatLabel() }
    val preview = rememberMobileFeedPreview(series, previewActive, vm, sharedSession, forceShared = true)
    val showPreviewTouch = preview.player != null && !preview.failed
    val favoriteCountText = remember(preview.favoriteText) {
        preview.favoriteText.trim()
            .removeSuffix("人收藏")
            .removeSuffix("收藏")
            .trim()
            .takeIf { it.isNotEmpty() }
    }
    val commentCountText = preview.commentTotal.takeIf { it >= 0 }?.let(::formatCompactCount)
    val resumeEpisode = remember(watched, totalCount) {
        watched?.let { progress ->
            val point = ResumePolicy.pointOf(
                completed = progress.completed,
                episodeIndex = progress.episodeIndex,
                position = progress.position,
                episodeCount = totalCount.coerceAtLeast(1),
            )
            point.first + 1
        }
    }
    // 共享会话当前播的是不是本页的剧：滑动途中停稳事件还没切剧时，会话的 firstFrameReady
    // 仍属于上一部剧，绝不能拿它判定本页画面已就绪（否则滑到新页会露出旧剧画面或黑底）。
    val pageSession = sharedSession?.takeIf { it.series.id == series.id }
    // 本页画面是否已真正出画：封面、暖帧、视频层三者共用这一个事实，杜绝判据错位。
    // 只能读 pageSession.firstFrameReady（同步 Compose State，switchSeries→prepare 时立即归零）：
    // 绝不能 OR preview.firstFrame——它是 90ms 异步镜像，切剧瞬间仍留着上一部剧的 true，
    // 会让新页视频层提前 alpha=1，盖住海报和暖帧，露出共享 TextureView 上上一部剧的定格最后一帧。
    val pageFrameReady = pageSession != null && pageSession.firstFrameReady
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // 封面只用于本页首帧前的打底。
        if (!pageFrameReady) {
            MobileImage(
                url = series.cover,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                fallback = series.title,
            )
        }
        // 首帧预热槽的第 0 帧：海报停留窗口结束后才淡入，盖在封面之上、共享画面层之下。
        // 主共享会话切到本页后 prepare + 拉首段仍需时间，这段时间由暖帧顶住，避免露出封面转圈；
        // 主会话出首帧后暖帧 alpha 归零，但 TextureView 仍留在窗口里，回滑时不丢暖帧。
        if (warmSlot != null) {
            WarmSlotFrame(
                slot = warmSlot,
                visible = warmOverlayAllowed && warmSlot.ready && !pageFrameReady,
                zoom = sharedSession?.frameMode == VideoFrameMode.ZOOM ||
                    sharedSession?.frameMode == VideoFrameMode.FILL,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 自动试看画面层（共享模式下只有停住页 attach surface，避免相邻页抢占 session 的 slot 0）。
        // 传 previewSettled 而非 previewActive：滑动途中停住页不变，画面层保持 attach 不重建。
        MobileFeedVideoLayer(
            preview,
            Modifier.fillMaxSize(),
            active = previewSettled,
            frameReady = pageFrameReady,
        )
        // 上下压暗，保证白字在亮画面上也清晰
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xB3000000),
                        0.16f to Color(0x1A000000),
                        0.52f to Color(0x26000000),
                        0.74f to Color(0xB3000000),
                        1f to Color(0xF5000000),
                    ),
                ),
        )

        // 画面手势：轻点暂停/继续，长按 2× 加速（松手恢复）；按钮与操作列在更上层优先响应。
        if (showPreviewTouch) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(preview, preview.player, previewActive) {
                        if (!previewActive || preview.player == null) return@pointerInput
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val downTime = down.uptimeMillis
                            var longPressed = false
                            var moved = false
                            var done = false
                            while (!done) {
                                val elapsed = SystemClock.uptimeMillis() - downTime
                                val event = if (!longPressed) {
                                    withTimeoutOrNull((380L - elapsed).coerceAtLeast(1L)) { awaitPointerEvent() }
                                } else {
                                    awaitPointerEvent()
                                }
                                if (event == null) {
                                    longPressed = true
                                    preview.hold(true)
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (hypot(change.position.x - down.position.x, change.position.y - down.position.y) > touchSlop) {
                                    moved = true
                                }
                                if (!change.pressed) {
                                    if (longPressed) preview.hold(false) else if (!moved) preview.toggle()
                                    done = true
                                }
                            }
                        }
                    },
            )
        }

        // 长按 2× 提示
        if (preview.holding) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Bolt, null, tint = Color(0xFFFFC46B), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("2.0× 加速中，松手恢复", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // 暂停 / 播完时的居中提示
        if (showPreviewTouch && (preview.paused || preview.ended)) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color(0x66000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (preview.ended) Icons.Rounded.Replay else Icons.Rounded.PlayArrow,
                        if (preview.ended) "重播" else "继续播放",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (preview.ended) "点击重播" else "点击继续播放",
                    color = Color(0xCCFFFFFF),
                    fontSize = 12.sp,
                )
            }
        }

        // 底部：左侧标题/简介/立即播放，右侧追剧·选集·详情操作列（与播放按钮齐底）。
        // 与下方「上滑看下一部」「导览条」共用一条基于底栏高度的垂直栈，避免悬浮底栏遮挡。
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                // 整列上移 5dp，使热评底边与下方运营标签行之间留出 5dp 间距，
                // 与信息区内部（剧名/题材/热评 spacedBy(5.dp)）的上方间距一致。
                .padding(start = 16.dp, end = 10.dp, bottom = 71.dp + LocalMobileBottomInset.current),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // 榜单标签已去掉：JS 只下发名次数字（rank）、没有榜名文本，
                // 拼成「榜 No.N」信息不全，按需求整枚不再显示。
                // 标题行：点击标题或右侧箭头进入详情
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDetail)
                        .padding(end = 2.dp, top = 1.dp, bottom = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        series.title,
                        color = Color.White,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // 箭头去掉圆形半透明背景层，只留纯图标，避免剧名后方出现一块底色。
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = Color(0xF2FFFFFF),
                        modifier = Modifier.size(16.dp),
                    )
                }
                // 第一层元信息行：只留题材 + 演员胶囊。
                // 运营角标（爆剧/新剧）+ 热度移到下方 1/N 那一行；榜单「榜 No.N」移到剧名上方。
                // 按需求去掉「真人剧/漫剧/AI剧」剧种胶囊与「全 N 集」胶囊；题材/演员胶囊统一成
                // 运营标签（OfficialBadge）的胶囊尺寸。categoryLabel 只供底部「观看完整XX剧」使用。
                val tagChips = remember(series.id) {
                    series.tags.split(Regex("[\\s/·・‧•,，、|]+"))
                        .map { it.trim() }
                        // 只留"题材"标签（都市/逆袭/甜宠这类）：剧种词（真人剧/短剧/漫剧/AI）
                        // 与"推荐/热播"等运营词一律剔除，大小写不敏感、按包含匹配，防变体漏网。
                        .filter { tag ->
                            tag.isNotBlank() &&
                                tag.length in 2..6 &&
                                tag.none { it.isDigit() } &&
                                !tag.contains("演员") &&
                                !tag.contains("热度") &&
                                !tag.contains("万") &&
                                !tag.contains("更新") &&
                                NON_GENRE_WORDS.none { tag.contains(it, ignoreCase = true) }
                        }
                        .distinct()
                        .take(3)
                }
                val actorLine = preview.actorLine
                if (tagChips.isNotEmpty() || actorLine.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tagChips.forEach { tag -> InfoChip(tag) }
                        if (actorLine.isNotBlank()) InfoChip("演员·$actorLine")
                    }
                }
                val hot = preview.hotComment
                // 热评「展开」只是这条评论文本的就地展开/收起，不再弹评论弹窗。
                // 纯展示态用局部 remember 即可（滑走再回来收起属正常）。
                var hotExpanded by remember(series.id) { mutableStateOf(false) }
                if (hot.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                PlaybackDiagnostics.event(
                                    "COMMENT_UI",
                                    "第一层热评展开切换 series=${series.id} ep=${preview.episodeId} expanded=${!hotExpanded}",
                                )
                                hotExpanded = !hotExpanded
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🔥", fontSize = 14.sp)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            buildString {
                                append("热评：")
                                append(hot)
                            },
                            color = Color(0xE6FFFFFF),
                            fontSize = 12.5.sp,
                            // 收起只显示一行省略；展开后放开行数上限，显示这条热评完整文本。
                            maxLines = if (hotExpanded) Int.MAX_VALUE else 1,
                            overflow = if (hotExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (hotExpanded) "收起" else "展开",
                            color = Color(0xCCFFFFFF),
                            fontSize = 12.5.sp,
                            maxLines = 1,
                        )
                    }
                }
                // 「第几部/共几部」切剧指示已移到「观看完整」横条上边缘（见下方独立层），
                // 这里不再占位；腾出这一行后，剧名/元信息/热评整列自然向下靠拢。
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ImmersiveRailAction(
                    icon = if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    label = if (favorite) "已收藏" else "收藏",
                    countText = favoriteCountText,
                    active = favorite,
                    onClick = onToggleFavorite,
                )
                ImmersiveRailAction(
                    icon = Icons.Rounded.ChatBubbleOutline,
                    label = "评论",
                    countText = commentCountText,
                    iconSize = 30.dp,
                    onClick = {
                        PlaybackDiagnostics.event(
                            "COMMENT_UI",
                            "第一层评论按钮点击 series=${series.id} ep=${preview.episodeId} page=$seriesIndex",
                        )
                        onOpenComments(
                            MobileCommentTarget(
                                series = series,
                                episodeId = preview.episodeId,
                                episodeNumber = 1,
                                total = preview.commentTotal,
                                onTotalChanged = preview::updateCommentTotal,
                            ),
                        )
                    },
                )
            }
        }

        // 「第几部/共几部」1/N + 流光指示：从热评下方移到「观看完整」横条上边缘，
        // 与横条之间留一点空白；这一行不要背景层（透明底）。
        // 按需求：运营角标（爆剧/新剧）放到 1/N 前面，热度（已与运营标签同尺寸）紧跟其后，
        // 最后才是 1/N + 流光槽。三者同一行、同一透明底。
        Row(
            modifier = Modifier
                // 左对齐、与剧名/热评同一条左基线（start = 16.dp）：运营标签、热度、1/N
                // 一律从左侧起排；缺失项走条件渲染不占位，后面的自动向左补位、不留空。
                .align(Alignment.BottomStart)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, bottom = 47.dp + LocalMobileBottomInset.current),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (official != null) OfficialBadge(official)
            if (heatText.isNotBlank()) HeatChip(heatText)
            ImmersiveFeedLoadIndicator(
                current = seriesIndex,
                total = seriesTotal,
            )
        }

        // 「观看完整」通栏横条：紧贴底部导航栏上沿，深灰底与导航连成一片（对齐红果官方第一层）。
        // 经典底栏 inset=高度+1（+1 是分割线），分割线已隐藏，故减 1dp 让横条正好贴住底栏顶边，消除细缝；
        // 玻璃胶囊底栏 inset=高度+10 本就等于胶囊顶边，保持不变。
        val playBarBottomInset = LocalMobileBottomInset.current - if (navBarStyle == MobileNavBarStyle.CLASSIC) 1.dp else 0.dp
        ImmersivePlayButton(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = playBarBottomInset),
            preview = preview,
            totalCount = totalCount,
            categoryLabel = categoryLabel,
            onPlay = { onResume(preview.currentPositionMs()) },
        )
    }
}

/**
 * 「观看完整」通栏横条：紧贴底部导航栏上沿，与底栏同色连成一整块深色板。
 *  - 一整行：白色播放方块 + 「观看完整XX · 全 N 集」+ 右箭头；
 *  - 下方一条细进度条（橙色已播段 + 白色滑块 + 灰色轨道），随试看进度推进。
 * 不再是浮在画面上的圆角胶囊，官方截图里它就是贴在导航上的通栏条。
 */
@Composable
private fun ImmersivePlayButton(
    modifier: Modifier = Modifier,
    preview: MobileFeedPreview,
    totalCount: Int,
    categoryLabel: String,
    onPlay: () -> Unit,
) {
    val ended = preview.ended
    val targetFraction = if (preview.player != null && !ended && preview.durationMs > 0L) {
        (preview.positionMs.toFloat() / preview.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(260, easing = LinearEasing),
        label = "immersivePlayProgress",
    )
    // 与底栏同色（暗场 IMMERSIVE 下 Card = 0xFF1A1A1F），横条贴上去后视觉上连成一片。
    val barColor = MobileColors.Card
    Column(
        modifier
            .fillMaxWidth()
            .background(barColor)
            .clickable(onClick = onPlay),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(38.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    null,
                    tint = barColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                buildString {
                    append("观看完整$categoryLabel")
                    if (totalCount > 0) append(" · 全 $totalCount 集")
                },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                null,
                tint = Color(0xE6FFFFFF),
                modifier = Modifier.size(20.dp),
            )
        }
        // 官方那条细进度条：橙色已播段 + 灰色剩余轨道。
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x55FFFFFF)),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(if (ended) 1f else animatedProgress.coerceAtLeast(0.02f))
                    .background(if (ended) Color(0xFFFF5A3C) else Color(0xFFFF7A3C)),
            )
        }
        // 进度条直接落在横条最底边 = 内容区与导航栏上沿的交界处，
        // 下方不再垫 Spacer，避免交界处露出一段深灰色空隙。
    }
}

/**
 * tags 里的剧种词：这些是「真人剧 / 漫剧 / AI剧」分类，已由剧种胶囊单独显示，
 * 题材胶囊行要把它们剔除，否则「漫剧」既当剧种又当题材、同一行出现两遍。
 * 与 Badges.kt 的 CONTENT_WORDS 同一份口径，这里只列会被 split 拆出来的词。
 */
private val NON_GENRE_WORDS = setOf(
    // 剧种词（真人剧/短剧/漫剧/AI）
    "真人剧", "真人短剧", "真人", "真人版", "短剧", "微短剧", "电视剧", "网剧", "剧集",
    "漫剧", "漫画剧", "漫画", "动漫", "动画", "二次元",
    "AI剧", "AI短剧", "AI生成", "AI",
    // 运营/推荐词（不是题材，按包含匹配挡掉）
    "推荐", "热播", "新剧", "爆剧", "热搜", "首播", "上新", "全集", "更新至", "热播剧",
)

/**
 * 官方信息区的题材/演员胶囊（都市 / 人生转折 / 演员·…）。
 * 半透明灰底、字放大，留 2dp 上下 padding 做成不压扁的小胶囊；与运营角标只差配色。
 */
@Composable
private fun InfoChip(label: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0x33FFFFFF))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(
            label,
            color = Color(0xE6FFFFFF),
            fontSize = 11.sp,
            lineHeight = 12.sp,
            maxLines = 1,
        )
    }
}

/**
 * 「第几部/共几部」切剧指示：紧跟热评下方。完全照 TV 端 StartupProgressRail 的做法——
 * 数字 + 一排横条槽位（当前金色加宽、已加载金色半透明、后面未加载的扫光），
 * 没有转圈圈。current 是 1 基的部数，转成 0 基索引后与 TV 端同一套窗口/扫光语义。
 */
@Composable
private fun ImmersiveFeedLoadIndicator(
    current: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    val totalSafe = total.coerceAtLeast(1)
    val index = (current - 1).coerceIn(0, totalSafe - 1)
    val slotCount = 9
    val start = (index - slotCount / 2).coerceIn(0, (totalSafe - slotCount).coerceAtLeast(0))
    // 一道暖白光带向右掠过「未加载」槽，与 TV 端 StartupProgressRail 同款。
    val sweep = rememberInfiniteTransition(label = "feedIndicatorSweep")
    val phase by sweep.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(1900, easing = LinearEasing)),
        label = "feedIndicatorSweepPhase",
    )
    val beamCenter = phase * (slotCount + 4f) - 2f
    // 透明底、无背景层：这一行直接浮在画面压暗层上，不画胶囊底。
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "$current / $totalSafe",
            color = Color(0xFFFFD9A8),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (slot in 0 until slotCount) {
                val slotIndex = start + slot
                val active = slotIndex == index
                val loaded = slotIndex < totalSafe
                val beam = if (loaded) {
                    0f
                } else {
                    val distance = kotlin.math.abs(slot - beamCenter)
                    (1f - distance / 2.2f).coerceIn(0f, 1f).let { it * it }
                }
                Box(
                    Modifier
                        .width(if (active) 14.dp else 6.dp)
                        .height(if (active) 5.dp else 4.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            when {
                                active -> Color(0xFFFFC58A)
                                loaded -> Color(0x99FFC58A)
                                else -> Color(0xFFFFF4DE).copy(alpha = 0.07f + 0.58f * beam)
                            },
                        ),
                )
                if (slot < slotCount - 1) Spacer(Modifier.width(3.dp))
            }
        }
    }
}

@Composable
private fun ImmersiveRailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    countText: String? = null,
    iconSize: Dp = 34.dp,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        // 整个操作项（图标 + 数量）都可点，保留此前「扩大热区到整列」的修复，
        // 否则轻点图标下方数字会没反应。
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        // 按官方截图实测比例还原：图标约 34dp、数字约 12sp（图标≈数字 2.8 倍）。
        // 之前 42dp/19sp 过大；官方截图里图标宽约为数字字高的 3 倍多。
        // 仍是纯白实心图标、无圆形背景无文字标签，label 仅作无障碍描述。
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
                color = if (active) Color(0xFFFFB79F) else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
