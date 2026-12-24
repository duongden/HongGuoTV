// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.AppUpdate
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.AppUpdateInstaller
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.DeviceForm
import com.hongguotv.nativeapp.DeviceFormDetector
import com.hongguotv.nativeapp.DeviceFormPrefs
import com.hongguotv.nativeapp.DisplayMode
import com.hongguotv.nativeapp.BuildConfig
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.ScriptSetupState
import com.hongguotv.nativeapp.ui.player.FeedHistoryPolicy
import com.hongguotv.nativeapp.ui.player.FeedPlaybackHolder
import com.hongguotv.nativeapp.ui.player.FeedWarmupHolder
import com.hongguotv.nativeapp.ui.player.PlayerSession
import com.hongguotv.nativeapp.ui.data.MergedFile
import com.hongguotv.nativeapp.ui.data.UpdatePhase
import com.hongguotv.nativeapp.ui.data.UpdateUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** 导航栏主体高度的默认值（dp）：两种样式共用，默认 50。 */
private const val DEFAULT_NAV_BAR_HEIGHT_DP = 50

/**
 * 手机端应用根节点：底部四 Tab + 二级页面路由 + 全局登录面板与更新弹窗。
 *
 * 与 TV 端 [com.hongguotv.nativeapp.ui.HongguoApp] 共享同一个 [AppViewModel] 数据层，
 * 但界面与交互完全独立——手机会话是触控优先、竖屏为主、下钻式页面栈；TV 仍是遥控器焦点。
 */
@Composable
fun MobileApp(vm: AppViewModel) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("mobile_ui_prefs", Context.MODE_PRIVATE)
    }
    var themeStyle by remember {
        mutableStateOf(MobileThemeStyle.fromKey(prefs.getString("theme_style", null)))
    }
    var themeMode by remember {
        mutableStateOf(MobileThemeMode.fromKey(prefs.getString("theme_mode", null)))
    }
    var navBarStyle by remember {
        mutableStateOf(MobileNavBarStyle.fromKey(prefs.getString("nav_bar_style", null)))
    }
    var navBarLabelMode by remember {
        mutableStateOf(MobileNavBarLabelMode.fromKey(prefs.getString("nav_bar_label_mode", null)))
    }
    // 导航栏主体高度（dp）：默认 50；点过 +/− 或手动输入后落盘为绝对值，两种样式共用。
    var navBarHeightOverride by remember {
        mutableStateOf(prefs.getInt("nav_bar_height_dp", -1).takeIf { it in 40..80 })
    }
    val navBarHeightDp = navBarHeightOverride ?: DEFAULT_NAV_BAR_HEIGHT_DP
    var displayMode by remember { mutableStateOf(DeviceFormPrefs.readMode(context)) }
    val systemDark = isSystemInDarkTheme()
    // 全局明暗严格跟随外观模式：剧场/我的等页面保持原样，不做任何强制。
    // 只有「沉浸暗场 + 首页 feed」在下方首页分支里单独切成深色（黑色视频需要深色 UI）。
    val dark = resolveMobileDark(themeMode, systemDark)
    val palette = themeStyle.palette(dark)
    val activity = remember(context) { context.findActivity() }
    // 窗口底色跟随当前主题，切换主题或转场时不闪底色。
    LaunchedEffect(palette.canvas) {
        runCatching {
            activity?.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(palette.canvas.toArgb())
            )
        }
    }
    MobileTheme(style = themeStyle, dark = dark) {
        MobileAppContent(
            vm = vm,
            dark = dark,
            themeStyle = themeStyle,
            themeMode = themeMode,
            systemDark = systemDark,
            onSelectStyle = { next ->
                themeStyle = next
                prefs.edit().putString("theme_style", next.key).apply()
            },
            onSelectMode = { next ->
                themeMode = next
                prefs.edit().putString("theme_mode", next.key).apply()
            },
            navBarStyle = navBarStyle,
            navBarHeightDp = navBarHeightDp,
            navBarLabelMode = navBarLabelMode,
            displayMode = displayMode,
            onSelectNavBar = { next ->
                navBarStyle = next
                prefs.edit().putString("nav_bar_style", next.key).apply()
                vm.toast(if (next == MobileNavBarStyle.CLASSIC) "已切换为经典底栏" else "已切换为液态玻璃底栏")
            },
            onAdjustNavBarHeight = { dp ->
                val next = dp.coerceIn(40, 80)
                navBarHeightOverride = next
                prefs.edit().putInt("nav_bar_height_dp", next).apply()
            },
            onSelectNavBarLabelMode = { next ->
                navBarLabelMode = next
                prefs.edit().putString("nav_bar_label_mode", next.key).apply()
            },
            onSelectDisplayMode = { next ->
                DeviceFormPrefs.writeMode(context, next)
                displayMode = next
                val target = DeviceFormDetector.resolveForm(context, next)
                if (target != DeviceForm.PHONE) {
                    // 选择「电视」或在电视设备上选择「自动」：重建 Activity，进入大屏遥控器界面。
                    // 切换界面形态时主动释放手机端首页共享会话，避免它的解码器/声音残留到 TV 界面。
                    FeedPlaybackHolder.release()
                    FeedWarmupHolder.release()
                    activity?.recreate()
                } else {
                    vm.toast(
                        if (next == DisplayMode.AUTO) "已设为自动识别，当前设备使用手机界面"
                        else "已切换为手机界面",
                    )
                }
            },
        )
    }
}

@Composable
private fun MobileAppContent(
    vm: AppViewModel,
    dark: Boolean,
    themeStyle: MobileThemeStyle,
    themeMode: MobileThemeMode,
    systemDark: Boolean,
    onSelectStyle: (MobileThemeStyle) -> Unit,
    onSelectMode: (MobileThemeMode) -> Unit,
    navBarStyle: MobileNavBarStyle,
    navBarHeightDp: Int,
    navBarLabelMode: MobileNavBarLabelMode,
    displayMode: DisplayMode,
    onSelectNavBar: (MobileNavBarStyle) -> Unit,
    onAdjustNavBarHeight: (Int) -> Unit,
    onSelectNavBarLabelMode: (MobileNavBarLabelMode) -> Unit,
    onSelectDisplayMode: (DisplayMode) -> Unit,
) {
    // 导航状态声明提前到系统栏同步之前，作为 key 使用。
    val backStack = remember { mutableStateListOf<MobileRoute>() }
    var route by remember { mutableStateOf<MobileRoute>(MobileRoute.Main) }
    // 全局详情覆盖层：所有来源（各 tab 列表、播放页点剧名、搜索/日历/排行等二级页）的详情
    // 都走这里，盖在当前页之上、不切路由。底层页面全程存活不 dispose，滚动位置/Pager 页码/
    // 筛选状态原样保留，关闭后精确回到打开详情前的位置（"从哪儿来回哪儿去"）。
    // 播放页 session 也借此静默暂停、关闭后续播（不重建播放器、进度不丢）。
    var playerDetailOverlay by remember { mutableStateOf<Series?>(null) }
    val detailOverlayOpen = playerDetailOverlay != null
    var tab by rememberSaveable { mutableStateOf(MobileTab.HOME) }
    // 系统栏图标跟随当前主题明暗。必须用 key 强制随导航/切页重新组合：
    // 播放页写死 lightContent=true（深色视频画面/详情深色海报→白字），若顶层参数
    // (dark,false) 恒定，Compose 会跳过本 composable 重组、SideEffect 不重跑，退出播放
    // 页后残留白字，浅色主题下看不清。key(route) 保证每次切页恢复当前主题栏位。
    // 沉浸暗场首页单独固定深色 UI（黑色视频），即使外观是浅色，状态栏也要白字；
    // 剧场/我的等其它页面仍严格跟随外观模式。切 tab 不改 route，故把 tab 一并纳入 key。
    // 注意：详情覆盖层不切 route，状态栏沿用播放页的白字（配详情页深色海报正合适）。
    val statusLight = dark || (route == MobileRoute.Main && tab == MobileTab.HOME && themeStyle == MobileThemeStyle.IMMERSIVE)
    key(route, tab, themeStyle) {
        ApplySystemBars(lightContent = statusLight, hide = false)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    // 首页视频流历史策略：主题样式页展示/选择，第一层播放器 provider 实时读 vm 状态。
    val feedHistoryPolicy by vm.feedHistoryPolicy.collectAsStateWithLifecycle()
    // 评论弹框目标从 VM 收集：与账号面板同理，切剧/切 tab 重建组合时局部 remember 会脱节。
    val commentSheet by vm.commentSheet.collectAsStateWithLifecycle()
    // 「我的」页当前分区由 VM 持有：读这里即可，写入统一走 vm.setMineSection。
    val mineSection by vm.mineSection.collectAsStateWithLifecycle()
    // 「我的」页左上角「识别」页状态：与 TV 投播共用分享文案解析。
    val identifyState by vm.identify.collectAsStateWithLifecycle()
    // 沉浸首页懒创建共享播放器要读这四个池的首部：在组合层收集，避免在组合中直接读 StateFlow.value。
    val startupCandidates by vm.startupCandidates.collectAsStateWithLifecycle()
    val shortPool by vm.shortPool.collectAsStateWithLifecycle()
    val comicPool by vm.comicPool.collectAsStateWithLifecycle()
    val aiPool by vm.aiPool.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 局域网传送文件的选择器：选中的文件复制到应用缓存目录后交给 LanHub 发送。
    val lanFileLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val copied = runCatching {
            val name = runCatching {
                val cursor = context.contentResolver.query(uri, null, null, null, null)
                cursor?.use {
                    val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && it.moveToFirst()) it.getString(idx) else null
                }
            }.getOrNull()?.ifBlank { null } ?: "lan-file-${System.currentTimeMillis()}"
            val dir = java.io.File(context.cacheDir, "lan-outgoing").also { it.mkdirs() }
            val target = java.io.File(dir, name.replace('/', '_').replace('\\', '_'))
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            target.takeIf { it.isFile && it.length() > 0L }
        }.getOrNull()
        if (copied != null) vm.lan.sendFile(copied) else vm.toast("文件读取失败")
    }

    // ── 暗场 feed 共享播放器（TV 端单播放器同构）────────────────────────────
    // 唯一实例由本层跨 route 持有：feed 停住页用它放映，进播放页时同一个实例交接过去，
    // 全程只有一个 ExoPlayer，零重新缓冲。仅 IMMERSIVE 主题启用，其它主题保持原轻量试看。
    // 共享会话由进程级 FeedPlaybackHolder 持有：组合重建/路由切换都不释放，
    // 避免「返回首页后会话刚建好就被 release，首页退化成自建试看、进全屏又另起一个」。
    val sharedPlayer = FeedPlaybackHolder.session
    val hostActivity = remember(context) { context.findActivity() }
    // 局域网「传送文件」收到 APK：自动申请「安装未知应用」权限并拉起系统安装器。
    LaunchedEffect(Unit) {
        vm.incomingApk.collect { path ->
            val activity = hostActivity ?: return@collect
            vm.consumeIncomingApk()
            runCatching { AppUpdateInstaller.installApk(activity, java.io.File(path)) }
                .onSuccess { launched ->
                    if (!launched) vm.toast("已打开安装权限页，允许后返回将自动继续安装")
                }
                .onFailure { vm.toast(it.message ?: "无法启动安装，请在文件管理中打开安装包") }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // 仅在 Activity 真正结束时释放；配置重建/组合重组保留同一个会话。
            if (hostActivity?.isFinishing == true) {
                FeedPlaybackHolder.release()
                FeedWarmupHolder.release()
            }
            vm.setActivePlayer(null)
        }
    }
    // 离开沉浸主题（切到暖色/卡片）才释放共享会话，避免后台残留解码器与声音。
    LaunchedEffect(themeStyle) {
        if (themeStyle != MobileThemeStyle.IMMERSIVE) {
            FeedPlaybackHolder.release()
            FeedWarmupHolder.release()
        }
    }
    // 局域网：非播放页（首页沉浸 feed）时把共享播放器登记为活跃会话，任意场景都能视频流转/同步进度。
    // 第二层播放页由 MobilePlayerScreen 自己登记，这里不插手，避免两层互相覆盖；
    // 已释放的共享会话也不登记，防止 activePlayer 指向死会话导致误报「手机未播放」。
    LaunchedEffect(sharedPlayer, route) {
        if (route !is MobileRoute.Player) {
            sharedPlayer?.takeIf { !it.isReleased }?.let { vm.setActivePlayer(it) }
        }
    }
    // 离开首页路由时释放预热槽：第二层播放页会自己开主解码器，
    // 若首页预热槽仍占着 1~2 路 codec，会直接挤掉正在播的画面。
    LaunchedEffect(route) {
        if (route != MobileRoute.Main) FeedWarmupHolder.releaseAll()
    }
    // 停住页切剧：由 feed 的 LaunchedEffect 驱动（series.episodes 自带，零 detail 请求）。
    fun activateFeedSeries(session: PlayerSession, series: Series) {
        // 切到底栏其它 tab（剧场/我的/发现）的那一帧，feed 正在 dispose，其切剧 effect
        // 可能晚于暂停 effect 再跑一次。关键：switchSeries 内部的 prepare 会异步 attach 并
        // playWhenReady=true 起播，光挡外层 play() 没用——「切一下一声」就是这里漏出来的。
        // 只有仍在首页沉浸 feed 时才允许切剧；离开后连 switchSeries 一起跳过，从根上断掉异步起播。
        // route/tab/themeStyle 都是实时 state，dispose 中的旧回调读到的也是最新值，守卫有效。
        val inFeed = route == MobileRoute.Main && tab == MobileTab.HOME &&
            themeStyle == MobileThemeStyle.IMMERSIVE
        if (!inFeed) return
        if (session.series.id != series.id && series.episodes.isNotEmpty()) {
            session.switchSeries(series, series.episodes)
            session.play()
        }
    }

    // 前后台切换时驱动云同步轮询；同时接管共享播放器的前后台。
    // 播放页 route 有自己的 ON_STOP（含画中画判断），这里跳过避免双重干预；
    // feed 页的 preview 生命周期钩子在共享模式下会直接 return，必须靠这里暂停 session。
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        vm.onAppForeground()
        // 只有停在首页沉浸视频流时才允许回前台续播；在「连接电视」等二级页
        // 即便发生 ON_START（权限弹窗/系统分享返回），也不能让共享播放器在后台出声。
        if (route == MobileRoute.Main && tab == MobileTab.HOME &&
            themeStyle == MobileThemeStyle.IMMERSIVE
        ) sharedPlayer?.onAppForeground()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        vm.onAppBackground()
        if (route !is MobileRoute.Player) sharedPlayer?.onAppBackground()
    }

    // 云同步轮询开关跟随「当前页是否展示云端数据」（与 TV 端 HongguoApp 同口径）：
    // 首页（接着看）与「我的」（历史/收藏/预约镜像）才需要；剧场、搜索、播放等页一律停掉，
    // 避免在没人看的地方空跑 JS runtime。首页的「进来就拉」交给 setHomeVisible 的延迟任务
    // （让首屏推荐先占运行时），这里传 deferSync 避免同一刻重复发一轮；「我的」页进来就拉。
    LaunchedEffect(tab, route) {
        vm.setCloudSyncVisible(
            route == MobileRoute.Main && (tab == MobileTab.HOME || tab == MobileTab.MINE),
            deferSync = tab == MobileTab.HOME,
        )
    }

    // 播放页可见性由路由驱动：播放期间自动轮询/按需同步/回前台补拉全部跳过，
    // 避免起 JS runtime 抢取流闸门拖慢起播/换集；退出播放页立即补一轮，
    // 把播放期间云端的变化拉回来。独立 effect，不能并入下方 sharedPlayer 的 effect——
    // 那个有 `sharedPlayer ?: return`，从详情/搜索另起的播放器会被漏掉。
    LaunchedEffect(route) {
        vm.setPlayerVisible(route is MobileRoute.Player)
    }

    // 进入全屏时若没有把共享会话交接出去（例如点击的是另一部剧/详情覆盖层另起了会话），
    // 必须先无条件停掉首页共享会话：否则它在后台继续出声，与全屏新会话叠成两路声音。
    LaunchedEffect(route) {
        val current = route
        if (current !is MobileRoute.Player) return@LaunchedEffect
        val s = sharedPlayer ?: return@LaunchedEffect
        if (s.isReleased) return@LaunchedEffect
        val targetEp = current.episodes.getOrNull(current.episodeIndex)
        val handedOff = s.series.id == current.series.id &&
            (targetEp.isNullOrBlank() || s.currentEpisodeId == targetEp)
        if (!handedOff) s.pauseAndSave()
    }

    // 首页视频流历史策略中的「进入全屏观看」：sharedPlayer 被交接给第二层全屏播放页时，
    // 标记它已离开视频流；返回第一层再置回。只有 FULLSCREEN 策略关心此标志，其余策略不受影响。
    // 进入/退出全屏的这一刻各落一次盘：
    //  - 进入：点开全屏即算观看（FULLSCREEN 策略要求，即使马上退出也要记入历史）；
    //  - 退出：趁 inVideoFlow 仍为 false 按点播口径保存全屏期间进度，再恢复视频流态。
    // 仅在「这部共享会话确实交给了全屏页」时处理，从详情/搜索另起的播放器不碰它。
    LaunchedEffect(route) {
        val current = route
        val s = sharedPlayer ?: return@LaunchedEffect
        if (s.isReleased) return@LaunchedEffect
        if (current is MobileRoute.Player) {
            if (s.series.id != current.series.id) return@LaunchedEffect
            s.inVideoFlow = false
            s.saveFullscreenView(report = false)
        } else {
            if (!s.inVideoFlow) {
                s.saveFullscreenView()
                vm.syncWatchHistoryDeferred()
            }
            s.inVideoFlow = true
        }
    }

    // 详情覆盖层：进详情自动暂停、返回自动恢复同一部剧，绝不切剧。
    // 对齐 TV 端「进详情静默暂停、返回原样续播」。第一层(feed)与第二层(播放页)详情
    // 共用同一个 playerDetailOverlay，但播放器归属不同：
    //  - 第一层(feed)：播放器是顶层 sharedPlayer，这里负责暂停/恢复；
    //  - 第二层(Player)：播放页有自己的 detailOverlayOpen effect 管它自己的 session
    //    （含 handoff 的 sharedPlayer），顶层不插手，否则会在「详情里点立即播放切到
    //    新 route」的同一帧把 sharedPlayer 在后台误唤醒出声。
    // 因此这里只处理非 Player route（即第一层 feed 覆盖层），两层行为一致且不串扰。
    LaunchedEffect(detailOverlayOpen) {
        if (route is MobileRoute.Player) return@LaunchedEffect
        val s = sharedPlayer ?: return@LaunchedEffect
        if (s.isReleased) return@LaunchedEffect
        // 关闭详情恢复播放的前提：仍在首页沉浸 feed。快速切 tab 若触发本 effect 重放
        // （detailOverlayOpen=false），无条件 play() 会漏出「切一下一声」。不在 feed 就只暂停。
        val inFeed = route == MobileRoute.Main && tab == MobileTab.HOME &&
            themeStyle == MobileThemeStyle.IMMERSIVE
        if (detailOverlayOpen || !inFeed) s.pauseAndSave() else s.play()
    }

    // 弹层/瞬态 UI state 必须声明在两个 early-return（bootstrap/splash）之前：
    // 若放在 early-return 之后，点击那一刻只要有一次重组走了启动页分支，这些 remember
    // 就被移出组合树并销毁，条件恢复后重建为初始值 → 置位丢失、面板永远打不开。
    // 真机埋点证实：账号连点 12 次无重组、评论置位后 8ms 被重置回 null，均是此因。
    // 「我的」页当前分区状态已提升到 VM（vm.mineSection）：真机日志证实局部 remember
    // 写进去后被组合重建重置回 HISTORY，每次点分区都是「HISTORY -> X」、页面永远不切。
    // 放到 VM 单例后，写与读同源且跨组合重建保留，返回「我的」页也能精确回到原分区。
    // 账号面板（vm.state.accountSheetOpen）与评论弹框（vm.commentSheet）均已提升到 VM，
    // 只在组合层收集；此处仅保留真正属于本页瞬态的 resumingId。
    var resumingId by remember { mutableStateOf<String?>(null) }

    // 首次启动、本地没有任何可用脚本：先下载数据接口再进主界面。
    // 除此之外不再设任何整页启动门：冷启动直接渲染主框架（与 TV 端一致），
    // 窗口底色已按主题预设，本地库异步就绪后各页自行填充，彻底没有「图标之后一瞬」的过渡页。
    if (state.scriptSetup.active) {
        MobileBootstrapScreen(state = state.scriptSetup, onRetry = vm::retryScriptBootstrap)
        return
    }

    fun navigate(to: MobileRoute) {
        if (route == to) return
        backStack.add(route)
        route = to
    }

    fun goBack() {
        route = if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) else MobileRoute.Main
    }

    // 局域网视频流转 / 回家续播：一次性开播请求，消费后立即清空。
    LaunchedEffect(state.lanOpen) {
        val open = state.lanOpen ?: return@LaunchedEffect
        vm.consumeLanOpen()
        // 同剧同集已在播放页时直接复用会话 seek+play；否则按 nonce 重建会话按新进度起播。
        if (!vm.applyHandoffToActivePlayer(open.series.id, open.episodeIndex, open.positionMs)) {
            navigate(
                MobileRoute.Player(
                    open.series, open.episodes, open.episodeIndex, open.positionMs,
                    handoffNonce = open.nonce,
                ),
            )
        }
    }
    fun selectTab(next: MobileTab) {
        tab = next
        backStack.clear()
        route = MobileRoute.Main
    }

    fun openLibrary(section: LibrarySection) {
        vm.setMineSection(section)
        tab = MobileTab.MINE
        backStack.clear()
        route = MobileRoute.Main
    }

    /**
     * 打开详情页：统一走 [playerDetailOverlay] 覆盖层，不切路由。
     *
     * 之前用 navigate(MobileRoute.Detail) 切路由，会让 when(route) 里当前的页面子树整棵
     * dispose —— 首页/剧场/发现/我的以及搜索、日历等二级页的内部 remember（LazyGrid 滚动
     * 位置、Pager 页码、筛选状态）全部丢失，返回重建后便"回顶端 / 位置不对 / 回错分区"。
     * 覆盖层下底层页面全程存活，关闭后精确回到打开详情前的位置；播放页 session 也借此
     * 静默暂停、关闭后续播，不重建播放器。
     */
    fun openDetail(series: Series) {
        if (playerDetailOverlay?.id == series.id) return
        playerDetailOverlay = series
    }

    fun openSearch() {
        vm.openSearch()
        navigate(MobileRoute.Search)
    }

    fun resumeSeries(series: Series, previewPositionMs: Long = 0L) {
        if (resumingId != null) return
        // 暗场 feed 短路：共享 session 已在后台播着这部剧（series 自带 episodes），
        // 直接交接同一个实例进播放页——不重新拉详情、不重建播放器、不重新缓冲。
        val feedSession = FeedPlaybackHolder.session ?: sharedPlayer
        if (feedSession != null && !feedSession.isReleased) {
            // 日志实证：首页显示的剧与共享会话不一致（返回首页时切剧未生效/会话被重建）时，
            // 旧逻辑会另起一个全屏 PlayerSession，而首页共享会话还在响 → 两路声音 + 正在解析。
            // 同一会话内直接 switchSeries 到目标剧再交接，全程只有一路播放器、零重新解析。
            if (feedSession.series.id != series.id && series.episodes.isNotEmpty()) {
                feedSession.switchSeries(series, series.episodes)
            }
            if (feedSession.series.id == series.id && feedSession.episodes.isNotEmpty()) {
                val s = feedSession
                val current = runCatching { s.player?.currentPosition ?: s.position }.getOrDefault(s.position)
                val targetPos = if (s.index == 0) previewPositionMs else 0L
                // 位置一致就不要再 seek：无意义的 seek 会把播放器打进 BUFFERING，
                // 进全屏瞬间闪过「正在解析第 N 集」，其实同一会话本来已有画面。
                if (targetPos > 0L && kotlin.math.abs(targetPos - current) > 800L) {
                    s.seekTo(targetPos)
                }
                s.play()
                navigate(MobileRoute.Player(s.series, s.episodes, s.index, targetPos))
                return
            }
            // 没拿到集数（极少见）：先停掉共享会话再走详情兜底，避免两路声音。
            feedSession.pauseAndSave()
        }
        resumingId = series.id
        scope.launch {
            val detail = vm.playbackDetail(series)
            resumingId = null
            if (detail != null && detail.episodes.isNotEmpty()) {
                if (previewPositionMs > 1500L) {
                    // 暗场试看接续：试看的是第 1 集，直接从当前看到的位置接着播。
                    navigate(MobileRoute.Player(detail.series, detail.episodes, 0, previewPositionMs))
                } else {
                    val (index, position) = vm.resumePoint(series.id, detail.episodes.size)
                    // 只有确实存在上次观看进度才提示；全新剧静默从第 1 集起播。
                    if (index > 0 || position > 0L) vm.toast("正在打开上次进度…")
                    navigate(MobileRoute.Player(detail.series, detail.episodes, index, position))
                }
            } else {
                vm.toast("暂时无法获取剧集，已打开详情页")
                openDetail(series)
            }
        }
    }

    // 缓存页单集播放：优先命中本地缓存文件（PlayerSession 会按 seriesId+videoId 走离线），
    // 剧集列表仍拉 detail 以便播放器能连续切集；未联网时退化为仅含该集的最小列表。
    fun playCached(seriesId: String, videoId: String, episodeIndex: Int) {
        scope.launch {
            val cachedItems = vm.downloadManager.items.value.filter { it.seriesId == seriesId }
            val cached = cachedItems.firstOrNull { it.videoId == videoId }
            if (cached == null) {
                vm.toast("缓存记录已失效")
                return@launch
            }
            val seed = com.hongguotv.core.Series(
                id = cached.seriesId, title = cached.seriesTitle, cover = cached.cover,
                // 离线兜底列表：该剧所有已缓存集，按集序排列。
                episodes = cachedItems
                    .filter { it.state == com.hongguotv.nativeapp.ui.data.DownloadState.COMPLETED }
                    .sortedBy { it.episodeIndex }
                    .map { it.videoId },
            )
            val detail = vm.playbackDetail(seed)
            val episodes = if (detail != null && detail.episodes.isNotEmpty()) detail.episodes else seed.episodes
            if (episodes.isEmpty()) {
                vm.toast("缓存文件暂不可用")
                return@launch
            }
            val index = episodes.indexOf(videoId).let { if (it >= 0) it else episodeIndex.coerceIn(0, episodes.lastIndex) }
            navigate(MobileRoute.Player(seed, episodes, index, 0L))
        }
    }

    // 已合并入口：按「完整剧集列表 + 集号下标」拉起播放页，PlayerSession 会把每集映射到
    // 合并文件内对应切片；离线缺少的集用占位 ID 保持集号对齐，联网时优先用详情接口补全。
    fun playMerged(seriesId: String, merged: MergedFile) {
        scope.launch {
            val manager = vm.downloadManager
            if (manager.mergeStates.value.containsKey(seriesId)) {
                vm.toast("正在合并中，完成后再播放合并文件")
                return@launch
            }
            if (!manager.isMergedReadable(merged)) {
                manager.dropMerged(merged)
                vm.toast("合并文件已不存在，已移除失效记录")
                return@launch
            }
            val items = manager.items.value.filter { it.seriesId == seriesId }
            val products = manager.merges.value.filter { it.seriesId == seriesId }
            val mergedHasMeta = merged.episodeIndexes.indices.any { i ->
                !merged.episodeVideoIds.getOrNull(i).isNullOrBlank() &&
                    (merged.episodeStartUs.getOrNull(i) ?: -1L) >= 0L &&
                    (merged.episodeEndUs.getOrNull(i) ?: -1L) > (merged.episodeStartUs.getOrNull(i) ?: -1L)
            }
            if (!mergedHasMeta && items.none { it.state == com.hongguotv.nativeapp.ui.data.DownloadState.COMPLETED }) {
                vm.toast("该合并文件由旧版本生成，缺少分段信息，请重新缓存后再合并")
                return@launch
            }
            val known = HashMap<Int, String>()
            products.sortedBy { it.createdAt }.forEach { p ->
                p.episodeIndexes.forEachIndexed { i, episodeIndex ->
                    val vid = p.episodeVideoIds.getOrNull(i)
                    if (!vid.isNullOrBlank()) known[episodeIndex] = vid
                }
            }
            items.filter { it.state == com.hongguotv.nativeapp.ui.data.DownloadState.COMPLETED }
                .sortedBy { it.createdAt }
                .forEach { known[it.episodeIndex] = it.videoId }
            val total = maxOf(
                items.maxOfOrNull { it.episodeCount } ?: 0,
                products.maxOfOrNull { it.seriesEpisodeCount } ?: 0,
                merged.seriesEpisodeCount,
                (known.keys.maxOrNull() ?: -1) + 1,
            )
            if (total <= 0) {
                vm.toast("合并文件缺少剧集信息，请重新合并")
                return@launch
            }
            val title = merged.seriesTitle.ifBlank {
                items.firstOrNull()?.seriesTitle.orEmpty()
            }.ifBlank { "未命名剧集" }
            val cover = merged.seriesCover.ifBlank {
                items.firstOrNull()?.cover.orEmpty()
            }
            val missingPrefix = com.hongguotv.nativeapp.ui.data.OFFLINE_MISSING_PREFIX
            val fallbackEpisodes = (0 until total).map { idx ->
                known[idx] ?: "$missingPrefix$idx"
            }
            val seed = com.hongguotv.core.Series(
                id = seriesId, title = title, cover = cover, episodes = fallbackEpisodes,
            )
            val detail = vm.playbackDetail(seed)
            val onlineEpisodes = detail?.episodes
            val episodes = if (!onlineEpisodes.isNullOrEmpty() &&
                merged.episodeIndexes.all { it in onlineEpisodes.indices }
            ) onlineEpisodes else fallbackEpisodes
            val firstIndex = merged.episodeIndexes.minOrNull()
            if (firstIndex == null || firstIndex !in episodes.indices) {
                vm.toast("合并文件暂不可用")
                return@launch
            }
            val playable = { idx: Int ->
                idx in episodes.indices && !episodes[idx].startsWith(missingPrefix)
            }
            val (resumeIdx, resumePos) = vm.resumePoint(seriesId, episodes.size)
            val startIdx = if (resumeIdx in merged.episodeIndexes && playable(resumeIdx)) resumeIdx else firstIndex
            val startPos = if (startIdx == resumeIdx) resumePos else 0L
            navigate(MobileRoute.Player(seed.copy(episodes = episodes), episodes, startIdx, startPos))
        }
    }

    // 首页可见性：进入首页时按需加载 / 刷新，离开时释放延迟刷新任务。
    val homeVisible = route == MobileRoute.Main && tab == MobileTab.HOME
    LaunchedEffect(state.booted, homeVisible) {
        vm.setHomeVisible(state.booted && homeVisible)
    }

    // 暗场共享播放器的「离开即停」：feed 页没有自己的 ON_STOP 钩子（播放页有），
    // 切到底栏其它 tab（剧场/我的/发现）或离开首页进入二级页时，共享 session 仍顶层持有，
    // 若不主动暂停会一直在后台解码出声——这就是「切到剧场还在后台播」的根因。
    // 只针对 IMMERSIVE 主题的共享实例；播放页 route 自身用 session 生命周期管理，不在此干预。
    // 这里用 pause() 无条件停（应用内切 tab 不算退后台）；真正息屏退后台走上方 Lifecycle
    // ON_STOP → onAppBackground()，那才尊重「后台听剧」设置。两者口径不同，勿混用。
    val immersiveFeedVisible =
        route == MobileRoute.Main && tab == MobileTab.HOME && themeStyle == MobileThemeStyle.IMMERSIVE
    // 记录离开 feed 前是否在播：回首页时只恢复「本来就在播」的会话，不覆盖用户主动暂停。
    var wasPlayingOnLeave by remember { mutableStateOf(false) }
    LaunchedEffect(immersiveFeedVisible, route) {
        val s = sharedPlayer
        if (s == null || s.isReleased) return@LaunchedEffect
        if (!immersiveFeedVisible && route !is MobileRoute.Player) {
            // 应用内离开 feed（切到剧场/我的/发现等底栏 tab、进二级页）：无条件立即停。
            // onAppBackground 会尊重「后台听剧」设置而继续出声，那只该用于真正息屏退后台
            // （由上方 Lifecycle ON_STOP 处理），不该让应用内切 tab 还在后台播上一部。
            // 必须 pauseAndSave：只 pause 不落盘会让刚才在视频流里看的记录直接丢失
            // （「全部 / 播放满 N 秒」等策略在切去「我的」看历史时永远查不到）。
            wasPlayingOnLeave = s.playing
            s.pauseAndSave()
        } else if (immersiveFeedVisible && wasPlayingOnLeave && !detailOverlayOpen) {
            // 从「连接电视」等二级页返回首页 feed：显式恢复播放并清掉 pauseAfterAsyncReady。
            // 之前只靠 MobileImmersiveHomeScreen 的 settledPage effect 里一句 if(!s.playing) s.play()
            // 兜底，那条路径前面有 pagerScrolling / items.getOrNull 等多个 early-return，返回瞬间
            // 若正好命中就会停在暂停态，画面层重新 attach 后定格、或再被兜底按回去，声音/画面错乱。
            // 这里只针对「回首页且无详情覆盖层 + 离页前在播」，尊重用户主动暂停，也不与详情打架。
            wasPlayingOnLeave = false
            s.play()
        }
    }

    // 启动后静默检查一次更新：仅发现新版才弹窗，不在播放页打扰。
    LaunchedEffect(state.booted, route) {
        if (!state.booted || route != MobileRoute.Main) return@LaunchedEffect
        delay(6_000)
        vm.autoCheckUpdates()
    }

    // 任何需要登录的操作触发 loginRequired 时，自动拉起账号面板。
    // 置位已在 VM.requireLogin 内完成（accountSheetOpen=true），这里只做状态观测埋点。
    LaunchedEffect(state.loginRequired) {
        if (state.loginRequired > 0) {
            PlaybackDiagnostics.event(
                "ACCOUNT_UI",
                "loginRequired 触发=${state.loginRequired} accountSheetOpen=${state.accountSheetOpen}",
            )
        }
    }
    // 定位「登录后我的页点不动」：登录完成那一刻记录面板是否残留。正常应为
    // signedIn=true 且 accountSheetOpen=false（finishLogin 已关面板）；若仍为 true，
    // 就是 MobileSheet 全屏遮罩吞点击的直接证据。
    LaunchedEffect(state.account.signedIn, state.accountSheetOpen) {
        PlaybackDiagnostics.event(
            "ACCOUNT_UI",
            "状态观测 signedIn=${state.account.signedIn} accountSheetOpen=${state.accountSheetOpen} tab=$tab route=$route",
        )
    }

    // 系统返回分层（由深到浅，弹层/覆盖层各自的 BackHandler 后注册、优先级更高）：
    //   弹层/详情覆盖层 → 二级路由回退 → 非首页 tab 回首页 → 首页双击退出。
    // 首页必须常驻一层 BackHandler：否则停在首页时所有处理器都 disabled，系统返回会落到
    // Activity 默认行为直接退出 app，表现为「有时页面返回、有时突然退出」。
    var lastHomeBackAt by remember { mutableStateOf(0L) }
    LaunchedEffect(route, tab) { lastHomeBackAt = 0L }
    BackHandler(enabled = route == MobileRoute.Main && tab == MobileTab.HOME && !detailOverlayOpen) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastHomeBackAt < 2_000L) {
            context.findActivity()?.finish()
        } else {
            lastHomeBackAt = now
            vm.toast("再按一次退出应用")
        }
    }
    // 二级页面的系统返回：交给页面栈回退（播放页与底部面板各有自己的更内层返回处理）。
    // 播放页详情覆盖层打开时让位给覆盖层自己的 BackHandler（关闭覆盖层、原样续播）。
    BackHandler(enabled = route != MobileRoute.Main && !detailOverlayOpen) { goBack() }
    // 详情覆盖层打开时同样让位：从非首页 tab（剧场/发现/我的）进详情时 route 仍是 Main、
    // tab != HOME，若不排除 detailOverlayOpen，本处理器会与覆盖层自己的返回处理器同时 enabled，
    // 返回可能被这里抢先消费成"跳回首页 tab"而非"关详情回到原分区"。
    BackHandler(enabled = route == MobileRoute.Main && tab != MobileTab.HOME && !detailOverlayOpen) { tab = MobileTab.HOME }

    val backdrop = rememberMobileBackdrop()
    // 主 tab 底栏悬浮绘制在页面内容之上；页面内的 Sheet（剧场筛选、清空确认等）贴底时
    // 需据此把底部按钮抬到它上方。随「导航栏高度」设置联动：
    // 经典通栏 = 主体高 + 0.7dp 分割线 ≈ +1dp；液态玻璃胶囊 = 主体高 + 10dp 底间距。
    val mainBottomInset = (navBarHeightDp + when (navBarStyle) {
        MobileNavBarStyle.CLASSIC -> 1
        MobileNavBarStyle.GLASS -> 10
    }).dp
    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        // 只对主框架页面内容层提供 inset：二级页与全局弹窗（账号/评论/演员）在 Provider 之外，
        // 它们本就绘制在底栏之上，无需避让。
        CompositionLocalProvider(
            LocalMobileBottomInset provides if (route == MobileRoute.Main) mainBottomInset else 0.dp,
        ) {
        // 页面内容层：录制一份给底栏用，液态玻璃胶囊从里面截取它下方滚过的页面画面。
        Box(Modifier.fillMaxSize().mobileBackdropSource(backdrop)) {
        when (val current = route) {
            MobileRoute.Main -> {
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        MobileTab.HOME -> when (themeStyle) {
                            MobileThemeStyle.WARM -> MobileHomeScreen(
                                state = state,
                                vm = vm,
                                onDetail = { openDetail(it) },
                                onResume = { resumeSeries(it) },
                                onSearch = { openSearch() },
                                onOpenLibrary = { openLibrary(it) },
                            )
                            MobileThemeStyle.IMMERSIVE -> {
                                // 懒创建共享播放器：首部有 episodes 的剧作为初始源（startupMode 放映 + 单 view）。
                                // 会话存进程级 holder，getOrCreate 幂等，不会因组合重建反复建/释放。
                                val liveShared = FeedPlaybackHolder.session
                                if (liveShared == null || liveShared.isReleased) {
                                    val seed = startupCandidates.firstOrNull { it.episodes.isNotEmpty() }
                                        ?: shortPool.firstOrNull { it.episodes.isNotEmpty() }
                                        ?: comicPool.firstOrNull { it.episodes.isNotEmpty() }
                                        ?: aiPool.firstOrNull { it.episodes.isNotEmpty() }
                                    if (seed != null) {
                                        FeedPlaybackHolder.getOrCreate {
                                            PlayerSession(
                                                context = context.applicationContext,
                                                repository = vm.repository,
                                                library = vm.library,
                                                extras = vm.extras,
                                                onProgressReport = vm::reportPlaybackProgress,
                                                loadCommentFocus = { sid, vid -> vm.loadCommentFocusItems(sid, vid) },
                                                initialSeries = seed,
                                                initialEpisodes = seed.episodes,
                                                initialIndex = 0,
                                                initialPositionMs = 0L,
                                                startupMode = true,
                                                singleViewMode = true,
                                                // 首页视频流历史策略：实时读 VM 状态，用户改设置立即生效；
                                                // TV 端自建 session 不传此参数 → LEGACY 原行为不变。
                                                feedHistoryPolicyProvider = { vm.feedHistoryPolicy.value },
                                                // 暗场 feed 不叠加剧内批预热（startupMode && singleViewMode），
                                                // 切剧地址由 warmImmersiveNeighbors 负责，避免抢 JS 闸门。
                                                onEpisodeReady = vm::warmUpcomingEpisodes,
                                            ).also { it.play() }
                                        }
                                    }
                                }
                                val feedSessionForUi = FeedPlaybackHolder.session
                                // 暗场 feed 是铺满全屏（含状态栏后）的黑色视频，UI 固定走深色板，
                                // 与外观模式解耦，避免出现「上黑下白」割裂。只包裹首页子树，
                                // 剧场/我的等其它页面仍严格跟随外观模式，不受影响。
                                MobileTheme(style = MobileThemeStyle.IMMERSIVE, dark = true) {
                                MobileImmersiveHomeScreen(
                                    state = state,
                                    vm = vm,
                                    navBarStyle = navBarStyle,
                                    // 对齐第二层：第一层点剧名/详情也走覆盖层，不切路由。
                                    // 切路由会 dispose 首页 → Pager 页码丢失、共享播放器经历
                                    // 离开/重入竞态，才出现「第一次/第二次返回剧不一样」。
                                    // 覆盖层下首页与 sharedPlayer 全程存活，剧与页码都不变。
                                    onDetail = { playerDetailOverlay = it },
                                    onResume = { series, positionMs -> resumeSeries(series, positionMs) },
                                    onSearch = { openSearch() },
                                    onOpenComments = { t ->
                                        PlaybackDiagnostics.event(
                                            "COMMENT_UI",
                                            "根层onOpenComments回调 series=${t.series.id} ep=${t.episodeId}",
                                        )
                                        // 置位写入 VM 单例，与根层收集同源，切剧/切 tab 重建也不脱节。
                                        vm.openCommentSheet(t)
                                    },
                                    sharedSession = feedSessionForUi,
                                    onActivateSession = { s, series -> activateFeedSeries(s, series) },
                                )
                                }
                            }
                            MobileThemeStyle.CARDS -> MobileCardsHomeScreen(
                                state = state,
                                vm = vm,
                                onDetail = { openDetail(it) },
                                onResume = { resumeSeries(it) },
                                onSearch = { openSearch() },
                            )
                        }
                        MobileTab.DISCOVER -> MobileDiscoverScreen(
                            state = state,
                            vm = vm,
                            onDetail = { openDetail(it) },
                            onSearch = { openSearch() },
                            onOpenRank = { navigate(MobileRoute.Rank) },
                            onOpenFilter = { navigate(MobileRoute.TheaterFilter) },
                            onOpenNewDrama = { navigate(MobileRoute.NewDrama) },
                            onOpenReserve = { navigate(MobileRoute.Reserve) },
                        )
                        MobileTab.MINE -> MobileMineScreen(
                            state = state,
                            vm = vm,
                            section = mineSection,
                            onSectionChange = { vm.setMineSection(it) },
                            dark = dark,
                            onToggleDark = {
                                val next = if (dark) MobileThemeMode.LIGHT else MobileThemeMode.DARK
                                onSelectMode(next)
                                vm.toast(if (dark) "已切换到日间模式" else "已切换到夜间模式")
                            },
                            onOpenIdentify = {
                                vm.resetIdentify()
                                navigate(MobileRoute.Identify)
                            },
                            onOpenLan = { navigate(MobileRoute.Lan) },
                            onOpenWatchStats = { navigate(MobileRoute.WatchStats) },
                            onOpenSettings = { navigate(MobileRoute.Settings) },
                            onOpenAccount = {
                                PlaybackDiagnostics.event("ACCOUNT_UI", "账号入口点击 tab=$tab route=$route")
                                vm.openAccountSheet()
                            },
                            onDetail = { openDetail(it) },
                            onResume = { resumeSeries(it) },
                            onDiscover = { selectTab(MobileTab.DISCOVER) },
                            onPlayCache = { sid, vid, idx -> playCached(sid, vid, idx) },
                            onPlayMergedCache = { sid, merged -> playMerged(sid, merged) },
                        )
                    }
                }
            }

            is MobileRoute.Detail -> key(current.seriesId) {
                MobileDetailScreen(
                    state = state,
                    vm = vm,
                    seed = current.seed,
                    onBack = { goBack() },
                    onPlay = { series, episodes, index, position ->
                        navigate(MobileRoute.Player(series, episodes, index, position))
                    },
                    onOpenSeries = { openDetail(it) },
                )
            }

            MobileRoute.Search -> MobileSearchScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
                onPlay = { resumeSeries(it) },
            )

            MobileRoute.Calendar -> MobileCalendarScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
                onPlay = { resumeSeries(it) },
                onOpenAccount = {
                                PlaybackDiagnostics.event("ACCOUNT_UI", "账号入口点击 tab=$tab route=$route")
                                vm.openAccountSheet()
                            },
            )

            MobileRoute.Rank -> MobileRankScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
            )

            MobileRoute.TheaterFilter -> MobileTheaterFilterScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
            )

            MobileRoute.NewDrama -> MobileNewDramaScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
                onPlay = { resumeSeries(it) },
                onOpenAccount = {
                                PlaybackDiagnostics.event("ACCOUNT_UI", "账号入口点击 tab=$tab route=$route")
                                vm.openAccountSheet()
                            },
            )

            MobileRoute.Reserve -> MobileReserveScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onDetail = { openDetail(it) },
                onPlay = { resumeSeries(it) },
                onOpenAccount = {
                                PlaybackDiagnostics.event("ACCOUNT_UI", "账号入口点击 tab=$tab route=$route")
                                vm.openAccountSheet()
                            },
            )

            MobileRoute.Identify -> MobileIdentifyScreen(
                state = identifyState,
                onBack = { goBack() },
                onSubmit = { vm.identifyShareText(it) },
                onPick = { vm.pickIdentifyCandidate(it) },
                onOpenSeries = { openDetail(it) },
                onConsumeOpen = { vm.consumeIdentifyOpen() },
            )

            is MobileRoute.Player -> {
                // 只把共享 session 交给暗场 feed 进来的这一路；series 不匹配（详情/搜索/缓存入口）
                // 或已释放时传 null，播放页按原样自建，行为零变化。
                //
                // handoff 必须「进入本 route 那一刻」判定一次，并在整个 route 生命周期内粘住。
                // 原因：播放页自动连播会让 session.index 从 0 漂移到 1，而 route 是 immutable
                // data class，episodeIndex 永远是进入时的 0。若每次重组都重算，判定会从
                // 「index==episodeIndex 成立→复用」翻成「不成立→null」，externalSession 随之变化，
                // 播放页 remember(route.series.id, externalSession) 的 key 改变 → 销毁正在播的
                // 会话、按旧参数（index=0）重建，表现为「自动连播切了又回旧集」，且旧会话未释放
                // 形成「两个播放器」。粘住后 route 不变→externalSession 稳定→不重建；
                // 详情/搜索/缓存入口选集会 navigate 新 route（episodeIndex 变）→key 变化→重新判定，
                // 仍按目标集自建会话，选集照常生效。
                val handoff = remember(current, sharedPlayer) {
                    val targetEp = current.episodes.getOrNull(current.episodeIndex)
                    sharedPlayer?.takeIf {
                        !it.isReleased && it.series.id == current.series.id &&
                            it.episodes.isNotEmpty() &&
                            // 同剧且同一集（按分集 id 判定，自动连播导致 index 漂移也能正确交接）。
                            (targetEp.isNullOrBlank() || it.currentEpisodeId == targetEp)
                    }
                }
                MobilePlayerScreen(
                    route = current,
                    vm = vm,
                    onBack = { goBack() },
                    // 点剧名：打开详情覆盖层（不切路由），播放页 session 存活、静默暂停。
                    onOpenDetail = { series, _, _ -> playerDetailOverlay = series },
                    detailOverlayOpen = detailOverlayOpen,
                    // 第二层评论已内聚到播放页自己挂载，不再走根层跨层回调。
                    externalSession = handoff,
                )
            }

            MobileRoute.Settings -> MobileSettingsScreen(
                state = state,
                vm = vm,
                onBack = { goBack() },
                onOpenTheme = { navigate(MobileRoute.Theme) },
            )

            MobileRoute.Lan -> MobileLanScreen(
                vm = vm,
                onBack = { goBack() },
                onPickFile = { lanFileLauncher.launch("*/*") },
            )

            MobileRoute.WatchStats -> MobileWatchStatsScreen(
                store = vm.library.watchTime,
                historyProvider = { vm.library.history() },
                onBack = { goBack() },
                onOpenSeries = { openDetail(it) },
            )

            MobileRoute.Theme -> MobileThemeScreen(
                 style = themeStyle,
                 mode = themeMode,
                 systemDark = systemDark,
                 navBarStyle = navBarStyle,
                 navBarHeightDp = navBarHeightDp,
                 navBarLabelMode = navBarLabelMode,
                 displayMode = displayMode,
                 heroSource = vm.settingsSnapshot().heroSource,
                 feedHistoryPolicy = feedHistoryPolicy,
                 onPickStyle = onSelectStyle,
                 onPickMode = onSelectMode,
                 onPickNavBar = onSelectNavBar,
                 onAdjustNavBarHeight = onAdjustNavBarHeight,
                 onPickNavBarLabelMode = onSelectNavBarLabelMode,
                 onPickDisplayMode = onSelectDisplayMode,
                 onPickHero = { vm.setHeroSource(it) },
                 onPickFeedHistoryPolicy = { vm.setFeedHistoryPolicy(it) },
                 onBack = { goBack() },
             )
        }
        }
        } // CompositionLocalProvider(LocalMobileBottomInset)

        if (route == MobileRoute.Main) {
            // 沉浸暗场主题的首页是固定深色视频 feed（与外观模式解耦），但导航栏在根层、
            // 默认跟随外观模式取色，会出现「上黑下白」割裂。这里让导航栏在「暗场 + 首页」
            // 时也套一层同款深色板；切到剧场/我的等其它 tab 仍用根层 palette，保持其它页面不变。
            val barModifier = Modifier.align(Alignment.BottomCenter)
            val homeDark = tab == MobileTab.HOME && themeStyle == MobileThemeStyle.IMMERSIVE
            val bar: @Composable () -> Unit = {
                MobileBottomBar(
                    current = tab,
                    onSelect = { selectTab(it) },
                    style = navBarStyle,
                    heightDp = navBarHeightDp,
                    labelMode = navBarLabelMode,
                    backdrop = backdrop,
                    // 沉浸首页「观看完整」横条与底栏同色相连，去掉分割线避免接缝。
                    showTopDivider = !(homeDark && navBarStyle == MobileNavBarStyle.CLASSIC),
                    modifier = barModifier,
                )
            }
            if (homeDark) {
                MobileTheme(style = MobileThemeStyle.IMMERSIVE, dark = true, content = bar)
            } else {
                bar()
            }
        }

        // 全局通知已移至本 Box 最顶层（详情覆盖层/评论/账号/演员弹层之后）绘制，
        // 否则详情页会把通知整块盖住，表现为「缓存了看不到提示，关掉详情才露出来」。
        // （下方 actorSheet 之后统一挂载 MobileToast）

        // 播放页点剧名弹出的详情覆盖层：全屏不透明地盖在播放页之上，播放页 session 全程
        // 存活、静默暂停（无暂停/播放图标）。关闭只清空 overlay → 播放页自动续播，不切路由。
        // 必须声明在账号面板/评论/演员弹层之前——这些弹层要盖在覆盖层之上才能点开。若把覆盖层
        // 放在它们之后，全屏不透明覆盖层会把预约登录框、评论Sheet、演员Sheet统统盖住，表现为
        // 「从视频流点剧名进详情后，选集/预约/评论/演员都没反应」；剧场详情走普通 route 无覆盖层
        // 故不受影响。放最底既保证弹层绘制在上层，其 BackHandler 也最早注册（优先级最低），
        // 返回时先关最上层弹层而非一次退到关闭整个覆盖层。
        playerDetailOverlay?.let { seed ->
            // 详情覆盖层的系统返回：关闭覆盖层、原样续播，不切路由、不重建播放器。
            // 关键：从首页 feed 打开覆盖层时 route 仍是 Main、且 composition 里没有播放页，
            // 根层 BackHandler 因 detailOverlayOpen 让位、播放页 BackHandler 又不存在，若不在这里
            // 接管，系统返回会落到 Activity 默认行为直接退出 app（点左上角返回则正常）。
            BackHandler { playerDetailOverlay = null }
            key(seed.id) {
                MobileDetailScreen(
                    state = state,
                    vm = vm,
                    seed = seed,
                    onBack = { playerDetailOverlay = null },
                    onPlay = { series, episodes, index, position ->
                        // 覆盖层里主动选了剧集：关掉覆盖层并正式切到该集播放（新建会话）。
                        // 先把第一层共享会话彻底停掉（覆盖层的静默暂停可能因关闭时序被恢复），
                        // 否则新的全屏会话起播后，旧会话还在后面出声。
                        playerDetailOverlay = null
                        sharedPlayer?.takeIf { !it.isReleased }?.pauseAndSave()
                        navigate(MobileRoute.Player(series, episodes, index, position))
                    },
                    // 覆盖层内跳关联剧仍留在覆盖层（只换 seed），不切路由，播放页 session 继续存活。
                    onOpenSeries = { playerDetailOverlay = it },
                )
            }
        }

        // 本集评论弹框（第一层 + 其它调用方共用）：盖住底部导航栏；触发登录时账号面板再盖其上。
        // 单一 state：commentSheet 非 null 即挂载；置位与读取同源，不再有跨状态不一致窗口。
        PlaybackDiagnostics.event(
            "COMMENT_UI",
            "根层组合 commentSheetNull=${commentSheet == null}",
        )
        commentSheet?.let { target ->
            PlaybackDiagnostics.event(
                "COMMENT_UI",
                "挂载评论Sheet series=${target.series.id} ep=${target.episodeId} total=${target.total}",
            )
            MobileCommentsSheet(
                vm = vm,
                series = target.series,
                episodeId = target.episodeId,
                episodeNumber = target.episodeNumber,
                initialTotal = target.total.coerceAtLeast(0),
                signedIn = state.account.signedIn,
                onRequestLogin = { vm.requireLogin("登录账号后可发表评论。") },
                onTotalChanged = target.onTotalChanged,
                watchCurrentEpisode = target.watchCurrentEpisode,
                onDismiss = {
                    PlaybackDiagnostics.event("COMMENT_UI", "评论Sheet onDismiss series=${target.series.id}")
                    vm.closeCommentSheet()
                },
            )
        }

        // 账户面板开关来自 VM（state.accountSheetOpen），跨 tab 重建稳定，读取与写入同源。
        if (state.accountSheetOpen) {
        PlaybackDiagnostics.event("ACCOUNT_UI", "账号面板挂载 accountSheetOpen=true")
        MobileSheet(
            visible = true,
            onDismiss = {
                PlaybackDiagnostics.event("ACCOUNT_UI", "账号Sheet onDismiss")
                vm.closeAccountSheet()
            },
            maxHeightFraction = 0.86f,
        ) {
            PlaybackDiagnostics.event("ACCOUNT_UI", "账号Sheet content 进入")
            if (state.loginRequired > 0 && state.loginMessage.isNotBlank()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.SoftAccent)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        state.loginMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MobileColors.AccentText,
                    )
                }
            }
            MobileAccountSheetContent(
                state = state,
                vm = vm,
                onOpenLibrary = { section ->
                    vm.closeAccountSheet()
                    openLibrary(section)
                },
            )
        }
        }

        // 演员档案弹层：从详情页演员表点开，盖住整页；点作品会关弹层并跳到对应详情。
        // 必须挂在详情覆盖层之后——从第一层播放点剧名进来的详情是覆盖层，若弹层在它之前
        // 声明会被全屏覆盖层盖住，表现为「演员点不开」。放最后既保证绘制在最上层，
        // 其 BackHandler 也最后注册（优先级最高），返回时先关弹层而非关整个覆盖层。
        state.actor.actor?.let {
            MobileActorSheet(
                state = state.actor,
                onDismiss = vm::closeActor,
                onOpenSeries = { series ->
                    vm.closeActor()
                    openDetail(series)
                },
                onLoadMore = vm::loadMoreActor,
                onRetry = { state.actor.actor?.let(vm::openActor) },
            )
        }

        // 全局通知最顶层：放在所有页面/详情覆盖层/评论/账号/演员弹层之后，
        // 任何界面下的提示（例如详情页里的缓存入队通知）都能立刻看见，不会被盖住。
        MobileToast(
            message = state.toast,
            kind = state.toastKind,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(
                    bottom = when {
                        route != MobileRoute.Main || detailOverlayOpen -> 26.dp
                        navBarStyle == MobileNavBarStyle.CLASSIC -> (navBarHeightDp + 18).dp
                        else -> (navBarHeightDp + 24).dp
                    },
                ),
        )
    }

    MobileUpdateDialog(
        state = update,
        onDownload = vm::downloadUpdate,
        onCancelDownload = vm::cancelUpdateDownload,
        onInstall = {
            val info = update.update
            val path = update.apkPath
            val activity = context.findActivity()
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
            if (update.update != null && update.phase == UpdatePhase.ERROR) vm.downloadUpdate()
            else vm.checkUpdates()
        },
        onDismiss = vm::dismissUpdateDialog,
        onPickMirror = vm::setUpdateMirror,
        onOpenWeb = { url ->
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching { context.startActivity(intent) }.isSuccess
            if (!opened) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("下载地址", url))
                vm.toast("无法打开浏览器，下载地址已复制")
            }
        },
    )
}

// ── 启动引导 ────────────────────────────────────────────────────────────────

/**
 * 首次拉取远端 JS 时的品牌动画图标：以白线从无到有描出「圆环 → 左上开放弧 → 播放三角 → 右下金点」，
 * 严格对应本机 app 图标前景 drawable-nodpi/ic_launcher_fg_i.webp 的造型。
 * 描画只播放一次，完成后整体做缓慢呼吸（Scale 循环），主打高级感。
 */
@Composable
private fun AnimatedAppMark(size: androidx.compose.ui.unit.Dp = 88.dp) {
    val gold = MobileColors.Gold

    // 描画进度：0 → 1 只走一次，停在 1f（不再循环重绘）。
    var drawTarget by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) { drawTarget = 1f }
    val progress by animateFloatAsState(
        targetValue = drawTarget,
        animationSpec = tween(durationMillis = 1800),
        label = "bootstrap-progress",
    )

    // 描画完成后（progress 到达 1）才启动呼吸；用描画进度作为权重，避免中途跳变。
    val breathTransition = rememberInfiniteTransition(label = "bootstrap-breath")
    val breath by breathTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.045f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bootstrap-breath-scale",
    )
    val drawDone = ((progress - 0.9f) / 0.1f).coerceIn(0f, 1f)
    val breathScale = 1f + (breath - 1f) * drawDone

    Canvas(Modifier.size(size).scale(breathScale)) {
        val cx = this.center.x
        val cy = this.center.y
        val baseR = this.size.minDimension / 2f
        val strokeW = baseR * 0.075f

        // 深色圆盘底：复刻本机 app 启动图标的深蓝黑底，让白线可见
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF1B2130), Color(0xFF0A0C13), Color(0xFF04050A)),
                center = Offset(cx, cy - baseR * 0.06f),
                radius = baseR * 1.15f,
            ),
            radius = baseR,
            center = Offset(cx, cy),
        )

        // 0 ~ 0.52：外圆环从顶部起顺时针描出
        val ringP = (progress / 0.52f).coerceIn(0f, 1f)
        if (ringP > 0f) {
            drawArc(
                color = Color.White,
                startAngle = -90f,
                sweepAngle = 360f * ringP,
                useCenter = false,
                topLeft = Offset(cx - baseR * 0.86f, cy - baseR * 0.86f),
                size = Size(baseR * 1.72f, baseR * 1.72f),
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
        }

        // 0.45 ~ 0.78：圆环内左上的一段「开放弧线」，严格对齐本机 app 图标前景
        // （drawable-nodpi/ic_launcher_fg_i.webp：白色外环 + 环内左上一段弧 + 播放三角 + 右下金点）。
        // 之前误把这段弧画成闭合「叶片」，与真实图标不符；这里改用 drawArc 画一段开放弧，
        // 起点固定在左上、随进度增长 sweepAngle，描完即停，不再循环。
        val arcP = ((progress - 0.45f) / 0.33f).coerceIn(0f, 1f)
        if (arcP > 0f) {
            val arcR = baseR * 0.62f
            drawArc(
                color = Color.White,
                startAngle = 194f,
                sweepAngle = 96f * arcP,
                useCenter = false,
                topLeft = Offset(cx - arcR, cy - arcR),
                size = Size(arcR * 2f, arcR * 2f),
                style = Stroke(width = strokeW * 0.82f, cap = StrokeCap.Round),
            )
        }

        // 0.40 ~ 0.86：内部播放三角，三条边依次描出
        val triP = ((progress - 0.40f) / 0.46f).coerceIn(0f, 1f)
        if (triP > 0f) {
            val tip = Offset(cx + baseR * 0.30f, cy)
            val tl = Offset(cx - baseR * 0.20f, cy - baseR * 0.34f)
            val bl = Offset(cx - baseR * 0.20f, cy + baseR * 0.34f)
            drawPartialSegments(
                points = listOf(tl, tip, bl, tl),
                progress = triP,
                color = Color.White,
                width = strokeW * 0.92f,
            )
        }

        // 0.84 ~ 1.00：右下角光点淡入并放大
        val dotP = ((progress - 0.84f) / 0.16f).coerceIn(0f, 1f)
        if (dotP > 0f) {
            drawCircle(
                color = gold,
                radius = baseR * 0.075f * dotP,
                center = Offset(cx + baseR * 0.52f, cy + baseR * 0.46f),
            )
        }
    }
}

/** 按进度沿折线依次描边（用于播放三角的「写出来」效果）。 */
private fun DrawScope.drawPartialSegments(
    points: List<Offset>,
    progress: Float,
    color: Color,
    width: Float,
) {
    if (points.size < 2) return
    val lengths = points.zipWithNext().map { (a, b) -> kotlin.math.hypot(b.x - a.x, b.y - a.y) }
    val total = lengths.sum()
    if (total <= 0f) return
    var remaining = progress.coerceIn(0f, 1f) * total
    for (i in lengths.indices) {
        if (remaining <= 0f) break
        val segLen = lengths[i]
        val a = points[i]
        val b = points[i + 1]
        val t = (remaining / segLen).coerceIn(0f, 1f)
        val end = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        drawLine(color, a, end, width, StrokeCap.Round)
        remaining -= segLen
    }
}

/** 首次启动下载数据接口的引导页（手机版）。 */
@Composable
private fun MobileBootstrapScreen(
    state: ScriptSetupState,
    onRetry: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .windowInsetsPadding(WindowInsets.navigationBars),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedAppMark(88.dp)
            Spacer(Modifier.height(22.dp))
            if (state.error != null) {
                Text("数据接口准备失败", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    state.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                MobilePrimaryButton("重新获取", onRetry, icon = Icons.Rounded.Refresh)
            } else {
                Text("正在准备内容数据…", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    "首次使用需要下载一次数据接口，通常只需几秒",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(24.dp))
                CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.6.dp, modifier = Modifier.size(26.dp))
            }
        }
    }
}

// ── 更新弹窗（手机版） ──────────────────────────────────────────────────────

private data class ReleaseNoteSection(val title: String?, val items: List<String>)

/** 把 Markdown 风格的更新日志（### 新增 / 优化 / 修复 + 列表项）解析成结构化分组。 */
private fun parseUpdateNotes(raw: String): List<ReleaseNoteSection> {
    if (raw.isBlank()) return emptyList()
    val sections = mutableListOf<ReleaseNoteSection>()
    var title: String? = null
    val items = mutableListOf<String>()
    fun flush() {
        if (items.isNotEmpty()) {
            sections += ReleaseNoteSection(title, items.toList())
            items.clear()
        }
    }
    raw.lineSequence().forEach { line ->
        val t = line.trim()
        if (t.isEmpty()) return@forEach
        if (t.startsWith("#")) {
            flush()
            title = t.trimStart('#').trim().ifEmpty { null }
        } else {
            val cleaned = t.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
            if (cleaned.isNotEmpty()) items += cleaned
        }
    }
    flush()
    return sections
}

@Composable
private fun MobileUpdateDialog(
    state: UpdateUiState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onPickMirror: (Int?) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    if (!state.visible) return
    val update = state.update
    val phase = state.phase
    var pickMirror by remember { mutableStateOf(false) }
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val notesSections = remember(update?.notes) { parseUpdateNotes(update?.notes.orEmpty()) }
    val bodyMaxHeight = (screenHeight * 0.46f).coerceIn(160f, 420f).dp

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null, onClick = {})
                    .padding(horizontal = 22.dp)
                    .padding(top = 12.dp, bottom = 22.dp)
                    .navigationBarsPadding(),
            ) {
                // 顶部拖动手柄
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Line),
                )
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(MobileColors.SoftAccent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(updateIcon(phase), null, tint = MobileColors.Accent, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            updateTitle(state),
                            style = MaterialTheme.typography.titleLarge,
                            color = MobileColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            updateSubtitle(state),
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))

                when (phase) {
                    UpdatePhase.CHECKING -> Row(
                        Modifier
                            .fillMaxWidth()
                            .mobileCard(16.dp)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.4.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("正在检查更新…", style = MaterialTheme.typography.bodyMedium, color = MobileColors.InkSoft)
                    }

                    UpdatePhase.UP_TO_DATE -> Text(
                        state.notice ?: "当前版本已是官方最新版，无需更新。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MobileColors.InkSoft,
                    )

                    UpdatePhase.AVAILABLE -> if (update != null) {
                        Column {
                            // 更新内容：结构化分组 + 可滚动，长更新日志也能看全
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = bodyMaxHeight)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MobileColors.Cream)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                            ) {
                                if (notesSections.isEmpty()) {
                                    Text(
                                        update.notes.ifBlank { "本次更新优化了播放稳定性与界面细节。" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MobileColors.InkSoft,
                                        lineHeight = 20.sp,
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        notesSections.forEach { section ->
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                section.title?.let { heading ->
                                                    val bg = when {
                                                        heading.contains("新增") -> MobileColors.SoftAccent
                                                        heading.contains("优化") -> MobileColors.Cream
                                                        heading.contains("修复") -> MobileColors.SoftAccent
                                                        else -> MobileColors.CanvasDeep
                                                    }
                                                    Box(
                                                        Modifier
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(bg)
                                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                                    ) {
                                                        Text(
                                                            heading,
                                                            color = MobileColors.AccentText,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                        )
                                                    }
                                                }
                                                section.items.forEach { itemText ->
                                                    Row(
                                                        Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.Top,
                                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                                    ) {
                                                        Box(
                                                            Modifier
                                                                .padding(top = 7.dp)
                                                                .size(4.dp)
                                                                .clip(CircleShape)
                                                                .background(MobileColors.Accent),
                                                        )
                                                        Text(
                                                            itemText,
                                                            color = MobileColors.InkSoft,
                                                            fontSize = 13.5.sp,
                                                            lineHeight = 20.sp,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { pickMirror = !pickMirror }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("下载线路", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, modifier = Modifier.weight(1f))
                                Text(
                                    mirrorLabel(state.mirrorIndex),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MobileColors.AccentText,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            AnimatedVisibility(
                                visible = pickMirror,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                Column {
                                    MobileOptionRow(
                                        label = "自动选择",
                                        subtitle = "按线路顺序自动尝试",
                                        selected = state.mirrorIndex == null,
                                        onClick = {
                                            onPickMirror(null)
                                            pickMirror = false
                                        },
                                    )
                                    AppUpdate.MIRROR_NAMES.forEachIndexed { index, name ->
                                        MobileOptionRow(
                                            label = name,
                                            selected = state.mirrorIndex == index,
                                            onClick = {
                                                onPickMirror(index)
                                                pickMirror = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    UpdatePhase.DOWNLOADING -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "正在下载安装包",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MobileColors.InkSoft,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${state.progress.coerceIn(0, 100)}%",
                                style = MaterialTheme.typography.titleMedium,
                                color = MobileColors.AccentText,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(MobileColors.Cream),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(state.progress.coerceIn(0, 100) / 100f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(MobileColors.Accent),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        val speed = formatSpeed(state.speedBytesPerSecond)
                        val size = update?.let { " / ${formatBytes(it.size)}" }.orEmpty()
                        Text(
                            if (speed.isNotBlank()) "$speed$size" else "下载中$size",
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Muted,
                        )
                    }

                    UpdatePhase.VERIFYING -> Row(
                        Modifier
                            .fillMaxWidth()
                            .mobileCard(16.dp)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.4.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("正在校验安装包…", style = MaterialTheme.typography.bodyMedium, color = MobileColors.InkSoft)
                    }

                    UpdatePhase.READY -> Text(
                        "安装包已下载并校验完成，安装后应用会自动重启。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MobileColors.InkSoft,
                    )

                    UpdatePhase.ERROR -> Text(
                        state.error ?: "检查更新失败，请稍后重试。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MobileColors.Danger,
                    )

                    UpdatePhase.IDLE -> Unit
                }

                if (!state.notice.isNullOrBlank() && phase != UpdatePhase.UP_TO_DATE) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.notice, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                }

                Spacer(Modifier.height(18.dp))
                when (phase) {
                    UpdatePhase.CHECKING -> MobileGhostButton("关闭", onDismiss, Modifier.fillMaxWidth())

                    UpdatePhase.UP_TO_DATE -> MobilePrimaryButton(
                        "知道了",
                        onDismiss,
                        Modifier.fillMaxWidth(),
                        icon = null,
                    )

                    UpdatePhase.AVAILABLE -> Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MobileGhostButton("稍后再说", onDismiss, Modifier.weight(1f))
                        MobilePrimaryButton("立即更新", onDownload, Modifier.weight(1f), icon = Icons.Rounded.Download)
                    }

                    UpdatePhase.DOWNLOADING -> Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MobileGhostButton(
                            "取消下载",
                            onCancelDownload,
                            Modifier.weight(1f),
                            contentColor = MobileColors.Danger,
                        )
                        MobilePrimaryButton("后台下载", onDismiss, Modifier.weight(1f), icon = null)
                    }

                    UpdatePhase.VERIFYING -> MobileGhostButton("后台下载", onDismiss, Modifier.fillMaxWidth())

                    UpdatePhase.READY -> Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MobileGhostButton("稍后", onDismiss, Modifier.weight(1f))
                        MobilePrimaryButton("立即安装", onInstall, Modifier.weight(1f), icon = Icons.Rounded.CheckCircle)
                    }

                    UpdatePhase.ERROR -> Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MobileGhostButton("关闭", onDismiss, Modifier.weight(1f))
                            MobilePrimaryButton("重试", onRetry, Modifier.weight(1f), icon = Icons.Rounded.Refresh)
                        }
                        if (update != null) {
                            MobileGhostButton(
                                "用浏览器下载",
                                onClick = { onOpenWeb(update.downloadUrl) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    UpdatePhase.IDLE -> MobileGhostButton("关闭", onDismiss, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private fun updateTitle(state: UpdateUiState): String {
    val version = state.update?.versionName
    return when (state.phase) {
        UpdatePhase.CHECKING -> "正在检查更新"
        UpdatePhase.UP_TO_DATE -> "已是最新版本"
        UpdatePhase.AVAILABLE -> version?.let { "发现新版本 $it" } ?: "发现新版本"
        UpdatePhase.DOWNLOADING -> "正在下载更新"
        UpdatePhase.VERIFYING -> "正在校验安装包"
        UpdatePhase.READY -> "更新已就绪"
        UpdatePhase.ERROR -> "更新失败"
        UpdatePhase.IDLE -> "版本更新"
    }
}

private fun updateSubtitle(state: UpdateUiState): String {
    val info = state.update
    return when (state.phase) {
        UpdatePhase.AVAILABLE -> info?.let {
            "${formatBytes(it.size)} · 当前 ${BuildConfig.VERSION_NAME}"
        } ?: "当前版本 ${BuildConfig.VERSION_NAME}"
        UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING, UpdatePhase.READY -> info?.let {
            "版本 ${it.versionName} · ${formatBytes(it.size)}"
        } ?: "当前版本 ${BuildConfig.VERSION_NAME}"
        else -> "当前版本 ${BuildConfig.VERSION_NAME}"
    }
}

private fun updateIcon(phase: UpdatePhase): ImageVector = when (phase) {
    UpdatePhase.UP_TO_DATE, UpdatePhase.READY -> Icons.Rounded.CheckCircle
    UpdatePhase.ERROR -> Icons.Rounded.ErrorOutline
    UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING -> Icons.Rounded.Download
    else -> Icons.Rounded.SystemUpdate
}

private fun mirrorLabel(index: Int?): String =
    if (index == null) "自动选择" else AppUpdate.MIRROR_NAMES.getOrNull(index) ?: "线路 ${index + 1}"

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val unit = 1024.0
    return when {
        bytes < unit -> "$bytes B"
        bytes < unit * unit -> String.format(Locale.CHINA, "%.1f KB", bytes / unit)
        bytes < unit * unit * unit -> String.format(Locale.CHINA, "%.1f MB", bytes / (unit * unit))
        else -> String.format(Locale.CHINA, "%.2f GB", bytes / (unit * unit * unit))
    }
}

private fun formatSpeed(bytesPerSecond: Long): String =
    if (bytesPerSecond <= 0L) "" else "${formatBytes(bytesPerSecond)}/s"
