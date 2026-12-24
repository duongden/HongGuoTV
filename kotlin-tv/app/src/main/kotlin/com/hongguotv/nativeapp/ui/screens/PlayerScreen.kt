// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenRotationAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.Series
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.core.VideoRotation
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.nativeapp.ui.components.AppDialog
import com.hongguotv.nativeapp.ui.components.ButtonTone
import com.hongguotv.nativeapp.ui.components.Choice
import com.hongguotv.nativeapp.ui.components.ChoiceDialog
import com.hongguotv.nativeapp.ui.components.PlayerBufferingIndicator
import com.hongguotv.nativeapp.ui.components.SliderDialog
import com.hongguotv.nativeapp.ui.components.SmartImage
import com.hongguotv.nativeapp.ui.components.TvButton
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.nativeapp.R
import com.hongguotv.nativeapp.ui.player.PlaybackDebugInfo
import com.hongguotv.nativeapp.ui.player.DebugSection
import com.hongguotv.nativeapp.ui.player.DebugRow
import com.hongguotv.nativeapp.ui.player.FeedWarmupPool
import com.hongguotv.nativeapp.ui.player.PlayerSession
import com.hongguotv.nativeapp.ui.player.WarmSlotFrame
import com.hongguotv.nativeapp.ui.player.formatRate
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.DanmakuRenderer
import com.hongguotv.nativeapp.DanmakuView
import com.hongguotv.nativeapp.PlaybackExtras
import com.hongguotv.nativeapp.ui.data.RemoteKey
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot
import com.hongguotv.nativeapp.ui.data.StartupCategory
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 切剧种后「整池补全」相对首部起播的错峰延时。给视频的 resolveMedia（另一次 js.call）
 * 先让路，避免 9 个 detail 和视频解析抢同一把 JS 并发闸门导致「视频跟不上」。
 * 300ms 足够让首部取流进入闸门，又不至于让整池补全明显滞后。
 */
private const val CATEGORY_FILL_DELAY_MS = 300L

@UnstableApi
@Composable
internal fun PlayerScreen(
    session: PlayerSession,
    settings: SettingsSnapshot,
    warmPool: FeedWarmupPool? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    clock: String = "",
    /** 启动自动播放的候选剧；非空表示处于「选剧第一层」。手动点剧进来为空，行为与原来一致。 */
    startupCandidates: List<com.hongguotv.core.Series> = emptyList(),
    startupIndex: Int = 0,
    /** 第一层上下键切剧：回调候选列表中的目标索引，由外层拉新剧分集后重建播放器。 */
    onSwitchSeries: (Int) -> Unit = {},
    /** 切剧后滚动预热附近剧首集（每次播放预解析附近一批，越切越有缓存）。 */
    onPreloadNeighbors: (List<com.hongguotv.core.Series>) -> Unit = {},
    /** 第一层划到某剧：记入去重，3 天内不再出现在推荐 feed 池。 */
    onSeriesSwiped: (String) -> Unit = {},
    /** 第一层异步查主演行（空格分隔，取前 2 名），与手机端首页「演员·…」胶囊同源。 */
    onActors: suspend (String) -> String = { "" },
    /** 第一层左右键切剧种：按类型加载带分集的候选池；返回空表示该类暂无内容。 */
    onLoadCategory: suspend (StartupCategory) -> List<com.hongguotv.core.Series> = { emptyList() },
    /**
     * 切剧种时优先取首部（home + 至多 2 次 detail），命中即播。
     * 第二个参数是「当前正在播的剧 id」：VM 会跳过它返回该剧种下一部可播的剧，
     * 避免 switchSeries 因同 ID 忽略、画面不动。
     */
    onLoadCategoryFirst: suspend (StartupCategory, String?) -> com.hongguotv.core.Series? = { _, _ -> null },
    /** 第一层无限滑：取某剧种当前可切池（随翻页实时变长）；推荐类返回 startupCandidates。 */
    poolForCategory: (StartupCategory) -> List<com.hongguotv.core.Series> = { emptyList() },
    /** 第一层无限滑：滑到池尾时拉下一页，追加到对应剧种池。 */
    onLoadMoreCategory: (StartupCategory) -> Unit = {},
    /** 定时关闭：应用级状态与操作，面板在本页内联弹出。 */
    sleepState: com.hongguotv.nativeapp.ui.data.SleepTimerUiState = com.hongguotv.nativeapp.ui.data.SleepTimerUiState(),
    onSetSleep: (com.hongguotv.nativeapp.ui.data.SleepMode, Int, com.hongguotv.nativeapp.ui.data.SleepAction) -> Unit = { _, _, _ -> },
    onSleepAction: (com.hongguotv.nativeapp.ui.data.SleepAction) -> Unit = {},
    onCancelSleep: () -> Unit = {},
    /** 一集播完推进到下一集时回调（含跨季），驱动「再播 N 集」定时递减。 */
    onEpisodeAdvanced: () -> Unit = {},
    /**
     * 是否处于「启动推荐放映」：进入时由外层给取流开一条闸门预留位，
     * 离开（或手动点剧进来）时归零。只有开关语义，具体预留几个由 VM 决定。
     */
    onStartupReserve: (Boolean) -> Unit = {},
    /** 跨季连播到头、下一季待上线时切换预约态：参数为剧、官方预约 id、季名。 */
    onToggleNextSeasonReserve: (com.hongguotv.core.Series, String, String) -> Unit = { _, _, _ -> },
    /** 查询某剧是否已预约，供季末弹窗决定显示「立即预约」还是「取消预约」。 */
    isSeriesReserved: (String) -> Boolean = { false },
) {
    val context = LocalContext.current
    // 第一层：启动选剧模式。进入即自动播放当前剧，画面上只显示简洁的切剧提示 + 操作说明；
    // 停留在本剧、本集播完自动连播下一集，不再定时退出。确定键进入第二层（完整控制层），
    // 不打断播放。手动点剧进来时直接是第二层，行为不变。
    var introLayer by remember { mutableStateOf(startupCandidates.isNotEmpty()) }
    // 推荐放映期间给取流留一个闸门预留位：后台预热再多，按一下切剧也不用排队。
    // 手动点剧进来（候选池为空）不开，避免影响普通播放路径的并发。
    // 用 remember 锁定「进入时」的判断：切栏目/翻页时池可能瞬间为空，
    // 那恰好是最需要预留位的时刻，不能跟着池的空闲状态来回开关。
    val startupMode = remember { startupCandidates.isNotEmpty() }
    DisposableEffect(startupMode) {
        onStartupReserve(startupMode)
        onDispose { onStartupReserve(false) }
    }

    // 当前选中的候选序号：切剧不再重建 route，改在本会话内更新这个本地状态，
    // 导览进度条与集数显示随之变化（原来是从 route.startupIndex 传入、靠重建刷新）。
    var currentStartupIndex by remember { mutableIntStateOf(startupIndex) }
    // 第一层当前剧种标签：推荐用 feed 的 startupCandidates，其余用 onLoadCategory 现拉的池。
    var startupCategory by remember { mutableStateOf(StartupCategory.RECOMMEND) }
    // 非推荐类的候选池；「推荐」标签下不适用（直接用外面的 startupCandidates）。
    var categoryCandidates by remember { mutableStateOf<List<com.hongguotv.core.Series>>(emptyList()) }
    // 当前生效的候选池：推荐跟随外层后台补齐的 startupCandidates；其余剧种优先用
    // 无限滑 StateFlow 池（翻页会实时变长），池还没就绪时回退到首部优先的 categoryCandidates。
    val categoryPoolFlow = poolForCategory(startupCategory)
    val activeCandidates = if (startupCategory == StartupCategory.RECOMMEND) {
        startupCandidates
    } else if (categoryPoolFlow.isNotEmpty()) {
        categoryPoolFlow
    } else categoryCandidates
    // 显示/切剧一律用钳制后的索引：任何栏目（推荐/真人/漫剧/AI）在任何时序下，
    // index 都不会超过池大小——从根上杜绝「9/5」这类「当前序号 > 总数」的越界显示。
    // 切类时 index 会重置 0、池会异步从 1 部补齐到 N 部；切换瞬间若 index 还停在旧栏目的
    // 大序号（如 8），而新池只有 5 部，coerceIn 会当场把它压到 4，显示 5/5 而非 9/5。
    val safeStartupIndex = currentStartupIndex.coerceIn(0, (activeCandidates.size - 1).coerceAtLeast(0))
    // 池内容 / 剧种 / 当前播放剧变化时，让导览序号跟着「正在播的剧」走。
    // 为什么必须重定位：切栏目时 VM 会跳过当前剧、顺延到该剧种第 2 部；若序号还停在 0，
    // 就会显示 1/N 而画面是第 2 部（用户看到的「序号与画面对不上」）。
    // 这次重定位是安全的：去重只在「重新进入推荐放映」时生效，绝不即时剔除正在滑的池，
    // 因此不会像早前那版那样把当前剧反复顶到池首、序号恒为 1。
    val candidateKey = activeCandidates.joinToString("|") { it.id }
    val playingId = session.series.id
    LaunchedEffect(candidateKey, startupCategory, playingId) {
        val playing = activeCandidates.indexOfFirst { it.id == playingId }
        val target = if (playing >= 0) playing else safeStartupIndex
        if (currentStartupIndex != target) currentStartupIndex = target
    }
    // 第一层 0 帧暖槽（C 方案）：TV 同样 +1/+2，按硬件并发与运行时成败逐级回退。
    // 切剧瞬间主会话首帧未出时先保住当前剧已暖好的第 0 帧贴帧，出画后再铺满 +1/+2。
    LaunchedEffect(safeStartupIndex, introLayer, warmPool, candidateKey) {
        val pool = warmPool ?: return@LaunchedEffect
        if (!introLayer || activeCandidates.isEmpty()) {
            pool.releaseAll()
            return@LaunchedEffect
        }
        fun activateOnce(includeCurrent: Boolean): Boolean = pool.activate(
            safeStartupIndex,
            activeCandidates,
            session.player?.videoFormat?.sampleMimeType,
            session.videoWidth,
            session.videoHeight,
            forward = true,
            includeCurrent = includeCurrent,
        )
        var tries = 0
        while (isActive && tries < 10) {
            val includeCurrent = !session.firstFrameReady && pool.slotFor(safeStartupIndex) != null
            if (activateOnce(includeCurrent)) break
            delay(200L)
            tries++
        }
        // 首帧出来后释放当前剧暖槽、补齐 +1/+2；地址缓存晚到时最多候约 5 秒。
        tries = 0
        while (isActive && tries < 16 && session.firstFrameReady &&
            (pool.slotFor(safeStartupIndex + 1) == null || pool.slotFor(safeStartupIndex + 2) == null)
        ) {
            activateOnce(includeCurrent = false)
            delay(300L)
            tries++
        }
    }
    DisposableEffect(warmPool) {
        onDispose { warmPool?.releaseAll() }
    }
    // 「看过」即去重：第一层里停留过 / 切换过的剧，实时记入 3 天去重窗口。
    // 只写持久化记录（markSeriesSwiped 不动会话池），所以不影响当前滑动与导览序号；
    // 生效点是「重新进入」——推荐流与真人/漫剧/AI 栏目池都会按记录过滤。
    // 注意不能只在推荐栏目标记：用户在真人剧栏看到的剧同样要记，否则下次切过去还是它。
    LaunchedEffect(playingId, introLayer) {
        if (introLayer && playingId.isNotBlank()) {
            onSeriesSwiped(playingId)
        }
    }
    // 「进入全屏观看」历史策略：TV 的第二层（确定键进的完整控制层，可切集）等价于
    // 手机 handoff 到全屏播放页。进第二层翻 inVideoFlow=false 并按点播语义落一条
    // （点开即算看过），回第一层先落第二层进度再恢复 inVideoFlow=true。
    // 这样 save() 的策略判定与手机端同构：视频流里 FULLSCREEN 不记，进第二层才记。
    // 手动点剧进来（startupMode=false）不碰，走原本的点播语义。
    LaunchedEffect(introLayer, startupMode) {
        if (!startupMode) return@LaunchedEffect
        if (!introLayer) {
            if (session.inVideoFlow) {
                session.inVideoFlow = false
                session.saveFullscreenView(report = false)
            }
        } else if (!session.inVideoFlow) {
            // 回第一层：趁 inVideoFlow 仍为 false 按点播口径落盘，再恢复视频流态
            session.saveFullscreenView()
            session.inVideoFlow = true
        }
    }
    // 切标签代次：每次按键 ++，首部加载与整池补全都按代次作废旧结果。
    // 取代原先的 categorySwitching 锁——那把锁在首部加载期间直接 return 掉后续按键，
    // 连按时标签根本不跟手。现在每次按键都立即切标签，旧协程结果作废而非吞键。
    var categoryFillToken by remember { mutableIntStateOf(0) }
    val categoryScope = rememberCoroutineScope()
    // 进播放页直接出画面：控制层（进度条 + 底部选项）初始隐藏，不给「先闪一层 UI 再收起」的过程。
    // 遥控器按确定随时叫出来；此前是 true，开播瞬间会盖住画面底部一大块。
    var controlsVisible by remember { mutableStateOf(false) }
    // 左上角入场信息胶囊：本次进入播放页只显示一次。
    // shown 用 remember 存在本页组合里——连播切集不重建本页，故不会重现；
    // 退出播放页再进来会重新组合、shown 归零，于是再显示一次。
    var enterCapsuleShown by remember { mutableStateOf(false) }
    var enterCapsuleVisible by remember { mutableStateOf(false) }
    var episodesOpen by remember { mutableStateOf(false) }
    // 第一层演员行：与手机端同源（detail.actors 前 2 名），按剧 id 缓存，切回来不重复请求。
    val actorCache = remember { mutableMapOf<String, String>() }
    var actorLine by remember { mutableStateOf("") }
    var seekHint by remember { mutableStateOf<String?>(null) }
    var hintToken by remember { mutableIntStateOf(0) }
    var hintDuration by remember { mutableLongStateOf(900L) }
    // 时间码显示模式：true 显示「-剩余时长」，false 显示「已播时长」。
    var showRemaining by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var qualityDialog by remember { mutableStateOf(false) }
    var speedDialog by remember { mutableStateOf(false) }
    var frameDialog by remember { mutableStateOf(false) }
    // 弹幕设置：在播放页内联弹出，不再跳去设置页（跳走会把播放会话一起销毁）。
    var danmakuOpen by remember { mutableStateOf(false) }
    // 定时关闭面板：off/on 点击都弹同一个面板。
    var sleepOpen by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val episodeFirstFocus = remember { FocusRequester() }
    // 选集抽屉的区间条焦点：左右键切段时焦点稳定停在这里，可连续滚动区间。
    val rangeFocus = remember { FocusRequester() }
    // 面板六行各一个 requester：首尾互相绕回，方向键不会跑到面板背后的播放控件上。
    val danmakuRowFocus = remember { List(6) { FocusRequester() } }
    // 弹幕面板底部「恢复默认 / 关闭」两个按钮，与设置行连成闭环焦点链。
    val danmakuResetFocus = remember { FocusRequester() }
    val danmakuCloseFocus = remember { FocusRequester() }
    // 错误弹窗的首/末按钮：弹窗一出就把焦点拉过来，否则遥控器确定键落在背后的播放键上。
    val errorPrimaryFocus = remember { FocusRequester() }
    val errorLastFocus = remember { FocusRequester() }

    fun poke() {
        interaction++
        controlsVisible = true
    }

    fun seek(delta: Long, label: String) {
        session.seekBy(delta)
        seekHint = label
        hintToken++
        hintDuration = 900L
        // 只重置自动收起计时，不把控制层叫出来：它一出现就会抢走焦点，
        // 第二次按左右变成移动光标，连续快进就此中断。
        interaction++
    }

    /** 第一层上下键切剧：在当前剧种候选池内前进/后退，到头停住（不回绕），靠无限滑翻页续上。 */
    fun switchStartupSeries(delta: Int) {
        if (activeCandidates.isEmpty()) return
        val size = activeCandidates.size
        val base = currentStartupIndex.coerceIn(0, size - 1)
        // 边界钳制而非取模回绕：滑到池尾停住，等翻页把下一批追加进来再继续，
        // 避免连续下滑时 `% size` 突然把序号算回 0（现象：滑一会儿就回到第一部）。
        val next = (base + delta).coerceIn(0, size - 1)
        if (next == base) {
            // 已停在边界：任意方向都兜底翻页（首屏池短、翻页还在路上时尤其需要），
            // 避免某一方向滑到头就再也拉不到更多。
            onLoadMoreCategory(startupCategory)
            return
        }
        val target = activeCandidates[next]
        if (target.episodes.isEmpty()) return
        // 会话内换剧：复用当前播放器与画面层，不重建 route/session，避免切换时黑屏闪一下。
        // 同时更新本地候选序号，导览进度条与「全 N 集」随之刷新。
        session.switchSeries(target, target.episodes)
        currentStartupIndex = next
        // 去过重不在这里做：由上面的 LaunchedEffect(playingId, ...) 统一按「当前播放剧」标记，
        // 覆盖「守着第一部没划走就退出」的场景（只记 leftId 会漏掉它）。
        // 滚动预热附近剧首集：顺序按「下一部 → 上一部 → 再往后」，VM 会对最近两部
        // 做完整地址预取（切过去零解析），其余只做 model 批量预热。
        // fire-and-forget，不阻塞切剧；已在缓存里的由脚本侧等价逻辑跳过，重复调用零网络。
        val neighbors = com.hongguotv.core.SwitchWarmPolicy.candidates(activeCandidates, next)
        onPreloadNeighbors(neighbors)
        // 无限滑：滑到「倒数第 3 部」就提前拉下一页（等同 HGhub 提前 120px 预加载），
        // 让用户连续下切时下一批已经在路上，不会在池尾撞空。翻页由 VM 去重 + 追加。
        if (delta > 0 && next >= size - 3) {
            onLoadMoreCategory(startupCategory)
        }
    }

    /**
     * 第一层左右键切剧种：切到目标类型后立即播该类型的第一部。
     *
     * 三段解耦，保证「标签跟手 + 视频优先 + 连按不卡」：
     *  ① 同步切标签高亮 + 提示（零延迟，标签栏瞬间响应遥控器），并 ++categoryFillToken
     *     作废旧加载——不再用锁吞按键，连按每一击都即时反映到标签；
     *  ② 首部优先：只拉 1 部（home + 1 detail），拿到立即切播；代次过期说明用户又切了别的
     *     标签，结果直接丢弃，绝不把画面切回旧标签；
     *  ③ 整池补全放到独立后台协程，且延迟到首部视频起播之后，避免 9 个 detail
     *     和视频的 resolveMedia 抢同一把 JS 并发闸门（这是「视频跟不上」的根因）。
     */
    fun switchCategory(delta: Int) {
        val categories = StartupCategory.entries
        if (categories.size <= 1) return
        val currentIdx = categories.indexOf(startupCategory)
        val next = (currentIdx + delta + categories.size) % categories.size
        if (next == currentIdx) return
        val target = categories[next]

        // ① 立即反馈：标签高亮 + 「加载中」提示先切，绝不等待网络。
        // 提示改成「加载中」而不是干等：此前首部加载常要 1~3 秒，期间界面毫无反应，
        // 用户会以为按键没生效、连按几下把标签切乱。
        startupCategory = target
        currentStartupIndex = 0
        seekHint = "${target.label} · 加载中…"
        hintDuration = 1400L
        hintToken++
        // 新一次切标签：作废之前所有在途的首部加载与补池结果。
        val fillToken = ++categoryFillToken

        if (target == StartupCategory.RECOMMEND) {
            // 回到推荐：feed 池第一部就在内存里，零等待。撞当前剧时同样顺延一部再切。
            val pool = startupCandidates
            val first = pool.firstOrNull { it.episodes.isNotEmpty() }
            if (first == null) {
                seekHint = "推荐 · 加载中…"
                hintToken++
                return
            }
            var toPlay: com.hongguotv.core.Series = first
            if (first.id == session.series.id) {
                pool.firstOrNull { it.id != session.series.id && it.episodes.isNotEmpty() }
                    ?.let { toPlay = it }
            }
            categoryCandidates = listOf(toPlay)
            if (toPlay.id != session.series.id) {
                session.switchSeries(toPlay, toPlay.episodes)
            }
            return
        }
        categoryScope.launch {
            // ② 首部优先：单飞任务（预热/首切共享同一次 home+detail），并跳过当前正在播的剧。
            // 传入 session.series.id 后，VM 直接返回该剧种「下一部可播的剧」，
            // 不会出现 switchSeries 因同 ID 忽略、画面不动却显示 1/1 的情况。
            val first = onLoadCategoryFirst(target, session.series.id)
            // 代次过期＝用户已切到别的标签，旧结果丢弃，不把画面切回旧剧种。
            if (fillToken != categoryFillToken) return@launch
            if (first != null && first.episodes.isNotEmpty()) {
                categoryCandidates = listOf(first)
                if (first.id != session.series.id) {
                    session.switchSeries(first, first.episodes)
                }
                seekHint = target.label
                hintToken++
            }

            // ③ 整池补全：错峰到首部视频起播之后，避免和 resolveMedia 抢 JS 闸门。
            // 先给视频解析让路（resolveMedia 是另一次 js.call），再后台补齐供上下键切剧。
            kotlinx.coroutines.delay(CATEGORY_FILL_DELAY_MS)
            if (fillToken != categoryFillToken) return@launch   // 已被后续连切作废
            val pool = onLoadCategory(target)
            if (pool.isNotEmpty() && fillToken == categoryFillToken) {
                categoryCandidates = pool
                // 首部加载失败（接口抖动 / detail 超时）时，整池就是第二次机会：
                // 池里挑一部可播且不同于当前的剧切过去，而不是让用户停在「无内容」上。
                val playing = session.series.id
                if (first == null) {
                    val fallback = pool.firstOrNull { it.episodes.isNotEmpty() && it.id != playing }
                    if (fallback != null) {
                        session.switchSeries(fallback, fallback.episodes)
                        currentStartupIndex = pool.indexOfFirst { it.id == fallback.id }.coerceAtLeast(0)
                        seekHint = target.label
                        hintToken++
                    } else {
                        seekHint = "${target.label}暂无内容"
                        hintToken++
                    }
                }
            } else if (fillToken == categoryFillToken && first == null) {
                // 首部与整池都失败：给出明确、可重试的提示（再按一下左右键就会重新发起）。
                seekHint = "${target.label}加载失败，请再按一次"
                hintToken++
            }
        }
    }

    // 关键修复：手势 pointerInput 以「导览层可见条件」为 key，池变长 / 切栏目时 key 不变、
    // lambda 不会重注册；若手势里直接调用 switchStartupSeries / switchCategory，就会一直
    // 捕获注册那一刻的旧函数和旧池——表现为「推荐补到 6 部仍卡在第 2 部」「真人剧后面
    // 跟着推荐剧（切栏目后手势仍在翻推荐池）」「栏目刷到 6/6 不增长」。
    // 用 rememberUpdatedState 包一层：每次执行都取当前重组的最新函数，读到最新池/剧种。
    val switchSeriesNow by rememberUpdatedState { delta: Int -> switchStartupSeries(delta) }
    val switchCategoryNow by rememberUpdatedState { delta: Int -> switchCategory(delta) }

    /** 按用户配置分派遥控器动作。 */
    fun dispatch(action: String) {
        var revealControls = false
        when (action) {
            PlaybackExtras.REMOTE_PREVIOUS -> session.previous()
            PlaybackExtras.REMOTE_NEXT -> session.next()
            PlaybackExtras.REMOTE_PLAY_PAUSE -> {
                val next = !session.playing
                session.togglePlay()
            }
            PlaybackExtras.REMOTE_EPISODES -> {
                episodesOpen = true
                // 与弹幕/定时面板一致：面板弹出即收起播放状态栏，焦点由面板自己接管，
                // 避免焦点串到背后的进度条/播放键上。
                controlsVisible = false
            }
            PlaybackExtras.REMOTE_COMMENTS -> {
                session.toggleDanmaku()
                seekHint = if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭"
                hintToken++
            }
            PlaybackExtras.REMOTE_MENU -> {
                // 打开播放设置面板：直接叫出控制层。原先这里还有一层从无入口的
                // menuKeyAction 死分支（永远走 else），已随死字段一并移除。
                revealControls = true
            }
            PlaybackExtras.REMOTE_SLEEP_TIMER -> {
                sleepOpen = true
                // 与清晰度/倍速弹窗一致：面板弹出即收起播放状态栏，焦点由面板自己接管。
                controlsVisible = false
            }
            else -> Unit
        }
        if (revealControls) poke() else interaction++
    }

    // 5 秒无操作自动收起控制层；暂停、缓冲、选集、弹幕/定时面板打开时保持显示。
    // 方向键/确定键在控制层内移动焦点会 interaction++ 重置本计时（见根节点 onPreviewKeyEvent），
    // 用户还在操作时状态栏不会消失，停下来 5 秒才收起。
    LaunchedEffect(interaction, session.playing, session.buffering, episodesOpen, danmakuOpen, sleepOpen) {
        if (!controlsVisible) return@LaunchedEffect
        delay(5000)
        if (session.playing && !session.buffering && !episodesOpen && !danmakuOpen && !sleepOpen) controlsVisible = false
    }
    // 左上角入场胶囊：首帧真正渲染后显示一次，停留 3 秒再动态收起。
    // firstFrameReady 切集时会归零再置位，但 enterCapsuleShown 在本页生命周期内只置一次，
    // 所以连播切集不会再触发；退出本页重新组合后 shown 归零，才会再显示。
    // 触发显示与 3 秒收起拆成两个 effect：切集归零 firstFrameReady 不会取消收起倒计时，
    // 否则 delay 被中断后 visible 卡在 true，胶囊会一直挂在屏幕上。
    LaunchedEffect(session.firstFrameReady) {
        if (session.firstFrameReady && !enterCapsuleShown && session.error == null) {
            enterCapsuleShown = true
            enterCapsuleVisible = true
        }
    }
    LaunchedEffect(enterCapsuleVisible) {
        if (enterCapsuleVisible) {
            delay(3000)
            enterCapsuleVisible = false
        }
    }
    // 第一层不再自动倒计时进入第二层：停留在本剧，当前集播完后由 session 层的
    // 自动连播（autoNext）无缝进入下一集。想进第二层由用户主动按确定键。
    LaunchedEffect(hintToken) {
        if (hintToken == 0) return@LaunchedEffect
        delay(hintDuration)
        seekHint = null
        hintDuration = 900L
    }
    // 跨季连播：把会话层的切季提示接到统一的 hint 通道显示，随后清掉会话状态。
    val seasonNotice = session.seasonNotice
    LaunchedEffect(seasonNotice) {
        if (seasonNotice != null) {
            seekHint = seasonNotice
            hintToken++
            session.clearSeasonNotice()
        }
    }
    // 自动连播到第 2 集起：第一层选剧态自动进入第二层完整控制层。
    // 只认 session 的自动连播通知（本集自然播完推进），手动切集/切剧不动；
    // 这样用户在第一层不操作时，本集播完会自动进下一集并把控制层展开，符合「自动播放第二集进入第二层」。
    val autoAdvancedNotice = session.autoAdvancedNotice
    LaunchedEffect(autoAdvancedNotice) {
        if (autoAdvancedNotice > 0L && introLayer) introLayer = false
    }
    // 自动降低分辨率：降档后仍返回 1080p 时提示一次，停留久一点让用户看清。
    // 提示带所属集号：若消费前已切到别的集，旧提示直接作废，不串台。
    val downgradeNotice = session.downgradeNotice
    val downgradeNoticeIndex = session.downgradeNoticeIndex
    LaunchedEffect(downgradeNotice) {
        if (downgradeNotice != null) {
            if (downgradeNoticeIndex == session.index) {
                seekHint = downgradeNotice
                hintDuration = 3000L
                hintToken++
            }
            session.clearDowngradeNotice()
        }
    }
    // 定时关闭·集数模式：一集推进到下一集（含手动切集、自动连播、跨季重置为第 1 集）
    // 就回调一次。首次组合不回调，避免刚进播放页就把定时集数减掉。
    var lastEpisodeIndex by remember { mutableIntStateOf(session.index) }
    LaunchedEffect(session.index) {
        if (session.index != lastEpisodeIndex) {
            lastEpisodeIndex = session.index
            onEpisodeAdvanced()
        }
    }
    // 焦点跟着画面状态走：控制层可见时落在主播放键上（一进来就能按方向键操作），
    // 隐藏时收回根节点（方向键直接变成快进/快退），选集抽屉打开则进抽屉。
    // 之前焦点永远停在根 Box 上，遥控器看着「完全没反应」，就是缺了这一步。
    // 焦点跟着画面状态走：错误弹窗优先，其次弹幕面板 / 选集抽屉 / 控制层 / 根节点。
    // 控制层可见时落在主播放键上（一进来就能按方向键操作），隐藏时收回根节点
    // （方向键直接变成快进/快退）。之前焦点永远停在根 Box 上，遥控器看着「完全没反应」。
    LaunchedEffect(controlsVisible, episodesOpen, danmakuOpen, sleepOpen, session.error, session.seasonReservePrompt) {
        // 定时面板有自己完整的焦点闭环（进面板时 modeTab.tryRequestFocus），
        // 打开期间本联动不插手，否则会把焦点拉回播放键/根节点，面板里方向键就失灵了。
        // 唯一例外是错误弹窗——那种情况优先级最高，仍要走下面的 error 分支。
        if (sleepOpen && session.error == null) return@LaunchedEffect
        // 预约提示卡弹出时焦点交给卡内确认按钮，本联动不插手，避免把焦点拉回播放键。
        if (session.seasonReservePrompt != null) return@LaunchedEffect
        // 选集抽屉里优先落在区间条（一进来左右键即可切段、下键进网格选集）；
        // 区间条未 attach 时退回当前集/第一集，保证一定有落点。
        val targets = when {
            session.error != null -> listOf(errorPrimaryFocus)
            danmakuOpen -> danmakuRowFocus
            episodesOpen -> listOf(rangeFocus, episodeFocus, episodeFirstFocus)
            controlsVisible -> listOf(playFocus)
            else -> listOf(rootFocus)
        }
        // 控制层的进入动画和 LazyGrid 需要几帧才 attach，单次请求容易落空。
        repeat(12) {
            if (targets.any { it.tryRequestFocus() }) return@LaunchedEffect
            withFrameNanos { }
        }
    }
    // 400ms 位置心跳：单次异常绝不能终止循环，否则 session.position 冻结在旧值，
    // 进度条的显示时钟被 ceiling(pos+800ms) 钉死，而 ExoPlayer 仍在正常播；
    // 直到暂停时 togglePlay→save() 读一次实时位置，进度条才「跳到实际位置」后又冻住。
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { session.refreshPosition() }
            delay(400)
        }
    }

    // 返回键分层：先关浮层，再收控制层；启动选剧模式下收完控制层后「先回到第一层导览」，
    // 第一层再按返回才真正退出。之前收完控制层直接 onBack()，用户想回选剧界面却一脚踹回首页。
    BackHandler {
        when {
            session.seasonReservePrompt != null -> session.clearSeasonReservePrompt()
            sleepOpen -> sleepOpen = false
            danmakuOpen -> danmakuOpen = false
            episodesOpen -> episodesOpen = false
            qualityDialog -> qualityDialog = false
            speedDialog -> speedDialog = false
            frameDialog -> frameDialog = false
            controlsVisible -> controlsVisible = false
            // 第二层（纯播放/控制层已收起）按返回：先回到第一层选剧导览，不退出播放。
            !introLayer && startupCandidates.isNotEmpty() -> {
                introLayer = true
                controlsVisible = false
            }
            else -> onBack()
        }
    }

    // 播控旋转角度：与画面用同一个角度。画面转完既然正立，播控转完也正立——
    // 用户在遥控器上按哪个方向，焦点就往他看到的方向走，方向键不会错位。
    // 关闭开关时为 0，播控保持横排（只有画面转）。
    // 定义在根 Box 之外：清晰度/倍速/画面模式等弹窗是独立 Window，也要取这个角度。
    val controlRotation = if (settings.controlFollowRotation) session.screenRotation.degree else 0

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            // 选集抽屉打开时把根节点移出焦点树：配合控制层收起，此刻可聚焦节点只剩面板内部，
            // 焦点在面板里按到边缘也不会溢出到外层的播放键/进度条上（它们已随控制层隐藏）。
            // 面板关闭后恢复 focusable，重新由根节点承接「方向键=快进快退」的兜底焦点。
            .focusable(enabled = !episodesOpen)
            // 用 preview 阶段拦截：控制层隐藏时方向键要立刻变成快进/快退，
            // 不能被 focusable 的默认焦点移动先吃掉。
            .onPreviewKeyEvent { event ->
                if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 选集抽屉打开期间，方向键/确定键一律交给面板内的焦点控件处理：
                // 1) 不能被下面 !controlsVisible 分支当成快进快退/切剧消费，导致面板里方向键失灵；
                // 2) 不能走确定键的 poke() 把控制层叫回来，让焦点串到背后的进度条/播放键上。
                // 返回键不在这里，由 BackHandler 层关面板。
                if (episodesOpen) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        // 错误弹窗期间确定键交给弹窗按钮（重试/返回详情），不在这里 poke 出状态栏盖住弹窗。
                        if (session.error != null) return@onPreviewKeyEvent false
                        // 启动推荐第一层：确定键只收起导览层、进入纯播放，不弹进度条等状态栏。
                        // 想看控制层时再按一次确定（走下面 !controlsVisible 分支）。
                        if (introLayer) {
                            introLayer = false
                            interaction++
                            true
                        } else if (!controlsVisible) {
                            // 内联面板（弹幕/定时）打开时，确定键交给面板内焦点控件做确认，
                            // 不能被这里 poke 把状态栏叫回来、也不能抢走面板的确认操作。
                            if (sleepOpen || danmakuOpen || session.error != null) return@onPreviewKeyEvent false
                            // 控制层隐藏时把「确定」当成叫出控制层。
                            poke()
                            true
                        } else {
                            // 焦点在控制层内操作：重置自动收起计时，确定键让给焦点控件。
                            interaction++
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!controlsVisible) {
                            // 内联面板（弹幕/定时）打开时，方向键必须交给面板内的焦点控件，
                            // 否则会被这里当成快进消费，面板里左右调档就失灵了。
                            if (sleepOpen || danmakuOpen || session.error != null) return@onPreviewKeyEvent false
                            // 第一层：左右键切剧种标签；第二层：沿用快退。
                            if (introLayer && startupCandidates.isNotEmpty()) switchCategoryNow(-1)
                            else seek(-session.seekStepMillis, "快退 ${session.seekStepMillis / 1000} 秒")
                            true
                        } else {
                            // 焦点还在控制层按钮间移动：重置自动收起计时，避免操作中途状态栏消失。
                            interaction++
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (!controlsVisible) {
                            if (sleepOpen || danmakuOpen || session.error != null) return@onPreviewKeyEvent false
                            if (introLayer && startupCandidates.isNotEmpty()) switchCategoryNow(1)
                            else seek(session.seekStepMillis, "快进 ${session.seekStepMillis / 1000} 秒")
                            true
                        } else {
                            interaction++
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (!controlsVisible) {
                            if (sleepOpen || danmakuOpen || session.error != null) return@onPreviewKeyEvent false
                            // 第一层：上下键切剧；第二层：沿用原来的遥控动作映射。
                            if (introLayer) switchSeriesNow(-1)
                            else dispatch(session.remoteAction(RemoteKey.UP))
                            true
                        } else {
                            interaction++
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!controlsVisible) {
                            if (sleepOpen || danmakuOpen || session.error != null) return@onPreviewKeyEvent false
                            if (introLayer) switchSeriesNow(1)
                            else dispatch(session.remoteAction(RemoteKey.DOWN))
                            true
                        } else {
                            interaction++
                            false
                        }
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        // 菜单键任何时候都要能用：控制层可见时被焦点移动吃掉，
                        // 用户会觉得「设置里配了菜单键却一点反应没有」。
                        dispatch(session.remoteAction(RemoteKey.MENU))
                        true
                    }
                    else -> false
                }
            },
    ) {
        // 视频画面：两层 PlayerView（均为 TextureView）叠放，切集时只交换两层的屏幕位置、
        // 不重新绑定播放器，避免「换 player → surface 重建 → 闪屏/黑帧」。
        // inactive 层由 session 用 translationX 物理移出屏幕（view 仍存活、照常预渲染首帧），
        // 不用 alpha / z-order——那两类「改属性」方式在独立 surface 上有传播时序窗口，
        // 会让备用首帧偶发闪到前台。位置切换是 View 属性、同步生效，无此问题。
        // 旋转走视图层：TextureView 支持 View.rotation，配合 90/270° 交换宽高让画面正好铺满屏幕——
        // 旧的 Media3 setVideoEffects(MatrixTransformation) 只转帧、不动 AspectRatioFrameLayout
        // 的宽高比与容器，导致竖屏源旋转后被裁切/压扁。
        // 播放器与 view 的绑定、位置切换由 session 管理，这里的 update 同步缩放模式与旋转。
        val rotation = session.screenRotation
        val config = LocalConfiguration.current
        val swapped = rotation.degree % 180 != 0
        // surface 类型分流：0° 用 SurfaceView（合成更轻、避免 TextureView 的额外一层合成开销），
        // 非 0° 旋转用 TextureView（SurfaceView 的 View.rotation 在部分系统上不可靠）。
        // 该布尔值是 AndroidView 的 key：跨边界（0°↔非0°）时重建 view，让 surface 类型真正切换；
        // 非 0° 之间（90↔180↔270）key 不变，只更新角度不重建。
        val needsTexture = rotation.degree != 0
        // 横屏 TV：90/270° 时把 view 布局宽高对调（宽=屏高、高=屏宽），旋转后视觉尺寸正好铺满屏幕。
        // 尺寸交给 Compose modifier 控制（fillMaxSize 或交换后的尺寸）——AndroidView 的 measure
        // 会覆盖原生 layoutParams，直接在 update 里 setLayoutParams 不可靠。
        //
        // 关键：必须用 requiredSize 而非 size。父 Box 是 fillMaxSize，其高度约束 = 屏高；
        // 对调后请求的高度是「屏宽」（>屏高），普通 size 会被父约束 clamp 回屏高，view 退化成
        // 近似正方形，再 rotation=90° 就缩在屏幕中间（表现为「必须手动点等比拉伸才铺满」）。
        // requiredSize 无视父约束、按对调尺寸测量 view，直接按 (屏高,屏宽) 布局并允许超出父容器，
        // 旋转后正好铺满。
        val videoModifier = if (swapped) {
            Modifier
                .align(Alignment.Center)
                .requiredSize(config.screenHeightDp.dp, config.screenWidthDp.dp)
        } else {
            Modifier.fillMaxSize()
        }
        fun applyRotationToView(view: PlayerView) {
            // view.rotation 是视图变换，尺寸对调已由 Compose 的 videoModifier
            // （size(屏高,屏宽)）负责。这里只管角度，但要在 layout 后再校准一次——
            // 外部预设旋转冷启动时 factory 里 view 还没测量，角度虽设了，
            // TextureView 的 surface 变换矩阵却按未旋转尺寸建立，导致「有声音没画面」。
            // 布局完成后再设一次角度，触发 surface 变换矩阵按新角度重建。
            view.rotation = rotation.degree.toFloat()
        }
        fun buildVideoLayer(ctx: android.content.Context, slot: Int): PlayerView {
            val layout = if (needsTexture) R.layout.player_view_texture else R.layout.player_view_surface
            val view = android.view.View.inflate(ctx, layout, null) as PlayerView
            return view.apply {
                useController = false
                // PlayerView 是原生 View，一旦参与 Android 层的焦点分配，
                // Compose 就收不到方向键了（表现：整页遥控器全失效）。
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                // 首帧不跳变：PlayerView 内部的 AspectRatioFrameLayout 在视频尺寸回来之前
                // 没有宽高比约束，会先按全屏铺满，等 onVideoSizeChanged 才缩到真实比例——
                // 表现就是「首帧先全屏再缩小」。短剧源均为 9:16 竖屏，这里先预设 9:16，
                // 首帧即按竖屏窄条布局（与最终正常画面一致），不会全屏铺满再跳变；
                // 真实尺寸到达后 Media3 会覆盖该值，不影响后续任何一集。
                // 横屏内容极少见；若遇到，首帧会先按 9:16 布局、拿到尺寸后自动更正一次。
                findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                    ?.setAspectRatio(9f / 16f)
                applyRotationToView(this)
                session.attachPlayerView(this)
                // 二次校准：view 完成首次 layout 后再设一次角度，
                // 让 TextureView 的 surface 变换矩阵按旋转后的尺寸重建（修冷启动/外部
                // 预设旋转「有声音没画面」）。isAttachedToWindow + 失活令牌防止旧 view 干扰。
                post {
                    if (isAttachedToWindow) {
                        applyRotationToView(this)
                        resizeMode = session.frameResizeMode
                        // 旋转/重建后 AspectRatioFrameLayout 内部 content frame 仍按旧容器尺寸缓存，
                        // 竖屏源转 90° 后画面缩在中间
                        // （必须手动切一次画面模式才重排）。主动 requestLayout 让 content frame
                        // 按对调后的容器宽高重算，画面铺满——这是旧代码缺失的关键一步。
                        requestLayout()
                    }
                }
            }
        }
        // key(session, needsTexture)：surface 类型变化或 PlayerSession 被替换时，
        // 销毁旧 AndroidView（onRelease → detachPlayerView）并新建（factory → buildVideoLayer →
        // attachPlayerView），让新会话的播放器真正绑定到当前画面。
        // 电视在播时手机流转不同剧/集会重建 Route.Player 的 remember(series.id, handoffNonce)
        // 会话；若 key 只含 needsTexture，AndroidView 不会重建，新会话的 ExoPlayer 无 surface
        // 可渲染，表现就是「黑屏但有声音」。detachPlayerView 有 identity 检查，重建时序安全。
        key(session, needsTexture) {
            AndroidView(
                factory = { ctx -> buildVideoLayer(ctx, 0) },
                update = { view ->
                    view.resizeMode = session.frameResizeMode
                    applyRotationToView(view)
                    // 90↔180↔270 旋转 key 不变、走 update：同样要触发 content frame 重排。
                    view.requestLayout()
                    session.reapplyVideoLayerOrder()
                },
                onRelease = { view -> session.detachPlayerView(view) },
                modifier = videoModifier,
            )
        }
        // 第一层 0 帧暖槽：盖在视频层之上、导览层之下，主会话首帧未出时贴出已解好的第 0 帧。
        val warmSlot = warmPool?.takeIf { introLayer }?.slotFor(safeStartupIndex)
        if (warmSlot != null) {
            WarmSlotFrame(
                slot = warmSlot,
                visible = warmSlot.ready && !session.firstFrameReady && session.error == null,
                zoom = session.frameMode == VideoFrameMode.ZOOM ||
                    session.frameMode == VideoFrameMode.FILL,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 第一层触摸滑动阈值（Composable 上下文里换算成 px，pointerInput lambda 内不能调 d()/LocalDensity）。
        val firstLayerSwipeThresholdPx = with(LocalDensity.current) { d(56).toPx() }
        // 手势覆盖层：放在两层视频之上，切集换层时点击/双击行为保持稳定。
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            // 第一层导览可见时：轻点等同确定键，收起导览层进入纯播放；不弹出控制层。
                            // 与遥控器 KEYCODE_DPAD_CENTER 在第一层的行为保持一致。
                            // 控制层/错误弹窗已让导览隐藏时走 poke()，避免误关 introLayer。
                            if (introLayer && !controlsVisible && !episodesOpen && session.error == null) {
                                introLayer = false
                                interaction++
                            } else {
                                poke()
                            }
                        },
                        onDoubleTap = {
                            if (introLayer && !controlsVisible && !episodesOpen && session.error == null) return@detectTapGestures
                            val nextPlaying = !session.playing
                            if (session.playing) {
                                session.pause()
                                seekHint = "暂停"
                            } else {
                                session.play()
                                seekHint = "播放"
                            }
                            hintToken++
                        },
                    )
                }
                // 第一层触摸滑动：手机/触屏上下滑切剧、左右滑切剧种。
                // 与遥控器方向语义一致：下滑=下一部、上滑=上一部、右滑=下个剧种、左滑=上个剧种。
                // key 绑定导览层可见条件（与 AnimatedVisibility 完全一致）：控制层弹出、错误弹窗、
                // 自动进第二层等任何让导览层隐藏的情况，滑动都会自动失效，绝不穿透到播放手势。
                // controlRotation 必须进 key：pointerInput 的 block 在 key 不变时不会重建，
                // 旋转角度变了却还用旧闭包，手势会按上一个角度换算。
                .pointerInput(
                    introLayer && !controlsVisible && !episodesOpen && session.error == null,
                    startupCategory,
                    activeCandidates.size,
                    controlRotation,
                ) {
                    if (!introLayer || controlsVisible || episodesOpen || session.error != null) return@pointerInput
                    var totalX = 0f
                    var totalY = 0f
                    val threshold = firstLayerSwipeThresholdPx
                    detectDragGestures(
                        onDragStart = { totalX = 0f; totalY = 0f },
                        onDragCancel = { totalX = 0f; totalY = 0f },
                        onDragEnd = {
                            when {
                                kotlin.math.abs(totalY) > kotlin.math.abs(totalX) &&
                                    kotlin.math.abs(totalY) >= threshold -> {
                                    switchSeriesNow(if (totalY > 0) 1 else -1)
                                }
                                kotlin.math.abs(totalX) >= threshold -> {
                                    switchCategoryNow(if (totalX > 0) 1 else -1)
                                }
                            }
                        },
                    ) { _change, dragAmount ->
                        // 只在第一层且候选池非空时消费；累积位移，松手时统一判定方向。
                        // 播控跟随旋转 90/270° 时，手指的「横向」在逻辑坐标里是纵向：
                        // 这里按旋转角把位移逆变换回逻辑方向，否则「上滑切下一部」会被
                        // 判成「右滑切剧种」。手势层铺在旋转容器之外（作用于整块屏幕），
                        // 拿不到容器的图层变换，必须自己换算。
                        if (controlRotation == 0) {
                            totalX += dragAmount.x
                            totalY += dragAmount.y
                        } else {
                            val rad = Math.toRadians(controlRotation.toDouble())
                            val cosA = kotlin.math.cos(rad).toFloat()
                            val sinA = kotlin.math.sin(rad).toFloat()
                            totalX += dragAmount.x * cosA + dragAmount.y * sinA
                            totalY += -dragAmount.x * sinA + dragAmount.y * cosA
                        }
                    }
                },
        )

        // 弹幕：普通 View 方案——全屏挂在与视频同一个容器，按屏幕坐标系
        // 绘制。设置里关掉「播控跟随画面旋转」时弹幕保持屏幕横排；开启时弹幕层复用视频层的
        // 「对调尺寸 + 视图旋转」，画布与画面方向一致、文字随画面侧躺。
        // 弹幕不再有独立开关：它属于播控的一部分，跟着播控总开关一起走。
        // DanmakuView 内部用 clipRect 只清/只画实际用到的轨道行，绘制范围可控。
        // 弹幕帧率已固定为标准档（隔帧），不再提供修改选项——避免内联改帧率时 View 重建失效。
        // 决定性修复（v1.3.1 日志实证）：弹幕 AndroidView 必须随 (session, needsTexture) 一起确定性重建。
        // 此前它在 key(needsTexture) 块外：旋转时视频层走 key 重建，弹幕层却因 compose slot
        // 重排被连带 dispose 而不 recreate，isAttachedToWindow 永久变 false（日志 attached=false、
        // 而 buffered=29/ticks=6/ticker=true 等内部状态全好）——View 脱离窗口后系统永不调
        // onDraw，弹幕彻底消失。纳入同一 key 后每次旋转新建 View 实例并重新 attach，
        // attached 恢复 true，同时触发 attachDanmaku 重新绑定数据。
        //
        // 播控跟随画面旋转开启时，弹幕层套用与视频层相同的尺寸对调（90/270° 时宽高互换）
        // 和视图旋转，使弹幕画布与画面完全重合、文字方向随画面侧躺；关闭时维持全屏横排。
        // 角度用 view.rotation 走视图变换（与视频层 applyRotationToView 一致），0° 不设旋转。
        val danmakuFollowsRotation = settings.controlFollowRotation
        val danmakuModifier = if (danmakuFollowsRotation && swapped) {
            Modifier
                .align(Alignment.Center)
                .requiredSize(config.screenHeightDp.dp, config.screenWidthDp.dp)
        } else {
            Modifier.fillMaxSize()
        }
        // 第一层（启动选剧导览）不挂弹幕宿主：不创建 DanmakuView、不 attach，
        // startDanmaku() 在 danmakuView == null 时直接返回，既不拉弹幕数据也不逐帧绘制，
        // 把这部分开销完全留给第二层。按确定键进入第二层（introLayer=false）时才创建起播。
        if (!introLayer) {
            key(session, needsTexture) {
                val danmakuView: android.view.View = remember { DanmakuView(context) }
                val danmakuRenderer = danmakuView as DanmakuRenderer
                AndroidView(
                    factory = { danmakuView },
                    modifier = danmakuModifier,
                    update = { view ->
                        view.rotation = if (danmakuFollowsRotation) rotation.degree.toFloat() else 0f
                    },
                )
                DisposableEffect(danmakuRenderer) {
                    session.attachDanmaku(danmakuRenderer)
                    onDispose { session.detachDanmaku(danmakuRenderer) }
                }
            }
        }

        // ── 播控跟随画面旋转 ─────────────────────────────────────────────────
        // 视频层与弹幕层各自用 View.rotation 旋转（原生 View 的旋转更可靠，见上），
        // 这里只把 Compose 播控层（剧名、进度条、两行选项、右上信息、各类面板）装进一个容器：
        // 90/270° 时容器尺寸对调成「屏高 × 屏宽」再整体旋转同一角度，静止后视觉上正好铺满；
        // 0° 或关闭开关时容器退化成整屏且不旋转，布局与改动前逐像素一致。
        val controlSwapped = controlRotation % 180 != 0
        Box(
            Modifier
                .align(Alignment.Center)
                .then(
                    if (controlSwapped) {
                        // 必须 requiredSize：父容器是整屏，普通 size 会被 clamp 回屏高，
                        // 旋转后就缩在屏幕中间（与视频层同一个坑，原因见 videoModifier）。
                        Modifier.requiredSize(config.screenHeightDp.dp, config.screenWidthDp.dp)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
                // 0° 不叠图层：graphicsLayer 即使角度为 0 也会多一层离屏合成，
                // 不旋转时保持改动前的渲染路径。
                .then(
                    if (controlRotation != 0) {
                        Modifier.graphicsLayer { rotationZ = controlRotation.toFloat() }
                    } else {
                        Modifier
                    }
                ),
        ) {


            PlayerBufferingIndicator(session.buffering, session.error, session.loadingLabel)

            session.error?.let { message ->
                val canRetryDecode = session.decodeError
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(d(420))
                        .clip(RoundedCornerShape(d(20)))
                        .background(Color(0xE610131A))
                        .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(20)))
                        .padding(d(26))
                        // 上下键在弹窗内循环，别再落到背后的播放控制条上。
                        .onKeyEvent { event ->
                            if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                            when (event.key) {
                                Key.DirectionUp -> {
                                    errorPrimaryFocus.tryRequestFocus(); true
                                }
                                Key.DirectionDown -> {
                                    errorLastFocus.tryRequestFocus(); true
                                }
                                else -> false
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("播放遇到问题", style = MaterialTheme.typography.titleLarge, color = Paper.Pure)
                    Spacer(Modifier.height(d(10)))
                    Text(message, style = MaterialTheme.typography.bodySmall, color = Paper.Secondary)
                    Spacer(Modifier.height(d(20)))
                    Row(horizontalArrangement = Arrangement.spacedBy(d(12))) {
                        // 地址/分段类错误走「重新获取地址」：必须让取流缓存失效再拿一条新签名地址，
                        // 原地重开同一条流（原来的做法）只会再报同一个错。
                        if (session.sourceError) {
                            TvButton(
                                "重新获取地址",
                                { session.retryWithFreshUrl() },
                                tone = ButtonTone.Primary,
                                focusRequester = errorPrimaryFocus,
                                downFocus = if (canRetryDecode) errorLastFocus else null,
                            )
                        } else {
                            TvButton(
                                "重试",
                                { session.prepare(session.index, session.position) },
                                tone = ButtonTone.Primary,
                                focusRequester = errorPrimaryFocus,
                                downFocus = if (canRetryDecode) errorLastFocus else null,
                            )
                        }
                        TvButton(
                            "返回详情",
                            onBack,
                            tone = ButtonTone.Ghost,
                            focusRequester = if (canRetryDecode) null else errorLastFocus,
                            upFocus = errorPrimaryFocus,
                        )
                    }
                    // 只在解码类错误时提供「兼容模式重试」：它复用同一条流、只换解码器，
                    // 地址失效时点了必然还是同一个错，之前误显示在这里误导过一次。
                    if (canRetryDecode) {
                        Spacer(Modifier.height(d(12)))
                        TvButton(
                            "兼容模式重试",
                            { session.retryWithCompatibleDecoder() },
                            tone = ButtonTone.Quiet,
                            focusRequester = errorLastFocus,
                            upFocus = errorPrimaryFocus,
                        )
                    }
                }
            }

            // ── 第一层（启动选剧）：电影感导览层，覆盖在播放画面上，不抢焦点、不打断播放 ──
            // 进入即自动播放当前剧；上下键在候选间切剧，确定键进入第二层完整控制层，返回键回首页。
            AnimatedVisibility(
                // 选集抽屉打开时也隐藏导览层：面板弹出会收起控制层（controlsVisible=false），
                // 若只看 controlsVisible 会把第一层导览一起放出来，和面板叠在一起抢焦点。
                visible = introLayer && !controlsVisible && !episodesOpen && session.error == null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    // 底部渐变：信息全部下移到底部后，压暗区重心随之移到下方——
                    // 画面中上部完全露出（不再被左侧 68% 黑罩压暗），只在底部信息区留暗底保证可读。
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.52f to Color(0x2E000000),
                                    1f to Color(0xD9000000),
                                ),
                            ),
                    )

                    // 主信息：贴底、左对齐进度条。从上到下依次为
                    // 剧目类别(推荐/真人剧/漫剧/AI剧) → 剧名 → 题材标签 → 简介(2行省略) →
                    // 运营/热度/导览槽 → 播放进度条 → 按键说明。
                    // 外层铺满全宽（左右 ui.gutter）让进度条与第二层同宽；文字（剧名/简介）单独收窄，
                    // 右边露给视频，不被长简介占满。整体左缘同一条 ui.gutter 基线，保持左对齐。
                    val currentItem = activeCandidates.getOrNull(safeStartupIndex) ?: session.series
                    LaunchedEffect(currentItem.id, introLayer) {
                        val id = currentItem.id
                        actorLine = actorCache[id].orEmpty()
                        if (introLayer && id.isNotBlank() && actorLine.isEmpty()) {
                            val line = onActors(id)
                            if (line.isNotBlank()) {
                                actorCache[id] = line
                                if (currentItem.id == id) actorLine = line
                            }
                        }
                    }
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(start = ui.gutter, end = ui.gutter, bottom = d(30)),
                    ) {
                        // 剧目类别标签栏：沿用之前那套——推荐/真人剧/漫剧/AI剧，
                        // 左右键切换，选中的金色实心、其余描边；位置在剧名上方、第一层专属。
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StartupCategory.entries.forEach { cat ->
                                val selected = cat == startupCategory
                                Text(
                                    cat.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) Color(0xFF1A1206) else Paper.Secondary,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(d(99)))
                                        .background(if (selected) Gold.Bright else Color(0x1AFFFFFF))
                                        .border(
                                            d(1),
                                            if (selected) Gold.Bright else Color(0x33FFFFFF),
                                            RoundedCornerShape(d(99)),
                                        )
                                        .padding(horizontal = d(12), vertical = d(5)),
                                )
                                Spacer(Modifier.width(d(8)))
                            }
                        }
                        Spacer(Modifier.height(d(14)))
                        // 剧名：去掉末尾的 › 箭头，最多两行。宽度收到 0.8，右边露给视频。
                        Text(
                            currentItem.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Paper.Pure,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(0.8f),
                        )
                        // 题材标签：照手机端 InfoChip 逻辑——只留题材词（都市/逆袭/甜宠），
                        // 剔除剧种词与运营词，≤3 枚；演员另走 detail.actors 的「演员·」胶囊。
                        val genreTags = remember(currentItem.id) {
                            currentItem.tags
                                .split(Regex("[\\s/·・‧•,，、|]+"))
                                .map { it.trim() }
                                .filter { tag ->
                                    tag.isNotBlank() && tag.length in 2..6 &&
                                        tag.none { it.isDigit() } &&
                                        !tag.contains("演员") && !tag.contains("热度") &&
                                        !tag.contains("万") && !tag.contains("更新") &&
                                        STARTUP_NON_GENRE_WORDS.none { tag.contains(it, ignoreCase = true) }
                                }
                                .distinct()
                                .take(3)
                        }
                        if (genreTags.isNotEmpty() || actorLine.isNotBlank()) {
                            Spacer(Modifier.height(d(12)))
                            Row(horizontalArrangement = Arrangement.spacedBy(d(8))) {
                                genreTags.forEach { StartupInfoChip(it) }
                                if (actorLine.isNotBlank()) StartupInfoChip("演员·$actorLine")
                            }
                        }
                        // 简介：收紧到 1 行、0.46 宽，避免长简介占掉大半个屏幕；超出省略号，不提供展开。
                        val synopsis = currentItem.description.trim()
                        if (synopsis.isNotBlank()) {
                            Spacer(Modifier.height(d(10)))
                            Text(
                                synopsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper.Secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(0.46f),
                            )
                        }
                        // 贴近进度条的一行：运营标签 + 热度 + 导览槽，左对齐、透明底。
                        Spacer(Modifier.height(d(16)))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StartupBadgeRow(currentItem)
                            Spacer(Modifier.width(d(14)))
                            StartupProgressRail(activeCandidates.size, safeStartupIndex)
                        }
                        // 播放进度条：沿用第二层 SeekBar 的视觉（Rouge 渐变 + 白圆点 + 时间码），
                        // 但纯展示、不抢焦点、不响应 seek——第一层是导览态，方向键留给切剧。
                        Spacer(Modifier.height(d(16)))
                        StartupSeekBar(
                            position = session.position,
                            duration = session.duration,
                            playing = session.playing,
                            buffering = session.buffering,
                        )
                        // 进度条正下方：按键操作说明文字（键帽胶囊已去除），淡色小字。
                        Spacer(Modifier.height(d(12)))
                        Text(
                            "◀▶ 切换剧种　▲▼ 切换剧目　确定 进入播放　返回 首页",
                            style = MaterialTheme.typography.labelSmall,
                            color = Paper.Tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 顶部信息与控制
            AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(d(150))
                            // 顶部黑幕保证可读性
                            .background(Brush.verticalGradient(listOf(Color(0xE6000000), Color.Transparent))),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = ui.gutter, vertical = d(22)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 屏幕返回箭头按设置显隐；剧名已下移到进度条上方（见底部控制区），顶部只留返回键。
                        if (settings.showScreenBack) {
                            CircleAction(Icons.Rounded.ArrowBackIosNew, "返回", d(44)) { onBack() }
                        }
                    }

                    // 底部控制区
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0x99000000), 1f to Color(0xE6000000)))
                            .padding(horizontal = ui.gutter, vertical = d(24)),
                    ) {
                        // 剧名下移到进度栏上方：柱状动画 + 剧名 + 元信息，与进度行收紧成一组。
                        Column {
                            // 「底和底对齐」= 光柱底边贴住剧名可见笔画底（即文字基线）。
                            // Text 自带 FirstBaseline，可直接 alignByBaseline；但 PlayingBars 是普通 Row、
                            // 没有基线，对它用 alignByBaseline 会取不到基线值导致光柱错位（跑到字的上方）。
                            // 改用 alignBy { it.measuredHeight } 把光柱底边显式登记为对齐线，与文字基线对齐。
                            Row {
                                PlayingBars(
                                    playing = session.playing,
                                    speed = session.speed,
                                    modifier = Modifier.alignBy { it.measuredHeight },
                                )
                                Spacer(Modifier.width(d(12)))
                                Text(
                                    session.series.title,
                                    // 剧名字号调大：titleLarge(20.sp) → headlineSmall(24.sp)，随全局字号缩放；
                                    // 字重 SemiBold，远距离遥控看得清。仍收在单行，过长省略。
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Paper.Pure,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.alignByBaseline(),
                                )
                            }
                            Spacer(Modifier.height(d(6)))
                            Text(
                                buildString {
                                    append("第 ${session.index + 1} 集 / 共 ${session.episodes.size} 集")
                                    if (session.videoWidth > 0) append(" · ${session.videoWidth}×${session.videoHeight}")
                                    if (session.videoFrameRate > 0f) append(" · ${"%.0f".format(session.videoFrameRate)} fps")
                                    // fps 后展示当前倍速（如 1.25×），不再显示清晰度；清晰度仍由选项行 ControlChip 承载。
                                    append(" · ${PlaybackSpeed.label(session.speed)}")
                                },
                                // 集数行从 labelSmall(12.sp) 提到 bodyMedium(14.sp)，远距离遥控也看得清；
                                // 仍用次级灰蓝，不与剧名抢主次。同样跟随全局字号缩放。
                                style = MaterialTheme.typography.bodyMedium,
                                color = Paper.Secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(d(10)))
                        // 定稿布局：播放行只有「播放键 + 进度条」，播放键固定在最左。
                        // 上一集/下一集下移到选项行；快进快退仍由左右键直接 seek（控制层隐藏时）。
                        // playFocus 仍挂在播放键上：控制层显示时焦点默认落这里，焦点链不变。
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayPauseButton(
                                playing = session.playing,
                                focusRequester = playFocus,
                                onClick = {
                                    val next = !session.playing
                                    session.togglePlay()
                                    poke()
                                },
                            )
                            Spacer(Modifier.width(d(16)))
                            Box(Modifier.weight(1f)) {
                                SeekBar(
                                    position = session.position,
                                    duration = session.duration,
                                    playing = session.playing,
                                    buffering = session.buffering,
                                    showRemaining = showRemaining,
                                    onToggleRemaining = { showRemaining = !showRemaining },
                                    onSeek = { session.seekTo(it) },
                                    onSeekBy = { seek(it, if (it > 0) "快进 10 秒" else "快退 10 秒") },
                                    onInteract = { poke() },
                                )
                            }
                        }
                        Spacer(Modifier.height(d(14)))
                        // 遥控器提示：内容由设置的按键映射实时推导，改完设置回播放页即生效；纯展示不抢焦点。
                        val remoteHintOne = remember(
                            settings.remoteUp,
                            settings.remoteDown,
                            settings.remoteMenu,
                            settings.seekStepSeconds,
                        ) {
                            PlaybackExtras.remoteHintSingle(
                                up = settings.remoteUp,
                                down = settings.remoteDown,
                                menu = settings.remoteMenu,
                                seekSeconds = settings.seekStepSeconds,
                            )
                        }
                        val remoteHintText: @Composable () -> Unit = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.PlaylistPlay,
                                    null,
                                    tint = Paper.Secondary,
                                    modifier = Modifier.size(d(18)),
                                )
                                Spacer(Modifier.width(d(6)))
                                Text(
                                    remoteHintOne,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Paper.Tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (controlSwapped) {
                            // 旋转态：播控逻辑宽度从 1920 掉到 1080，减掉两侧 gutter 只剩 948。
                            // 10 个 chip 自然宽 859 + 9 个 10dp 间距 = 949，正好卡在边界上，
                            // 字号调大 5% 就会把最后一项顶掉、焦点移到看不见的位置。
                            // 所以按语义拆两行「看什么 / 怎么播」+「画面与辅助」。
                            // 「左/右 快退快进」那行提示在播控非 0° 时整行隐藏（见下方 else 分支同款判断），
                            // 不再占用旋转态本就紧张的纵向空间。
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(d(10)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconChip(Icons.Rounded.SkipPrevious, "上一集") { session.previous() }
                                IconChip(Icons.Rounded.SkipNext, "下一集") { session.next() }
                                ControlChip("选集", Icons.AutoMirrored.Rounded.PlaylistPlay) {
                                    episodesOpen = true
                                    controlsVisible = false
                                }
                                ControlChip(if (session.qualityLabel.isBlank()) "清晰度" else session.qualityLabel, Icons.Rounded.HighQuality) {
                                    qualityDialog = true
                                }
                                ControlChip(PlaybackSpeed.label(session.speed), Icons.Rounded.Speed) { speedDialog = true }
                            }
                            Spacer(Modifier.height(d(10)))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(d(10)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // 两个弹幕图标（设置页弹幕图标 Subtitles 的副本）：
                                // 开关角标 = 小勾/小叉；设置角标 = 小螺丝（齿轮）。互不抢焦点。
                                DanmakuBadgeChip(
                                    badge = if (session.danmakuEnabled) Icons.Rounded.Check else Icons.Rounded.Close,
                                    badgeTint = if (session.danmakuEnabled) Color(0xFF43A047) else Color(0xFF9AA0AA),
                                    description = if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭",
                                ) {
                                    session.toggleDanmaku()
                                    seekHint = if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭"
                                    hintToken++
                                    poke()
                                }
                                DanmakuBadgeChip(
                                    badge = Icons.Rounded.Settings,
                                    badgeTint = Rouge.Bright,
                                    description = "弹幕设置",
                                    onClick = {
                                        danmakuOpen = true
                                        controlsVisible = false
                                    },
                                )
                                // 定时图标紧跟弹幕设置，与横排顺序一致——旋转后不再掉到行尾。
                                SleepBadgeChip(
                                    on = sleepState.badgeOn,
                                    description = if (sleepState.badgeOn) "定时已开启，${sleepState.summaryText}" else "定时关闭",
                                ) {
                                    sleepOpen = true
                                    controlsVisible = false
                                }
                                FrameBadgeChip(session.frameMode) { frameDialog = true }
                                RotationBadgeChip(session.screenRotation) { session.rotateScreen() }
                            }
                        } else {
                            // 横排：一行放得下，提示仍留在行尾，与改动前完全一致。
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(d(10)), verticalAlignment = Alignment.CenterVertically) {
                                    IconChip(Icons.Rounded.SkipPrevious, "上一集") { session.previous() }
                                    IconChip(Icons.Rounded.SkipNext, "下一集") { session.next() }
                                    ControlChip("选集", Icons.AutoMirrored.Rounded.PlaylistPlay) {
                                        episodesOpen = true
                                        controlsVisible = false
                                    }
                                    ControlChip(if (session.qualityLabel.isBlank()) "清晰度" else session.qualityLabel, Icons.Rounded.HighQuality) {
                                        qualityDialog = true
                                    }
                                    ControlChip(PlaybackSpeed.label(session.speed), Icons.Rounded.Speed) { speedDialog = true }
                                    DanmakuBadgeChip(
                                        badge = if (session.danmakuEnabled) Icons.Rounded.Check else Icons.Rounded.Close,
                                        badgeTint = if (session.danmakuEnabled) Color(0xFF43A047) else Color(0xFF9AA0AA),
                                        description = if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭",
                                    ) {
                                        session.toggleDanmaku()
                                        seekHint = if (session.danmakuEnabled) "弹幕已开启" else "弹幕已关闭"
                                        hintToken++
                                        poke()
                                    }
                                    DanmakuBadgeChip(
                                        badge = Icons.Rounded.Settings,
                                        badgeTint = Rouge.Bright,
                                        description = "弹幕设置",
                                        onClick = {
                                            danmakuOpen = true
                                            controlsVisible = false
                                        },
                                    )
                                    SleepBadgeChip(
                                        on = sleepState.badgeOn,
                                        description = if (sleepState.badgeOn) "定时已开启，${sleepState.summaryText}" else "定时关闭",
                                    ) {
                                        sleepOpen = true
                                        controlsVisible = false
                                    }
                                    FrameBadgeChip(session.frameMode) { frameDialog = true }
                                    RotationBadgeChip(session.screenRotation) { session.rotateScreen() }
                                    // 「左/右 快退快进」提示只在播控 0° 时显示；非 0°（含 180°）不再显示。
                                    // 90/270° 由上方 controlSwapped 分支整体隐藏，这里只兜住 180° 这个漏网角度。
                                    if (controlRotation == 0) {
                                        Spacer(Modifier.weight(1f))
                                        remoteHintText()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 右上角一行：播放信息 · 实时网速 · 时钟，常驻、不随控制层显隐。
            // 无框无金、低饱和灰白 + 细投影，各段用细竖线分隔，时间固定在最右。
            // 调试模式（播放信息第 4 档）时整行让位给左侧诊断面板，避免信息重复。
            val debugMode = settings.videoInfoMode >= 3
            val showInfo = !debugMode && settings.videoInfoMode > 0 && session.ready
            val showSpeed = !debugMode && settings.showNetworkSpeed
            val showClockThis = settings.showClock && clock.isNotBlank()
            // 定时关闭：只在临界时显示倒计时（分钟<=60s 逐秒、集数<=3 逐集），平时不常驻。
            val showSleep = sleepState.active && sleepState.countdownText.isNotBlank()
            if (showInfo || showSpeed || showClockThis || showSleep) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = d(30), end = ui.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(10)),
                ) {
                    if (showInfo) {
                        Text(
                            buildString {
                                if (session.videoWidth > 0) append("${session.videoWidth}×${session.videoHeight}")
                                if (session.qualityLabel.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(session.qualityLabel)
                                }
                                if (settings.videoInfoMode >= 2) {
                                    if (session.videoBitrate > 0) append(" · ${"%.1f".format(session.videoBitrate / 1_000_000f)} Mbps")
                                    if (session.videoFrameRate > 0f) append(" · ${"%.0f".format(session.videoFrameRate)} fps")
                                }
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                shadow = Shadow(color = Color(0x99000000), blurRadius = with(LocalDensity.current) { d(5).toPx() }),
                            ),
                            color = Color(0xD9FFFFFF),
                        )
                    }
                    if (showInfo && showSpeed) TopInfoDivider()
                    if (showSpeed) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Download,
                                contentDescription = null,
                                tint = Color(0xD9FFFFFF),
                                modifier = Modifier.size(d(14)),
                            )
                            Spacer(Modifier.width(d(4)))
                            Text(
                                formatRate(session.networkMbps * 1_000_000f),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    shadow = Shadow(color = Color(0x99000000), blurRadius = with(LocalDensity.current) { d(5).toPx() }),
                                ),
                                color = Color(0xD9FFFFFF),
                            )
                        }
                    }
                    if (showSleep) {
                        if (showInfo || showSpeed) TopInfoDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = Color(0xFF43A047),
                                modifier = Modifier.size(d(14)),
                            )
                            Spacer(Modifier.width(d(4)))
                            Text(
                                sleepState.countdownText,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    shadow = Shadow(color = Color(0x99000000), blurRadius = with(LocalDensity.current) { d(5).toPx() }),
                                ),
                                color = Color(0xFFFF6B7E),
                            )
                        }
                    }
                    if ((showInfo || showSpeed || showSleep) && showClockThis) TopInfoDivider()
                    if (showClockThis) {
                        Text(
                            clock,
                            style = MaterialTheme.typography.titleMedium.copy(
                                shadow = Shadow(color = Color(0x99000000), blurRadius = with(LocalDensity.current) { d(6).toPx() }),
                            ),
                            color = Paper.Secondary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // 左上角入场胶囊：首帧后从左侧滑入展开、停留 3 秒、再沿原路向左滑出淡出。
            // 独立于控制层，控制层隐藏时它也能显示；不聚焦、不拦截遥控输入。
            AnimatedVisibility(
                visible = enterCapsuleVisible,
                enter = slideInHorizontally(initialOffsetX = { -it }) + fadeIn(animationSpec = tween(420)),
                exit = slideOutHorizontally(targetOffsetX = { -it }) + fadeOut(animationSpec = tween(420)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = ui.gutter, top = d(26)),
            ) {
                EnterInfoCapsule(session)
            }

            // 调试模式：视频左侧叠一屏诊断面板，带半透明背景、所有信息一屏展示，不滚动、不抢焦点。
            if (debugMode && session.error == null) {
                // 旋转态容器逻辑宽度只有屏高（1080），920dp 的面板会超到容器外、右侧被屏幕切掉；
                // 按「容器宽度 − 两侧 gutter」收窄。横排时仍取原值 920dp，与改动前一致。
                val debugPanelWidth = minOf(
                    d(920),
                    (if (controlSwapped) config.screenHeightDp.dp else config.screenWidthDp.dp) - ui.gutter * 2,
                )
                DebugOverlayPanel(
                    info = session.debugInfo,
                    width = debugPanelWidth,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = ui.gutter, top = d(26)),
                )
            }

            // 进度条常驻：屏幕最底部一条极细进度线，比常规进度条更细、低对比，不聚焦不拦截输入，
            // 只为随时看到播放位置。控制层显隐、选集抽屉都不影响它；有真实时长才绘制。
            if (settings.persistentProgress && session.duration > 0L) {
                PersistentProgress(
                    position = session.position,
                    duration = session.duration,
                    playing = session.playing,
                    buffering = session.buffering,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            seekHint?.let { hint ->
                // 快进/快退浮层：独立于控制层，控制层收起时照样居中显示纯文字提示。
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(d(18)))
                        .background(Color(0xE60A0C12))
                        .border(d(1f), Color(0x2AFFFFFF), RoundedCornerShape(d(18))),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.titleSmall,
                        color = Paper.Pure,
                        modifier = Modifier.padding(horizontal = d(22), vertical = d(12)),
                    )
                }
            }

            // 选集抽屉
            AnimatedVisibility(
                visible = episodesOpen,
                enter = slideInHorizontally { it } + fadeIn(),
                exit = slideOutHorizontally { it } + fadeOut(),
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                // 面板宽度固定 470dp（播放页抽屉原始口径）。
                val drawerWidth = d(470)
                // 集数格按面板「可用宽度」自适应列数，不再写死 8/12：
                // 内容宽 = 面板宽 − 外层左右 padding(14×2) − 内层左右 padding(20×2)。
                // 目标格宽 50dp，间距 6dp，向下取整保证每格不小于目标宽、且铺满整行。
                val gridGap = d(6)
                val cellMinWidth = d(50)
                val gridContentWidth = drawerWidth - d(14) * 2 - d(20) * 2
                val episodeColumns = ((gridContentWidth + gridGap) / (cellMinWidth + gridGap)).toInt().coerceIn(3, 12)
                // 一段 = 一屏：直接测量网格真实高度反推一屏能放几行。
                // 之前用 screenHeightDp − 固定常量估算，常量一旦和实际顶部区高度对不上，
                // 区间条范围就会和屏幕真正在显示的集数不一致（一屏 42 集却标成 1–35）。
                // 行高 = 格高 46dp + 垂直间距 6dp；顶部 contentPadding 10dp 不承载格子。
                var gridHeightPx by remember { mutableIntStateOf(0) }
                val rowHeightPx = with(LocalDensity.current) { (d(46) + gridGap).toPx() }
                val topPadPx = with(LocalDensity.current) { d(10).toPx() }
                val gridRows = if (gridHeightPx > topPadPx && rowHeightPx > 0f) {
                    // 一屏行数用四舍五入而非向下截断：最下一排只要露出过半就计入本段，
                    // 区间条范围与屏幕实际可见的集数一致（原来 7.88 行被截成 7，漏掉露出 88% 的整排）。
                    ((gridHeightPx - topPadPx) / rowHeightPx).roundToInt().coerceIn(1, 12)
                } else {
                    // 首帧高度未知，先用屏高兜底；测量到位后会立刻重算。
                    val screenHeightDp = LocalConfiguration.current.screenHeightDp
                    ((screenHeightDp - 410f) / 52f).toInt().coerceIn(4, 12)
                }
                val segmentSize = episodeColumns * gridRows

                // 面板数据源：切季签只换这里的剧集列表，不动播放。
                // 预览季有数据（详情已加载）就显示预览季；否则跟随正在播放的季。
                val previewEntry = session.panelEntry
                val isPreviewing = previewEntry != null
                val displayEpisodes = if (previewEntry != null && session.panelEpisodes.isNotEmpty()) {
                    session.panelEpisodes
                } else {
                    session.episodes
                }
                val displaySeries = if (previewEntry != null) previewEntry.series else session.series
                // 正在预览别的季时，面板里没有「当前播放集」这个概念（播放仍是原来的季）。
                val playingIndexInPanel = if (isPreviewing) -1 else session.index
                val episodeCount = displayEpisodes.size
                val segmentCount = if (episodeCount == 0) 1 else (episodeCount + segmentSize - 1) / segmentSize
                val gridState = rememberLazyGridState()
                val rangeScope = rememberCoroutineScope()

                // 进入抽屉按需拉同系列季列表（换剧/换季时 series.id 变会重新拉）。
                LaunchedEffect(episodesOpen, session.series.id) {
                    if (episodesOpen) session.loadSeasons()
                }
                // 关闭面板后清掉预览态，下次打开回到「跟随播放季」。
                LaunchedEffect(episodesOpen) {
                    if (!episodesOpen) session.clearPanelPreview()
                }

                // 当前段单一数据源：由网格首个可见项派生。切段滚动、手动滚网格都会自动同步，
                // 不需要两套状态互相打架。切段时 animateScrollToItem 不请求焦点，故焦点留在区间条。
                val currentSegment by remember(segmentSize, segmentCount) {
                    derivedStateOf {
                        if (!gridState.canScrollForward) {
                            // 已滚到列表末尾：首项永远到不了最后一段的段首（后面行数不够把它顶到顶），
                            // 单靠 firstVisibleItemIndex/segmentSize 会卡在倒数第二段（1000集显示925-966）。
                            // 到底后直接认作最后一段，区间条范围随之修正为真正的末段。
                            segmentCount - 1
                        } else {
                            (gridState.firstVisibleItemIndex / segmentSize).coerceIn(0, segmentCount - 1)
                        }
                    }
                }
                fun gotoSegment(target: Int) {
                    val t = target.coerceIn(0, segmentCount - 1)
                    rangeScope.launch { gridState.animateScrollToItem(t * segmentSize) }
                }

                // 打开抽屉 / 切换预览季：网格回到段首。
                // 跟随播放季时滚到「当前集所在段」；预览季没有当前集，直接回到第 1 段。
                LaunchedEffect(episodesOpen, session.displaySeriesId, segmentSize) {
                    if (episodesOpen && episodeCount > 0) {
                        val anchor = if (!isPreviewing && session.index >= 0) session.index else 0
                        gridState.scrollToItem((anchor / segmentSize) * segmentSize)
                    }
                }

                Column(
                    Modifier
                        .width(drawerWidth)
                        .fillMaxHeight()
                        .padding(vertical = d(18), horizontal = d(14))
                        .background(Color(0xF210141C), RoundedCornerShape(d(26)))
                        .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(26)))
                        .padding(horizontal = d(20), vertical = d(18)),
                ) {
                    // ① 剧集信息：海报 3:4 竖版（96×128），右侧三栏与海报等高：
                    //    栏1 剧名 / 栏2 标签（第N季·爆剧或新剧·排行·热度·题材）/ 栏3 正在播放 第n集 + 进度条。
                    // 关闭按钮浮在信息卡右上角（面板右上角），不占文字列宽度。
                    val info = displaySeries
                    val seasonText = previewEntry?.label?.takeIf { it.isNotBlank() }
                        ?: com.hongguotv.core.seasonNumber(info.title)
                            .takeIf { it > 0 && it != Int.MAX_VALUE }
                            ?.let { com.hongguotv.core.seasonLabel(it) }
                    // 「正在播放」永远指真实在播的那一集：预览季只换面板列表、不动播放。
                    // 季号优先取系列季表里匹配在播剧的那一条（最可靠），退回剧名解析；
                    // 用紧凑的「第N季第N集」替代原先预览时的冗长完整剧名。
                    val playingSeasonNo = session.seasons
                        .firstOrNull { it.series.id == session.series.id }?.number
                        ?.takeIf { it in 1..99 }
                        ?: com.hongguotv.core.seasonNumber(session.series.title).takeIf { it in 1..99 }
                    val playingEpisodeText = if (playingSeasonNo != null) {
                        "第${playingSeasonNo}季 · 第${session.index + 1}集"
                    } else {
                        "第 ${session.index + 1} 集"
                    }
                    // 剧名用原文完整显示（逗号按原样连写、不拆不换行），字号由 AutoFitTitle 自动缩放，永不省略。
                    // 剧名无逗号（只有一行）时，把热度从标签行抽出单独成行补空。
                    val titleText = info.title
                    val hasComma = info.title.any { it == '，' || it == ',' }
                    val heatText = info.heat.takeIf { it.isNotBlank() }?.replace("红果热度值", "热度").orEmpty()
                    val heatAsOwnLine = !hasComma && heatText.isNotBlank()
                    // 标签按「第N季 / 运营角标 / 排行 / 热度 / 题材」拼，缺项跳过，题材始终收尾。
                    // 热度若已单独成行，标签行不再重复。
                    val metaTags = buildList {
                        seasonText?.let { add(it) }
                        if (info.badgeInfo.text.isNotBlank()) add(info.badgeInfo.text)
                        if (info.rank > 0) add("榜 No.${info.rank}")
                        if (!heatAsOwnLine && heatText.isNotBlank()) add(heatText)
                        if (info.tags.isNotBlank()) add(info.tags)
                    }
                    val playPulse by rememberInfiniteTransition().animateFloat(
                        initialValue = 0.55f, targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
                    )
                    Box(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmartImage(
                                info.cover,
                                Modifier
                                    .size(width = d(96), height = d(128))
                                    .clip(RoundedCornerShape(d(12))),
                                fallbackTitle = info.title,
                            )
                            Spacer(Modifier.width(d(14)))
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(d(7)),
                            ) {
                                // 栏1：剧名原文完整显示、字号自动缩放、永不省略。无逗号时热度提到独立一行补空。
                                // 右侧留出关闭按钮的位。
                                Column(modifier = Modifier.padding(end = d(40))) {
                                    AutoFitTitle(
                                        text = titleText,
                                        color = Gold.Bright,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 2,
                                        maxSp = 20f,
                                        minSp = 11f,
                                    )
                                    if (heatAsOwnLine) {
                                        AutoFitTitle(
                                            text = heatText,
                                            color = Paper.Secondary,
                                            fontWeight = FontWeight.Normal,
                                            maxLines = 1,
                                            maxSp = 13f,
                                            minSp = 9f,
                                        )
                                    }
                                }
                                // 栏2：标签行，缺项自动跳过，题材始终显示。
                                Row(horizontalArrangement = Arrangement.spacedBy(d(6))) {
                                    metaTags.forEach { tag ->
                                        EpisodeTag(tag, gold = tag == seasonText || tag == info.badgeInfo.text)
                                    }
                                }
                                // 栏3：正在播放 第n集（原下方独立栏移入，去掉红框与背景），带呼吸红点和进度条。
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            Modifier
                                                .size(d(8))
                                                .clip(CircleShape)
                                                .graphicsLayer { alpha = playPulse }
                                                .background(Rouge.Bright),
                                        )
                                        Spacer(Modifier.width(d(8)))
                                        Text("正在播放", style = MaterialTheme.typography.labelMedium, color = Rouge.Bright, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(d(8)))
                                        Text(
                                            playingEpisodeText,
                                            style = MaterialTheme.typography.bodyMedium, color = Paper.Pure, fontWeight = FontWeight.Bold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            if (session.duration > 0L) "${formatTimeShort(session.position)} / ${formatTimeShort(session.duration)}" else "",
                                            style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary,
                                        )
                                    }
                                    Spacer(Modifier.height(d(8)))
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(d(4))
                                            .clip(RoundedCornerShape(d(99)))
                                            .background(Color(0x22FFFFFF)),
                                    ) {
                                        val ratio = if (session.duration > 0L) (session.position.toFloat() / session.duration).coerceIn(0f, 1f) else 0f
                                        Box(
                                            Modifier
                                                .fillMaxWidth(ratio)
                                                .height(d(4))
                                                .clip(RoundedCornerShape(d(99)))
                                                .background(Brush.horizontalGradient(0f to Rouge.Core, 1f to Rouge.Bright)),
                                        )
                                    }
                                }
                            }
                        }
                        // 关闭按钮：浮在信息卡右上角，即面板右上角。
                        CircleAction(
                            Icons.Rounded.Close, "关闭", d(34),
                            modifier = Modifier.align(Alignment.TopEnd),
                        ) { episodesOpen = false }
                    }

                    // ③ 选季：仅多季时显示。当前季红色高亮；可预约季可点（走预约，与详情页同链路）；
                    // 纯待上线季暖色虚线不可点。订阅态实时读云端，预约成功后由 VM 刷新触发重组。
                    if (session.seasons.size > 1) {
                        Spacer(Modifier.height(d(14)))
                        Row(horizontalArrangement = Arrangement.spacedBy(d(8))) {
                            for (entry in session.seasons) {
                                key(entry.series.id) {
                                    SeasonChip(
                                        entry = entry,
                                        // 高亮跟随「面板当前看的季」：预览中高亮预览季，否则高亮正在播放的季。
                                        isCurrent = entry.series.id == session.displaySeriesId,
                                        reserved = isSeriesReserved(entry.series.id),
                                        // 只切面板界面，不切播放；真正跳播发生在点某一集时。
                                        onSelect = { session.previewSeason(entry) },
                                        onReserve = { onToggleNextSeasonReserve(entry.series, entry.reservationId, entry.label) },
                                    )
                                }
                            }
                        }
                    }

                    // ④ 标题行：选集　共 N 集 · 第 X/Y 段。
                    Spacer(Modifier.height(d(14)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("选集", style = MaterialTheme.typography.titleMedium, color = Paper.Pure, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(d(10)))
                        Text(
                            if (session.panelLoading) "加载中…"
                            else "共 $episodeCount 集 · 第 ${currentSegment + 1}/$segmentCount 段",
                            style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary,
                        )
                    }

                    // ⑤ 区间条：◀ [当前段范围] ▶，整行可聚焦，左右键切段且焦点不离开。
                    Spacer(Modifier.height(d(8)))
                    val rangeInteraction = remember { MutableInteractionSource() }
                    val rangeFocused by rangeInteraction.collectIsFocusedAsState()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(d(12)))
                            .background(Brush.verticalGradient(listOf(Color(0xFF151B26), Color(0xFF10141D))))
                            .border(d(1f), if (rangeFocused) Rouge.Bright else Color(0x16FFFFFF), RoundedCornerShape(d(12)))
                            .focusRequester(rangeFocus)
                            .focusable(interactionSource = rangeInteraction)
                            .onKeyEvent { e ->
                                when (e.key) {
                                    Key.DirectionRight -> { gotoSegment(currentSegment + 1); true }
                                    Key.DirectionLeft -> { gotoSegment(currentSegment - 1); true }
                                    else -> false
                                }
                            }
                            .padding(horizontal = d(10), vertical = d(8)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(d(28))
                                .clip(RoundedCornerShape(d(8)))
                                .background(Color(0x0AFFFFFF))
                                .clickable { gotoSegment(currentSegment - 1) },
                            contentAlignment = Alignment.Center,
                        ) { Text("◀", color = Rouge.Bright, fontSize = 14.sp) }
                        Spacer(Modifier.weight(1f))
                        val segStart = currentSegment * segmentSize + 1
                        val segEnd = minOf((currentSegment + 1) * segmentSize, episodeCount)
                        Text(
                            "$segStart – $segEnd",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                            color = Paper.Pure,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier
                                .size(d(28))
                                .clip(RoundedCornerShape(d(8)))
                                .background(Color(0x0AFFFFFF))
                                .clickable { gotoSegment(currentSegment + 1) },
                            contentAlignment = Alignment.Center,
                        ) { Text("▶", color = Rouge.Bright, fontSize = 14.sp) }
                    }

                    // ⑥ 图例：正在播放 / 已看 / 未看。
                    Spacer(Modifier.height(d(10)))
                    Row(horizontalArrangement = Arrangement.spacedBy(d(14))) {
                        EpisodeLegend(Gold.Bright, "正在播放")
                        EpisodeLegend(Rouge.Bright, "已看")
                        EpisodeLegend(Paper.Tertiary, "未看")
                    }

                    Spacer(Modifier.height(d(8)))

                    // ⑦ 集网格：单个无限滚动容器，8/12 列；切段精确顶对齐，滚网格反向联动段号。
                    // 顶部留白：焦点态格子会上移 2dp 且带 1.2dp 红框，第一行若贴死容器顶会被裁掉上半框。
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(episodeColumns),
                        state = gridState,
                        contentPadding = PaddingValues(top = d(10)),
                        horizontalArrangement = Arrangement.spacedBy(d(6)),
                        verticalArrangement = Arrangement.spacedBy(d(6)),
                        modifier = Modifier
                            .weight(1f)
                            .onSizeChanged { gridHeightPx = it.height }
                            .clip(RoundedCornerShape(d(12)))
                            .background(Color(0x0A000000)),
                    ) {
                        itemsIndexed(displayEpisodes) { index, _ ->
                            val isPlayingHere = index == playingIndexInPanel
                            // 最后一排（末段最后一行）：向下键不再跳焦点，避免越界横跳。
                            val lastRowStart = ((episodeCount - 1) / episodeColumns) * episodeColumns
                            EpisodeButton(
                                index = index,
                                active = isPlayingHere,
                                consumeDown = index >= lastRowStart,
                                progress = if (isPlayingHere && session.duration > 0L) {
                                    (session.position.toFloat() / session.duration).coerceIn(0f, 1f)
                                } else if (!isPreviewing) {
                                    // 只有跟随播放季时进度才是本季的；预览季的 index 不能套用播放季进度。
                                    session.episodeProgress[index] ?: 0f
                                } else 0f,
                                focusRequester = when (index) {
                                    playingIndexInPanel -> episodeFocus
                                    0 -> episodeFirstFocus
                                    else -> null
                                },
                                onClick = {
                                    // 预览其它季时点集：真正切季并跳到这一集；否则当季内切集。
                                    val preview = session.panelEntry
                                    if (preview != null) {
                                        session.selectSeason(preview, index)
                                    } else {
                                        session.selectEpisode(index)
                                    }
                                    episodesOpen = false
                                    poke()
                                },
                            )
                        }
                    }
                }
            }

            // 弹幕设置面板：盖在画面上，调完即生效、不离开播放页。
            // 每行左右键直接调档（遥控器最省事），确定键等于「加一档」。
            if (danmakuOpen) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        // 用 pointerInput 而不是 clickable：遮罩只需要吃掉点击，不能成为可聚焦节点，
                        // 否则方向键会从面板跑到遮罩上。
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { danmakuOpen = false })
                        },
                )
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(d(600))
                        .clip(RoundedCornerShape(d(22)))
                        .background(Color(0xF20B0E14))
                        .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(22)))
                        // 面板内部点击自己吃掉，不穿透到底层遮罩（否则手动点一下面板就关了）。
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                        .padding(d(22)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Subtitles, null, tint = Rouge.Bright, modifier = Modifier.size(d(20)))
                        Spacer(Modifier.width(d(10)))
                        Text("弹幕设置", style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        CircleAction(Icons.Rounded.Close, "关闭", d(38)) { danmakuOpen = false }
                    }
                    Spacer(Modifier.height(d(6)))
                    Text("左右键调整，调完立即生效", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
                    Spacer(Modifier.height(d(12)))
                    // 高度只封顶不写死：6 行内容约 408dp，写死 500dp 会在「合并弹幕」和
                    // 底部按钮之间留出近 90dp 的空档，看起来像少了一行。heightIn + verticalScroll
                    // 的尺寸取「内容高度」与上限的较小值——内容短就贴合，行数变多（字号放大导致
                    // 换行、以后加行）才滚动。）
                    Column(
                        Modifier
                            .heightIn(max = d(500))
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(d(8)),
                    ) {
                        DanmakuStepperRow(
                            title = "不透明度",
                            // 首行向上绕到底部「关闭」按钮，与底部两按钮连成闭环。
                            focusRequester = danmakuRowFocus[0],
                            onUp = { danmakuCloseFocus.tryRequestFocus() },
                            description = "太高会挡住字幕，太低在亮场景看不清",
                            value = "${session.danmakuOpacity}%",
                            onLeft = { session.changeDanmakuOpacity(stepOpacity(session.danmakuOpacity, -5)) },
                            onRight = { session.changeDanmakuOpacity(stepOpacity(session.danmakuOpacity, 5)) },
                        )
                        DanmakuStepperRow(
                            title = "字号",
                            description = "电视距离远，可以适当调大",
                            value = DanmakuPrefs.fontLabel(session.danmakuFont),
                            onLeft = { session.changeDanmakuFont(session.danmakuFont - 1) },
                            onRight = { session.changeDanmakuFont(session.danmakuFont + 1) },
                        )
                        DanmakuStepperRow(
                            title = "颜色",
                            description = "默认保留接口原色，也可以统一成一种颜色",
                            value = danmakuColorName(session.danmakuColor),
                            onLeft = { session.changeDanmakuColor(stepColor(session.danmakuColor, -1)) },
                            onRight = { session.changeDanmakuColor(stepColor(session.danmakuColor, 1)) },
                        )
                        DanmakuStepperRow(
                            title = "移动速度",
                            description = "太快来不及看，太慢会堆在一起",
                            value = DanmakuPrefs.speedLabel(session.danmakuSpeed),
                            onLeft = { session.changeDanmakuSpeed(session.danmakuSpeed - 1) },
                            onRight = { session.changeDanmakuSpeed(session.danmakuSpeed + 1) },
                        )
                        DanmakuStepperRow(
                            title = "展示行数",
                            description = "同时在屏幕上滚动的轨道数量",
                            value = "${session.danmakuRows} 行",
                            focusRequester = danmakuRowFocus[4],
                            onLeft = { session.changeDanmakuRows(session.danmakuRows - 1) },
                            onRight = { session.changeDanmakuRows(session.danmakuRows + 1) },
                            onDown = { danmakuRowFocus[5].tryRequestFocus() },
                        )
                        DanmakuStepperRow(
                            title = "启用弹幕合并",
                            description = "按照设置中的弹幕规则合并相同的弹幕",
                            value = if (session.danmakuMergeRepeat) "开启" else "关闭",
                            focusRequester = danmakuRowFocus[5],
                            onLeft = { session.changeDanmakuMergeRepeat(!session.danmakuMergeRepeat) },
                            onRight = { session.changeDanmakuMergeRepeat(!session.danmakuMergeRepeat) },
                            onUp = { danmakuRowFocus[4].tryRequestFocus() },
                            // 末行向下落到「恢复默认」，不再直接绕回首行。
                            onDown = { danmakuResetFocus.tryRequestFocus() },
                        )
                    }
                    Spacer(Modifier.height(d(16)))
                    // 底部两个按钮并排居中，不再孤零零一个「恢复默认」。
                    // 焦点链：末行↓恢复默认↓关闭↓首行，首行↑关闭，形成闭环，方向键不会掉到面板外。
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvButton(
                            "恢复默认",
                            { session.resetDanmakuStyle() },
                            tone = ButtonTone.Ghost,
                            modifier = Modifier.focusProperties { right = danmakuCloseFocus },
                            focusRequester = danmakuResetFocus,
                            upFocus = danmakuRowFocus[5],
                            downFocus = danmakuCloseFocus,
                        )
                        Spacer(Modifier.width(d(18)))
                        TvButton(
                            "关闭",
                            { danmakuOpen = false },
                            tone = ButtonTone.Ghost,
                            modifier = Modifier.focusProperties { left = danmakuResetFocus },
                            focusRequester = danmakuCloseFocus,
                            upFocus = danmakuResetFocus,
                            downFocus = danmakuRowFocus[0],
                        )
                    }
                }
            }
        }
    }

    if (sleepOpen) {
        // 定时面板是独立的全屏覆盖层（不在根 Box 内），没法被播控容器带转，单独套一次。
        RotatedFullScreen(controlRotation) {
            SleepTimerPanel(
                state = sleepState,
                onSetSleep = onSetSleep,
                onSleepAction = onSleepAction,
                onCancelSleep = onCancelSleep,
                onDismiss = { sleepOpen = false },
            )
        }
    }

    if (qualityDialog) {
        ChoiceDialog(
            title = "清晰度",
            choices = PlaybackQuality.options.map { Choice(it.toString(), PlaybackQuality.label(it)) },
            selected = session.quality.toString(),
            onSelect = { key ->
                key.toIntOrNull()?.let(session::changeQuality)
                qualityDialog = false
            },
            onDismiss = { qualityDialog = false },
            rotation = controlRotation,
        )
    }
    if (speedDialog) {
        SliderDialog(
            title = "播放速度",
            value = PlaybackSpeed.indexOf(session.speed),
            min = 0,
            max = PlaybackSpeed.options.lastIndex,
            step = 1,
            format = { PlaybackSpeed.label(PlaybackSpeed.valueAt(it)) },
            onPreview = { session.changeSpeed(PlaybackSpeed.valueAt(it)) },
            onDismiss = { speedDialog = false },
            stepLabel = "0.25×",
            rotation = controlRotation,
        )
    }
    if (frameDialog) {
        ChoiceDialog(
            title = "画面模式",
            choices = VideoFrameMode.entries.map { Choice(it.name, it.label) },
            selected = session.frameMode.name,
            onSelect = { key ->
                session.changeFrameMode(VideoFrameMode.fromStored(key))
                frameDialog = false
            },
            onDismiss = { frameDialog = false },
            rotation = controlRotation,
        )
    }
    // 跨季连播到头、下一季待上线：按该季当前订阅态显示「立即预约 / 取消预约」，
    // 确定键切换预约态、返回键关闭（清 session 状态）。与详情页/日历/新剧预约同一口径。
    session.seasonReservePrompt?.let { hint ->
        val subscribed = isSeriesReserved(hint.series.id)
        AppDialog(
            title = "下一季即将上线",
            message = if (subscribed) {
                "${hint.seasonLabel}《${hint.series.title}》已预约，上线后会通知你；也可在这里取消预约。"
            } else {
                "${hint.seasonLabel}《${hint.series.title}》还没上线，预约后上线会通知你。"
            },
            confirmText = if (subscribed) "取消预约" else "立即预约",
            dismissText = "返回",
            onConfirm = {
                onToggleNextSeasonReserve(hint.series, hint.reservationId, hint.seasonLabel)
                session.clearSeasonReservePrompt()
            },
            onDismiss = { session.clearSeasonReservePrompt() },
            rotation = controlRotation,
        )
    }
}

/**
 * 把整屏覆盖层按播控旋转角度一起转。
 *
 * 定时面板这类覆盖层不在播放页根 Box 内，没法被外层旋转容器带转，只能各自套一次。
 * 90/270° 时尺寸对调成「屏高 × 屏宽」再旋转——与播控层、视频层同一套几何，
 * 转完视觉上正好铺满，不会缩在中间。0° 与 180° 不换尺寸（180° 宽高相同）。
 */
@Composable
private fun RotatedFullScreen(rotation: Int, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    if (rotation == 0) {
        Box(Modifier.fillMaxSize(), content = content)
        return
    }
    val cfg = LocalConfiguration.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .then(
                    if (rotation % 180 != 0) {
                        Modifier.requiredSize(cfg.screenHeightDp.dp, cfg.screenWidthDp.dp)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
                .graphicsLayer { rotationZ = rotation.toFloat() },
            content = content,
        )
    }
}

/** 剧名前的播放柱状动画：5 根金条错相起伏，仅在控制层展开时随剧名出现；暂停时定格当前高度。 */
@Composable
private fun PlayingBars(playing: Boolean, speed: Float = 1f, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "playingBars")
    // 柱动画节奏跟随倍速：倍速越高周期越短，视听节奏对得上；限幅避免极速下闪烁。
    val rate = speed.coerceIn(0.25f, 4f)
    val live = List(5) { i ->
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = ((620 + i * 90) / rate).toInt().coerceAtLeast(90), easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar$i",
        )
    }
    // 暂停瞬间记住 5 根柱子的当前高度，之后定格；恢复播放时释放快照、继续跟随实时动画。
    // 在 LaunchedEffect 副作用里写 state，避免在 composition 期间写 state 触发重组错误。
    val frozen = remember { mutableStateOf<List<Float>?>(null) }
    LaunchedEffect(playing) {
        frozen.value = if (!playing) live.map { it.value } else null
    }
    val heights = frozen.value ?: live.map { it.value }
    // 光柱明显矮于剧名（24.sp 字阶）：14dp 让满高柱也只到剧名可见笔画的约七成，
    // 主次更分明。modifier 由外层传入 alignBy { it.measuredHeight }，
    // 把光柱底边作为对齐线，与文字基线重合（而非 Text bounds 底部）。
    Row(
        modifier.height(d(14)),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(d(3)),
    ) {
        heights.forEach { h ->
            Box(
                Modifier
                    .width(d(3))
                    .fillMaxHeight(h)
                    .clip(RoundedCornerShape(d(2)))
                    .background(Gold.Bright)
            )
        }
    }
}

/** 右上角状态行的段间细竖线。 */
@Composable
private fun TopInfoDivider() {
    Box(
        Modifier
            .width(d(1))
            .height(d(12))
            .background(Color(0x44FFFFFF)),
    )
}

/**
 * 调试模式诊断面板：视频左侧一屏展示所有播放状态，带半透明深色背景 + 细金边。
 * 分组标题金色小字，信息逐行列对齐；不滚动、不聚焦，不干扰遥控器操作。
 */
@Composable
private fun DebugOverlayPanel(
    info: PlaybackDebugInfo,
    /**
     * 面板宽度：横排 920dp；旋转态容器的逻辑宽度只有屏高（1080），920dp 会超到容器外、
     * 右侧被屏幕切掉，由调用方按「容器宽度 − 两侧 gutter」收窄后传进来。
     */
    width: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .width(width)
            .clip(RoundedCornerShape(d(12)))
            .background(Color(0xD90B0E14))
            .border(d(1), Color(0x33E7BE7C), RoundedCornerShape(d(12)))
            .padding(horizontal = d(18), vertical = d(14)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(d(7)).clip(RoundedCornerShape(d(2))).background(Rouge.Bright))
            Spacer(Modifier.width(d(8)))
            Text(
                "播放诊断",
                style = MaterialTheme.typography.titleSmall,
                color = Gold.Bright,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                info.updatedAt,
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Disabled,
            )
        }
        Spacer(Modifier.height(d(6)))
        Box(Modifier.fillMaxWidth().height(d(1)).background(Color(0x26FFFFFF)))

        // 进度独占整行：固定短格式的字号放大、空间给足，绝不吃省略号。
        if (info.progressText.isNotBlank()) {
            Spacer(Modifier.height(d(8)))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "进度",
                    style = MaterialTheme.typography.labelSmall,
                    color = Gold.Core,
                    modifier = Modifier.width(d(76)),
                )
                Text(
                    info.progressText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Paper.Pure,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (info.progressRatio >= 0f) {
                Spacer(Modifier.height(d(6)))
                Box(
                    Modifier.fillMaxWidth().height(d(4)).clip(RoundedCornerShape(d(2)))
                        .background(Color(0x26FFFFFF)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(fraction = info.progressRatio).height(d(4))
                            .clip(RoundedCornerShape(d(2))).background(Gold.Bright),
                    )
                }
            }
            Spacer(Modifier.height(d(6)))
            Box(Modifier.fillMaxWidth().height(d(1)).background(Color(0x26FFFFFF)))
        }

        Spacer(Modifier.height(d(4)))
        // 两列铺开：column=0 走左列，column=1 走右列。
        Row(Modifier.fillMaxWidth()) {
            val left = info.sections.filter { it.column == 0 }
            val right = info.sections.filter { it.column == 1 }
            Column(Modifier.weight(1f)) {
                left.forEach { section -> DebugInfoSection(section, isLast = section === left.lastOrNull()) }
            }
            Spacer(Modifier.width(d(24)))
            Column(Modifier.weight(1f)) {
                right.forEach { section -> DebugInfoSection(section, isLast = section === right.lastOrNull()) }
            }
        }
    }
}

/**
 * 剧名自适应字号：在可用宽度内，从 [maxSp] 到 [minSp] 由大到小试字号，取第一个能在
 * [maxLines] 行内完整放下、不省略的最大值。文本按原文连写（逗号不拆不换行），任何长度都不出现省略号。
 */
@Composable
private fun AutoFitTitle(
    text: String,
    color: Color,
    fontWeight: FontWeight,
    maxLines: Int,
    maxSp: Float,
    minSp: Float,
    modifier: Modifier = Modifier,
) {
    if (text.isBlank()) return
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = modifier) {
        val maxWidthPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt().coerceAtLeast(1)
        val baseStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = fontWeight)
        // 由大到小试字号，第一个满足行数要求的即为最大可用字号；缓存避免每帧重复测量。
        val chosenSp = remember(text, maxWidthPx, maxLines, maxSp, minSp, baseStyle) {
            var found = minSp
            var sp = maxSp
            while (sp >= minSp) {
                val layout = measurer.measure(
                    text = text,
                    style = baseStyle.copy(fontSize = sp.sp),
                    constraints = Constraints(maxWidth = maxWidthPx),
                )
                if (layout.lineCount <= maxLines) {
                    found = sp
                    break
                }
                sp -= 0.5f
            }
            found
        }
        Text(
            text = text,
            style = baseStyle.copy(fontSize = chosenSp.sp),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Clip, // 字号已缩到能完整放下，永不省略
        )
    }
}

@Composable
private fun DebugInfoSection(section: DebugSection, isLast: Boolean) {
    Spacer(Modifier.height(d(9)))
    Text(
        section.title,
        style = MaterialTheme.typography.labelSmall,
        color = Gold.Core,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(d(3)))
    section.rows.forEach { row -> DebugInfoRow(row) }
    if (!isLast) {
        Spacer(Modifier.height(d(5)))
        Box(Modifier.fillMaxWidth().height(d(1)).background(Color(0x14FFFFFF)))
    }
}

/** 诊断面板里的一行：标签固定宽，值区在加宽面板里有充足空间，正常值都能单行完整显示。 */
@Composable
private fun DebugInfoRow(row: DebugRow) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = d(1)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.label,
            style = MaterialTheme.typography.labelSmall,
            color = Paper.Secondary,
            modifier = Modifier.width(d(76)),
        )
        Text(
            row.value,
            style = MaterialTheme.typography.labelSmall,
            color = Paper.Pure,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 左上角入场信息胶囊：进入播放页、首帧渲染后短暂出现，展示当前集的真实播放参数。
 * 布局对齐参考样式——圆角应用图标 + 竖线 + 两栏大字/小字 + 竖线 + 两栏。
 * 全部数据取自 session 的实时字段，随每一集变化，不写死。
 */
@Composable
private fun EnterInfoCapsule(session: PlayerSession) {
    // 画质大字：优先脚本档位（如 1080P），无档位时用真实高度兜底。
    val qualityText = session.qualityLabel.trim()
        .ifBlank { if (session.videoHeight > 0) "${session.videoHeight}P" else "画质" }
    val colorText = session.hdrLabel // SDR / HDR10 / HLG
    val videoCodecText = session.videoCodec.ifBlank { "视频" }
    val audioCodecText = session.audioCodec.ifBlank { "音频" }
    // 左栏第二排：编码 + 位深（如 H.264 8bit），对齐参考图的紧凑规格展示。
    val videoSpecText = if (session.videoBitDepth > 0) "$videoCodecText ${session.videoBitDepth}bit" else videoCodecText
    // 右栏第二排：声道数（2 → 2.0）；取不到时退回帧率，再兜底码率。
    val audioSpecText = when {
        session.audioChannels >= 2 -> "%.1f".format(session.audioChannels.toFloat())
        session.audioChannels == 1 -> "1.0"
        session.videoFrameRate > 0f -> "%.0f fps".format(session.videoFrameRate)
        session.videoBitrate > 0 -> "%.1f Mbps".format(session.videoBitrate / 1_000_000f)
        else -> "实时"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(d(20)))
            .background(Color(0xE623252B))
            .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(20)))
            .padding(horizontal = d(14), vertical = d(10)),
    ) {
        // 应用图标：直接用合成好的完整启动器图标 webp（深色圆底 + 白色播放键 + 红点）。
        // 不能直接用 R.mipmap.ic_launcher_i（adaptive-icon XML）或 ic_launcher_fg_i_safe
        //（<inset> 包装 XML）——Compose 的 painterResource 只支持 VectorDrawable/PNG/JPG/WEBP，
        // 加载这类包装 Drawable 会在首帧后抛 IllegalArgumentException 闪退。
        // 启动时系统能把 adaptive-icon 两层合成显示，但像素图拿不到；这里预合成一张 webp 即可。
        Image(
            painter = painterResource(R.drawable.ic_launcher_capsule),
            contentDescription = null,
            modifier = Modifier.size(d(44)).clip(CircleShape),
        )
        Spacer(Modifier.width(d(14)))
        CapsuleDivider()
        Spacer(Modifier.width(d(14)))
        // 左栏：大字「画质 · 色彩」，小字「编码 · 位深」。
        Column(verticalArrangement = Arrangement.spacedBy(d(2))) {
            Text(
                "$qualityText $colorText",
                style = MaterialTheme.typography.titleSmall,
                color = Color(0xFFF2F3F5),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                videoSpecText,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFA8ABB2),
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.width(d(16)))
        CapsuleDivider()
        Spacer(Modifier.width(d(16)))
        // 右栏：大字「音频编码」，小字「声道数」（取不到时退回帧率/码率）。
        Column(verticalArrangement = Arrangement.spacedBy(d(2))) {
            Text(
                audioCodecText,
                style = MaterialTheme.typography.titleSmall,
                color = Color(0xFFF2F3F5),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                audioSpecText,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFA8ABB2),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun CapsuleDivider() {
    Box(
        Modifier
            .width(d(1))
            .height(d(40))
            .background(Color(0x33FFFFFF)),
    )
}

/**
 * 播放/暂停主键。控制层展开时焦点默认落这里，是遥控器第一落点，聚焦反馈必须足够显眼。
 * 聚焦态：描边由半透明白变为鎏金色，并整圈做明暗呼吸（alpha 往返渐变，像呼吸一样
 * 一明一暗）；按钮尺寸不变、不向外扩散。未聚焦仍是半透明白边，聚焦与否一眼可辨。
 */
@Composable
private fun PlayPauseButton(
    playing: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val size = d(52)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Rouge.Bright, Rouge.Deep)))
                .border(
                    if (focused) d(2.4f) else d(1.6f),
                    if (focused) Gold.Core else Color.White.copy(0.5f),
                    CircleShape,
                )
                .focusRequester(focusRequester)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (playing) "暂停" else "播放",
                tint = Color.White,
                modifier = Modifier.size(d(24)),
            )
        }
        // 呼吸光环画在按钮上层（Z 序靠后），否则会被不透明的渐变按钮盖住。
        // 整圈金色描边做 alpha 明暗呼吸（RepeatMode.Reverse 往返），不做旋转、不扩散。
        // 无点击处理，不挡按键。
        if (focused) {
            val infinite = rememberInfiniteTransition(label = "playFocusBreath")
            val breath by infinite.animateFloat(
                initialValue = 0.15f, targetValue = 0.85f,
                animationSpec = infiniteRepeatable(
                    tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse,
                ),
                label = "breath",
            )
            // d() 是 Composable，DrawScope lambda 内不能调用；在外层用 density 换算好像素。
            val density = LocalDensity.current
            val strokePx = with(density) { d(3f).toPx() }
            val diameterPx = with(density) { size.toPx() }
            Canvas(Modifier.size(size)) {
                val r = (diameterPx - strokePx) / 2f
                drawCircle(
                    color = Gold.Bright.copy(alpha = breath),
                    radius = r,
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

@Composable
private fun CircleAction(
    icon: ImageVector,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (focused) Color(0x33FFFFFF) else Color(0x1A000000))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (focused) Color.White else Paper.Secondary, modifier = Modifier.size(size * 0.42f))
    }
}

@Composable
private fun ControlChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Color.White else Paper.Secondary, modifier = Modifier.size(d(18)))
        Spacer(Modifier.width(d(6)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (focused) Color.White else Paper.Secondary, maxLines = 1)
    }
}

/** 纯图标胶囊选项：与 ControlChip 同款背景/边框/尺寸，供上一集/下一集使用，形状不再与其他选项割裂。 */
@Composable
private fun IconChip(icon: ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (focused) Color.White else Paper.Secondary, modifier = Modifier.size(d(18)))
    }
}

/** 画面模式胶囊：主图标 AspectRatio + 右下角圆形单字母角标（F=FIT / Z=ZOOM / L=FILL），与弹幕/定时角标同款。 */
@Composable
private fun FrameBadgeChip(mode: VideoFrameMode, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
    ) {
        Box {
            Icon(
                Icons.Rounded.AspectRatio,
                "画面模式",
                tint = if (focused) Color.White else Paper.Secondary,
                modifier = Modifier.size(d(18)),
            )
            Box(
                Modifier
                    .offset(x = d(9), y = d(9))
                    .size(d(12))
                    .clip(CircleShape)
                    .background(Color(0xE60A0C12))
                    .border(d(0.8f), Color(0x66FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (mode) {
                        VideoFrameMode.FIT -> "F"
                        VideoFrameMode.ZOOM -> "Z"
                        VideoFrameMode.FILL -> "L"
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

/**
 * 画面旋转胶囊：主图标固定不转（ScreenRotationAlt）+ 右下角角标显示当前角度（0/90/180/270）。
 * 单击直接 +90° 循环，不弹窗；与画面模式/弹幕/定时角标同款样式。
 */
@Composable
private fun RotationBadgeChip(rotation: VideoRotation, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
    ) {
        Box {
            Icon(
                Icons.Rounded.ScreenRotationAlt,
                "画面旋转 ${rotation.label}",
                tint = if (focused) Color.White else Paper.Secondary,
                modifier = Modifier.size(d(18)),
            )
            // 角度是 1~3 位数（0/90/180/270）：固定圆形 d(14) 放不下三位数，会被裁成「18」「27」。
            // 改成高度固定、宽度由内容撑开的胶囊，与定时角标同款，四种角度都能完整显示。
            Box(
                Modifier
                    .offset(x = d(9), y = d(9))
                    .height(d(13))
                    .clip(RoundedCornerShape(d(5)))
                    .background(Color(0xE60A0C12))
                    .border(d(0.8f), Color(0x66FFFFFF), RoundedCornerShape(d(5)))
                    .padding(horizontal = d(2.5f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    rotation.degree.toString(),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun DanmakuBadgeChip(
    badge: ImageVector,
    badgeTint: Color,
    description: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
    ) {
        // 与设置页弹幕入口同一个图标（Subtitles），角标贴在主图标右下角。
        Box {
            Icon(
                Icons.Rounded.Subtitles,
                null,
                tint = if (focused) Color.White else Paper.Secondary,
                modifier = Modifier.size(d(18)),
            )
            Box(
                Modifier
                    .offset(x = d(9), y = d(9))
                    .size(d(11))
                    .clip(CircleShape)
                    .background(Color(0xE60A0C12))
                    .border(d(0.8f), Color(0x66FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(badge, description, tint = badgeTint, modifier = Modifier.size(d(8)))
            }
        }
    }
}

/**
 * 定时关闭状态按钮：单个定时器图标（恒定灰白，不随开关变色），右下角挂 OFF/ON 文字角标。
 * ON 用弹幕绿勾同款绿，OFF 用弹幕关勾同款灰；两种状态点击行为一致，都弹定时面板。
 */
@Composable
private fun SleepBadgeChip(on: Boolean, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x22FFFFFF), RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(13), vertical = d(9)),
    ) {
        Box {
            Icon(
                Icons.Rounded.Schedule,
                null,
                tint = if (focused) Color.White else Paper.Secondary,
                modifier = Modifier.size(d(18)),
            )
            Box(
                Modifier
                    .offset(x = d(9), y = d(9))
                    .height(d(12))
                    .clip(RoundedCornerShape(d(4)))
                    .background(Color(0xE60A0C12))
                    .border(d(0.7f), Color(0x66FFFFFF), RoundedCornerShape(d(4)))
                    .padding(horizontal = d(2.5f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (on) "ON" else "OFF",
                    color = if (on) Color(0xFF43A047) else Color(0xFF9AA0AA),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 6.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

/** 弹幕面板的一行：左右键直接调档，确定键等价于「加一档」。 */
@Composable
private fun DanmakuStepperRow(
    title: String,
    description: String,
    value: String,
    focusRequester: FocusRequester? = null,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onUp: (() -> Unit)? = null,
    onDown: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(12)))
            .background(if (focused) Color(0x1FFFFFFF) else Color(0x0AFFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x12FFFFFF), RoundedCornerShape(d(12)))
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // onKeyEvent 必须在 focusable 之前：这样它包住焦点节点，方向键先到这里，
            // 被消费后就不会再触发 Compose 的焦点移动。
            .onKeyEvent { event ->
                if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        onLeft(); true
                    }
                    Key.DirectionRight, Key.DirectionCenter, Key.Enter -> {
                        onRight(); true
                    }
                    Key.DirectionUp -> {
                        if (onUp == null) false else { onUp(); true }
                    }
                    Key.DirectionDown -> {
                        if (onDown == null) false else { onDown(); true }
                    }
                    else -> false
                }
            }
            .focusable(interactionSource = interaction)
            // 触摸调档：点左半区减一档、右半区加一档（与遥控器左右键一致）；
            // detectTapGestures 会消费点击，不会穿透到面板底下的遮罩关闭面板。
            .pointerInput(onLeft, onRight) {
                detectTapGestures { offset ->
                    if (offset.x < size.width / 2f) onLeft() else onRight()
                }
            }
            .padding(horizontal = d(16), vertical = d(12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (focused) Color.White else Paper.Primary,
            )
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(d(12)))
        Text(
            if (focused) "‹  $value  ›" else value,
            style = MaterialTheme.typography.titleSmall,
            color = if (focused) Rouge.Bright else Paper.Secondary,
            maxLines = 1,
        )
    }
}

/**
 * 定时关闭面板。
 * 01 计时方式：分钟 / 集数两个分段，左右键切换（互斥，切到哪段就激活哪段），每模式记住各自的值。
 * 大号数字左右键单步，长按 320ms 后加速连调；范围分钟 10..999、集数 1..999。
 * 02 到点后：暂停 / 退出两档。底部显示当前状态并可一键关闭。
 * 焦点链：模式段 → 数字 → 动作 → 关闭按钮 → 回到模式段，方向键不会跑到面板背后。
 */
@Composable
private fun SleepTimerPanel(
    state: com.hongguotv.nativeapp.ui.data.SleepTimerUiState,
    onSetSleep: (com.hongguotv.nativeapp.ui.data.SleepMode, Int, com.hongguotv.nativeapp.ui.data.SleepAction) -> Unit,
    onSleepAction: (com.hongguotv.nativeapp.ui.data.SleepAction) -> Unit,
    onCancelSleep: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val modeTab = remember { FocusRequester() }
    val numberRow = remember { FocusRequester() }
    val actionTab = remember { FocusRequester() }
    val closeBtn = remember { FocusRequester() }

    // 面板本地记住两个模式各自调到的值，切回来时接着用；底层 timer 始终只有一种模式生效。
    var minutesDraft = remember { mutableIntStateOf(if (state.mode == com.hongguotv.nativeapp.ui.data.SleepMode.MINUTES && state.active) state.value.coerceIn(10, 999) else 30) }
    var episodesDraft = remember { mutableIntStateOf(if (state.mode == com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES && state.active) state.value.coerceIn(1, 999) else 3) }
    var selectedMode = remember {
        mutableStateOf(
            when (state.mode) {
                com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES -> com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES
                else -> com.hongguotv.nativeapp.ui.data.SleepMode.MINUTES
            }
        )
    }

    // 长按加速：按下先走一步，320ms 后每 40ms 一跳并逐渐提速；松开或焦点移走即停止。
    // TV 遥控长按会持续发 repeat KeyDown，用 holdingDir 拦住，避免反复重启协程。
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var holdingDir by remember { mutableIntStateOf(0) }
    fun stopHold() { holdJob?.cancel(); holdJob = null; holdingDir = 0 }
    DisposableEffect(Unit) { onDispose { holdJob?.cancel() } }

    fun step(delta: Int) {
        if (selectedMode.value == com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES) {
            val next = episodesDraft.intValue + delta
            if (next !in 1..999) return
            episodesDraft.intValue = next
            onSetSleep(com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES, next, state.action)
        } else {
            val next = minutesDraft.intValue + delta * 10
            if (next !in 10..999) return
            minutesDraft.intValue = next
            onSetSleep(com.hongguotv.nativeapp.ui.data.SleepMode.MINUTES, next, state.action)
        }
    }

    fun startHold(delta: Int) {
        if (holdingDir == delta) return // repeat KeyDown，加速已在跑，忽略
        stopHold()
        holdingDir = delta
        step(delta)
        holdJob = scope.launch {
            delay(320)
            var gap = 40L
            while (isActive) {
                step(delta)
                delay(gap)
                if (gap > 16L) gap -= 2L
            }
        }
    }

    fun selectMode(mode: com.hongguotv.nativeapp.ui.data.SleepMode) {
        if (selectedMode.value == mode) return
        stopHold()
        selectedMode.value = mode
        val value = if (mode == com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES) episodesDraft.intValue else minutesDraft.intValue
        onSetSleep(mode, value, state.action)
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
        )
        Column(
            Modifier
                .align(Alignment.Center)
                .width(d(560))
                .clip(RoundedCornerShape(d(22)))
                .background(Color(0xF20B0E14))
                .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(22)))
                // 面板内部点击自己吃掉，不穿透到底层遮罩（否则手动点一下面板就关了）。
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .padding(d(22)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Schedule, null, tint = Rouge.Bright, modifier = Modifier.size(d(20)))
                Spacer(Modifier.width(d(10)))
                Text("定时关闭", style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                CircleAction(Icons.Rounded.Close, "关闭", d(38), onClick = onDismiss)
            }
            Spacer(Modifier.height(d(6)))
            Text("左右键切模式 / 调数值 · 长按加速 · 立即生效", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
            Spacer(Modifier.height(d(16)))

            Text("01  计时方式", style = MaterialTheme.typography.labelSmall, color = Gold.Bright)
            Spacer(Modifier.height(d(8)))
            // 分段 tab：左右键在「分钟 / 集数」间切换，互斥激活。
            val modeInteraction = remember { MutableInteractionSource() }
            val modeFocused by modeInteraction.collectIsFocusedAsState()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(12)))
                    .background(if (modeFocused) Color(0x1FFFFFFF) else Color(0x0AFFFFFF))
                    .border(d(1.2f), if (modeFocused) Rouge.Bright else Color(0x12FFFFFF), RoundedCornerShape(d(12)))
                    .onKeyEvent { event ->
                        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> { selectMode(com.hongguotv.nativeapp.ui.data.SleepMode.MINUTES); true }
                            Key.DirectionRight -> { selectMode(com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES); true }
                            Key.DirectionDown -> { numberRow.tryRequestFocus(); true }
                            Key.DirectionUp -> { closeBtn.tryRequestFocus(); true }
                            else -> false
                        }
                    }
                    .focusRequester(modeTab)
                    .focusable(interactionSource = modeInteraction)
                    .padding(d(4)),
                horizontalArrangement = Arrangement.spacedBy(d(4)),
            ) {
                listOf(com.hongguotv.nativeapp.ui.data.SleepMode.MINUTES to "分钟", com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES to "集数").forEach { (mode, label) ->
                    val on = selectedMode.value == mode
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(d(9)))
                            .background(if (on) Rouge.Bright else Color.Transparent)
                            // 触摸点击也能切模式；不新增焦点节点，遥控器焦点链不变。
                            .pointerInput(mode) { detectTapGestures(onTap = { selectMode(mode) }) }
                            .padding(vertical = d(9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (on) Color.White else Paper.Secondary,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(d(12)))

            // 大号数字：左右键单步，长按加速。
            val numInteraction = remember { MutableInteractionSource() }
            val numFocused by numInteraction.collectIsFocusedAsState()
            val isEpisodes = selectedMode.value == com.hongguotv.nativeapp.ui.data.SleepMode.EPISODES
            val bigValue = if (isEpisodes) episodesDraft.intValue else minutesDraft.intValue
            val unit = if (isEpisodes) "集" else "分钟"
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(14)))
                    .background(if (numFocused) Color(0x1FFFFFFF) else Color(0x0AFFFFFF))
                    .border(d(1.2f), if (numFocused) Rouge.Bright else Color(0x12FFFFFF), RoundedCornerShape(d(14)))
                    .onKeyEvent { event ->
                        when (event.type) {
                            androidx.compose.ui.input.key.KeyEventType.KeyDown -> when (event.key) {
                                Key.DirectionLeft -> { startHold(-1); true }
                                Key.DirectionRight -> { startHold(1); true }
                                Key.DirectionUp -> { stopHold(); modeTab.tryRequestFocus(); true }
                                Key.DirectionDown -> { stopHold(); actionTab.tryRequestFocus(); true }
                                else -> false
                            }
                            androidx.compose.ui.input.key.KeyEventType.KeyUp -> {
                                if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) { stopHold(); true } else false
                            }
                            else -> false
                        }
                    }
                    .focusRequester(numberRow)
                    .focusable(interactionSource = numInteraction),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    "‹",
                    style = MaterialTheme.typography.titleLarge,
                    color = if (numFocused) Rouge.Bright else Paper.Tertiary,
                    modifier = Modifier.pointerInput(Unit) { detectTapGestures(onTap = { stopHold(); step(-1) }) },
                )
                Spacer(Modifier.width(d(20)))
                Text(
                    "$bigValue",
                    style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (numFocused) Color.White else Paper.Primary,
                )
                Spacer(Modifier.width(d(6)))
                Text(unit, style = MaterialTheme.typography.titleMedium, color = Paper.Secondary)
                Spacer(Modifier.width(d(20)))
                Text(
                    "›",
                    style = MaterialTheme.typography.titleLarge,
                    color = if (numFocused) Rouge.Bright else Paper.Tertiary,
                    modifier = Modifier.pointerInput(Unit) { detectTapGestures(onTap = { stopHold(); step(1) }) },
                )
            }
            Spacer(Modifier.height(d(4)))
            Text(
                if (isEpisodes) "每次 1 集 · 范围 1 – 999" else "每次 10 分钟 · 范围 10 – 999",
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Tertiary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(d(16)))

            Text("02  到点后", style = MaterialTheme.typography.labelSmall, color = Gold.Bright)
            Spacer(Modifier.height(d(8)))
            val exit = state.action == com.hongguotv.nativeapp.ui.data.SleepAction.EXIT
            val actInteraction = remember { MutableInteractionSource() }
            val actFocused by actInteraction.collectIsFocusedAsState()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(12)))
                    .background(if (actFocused) Color(0x1FFFFFFF) else Color(0x0AFFFFFF))
                    .border(d(1.2f), if (actFocused) Rouge.Bright else Color(0x12FFFFFF), RoundedCornerShape(d(12)))
                    .onKeyEvent { event ->
                        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> { onSleepAction(com.hongguotv.nativeapp.ui.data.SleepAction.PAUSE); true }
                            Key.DirectionRight -> { onSleepAction(com.hongguotv.nativeapp.ui.data.SleepAction.EXIT); true }
                            Key.DirectionUp -> { numberRow.tryRequestFocus(); true }
                            Key.DirectionDown -> { closeBtn.tryRequestFocus(); true }
                            else -> false
                        }
                    }
                    .focusRequester(actionTab)
                    .focusable(interactionSource = actInteraction)
                    .padding(d(4)),
                horizontalArrangement = Arrangement.spacedBy(d(4)),
            ) {
                listOf(false to "暂停播放", true to "退出应用").forEach { (isExit, label) ->
                    val on = exit == isExit
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(d(9)))
                            .background(if (on) Rouge.Bright else Color.Transparent)
                            // 触摸点击也能切「到点后」动作；不新增焦点节点。
                            .pointerInput(isExit) {
                                detectTapGestures(onTap = {
                                    onSleepAction(if (isExit) com.hongguotv.nativeapp.ui.data.SleepAction.EXIT else com.hongguotv.nativeapp.ui.data.SleepAction.PAUSE)
                                })
                            }
                            .padding(vertical = d(9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (on) Color.White else Paper.Secondary,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(d(18)))

            Row(
                Modifier
                    .fillMaxWidth()
                    .border(d(1f), Color(0x18FFFFFF), RoundedCornerShape(d(12)))
                    .padding(horizontal = d(14), vertical = d(10)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("当前", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
                Spacer(Modifier.width(d(10)))
                Text(
                    if (state.active) state.summaryText else "未设置",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.active) Color(0xFF43A047) else Paper.Secondary,
                )
                Spacer(Modifier.weight(1f))
                Box(Modifier.focusRequester(closeBtn)) {
                    TvButton("关闭定时", { onCancelSleep(); onDismiss() }, tone = ButtonTone.Quiet, enabled = state.active)
                }
            }
        }
    }
    LaunchedEffect(Unit) { modeTab.tryRequestFocus() }
}

private fun stepOpacity(current: Int, delta: Int): Int = (current + delta).coerceIn(25, 100)

private fun stepColor(current: Int, delta: Int): Int = ((current + delta) % 10 + 10) % 10

private fun danmakuColorName(mode: Int): String = when (mode) {
    0 -> "默认"
    1 -> "多彩"
    else -> listOf("白色", "红色", "橙色", "黄色", "绿色", "青色", "蓝色", "紫色")
        .getOrElse(mode - 2) { "默认" }
}

/**
 * 线性、不回撤的平滑进度（60fps 帧循环，只重组进度条自身，不触发整页重组）。
 *
 * 旧实现把「position 锚点 + 墙上时钟外推」在每次 400ms 刷新时硬校正回真实 position：
 * 缓冲期间真实 position 停住、外推却照常往前跑，于是进度条先空跑前冲，下一拍 position
 * 回来又猛地回撤——这就是「第一层进度条缓冲时往前走又回撤」的根因，第二层同理。
 *
 * 现在改为单调显示时钟：
 *  - 只在「播放中且不缓冲」时按真实帧间隔 dt 线性推进，缓冲/暂停立即冻结；
 *  - 显示进度最多领先真实 position 800ms，即便 buffering 标志迟到也不会无限前冲；
 *  - 只有 seek/切集/跨端同步这类大跳变（>2s）或时长变化才重新锚定，
 *    400ms 刷新带来的小幅抖动一律吸收，绝不回跳。
 */
@Composable
private fun rememberSmoothProgress(
    position: Long,
    duration: Long,
    playing: Boolean,
    buffering: Boolean = false,
): Float {
    val latest = rememberUpdatedState(Triple(position, duration, playing && !buffering))
    val shown = remember { mutableFloatStateOf(if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f) }
    LaunchedEffect(Unit) {
        var displayMs = -1L
        var lastDur = 0L
        var lastPos = -1L
        var posStallMs = 0L
        var lastFrameNanos = System.nanoTime()
        while (true) {
            val now = System.nanoTime()
            val dt = ((now - lastFrameNanos) / 1_000_000L).coerceIn(0L, 100L)
            lastFrameNanos = now
            val (pos, dur, advance) = latest.value
            if (dur <= 0L) {
                displayMs = -1L
                lastDur = 0L
                lastPos = -1L
                posStallMs = 0L
                shown.value = 0f
            } else {
                // 首次、时长变化或大幅跳变（seek/切集/跨端同步）才重新锚定真实位置
                if (lastDur != dur || displayMs < 0L || kotlin.math.abs(pos - displayMs) > 2_000L) {
                    displayMs = pos
                    lastDur = dur
                }
                // 心跳正常时（400ms 一拍）posStallMs 不会超过 400ms，显示最多领先 800ms；
                // 心跳偶发漏拍/短时停超时，允许显示再按帧间隔走一小段（最多领先 5s），
                // 避免被冻结的 pos+800ms 钉死成「视频在播、进度条不动」，也不至于空跑到片尾。
                posStallMs = if (pos == lastPos) posStallMs + dt else 0L
                lastPos = pos
                val normalCeiling = (pos + 800L).coerceAtMost(dur)
                val ceiling = if (advance && posStallMs > 1_000L) (pos + 5_000L).coerceAtMost(dur) else normalCeiling
                displayMs = if (advance) (displayMs + dt).coerceAtMost(ceiling)
                else displayMs.coerceAtMost(normalCeiling)
                shown.value = (displayMs.toFloat() / dur).coerceIn(0f, 1f)
            }
            withFrameNanos { }
        }
    }
    return shown.value
}

@Composable
private fun PersistentProgress(
    position: Long,
    duration: Long,
    playing: Boolean,
    buffering: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = rememberSmoothProgress(position, duration, playing, buffering)
    Box(
        modifier
            .fillMaxWidth()
            .height(d(1f))
            .background(Color(0x2EFFFFFF)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress)
                .background(Brush.horizontalGradient(listOf(Rouge.Bright, Rouge.Core))),
        )
    }
}

@Composable
private fun SeekBar(
    position: Long,
    duration: Long,
    playing: Boolean,
    buffering: Boolean,
    showRemaining: Boolean,
    onToggleRemaining: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onInteract: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val progress = rememberSmoothProgress(position, duration, playing, buffering)
    val density = LocalDensity.current
    val barHeightFocused = with(density) { d(6).toPx() }
    val barHeightIdle = with(density) { d(4).toPx() }
    val thumbFocused = with(density) { d(7).toPx() }
    val thumbIdle = with(density) { d(4).toPx() }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(d(26))
                .clip(RoundedCornerShape(99.dp))
                .border(d(1.2f), if (focused) Rouge.Bright.copy(0.7f) else Color.Transparent, RoundedCornerShape(99.dp))
                .clickable(interactionSource = interaction, indication = null) { onInteract() }
                .onKeyEvent { event ->
                    if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            onSeekBy(-10_000)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            onSeekBy(10_000)
                            true
                        }
                        // 遥控器切换「已播 / -剩余」：焦点默认落在进度条上，左右键已被快进占用、
                        // 走不到右侧时间码，所以把切换绑到进度条的确定键。这样连续快进不受影响，
                        // 用户停在进度条上按一次 OK 即可切换时间显示。
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            onToggleRemaining()
                            onInteract()
                            true
                        }
                        else -> false
                    }
                }
                .pointerInput(duration) {
                    detectTapGestures { offset ->
                        if (duration > 0 && size.width > 0) {
                            onSeek((duration * (offset.x / size.width)).toLong())
                        }
                    }
                },
        ) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val barHeight = if (focused) barHeightFocused else barHeightIdle
                val centerY = size.height / 2f
                drawRoundRect(
                    color = Color(0x33FFFFFF),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barHeight / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barHeight / 2f),
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(Rouge.Bright, Rouge.Core)),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barHeight / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width * progress, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barHeight / 2f),
                )
                if (focused || progress > 0f) {
                    drawCircle(
                        color = Color.White,
                        radius = if (focused) thumbFocused else thumbIdle,
                        center = androidx.compose.ui.geometry.Offset((size.width * progress).coerceIn(0f, size.width), centerY),
                    )
                }
            }
        }
        Spacer(Modifier.width(d(12)))
        // 时间码：在「已播 / -剩余」间切换。剩余 = 总长 - 已播，向下取整不为负。
        // 用平滑进度换算时间码，与游标同一时钟；否则游标 60fps 线性走、数字却 400ms 一跳。
        // 触摸/鼠标点这里即可切；遥控器则走进度条的确定键（见上方 onKeyEvent），
        // 因为左右键被快进占用、焦点走不到这里。时间码本身不占焦点链，避免干扰方向键快进。
        val smoothMs = (progress * duration).toLong().coerceIn(0L, duration.coerceAtLeast(0L))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable(interactionSource = null, indication = null, onClick = onToggleRemaining),
        ) {
            Text(
                if (showRemaining) "-${formatSeconds((duration - smoothMs).coerceAtLeast(0L))}" else formatSeconds(smoothMs),
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Pure,
            )
            Spacer(Modifier.width(d(4)))
            // 分隔符与上方「第 X 集 / 共 Y 集」同为 Paper.Secondary，避免用 Disabled 灰到看不清。
            Text("/", style = MaterialTheme.typography.labelSmall, color = Paper.Secondary)
            Spacer(Modifier.width(d(4)))
            Text(formatSeconds(duration), style = MaterialTheme.typography.labelSmall, color = Paper.Secondary)
        }
    }
}

/**
 * 第一层题材标签的剧种/运营词过滤表：与手机端 MobileImmersiveHomeScreen 的 NON_GENRE_WORDS 同一口径。
 * tags 里这些词是剧种（真人剧/漫剧/AI剧）或运营词（爆剧/上新），不是题材，按包含匹配剔除。
 */
private val STARTUP_NON_GENRE_WORDS = setOf(
    "真人剧", "真人短剧", "真人", "真人版", "短剧", "微短剧", "电视剧", "网剧", "剧集",
    "漫剧", "漫画剧", "漫画", "动漫", "动画", "二次元",
    "AI剧", "AI短剧", "AI生成", "AI",
    "推荐", "热播", "新剧", "爆剧", "热搜", "首播", "上新", "全集", "更新至", "热播剧",
)

/** 第一层题材胶囊：照手机端 InfoChip——半透明白底、白字、随屏幕缩放的小胶囊。 */
@Composable
private fun StartupInfoChip(label: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(d(4)))
            .background(Color(0x33FFFFFF))
            .padding(horizontal = d(8), vertical = d(4)),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xE6FFFFFF),
            maxLines = 1,
        )
    }
}

/**
 * 第一层播放进度条：视觉与第二层 SeekBar 完全一致（灰底槽 + Rouge 渐变已播 + 白圆点 + 时间码），
 * 但纯展示、不抢焦点、不响应 seek —— 第一层是导览态，方向键留给切剧/切剧种，确定键进第二层。
 */
@Composable
private fun StartupSeekBar(
    position: Long,
    duration: Long,
    playing: Boolean,
    buffering: Boolean,
) {
    val progress = rememberSmoothProgress(position, duration, playing, buffering)
    val density = LocalDensity.current
    val barHeight = with(density) { d(4).toPx() }
    val thumbRadius = with(density) { d(4).toPx() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(d(26))) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                drawRoundRect(
                    color = Color(0x33FFFFFF),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barHeight / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barHeight / 2f),
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(Rouge.Bright, Rouge.Core)),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barHeight / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width * progress, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barHeight / 2f),
                )
                if (progress > 0f) {
                    drawCircle(
                        color = Color.White,
                        radius = thumbRadius,
                        center = androidx.compose.ui.geometry.Offset(
                            (size.width * progress).coerceIn(0f, size.width), centerY,
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.width(d(12)))
        // 时间码与游标共用平滑时钟，避免数字 400ms 一跳与线性进度错位。
        val smoothMs = (progress * duration).toLong().coerceIn(0L, duration.coerceAtLeast(0L))
        Text(
            "${formatSeconds(smoothMs)} / ${formatSeconds(duration)}",
            style = MaterialTheme.typography.labelSmall,
            color = Paper.Pure,
        )
    }
}

/**
 * 第一层候选导览：固定 9 槽的滑动窗口，用「短横」表达整池的加载状态。
 *
 * 四种槽位：
 *  - 光标：当前剧，金色加宽（22dp × 5dp）；
 *  - 已加载：池里已有的剧，金色半透明短横；
 *  - 加载中：空格中最靠前的 3 个，白色呼吸闪烁 = 后面正在拉下一批；
 *  - 空位：更远的暗格，表示还没开始拉。
 *
 * 窗口位置：起点 = current - 4（让光标尽量居中第 5 格），但不超过 count - 9
 * ——窗口不允许越过已加载内容的右边界。于是：
 *  - 后面还有 ≥4 部已加载 → 光标居中第 5 格；
 *  - 后面不足 4 部（没加载了）→ 光标右移，最多顶到第 9 格；
 *  - 翻页把 count 补齐后窗口自动重新居中，光标「回到第 5 格」。
 *
 * 覆盖的状态：
 *  - 0 部（刚切过去还没拉到）：左侧「加载中」，9 槽全部呼吸闪烁；
 *  - 1/2 / 1/5（池未满）：实心段 + 3 槽加载态 + 暗格；
 *  - 12/12（滑到已加载尽头）：光标顶到第 9 格；
 *  - 12/18（补页完成后）：光标回到第 5 格，后面 4 个。
 */
@Composable
private fun StartupProgressRail(count: Int, current: Int) {
    val slotCount = 9
    // 扫光：一道暖白光带从左向右掠过所有「未加载」的槽。
    // 关键用 Restart + LinearEasing（不是 Reverse 呼吸）：光只朝一个方向走，
    // 相邻槽位自然有先后，看起来是「一道斜光扫过去」，而不是整排一起亮灭。
    val sweep = rememberInfiniteTransition(label = "startupRailSweep")
    val sweepPhase by sweep.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = LinearEasing),
        ),
        label = "startupRailSweepPhase",
    )
    // 光带中心：从左侧外部进入、扫到右侧外部；多留 4 格余量，两端划入划出更完整。
    val beamCenter = sweepPhase * (slotCount + 4f) - 2f
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 固定最小宽度：序号（"1 / 2"、"12 / 18"）与「加载中」宽度不同，
        // 不锁宽会让右边 9 格在切栏目瞬间左右跳动。
        Row(
            Modifier.widthIn(min = d(56)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (count <= 0) {
                // 切到新栏目、首部还没回来：给出明确的加载反馈，而不是整条消失。
                Text(
                    "加载中",
                    style = MaterialTheme.typography.labelSmall,
                    color = Paper.Tertiary,
                    maxLines = 1,
                )
            } else {
                Text(
                    "${current + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Gold.Bright,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    " / $count",
                    style = MaterialTheme.typography.bodySmall,
                    color = Paper.Tertiary,
                )
            }
        }
        Spacer(Modifier.width(d(8)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 空池时窗口无意义，整条参与扫光。
            val start = if (count <= 0) {
                0
            } else {
                (current - slotCount / 2).coerceIn(0, (count - slotCount).coerceAtLeast(0))
            }
            for (slot in 0 until slotCount) {
                val index = start + slot
                val active = count > 0 && index == current
                val loaded = count > 0 && index < count
                // 已加载之后的**全部**槽都参与扫光，不再只给 3 个。
                // 亮度按与光带的距离衰减（平方让光带边缘更利落），形成一道掠过的亮带。
                val beam = if (loaded) {
                    0f
                } else {
                    val distance = kotlin.math.abs(slot - beamCenter)
                    (1f - distance / 2.2f).coerceIn(0f, 1f).let { it * it }
                }
                Box(
                    Modifier
                        .width(if (active) d(22) else d(10))
                        .height(if (active) d(5) else d(4))
                        .clip(RoundedCornerShape(d(3)))
                        .background(
                            when {
                                active -> Gold.Bright
                                loaded -> Gold.Bright.copy(alpha = 0.66f)
                                else -> Color(0xFFFFF4DE).copy(alpha = 0.07f + 0.58f * beam)
                            }
                        ),
                )
                if (slot < slotCount - 1) Spacer(Modifier.width(d(6)))
            }
        }
    }
}

/**
 * 选季签（与详情页 SeasonChip 同一套三态语义）：
 *  - 当前季：红色实底白字；
 *  - 可预约季（reservable）：暖橙底，显示「立即预约 / 取消预约」，点击走预约链路（含未登录分流）；
 *  - 纯待上线季（不可预约）：暖色虚线，不可点；
 *  - 其它可播季：暗底，点击切季。
 * 聚焦统一红色描边 + 微抬，与集格子焦点语言一致。
 */
@Composable
private fun SeasonChip(
    entry: com.hongguotv.core.SeasonEntry,
    isCurrent: Boolean,
    reserved: Boolean,
    onSelect: () -> Unit,
    onReserve: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(d(999))
    val reservable = entry.reservable
    val warm = reservable || entry.upcoming
    val warmBg = Color(0xFFFFB300)
    // 文案三态：可预约季按订阅态切「立即预约/取消预约」，纯待上线标「待上线」，可播季只显示季名。
    val label = when {
        reservable -> entry.label + if (reserved) " · 取消预约" else " · 立即预约"
        entry.upcoming -> entry.label + " · 待上线"
        else -> entry.label
    }
    // 点击：可预约→切换预约；可播且非当前→切季；当前季/纯待上线不响应。
    val canClick = reservable || (!entry.upcoming && !isCurrent)
    Box(
        Modifier
            .offset(y = if (focused) -d(2) else d(0))
            .clip(shape)
            .background(
                when {
                    focused -> Rouge.Core
                    isCurrent -> Rouge.Core
                    reservable -> warmBg.copy(if (reserved) 0.28f else 0.16f)
                    entry.upcoming -> Color(0x12222A)
                    else -> Color(0x14FFFFFF)
                },
                shape,
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    isCurrent -> Rouge.Bright
                    reservable -> warmBg.copy(0.7f)
                    entry.upcoming -> warmBg.copy(0.35f)
                    else -> Color(0x20FFFFFF)
                },
                shape,
            )
            .clickable(interactionSource = interaction, indication = null) {
                if (!canClick) return@clickable
                if (reservable) onReserve() else onSelect()
            }
            .padding(horizontal = d(13), vertical = d(6)),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                focused || isCurrent -> Color.White
                warm -> warmBg
                else -> Paper.Secondary
            },
            fontWeight = if (focused || isCurrent || reservable) FontWeight.ExtraBold else FontWeight.Medium,
        )
    }
}

/**
 * 选集抽屉的剧集格子，三态语义：
 *  - 当前播放：鎏金渐变底 + 金色描边，最醒目；
 *  - 已看：普通底 + 底部红色进度下划线（不整格染色）；
 *  - 未看：普通底。
 * 焦点另算一层：加粗红色描边 + 微抬，覆盖三态，保证红色焦点框在任何状态下都清晰可见。
 */
@Composable
private fun EpisodeButton(
    index: Int,
    active: Boolean,
    onClick: () -> Unit,
    progress: Float = 0f,
    focusRequester: FocusRequester? = null,
    consumeDown: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val corner = d(10)
    Box(
        Modifier
            // 焦点属性放在 clickable 之前（官方推荐顺序）。
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // 最后一排的集：向下键在此消费掉，焦点原地不动。否则网格下方无节点，
            // Compose 默认焦点搜索会跳到别的可聚焦项，再被焦点联动拉回，表现为左右横跳。
            .onKeyEvent { e ->
                consumeDown &&
                    e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    e.key == Key.DirectionDown
            }
            // 铺满自适应列宽：这是「集数框适配面板宽度」的关键，之前缺这句导致按内容宽度收缩。
            .fillMaxWidth()
            .height(d(46))
            .offset(y = if (focused) -d(2) else d(0))
            .clip(RoundedCornerShape(corner))
            // Brush 与 Color 是两个不同的重载，必须在各自分支里调用，不能塞进同一个 when。
            // 焦点态统一用红底（含 active 集），保证红色焦点框不被金色播放态吃掉。
            .then(
                if (focused) {
                    Modifier.background(Rouge.Core.copy(0.42f), RoundedCornerShape(corner))
                } else if (active) {
                    Modifier.background(Brush.linearGradient(listOf(Gold.Core, Gold.Bright)), RoundedCornerShape(corner))
                } else {
                    Modifier.background(Color(0x12FFFFFF), RoundedCornerShape(corner))
                },
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    active -> Gold.Bright
                    else -> Color(0x14FFFFFF)
                },
                RoundedCornerShape(corner),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Text(
            (index + 1).toString(),
            style = MaterialTheme.typography.labelLarge,
            color = when {
                focused -> Color.White
                active -> Color(0xFF0B0E14)
                else -> Paper.Secondary
            },
            fontWeight = if (active || focused) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.align(Alignment.Center),
        )
        // 已看 / 当前播放：底部一条进度下划线。只看过一点（<3%）不画，避免一格小点干扰数字。
        if (progress >= 0.03f) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = d(5), bottom = d(3))
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(d(2))
                    .clip(RoundedCornerShape(d(99)))
                    .background(if (active) Color(0xFF0B0E14) else Rouge.Bright),
            )
        }
    }
}

/** 选集信息卡里的迷你角标（热播 / 榜 No.N / 热度）。 */
@Composable
private fun EpisodeTag(text: String, gold: Boolean) {
    Box(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(if (gold) Gold.Core else Rouge.Core.copy(0.16f))
            .border(d(1f), if (gold) Color.Transparent else Rouge.Core.copy(0.3f), RoundedCornerShape(d(999)))
            .padding(horizontal = d(7), vertical = d(2)),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = if (gold) Color(0xFF0B0E14) else Rouge.Bright,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 选集图例的单枚色点 + 文字。 */
@Composable
private fun EpisodeLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(d(7))
                .clip(RoundedCornerShape(d(2)))
                .background(color),
        )
        Spacer(Modifier.width(d(5)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
    }
}

/** 正在播放栏的短时间码 mm:ss（超过一小时用 h:mm:ss）。 */
private fun formatTimeShort(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@Composable
private fun EpisodeButtonPlaceholder() = Unit

/** 剧卡是否带第一层角标（运营角标/榜单/热度任一非空）。 */
private val Series.hasStartupBadges: Boolean
    get() = badgeInfo.isUsable || rank > 0 || heat.isNotBlank()

/**
 * 解析官方下发的 hex 颜色为 Compose Color。
 * 兼容 #RRGGBB / #AARRGGBB / #RRGGBBAA / 无 # 前缀；非法值返回 null 交给调用方兜底色。
 *
 * 与 Badges.kt 的 parseBadgeColor 保持一致：红果 8 位角标色是 #RRGGBBAA（alpha 在末尾），
 * 统一翻成 #AARRGGBB，否则低 R 通道的色（新剧 #00AE8314）会被读成全透明、框消失。
 */
private fun parseBadgeColor(raw: String): Color? {
    val hex = raw.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 8) return null
    if (hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return runCatching {
        if (hex.length == 6) {
            Color(0xFF000000L or hex.toLong(16))
        } else {
            // 8 位：RRGGBBAA → AARRGGBB
            val argb = hex.substring(6, 8) + hex.substring(0, 6)
            Color(argb.toLong(16))
        }
    }.getOrNull()
}

/**
 * 第一层剧名下方的角标行。
 * - 运营角标（爆剧/上新）：官方 bgColor 渐变 + 官方 textColor（空则白字），无数据时整块隐藏。
 * - 榜单角标（rank>0）：金色描边胶囊「榜 No.N」。
 * - 热度角标（heat 非空）：冷银白描边胶囊，文字截断到 12 字。
 * 三者按是否有值依次排列，间距收紧，缺项不留空档。
 *
 * 热度刻意不用首页那套红金流光（HeatChip）：这一行里爆剧运营角标本身就是
 * 红→紫→金暖色渐变，热度再来一枚红金，两枚并排会糊成一片、分不清哪个是
 * 爆剧哪个是热度。改用中性冷银（淡银底 + 白描边 + 冷白字），既看得出有框，
 * 又和爆剧在色相上彻底错开。
 */
@Composable
private fun StartupBadgeRow(series: Series) {
    val badge = series.badgeInfo
    val chipShape = RoundedCornerShape(d(5))
    val chipTextStyle = MaterialTheme.typography.labelSmall
    // 用 spacedBy 统一角标间距，避免尾部 Spacer 与元信息行的集数间距叠加。
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d(8)),
    ) {
        // 运营角标：用官方 3 色渐变（#FF6868→#FF4C6DF7→#EFB662），文字色为空兜底白色。
        if (badge.isUsable) {
            val colors = badge.bgColors.mapNotNull(::parseBadgeColor)
            val bgBrush = when {
                colors.size >= 2 -> Brush.horizontalGradient(colors)
                colors.size == 1 -> Brush.horizontalGradient(listOf(colors[0], colors[0]))
                else -> null
            }
            val textColor = parseBadgeColor(badge.textColor) ?: Color.White
            Text(
                badge.text.take(8),
                style = chipTextStyle,
                color = textColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .clip(chipShape)
                    .then(if (bgBrush != null) Modifier.background(bgBrush) else Modifier.background(Rouge.Core))
                    .padding(horizontal = d(8), vertical = d(3)),
            )
        }

        // 榜单角标：金色描边，突出「No.1」。
        if (series.rank > 0) {
            Text(
                "榜 No.${series.rank}",
                style = chipTextStyle,
                color = Gold.Bright,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(chipShape)
                    .background(Color(0x1AF7DCA9))
                    .border(d(1), Gold.Core.copy(0.7f), chipShape)
                    .padding(horizontal = d(8), vertical = d(3)),
            )
        }

        // 热度角标：冷银白描边胶囊。不用首页的红金 HeatChip——这一行里爆剧
        // 运营角标已经是红→紫→金暖渐变，热度再上红金会和它撞色糊成一片。
        // 这里用中性冷银：淡银底 + 白描边 + 冷白字，与爆剧色相错开又能看出有框。
        val heat = series.heat.trim()
        if (heat.isNotBlank()) {
            Text(
                heat.take(12),
                style = chipTextStyle,
                color = Color(0xFFE8EDF5),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(chipShape)
                    .background(Color(0x26FFFFFF))
                    .border(d(1), Color(0x8CFFFFFF), chipShape)
                    .padding(horizontal = d(8), vertical = d(3)),
            )
        }
    }
}
