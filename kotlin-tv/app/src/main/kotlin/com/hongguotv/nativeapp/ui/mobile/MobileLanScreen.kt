// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanModels
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.LanPrefs
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LanState
import com.hongguotv.nativeapp.ui.data.TrustedTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 手机端「连接电视」：
 *  - 未连接：只聚焦一件事——发现电视并配对（自动发现列表 / 6 位配对码 / 手动 IP 折叠）。
 *  - 已连接：自动切到「能做什么」——手机副屏播控（进度、选集、弹幕）+ 视频流转 / 同步 / 传送文件。
 * 全程仅走局域网，不经过云端账号。
 */
@Composable
fun MobileLanScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    // 进入页面即确保局域网通道已启动并校准连接态：即使前后台切换漏掉了 ON_START，
    // 或页面重建时持有旧快照，也能立刻对齐真实 TCP 会话，避免「已提示连上、页面仍显示未连接」。
    LaunchedEffect(Unit) {
        vm.lan.start()
        vm.lan.reconcile()
    }
    // 页面入场编排：舞台 → 配对牌 → 能力徽章，逐层淡入上浮，避免一次性硬弹出来。
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val stageIn by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(640, easing = FastOutSlowInEasing),
        label = "lanStageIn",
    )
    val deckIn by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(640, delayMillis = 110, easing = FastOutSlowInEasing),
        label = "lanDeckIn",
    )
    val stripIn by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(640, delayMillis = 220, easing = FastOutSlowInEasing),
        label = "lanStripIn",
    )
    val scroll = rememberScrollState()
    var pinInput by remember { mutableStateOf("") }
    var ipInput by remember { mutableStateOf("") }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var localHint by remember { mutableStateOf("") }
    // 输入校验/手动直连的即时提示只做短时反馈，避免离开原 Wi-Fi 后旧提示一直挂在页面下方。
    LaunchedEffect(localHint) {
        if (localHint.isNotBlank()) {
            delay(5_000)
            localHint = ""
        }
    }
    var manualExpanded by remember { mutableStateOf(false) }
    var switchExpanded by remember { mutableStateOf(false) }
    var remoteExpanded by remember { mutableStateOf(false) }
    var danmakuInput by remember { mutableStateOf("") }
    var connectedBanner by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var adbOpen by remember { mutableStateOf(false) }
    var updateTvConfirm by remember { mutableStateOf(false) }

    val discovered = lanState.devices.filter { it.role == LanProtocol.Role.TV }
    // 已连接的电视即使暂时不在发现列表里也要显示，避免「明明连着却写还没有发现电视」。
    val connectedTv = lanState.connected?.takeIf { c ->
        c.role == LanProtocol.Role.TV && discovered.none { it.id == c.id }
    }
    val lanDevices = listOfNotNull(connectedTv) + discovered
    val cleanPin = pinInput.filter { it.isDigit() }.take(6).takeIf { it.length == 6 }
    val connectedId = lanState.connected?.id

    // 首次连上（或换连另一台电视）时给一个明确、短时的正反馈。
    LaunchedEffect(connectedId) {
        if (connectedId != null) {
            connectedBanner = true
            selectedDeviceId = null
            switchExpanded = false
            remoteExpanded = false
            localHint = ""
            manualExpanded = false
            focusManager.clearFocus()
            keyboardController?.hide()
            delay(3_600)
            connectedBanner = false
        }
    }

    fun isTrustedTv(device: LanProtocol.Device): Boolean =
        lanState.trustedDevices.any { t ->
            t.id == device.id || (t.address == device.address && t.port == device.tcpPort)
        }

    // 发现到电视后默认选中第一台：直接把「6 位配对码 + 配对连接」展开在一屏内，
    // 不需要用户先猜要点哪里才能输密码。
    LaunchedEffect(lanDevices.map { it.id }.joinToString("|"), connectedId) {
        if (lanState.connected == null && lanDevices.isNotEmpty() &&
            lanDevices.none { it.id == selectedDeviceId }
        ) {
            selectedDeviceId = lanDevices.first().id
        }
    }

    fun tryConnectManual() {
        val ip = ipInput.trim()
        if (ip.isEmpty()) {
            localHint = "请输入电视的局域网 IP，如 192.168.1.8"
            return
        }
        val host = ip.removePrefix("http://").removePrefix("https://").substringBefore(':')
        val trusted = lanState.trustedDevices.any { it.address == host }
        if (cleanPin == null && !trusted) {
            localHint = "请输入电视「互联」页显示的 6 位配对码"
            return
        }
        if (!vm.lan.connectManual(ip, cleanPin)) {
            localHint = "IP 格式不对，请输入局域网地址，如 192.168.1.8 或 192.168.1.8:9899"
            return
        }
        localHint = ""
    }

    fun tryConnectSelected(device: LanProtocol.Device) {
        if (cleanPin == null && !isTrustedTv(device)) {
            localHint = "请先输入电视「互联」页显示的 6 位配对码"
            return
        }
        localHint = ""
        vm.lan.connect(device, pin = cleanPin)
    }

    // 「更新电视红果TV」：只以本机为准，手机版本高于已连电视才显示，不查升级接口。
    // 兼容过渡期：电视仍是未带版本字段的旧包（appVersionCode=0）时，说明它旧于本机这一版，同样放行。
    val localVersionCode = com.hongguotv.nativeapp.BuildConfig.VERSION_CODE.toLong()
    val localVersionName = com.hongguotv.nativeapp.BuildConfig.VERSION_NAME
    val tvVersionCode = lanState.connected?.appVersionCode ?: 0L
    val tvVersionUnknown = tvVersionCode <= 0L
    val tvVersionName = lanState.connected?.appVersionName.orEmpty().ifBlank { "旧版本" }
    val needUpdateTv = lanState.connected != null && localVersionCode > 0L &&
        (tvVersionUnknown || localVersionCode > tvVersionCode)

    fun pushLocalApkToTv() {
        updateTvConfirm = false
        if (vm.lan.hasActiveTransfer()) {
            vm.toast("正在传输中，请稍候")
            return
        }
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val src = java.io.File(context.applicationInfo.sourceDir)
            val name = "HongGuoTV-${info.versionName.orEmpty().ifBlank { "local" }}.apk"
            val dst = java.io.File(context.cacheDir, name)
            src.copyTo(dst, overwrite = true)
            vm.lan.sendFile(dst)
        }.onFailure { vm.toast("准备本机安装包失败：${it.message ?: "未知错误"}") }
    }

    // 设置页与 ADB 直连页都是「连接电视」的子层：系统返回键先退回连接电视页，
    // 不能让根路由的 BackHandler 直接把整个「连接电视」弹出到「我的」。
    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    BackHandler(enabled = adbOpen) { adbOpen = false }

    if (settingsOpen) {
        MobileLanSettingsScreen(vm = vm, onBack = { settingsOpen = false })
        return
    }
    if (adbOpen) {
        MobileAdbScreen(onBack = { adbOpen = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(
            title = "连接电视",
            onBack = onBack,
            trailing = {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { settingsOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Settings,
                        "连接电视设置",
                        tint = MobileColors.Ink,
                        modifier = Modifier.size(21.dp),
                    )
                }
            },
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.graphicsLayer {
                    alpha = stageIn
                    translationY = (1f - stageIn) * 18f
                },
            ) {
                LanStageHero(
                    state = lanState,
                    tvCount = lanDevices.size,
                    onScan = { vm.lan.restart() },
                    onDisconnect = { vm.lan.disconnect() },
                )
            }

            if (connectedBanner && lanState.connected != null) {
                LanSectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MobileColors.Accent,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "已连上 ${lanState.connected?.name}",
                                color = MobileColors.Ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "手机副屏、视频流转、同步已就绪",
                                color = MobileColors.Muted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            val connected = lanState.connected
            if (connected == null) {
                // ---------------------------------------------------------- 连接前：发现与配对
                Box(
                    Modifier.graphicsLayer {
                        alpha = deckIn
                        translationY = (1f - deckIn) * 22f
                    },
                ) {
                    LanPairingDeck(
                        devices = lanDevices,
                        selfAddress = lanState.selfAddress,
                        selectedDeviceId = selectedDeviceId,
                        pinInput = pinInput,
                        ipInput = ipInput,
                        manualExpanded = manualExpanded,
                        feedback = localHint.ifBlank { lanState.pairMessage },
                        trustedDevices = lanState.trustedDevices,
                        onSelect = {
                            selectedDeviceId = it
                            localHint = ""
                        },
                        onPinChange = { pinInput = it.filter { c -> c.isDigit() }.take(6) },
                        onConnect = { tryConnectSelected(it) },
                        onIpChange = { ipInput = it.take(64) },
                        onManualToggle = {
                            manualExpanded = !manualExpanded
                            // 先清掉配对码焦点：展开后由 IP 输入框接管，收起时直接收键盘，
                            // 都不允许下方 6 格的自绘光标继续闪。
                            focusManager.clearFocus()
                            if (!manualExpanded) keyboardController?.hide()
                        },
                        onManualConnect = { tryConnectManual() },
                    )
                }
                Box(
                    Modifier.graphicsLayer {
                        alpha = stripIn
                        translationY = (1f - stripIn) * 22f
                    },
                ) {
                    LanCapabilityStrip()
                }
            } else {
                // ---------------------------------------------------------- 已连接：能做什么
                if (lanState.homeResume != null) {
                    val pb = lanState.homeResume!!
                    LanSectionCard {
                        Text("电视正在播放", color = MobileColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("《${pb.title}》", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${pb.episodeLabel} · ${formatLanTime(pb.positionMs)}",
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        LanPrimaryButton(
                            label = "视频流转至手机播放",
                            icon = Icons.Rounded.PlayArrow,
                            onClick = {
                                vm.lan.handoffFromRemote(pb)
                                // 手机接过后暂停电视，避免两端同时出声。
                                vm.lan.sendCommand(LanProtocol.Action.PAUSE)
                            },
                        )
                    }
                }

                LanConnectedPanel(
                    vm = vm,
                    state = lanState,
                    danmakuInput = danmakuInput,
                    onDanmakuChange = { danmakuInput = it },
                    remoteExpanded = remoteExpanded,
                    onRemoteToggle = { remoteExpanded = !remoteExpanded },
                    onHandoff = { vm.lan.handoff() },
                    onSync = { vm.lan.syncNow(manual = true) },
                    onPickFile = onPickFile,
                )

                // 遥控抽屉：方向 / 确定 / 音量 / 返回，按需展开，不常驻占屏
                AnimatedVisibility(
                    visible = remoteExpanded,
                    enter = fadeIn(tween(240)) + expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180)) + shrinkVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)),
                ) {
                    LanRemoteCard(
                        volume = lanState.remotePlayback?.volume ?: 50,
                        onVolume = { percent -> vm.lan.sendCommand(LanProtocol.Action.VOLUME, volume = percent) },
                        onKey = { code -> vm.lan.sendCommand(LanProtocol.Action.KEY, keyCode = code) },
                        onCollapse = { remoteExpanded = false },
                    )
                }

                if (lanState.syncStatus.isNotBlank() || lanState.transferStatus.isNotBlank()) {
                    LanSectionCard {
                        if (lanState.syncStatus.isNotBlank()) {
                            Text(lanState.syncStatus, color = MobileColors.Muted, fontSize = 12.sp)
                        }
                        if (lanState.transferStatus.isNotBlank()) {
                            if (lanState.syncStatus.isNotBlank()) Spacer(Modifier.height(4.dp))
                            Text(lanState.transferStatus, color = MobileColors.Gold, fontSize = 12.sp)
                        }
                    }
                }

                // 仅手机版本确实高于已连电视时显示这一栏；不用更新就整栏不渲染。
                if (needUpdateTv) {
                    LanUpdateTvRow(
                        tvVersionName = tvVersionName,
                        localVersionName = localVersionName,
                        onClick = { updateTvConfirm = true },
                    )
                }

                // 切换其他电视：默认收起，不打扰已连接时的主界面
                LanSwitchTvCard(
                    connected = connected,
                    devices = lanDevices,
                    expanded = switchExpanded,
                    onToggle = { switchExpanded = !switchExpanded },
                    onConnect = { tryConnectSelected(it) },
                    pinInput = pinInput,
                    onPinChange = { pinInput = it.filter { c -> c.isDigit() }.take(6) },
                    ipInput = ipInput,
                    onIpChange = { ipInput = it.take(64) },
                    onManualConnect = { tryConnectManual() },
                    feedback = localHint.ifBlank { lanState.pairMessage },
                )
            }
            // 常驻入口：未配对时可连接任意安卓电视；已配对或 ADB 已连时也能随时回到 ADB 管理页。
            AdbEntryCard(onClick = { adbOpen = true })
            Spacer(Modifier.height(24.dp))
        }
    }

    if (updateTvConfirm && needUpdateTv) {
        AlertDialog(
            onDismissRequest = { updateTvConfirm = false },
            title = { Text("更新电视红果TV", color = MobileColors.Ink, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "通过局域网将手机端的红果TV更新到电视端，请在电视端确认安装。本次更新不会清除数据。",
                    color = MobileColors.Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { pushLocalApkToTv() }) {
                    Text("开始更新", color = MobileColors.AccentText, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { updateTvConfirm = false }) {
                    Text("取消", color = MobileColors.Muted)
                }
            },
            containerColor = MobileColors.Card,
        )
    }
}

// ── 舞台夜间专用色；日间直接读取当前主题的 MobileColors ──
private val LanStageTop = Color(0xFF151218)
private val LanStageBottom = Color(0xFF0C0B0F)
private val LanStageInk = Color(0xFFF6F1EC)
private val LanStageMuted = Color(0xFFADA6A2)

/**
 * 顶部「电视舞台」：跟随当前主题的日间 / 夜间模式与三套配色，
 * 把发现电视做成有仪式感的动效，而不是一张静态状态卡。
 * 未连接时多层雷达扩散 + 光锥投射 + 扫描光带；连上后波纹收束为稳定光环，状态条同步切换。
 */
@Composable
private fun LanStageHero(
    state: LanState,
    tvCount: Int,
    onScan: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val connected = state.connected
    val isDark = LocalMobilePalette.current.isDark
    val accent = MobileColors.AccentBright
    val gold = MobileColors.Gold
    // 夜间用暗场光效；日间用当前主题底色，网格与光晕改为深色/主题色，保持通透不刺眼
    val stageTop = if (isDark) LanStageTop else MobileColors.Canvas
    val stageBottom = if (isDark) LanStageBottom else MobileColors.CanvasDeep
    val stageInk = if (isDark) LanStageInk else MobileColors.Ink
    val stageMuted = if (isDark) LanStageMuted else MobileColors.Muted
    val stageSubtle = if (isDark) LanStageMuted.copy(alpha = 0.72f) else MobileColors.Subtle
    val gridColor = if (isDark) Color.White.copy(alpha = 0.045f) else MobileColors.Ink.copy(alpha = 0.045f)
    val haloFirst = if (isDark) 0.26f else 0.15f
    val haloSecond = if (isDark) 0.08f else 0.05f
    val coneAlpha = if (isDark) 0.16f else 0.10f
    val waveAlpha = if (isDark) 0.34f else 0.28f
    val sweepColor = if (isDark) Color.White.copy(alpha = 0.07f) else accent.copy(alpha = 0.06f)
    val orbitAlpha = if (isDark) 0.55f else 0.42f
    val haloColor = if (connected != null) gold else accent
    // 浅色底上金色对比偏低，强调线条与图标改用主题强调色
    val lineAccent = if (isDark) gold else accent
    val waveColor = if (tvCount > 0) lineAccent else accent
    val iconBaseBg = if (isDark) Color.White.copy(alpha = 0.09f) else MobileColors.Card
    val iconBaseBorder = if (isDark) Color.White.copy(alpha = 0.20f) else MobileColors.Line
    val iconTopTint = if (isDark) 0.30f else 0.12f
    val iconTint = when {
        connected != null -> lineAccent
        isDark -> LanStageInk
        else -> accent
    }
    val barBg = if (isDark) Color.White.copy(alpha = 0.08f) else MobileColors.Card.copy(alpha = 0.86f)
    val barBorder = if (isDark) Color.White.copy(alpha = 0.14f) else MobileColors.Line
    val pillBg = if (isDark) Color.White.copy(alpha = 0.10f) else MobileColors.SoftAccent
    val pillBorder = if (isDark) Color.White.copy(alpha = 0.18f) else MobileColors.AccentBorder
    val pillInk = if (isDark) LanStageInk else MobileColors.Accent
    val stageHeight by animateDpAsState(
        // 已连接时留足上下空间：底部状态条（58 + 14*2）不能压住中心电视图标与光环。
        targetValue = if (connected == null) 268.dp else 182.dp,
        animationSpec = tween(560, easing = FastOutSlowInEasing),
        label = "lanStageHeight",
    )
    val iconCenterY = if (connected == null) 96.dp else 48.dp

    val motion = rememberInfiniteTransition(label = "lanStageMotion")
    val glow by motion.animateFloat(
        initialValue = 0.78f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(3400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanGlow",
    )
    val gridShift by motion.animateFloat(
        initialValue = 0f,
        targetValue = 32f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart),
        label = "lanGridShift",
    )
    val sweep by motion.animateFloat(
        initialValue = -0.25f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
        label = "lanSweep",
    )
    val orbit by motion.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "lanOrbit",
    )
    val wave by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (tvCount > 0) 2600 else 3800, easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "lanWave",
    )
    val floatY by motion.animateFloat(
        initialValue = 0f,
        targetValue = -6f,
        animationSpec = infiniteRepeatable(tween(2800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanFloat",
    )

    Box(
        Modifier
            .fillMaxWidth()
            .height(stageHeight)
            .clip(RoundedCornerShape(24.dp)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, iconCenterY.toPx())
            // 1. 跟随主题的舞台底
            drawRect(
                brush = Brush.verticalGradient(listOf(stageTop, stageBottom)),
                size = size,
            )
            // 2. 缓慢漂移的细网格，中心更亮、四周渐隐
            val step = 32.dp.toPx()
            val offset = gridShift.dp.toPx()
            var x = offset % step - step
            while (x < size.width + step) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), 0.6.dp.toPx())
                x += step
            }
            var y = offset % step - step
            while (y < size.height + step) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 0.6.dp.toPx())
                y += step
            }
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, stageBottom.copy(alpha = 0.92f)),
                    center = center,
                    radius = size.width * 0.78f,
                ),
                size = size,
            )
            // 3. 暖光晕：跟随主题强调色，呼吸起伏
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        haloColor.copy(alpha = haloFirst * glow),
                        gold.copy(alpha = haloSecond * glow),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = 155.dp.toPx() * glow,
                ),
                radius = 155.dp.toPx() * glow,
                center = center,
            )
            // 4. 投射光锥：从电视向下展开，随光晕呼吸
            val coneH = 118.dp.toPx() * glow
            val coneTop = 12.dp.toPx()
            val coneBottom = 76.dp.toPx() * glow
            val cone = Path().apply {
                moveTo(center.x - coneTop, center.y + 18.dp.toPx())
                lineTo(center.x + coneTop, center.y + 18.dp.toPx())
                lineTo(center.x + coneBottom, center.y + coneH)
                lineTo(center.x - coneBottom, center.y + coneH)
                close()
            }
            drawPath(
                path = cone,
                brush = Brush.verticalGradient(
                    colors = listOf(lineAccent.copy(alpha = coneAlpha), Color.Transparent),
                    startY = center.y + 18.dp.toPx(),
                    endY = center.y + coneH,
                ),
            )
            // 5. 多层雷达波纹（三道错相扩散）；已连接时收束为一圈稳定光环
            if (connected == null) {
                val minR = 30.dp.toPx()
                val maxR = 148.dp.toPx()
                repeat(3) { i ->
                    val p = (wave + i / 3f) % 1f
                    val r = minR + (maxR - minR) * p
                    val fade = 1f - p
                    val a = waveAlpha * fade * fade
                    drawCircle(
                        color = waveColor.copy(alpha = a),
                        radius = r,
                        center = center,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()),
                    )
                }
            } else {
                drawCircle(
                    color = lineAccent.copy(alpha = if (isDark) 0.34f else 0.42f),
                    radius = 34.dp.toPx(),
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx()),
                )
            }
            // 6. 扫描光带：一道极淡的柔光自上而下扫过
            val sweepY = sweep * size.height
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        sweepColor,
                        Color.Transparent,
                    ),
                    startY = sweepY - 36.dp.toPx(),
                    endY = sweepY + 36.dp.toPx(),
                ),
                topLeft = Offset(0f, sweepY - 36.dp.toPx()),
                size = Size(size.width, 72.dp.toPx()),
            )
            // 7. 椭圆轨道上的绕行光点 + 渐隐尾迹
            if (connected == null) {
                val rad = Math.toRadians(orbit.toDouble())
                val orbitR = 78.dp.toPx()
                repeat(6) { t ->
                    val a = rad - t * 0.11
                    val pos = Offset(
                        center.x + cos(a).toFloat() * orbitR,
                        center.y + sin(a).toFloat() * orbitR * 0.42f,
                    )
                    drawCircle(
                        color = waveColor.copy(alpha = orbitAlpha * (1f - t / 6f)),
                        radius = (3.2f - t * 0.38f).dp.toPx(),
                        center = pos,
                    )
                }
            }
            // 8. 中心旋转刻度弧
            val ringR = 33.dp.toPx()
            drawArc(
                color = lineAccent.copy(alpha = if (isDark) 0.55f else 0.65f),
                startAngle = orbit - 42f,
                sweepAngle = 84f,
                useCenter = false,
                topLeft = Offset(center.x - ringR, center.y - ringR),
                size = Size(ringR * 2f, ringR * 2f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // 中心电视图标：轻微悬浮 + 玻璃底座
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = iconCenterY - 26.dp)
                .graphicsLayer { translationY = floatY }
                .size(52.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(iconBaseBg)
                .border(1.dp, iconBaseBorder, RoundedCornerShape(17.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(1.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                haloColor.copy(alpha = iconTopTint),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Icon(
                if (connected != null) Icons.Rounded.CastConnected else Icons.Rounded.Tv,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(25.dp),
            )
        }

        // 舞台副标：给舞台一个安静的层次
        if (connected == null) {
            Text(
                "LAN · 局域网直连 · 无需账号",
                color = stageSubtle,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.8.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 134.dp),
            )
        }

        // 底部悬浮状态条
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(barBg)
                .border(1.dp, barBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LanStageStatusDot(active = connected == null || state.available, gold = connected != null)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        connected != null -> connected.name
                        state.available && tvCount > 0 -> "发现 $tvCount 台电视"
                        state.available -> "正在发现附近的电视"
                        else -> "局域网未开启"
                    },
                    color = stageInk,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    when {
                        connected != null -> "已连接 · ${connected.address}"
                        state.available && tvCount > 0 -> "在下方核对配对码，即可连上电视"
                        state.available -> state.message.ifBlank { "保持手机与电视在同一 Wi-Fi" }
                        else -> "请连接同一 Wi-Fi 并在电视打开「互联」"
                    },
                    color = stageMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            if (connected != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(pillBg)
                        .border(0.8.dp, pillBorder, RoundedCornerShape(11.dp))
                        .clickable(onClick = onDisconnect)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text("断开", color = pillInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                LanStageScanButton(
                    onScan = onScan,
                    background = pillBg,
                    border = pillBorder,
                    tint = pillInk,
                )
            }
        }
    }
}

/** 状态点：未连接时呼吸扩散，已连接时金色常亮。 */
@Composable
private fun LanStageStatusDot(active: Boolean, gold: Boolean) {
    val pulse = rememberInfiniteTransition(label = "lanStatusDot")
    val scale by pulse.animateFloat(
        initialValue = 0.85f,
        targetValue = 2.1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "lanDotScale",
    )
    val alpha by pulse.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "lanDotAlpha",
    )
    val isDark = LocalMobilePalette.current.isDark
    val color = when {
        gold -> if (isDark) MobileColors.Gold else MobileColors.Accent
        else -> MobileColors.AccentBright
    }
    Box(contentAlignment = Alignment.Center) {
        if (active) {
            Box(
                Modifier
                    .size(10.dp)
                    .scale(scale)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha * if (isDark) 1f else 0.8f)),
            )
        }
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (active) color else MobileColors.Subtle),
        )
    }
}

/** 扫描按钮：每次点击平滑转满一圈，给「重新扫描」一个明确的手感反馈。 */
@Composable
private fun LanStageScanButton(
    onScan: () -> Unit,
    background: Color,
    border: Color,
    tint: Color,
) {
    val rotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(background)
            .border(0.8.dp, border, CircleShape)
            .clickable {
                scope.launch {
                    rotation.animateTo(rotation.value + 360f, tween(720, easing = FastOutSlowInEasing))
                }
                onScan()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Refresh,
            contentDescription = "重新扫描",
            tint = tint,
            modifier = Modifier
                .size(17.dp)
                .rotate(rotation.value),
        )
    }
}

/** 连接前主区：附近的电视 + 配对密钥牌（6 格槽）+ 手动 IP 折叠 + 反馈条。 */
@Composable
private fun LanPairingDeck(
    devices: List<LanProtocol.Device>,
    selfAddress: String,
    selectedDeviceId: String?,
    pinInput: String,
    ipInput: String,
    manualExpanded: Boolean,
    feedback: String,
    trustedDevices: List<TrustedTv>,
    onSelect: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onConnect: (LanProtocol.Device) -> Unit,
    onIpChange: (String) -> Unit,
    onManualToggle: () -> Unit,
    onManualConnect: () -> Unit,
) {
    val cleanPin = pinInput.filter { it.isDigit() }.take(6).takeIf { it.length == 6 }
    val ipFocusRequester = remember { FocusRequester() }
    // 展开手动输入后把焦点直接交给 IP 行，而不是留在上方配对码格子。
    LaunchedEffect(manualExpanded) {
        if (manualExpanded) {
            delay(100)
            runCatching { ipFocusRequester.requestFocus() }
        }
    }
    LanSectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Tv, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("附近的电视", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                "本机 ${selfAddress.ifBlank { "获取中…" }}",
                color = MobileColors.Subtle,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        if (devices.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(0.8.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LanStageStatusDot(active = true, gold = false)
                Spacer(Modifier.height(8.dp))
                Text(
                    "还没有发现电视",
                    color = MobileColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "确认两端连同一个 Wi-Fi，电视已打开 App 并进入「互联」；可点右上角刷新图标重新扫描，或在下方输入电视 IP 和 6 位配对码。",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            devices.forEachIndexed { index, device ->
                val selected = selectedDeviceId == device.id
                val trusted = trustedDevices.any { t ->
                    t.id == device.id || (t.address == device.address && t.port == device.tcpPort)
                }
                val halo = rememberInfiniteTransition(label = "lanDeviceHalo")
                val haloAlpha by halo.animateFloat(
                    initialValue = 0.08f,
                    targetValue = 0.42f,
                    animationSpec = infiniteRepeatable(
                        tween(2400, delayMillis = index * 220, easing = FastOutSlowInEasing),
                        RepeatMode.Reverse,
                    ),
                    label = "lanDeviceHaloAlpha",
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1f else 0.92f,
                    animationSpec = tween(320, easing = FastOutSlowInEasing),
                    label = "lanDeviceIconScale",
                )
                val chevronAngle by animateFloatAsState(
                    targetValue = if (selected) 90f else 0f,
                    animationSpec = tween(300, easing = FastOutSlowInEasing),
                    label = "lanDeviceChevron",
                )
                // 选中设备外圈一层呼吸光晕，柔和地标出「当前配对目标」
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            1.dp,
                            if (selected) MobileColors.Accent.copy(alpha = haloAlpha) else Color.Transparent,
                            RoundedCornerShape(20.dp),
                        )
                        .padding(2.dp),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (selected) MobileColors.SoftAccent else MobileColors.CanvasDeep)
                            .border(
                                1.dp,
                                if (selected) MobileColors.AccentBorder else MobileColors.Line,
                                RoundedCornerShape(17.dp),
                            ),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(device.id) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) MobileColors.Accent else MobileColors.Card),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Tv,
                                    contentDescription = null,
                                    tint = if (selected) Color.White else MobileColors.Accent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(device.name, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text("${device.address}:${device.tcpPort}", color = MobileColors.Muted, fontSize = 11.5.sp)
                            }
                            Text(
                                if (selected) "已选中" else "点选",
                                color = if (selected) MobileColors.Accent else MobileColors.Muted,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = if (selected) MobileColors.Accent else MobileColors.Muted,
                                modifier = Modifier
                                    .size(17.dp)
                                    .rotate(chevronAngle),
                            )
                        }
                        // 选中电视后顺滑展开配对密钥牌；不再放一个会让人误点空的「连接」按钮。
                        AnimatedVisibility(
                            visible = selected,
                            enter = expandVertically(animationSpec = tween(380, easing = FastOutSlowInEasing)) +
                                fadeIn(animationSpec = tween(240)),
                            exit = shrinkVertically(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                fadeOut(animationSpec = tween(180)),
                        ) {
                            Column {
                                Box(
                                    Modifier
                                        .padding(horizontal = 12.dp)
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(MobileColors.Line),
                                )
                                LanPairKeyPanel(
                                    pin = pinInput,
                                    cleanPin = cleanPin,
                                    trusted = trusted,
                                    connectLabel = when {
                                        cleanPin != null -> if (trusted) "配对并连接" else "配对连接"
                                        trusted -> "免码连接"
                                        else -> "先输入配对码"
                                    },
                                    onPinChange = onPinChange,
                                    onConnect = { onConnect(device) },
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(2.dp))
        val manualAngle by animateFloatAsState(
            targetValue = if (manualExpanded) 90f else 0f,
            animationSpec = tween(300, easing = FastOutSlowInEasing),
            label = "lanManualChevron",
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onManualToggle)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (manualExpanded) "收起手动输入" else "找不到电视？手动输入电视 IP",
                color = MobileColors.Accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MobileColors.Accent,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(manualAngle),
            )
        }
        AnimatedVisibility(
            visible = manualExpanded,
            enter = expandVertically(animationSpec = tween(340, easing = FastOutSlowInEasing)) +
                fadeIn(animationSpec = tween(220)),
            exit = shrinkVertically(animationSpec = tween(240, easing = FastOutSlowInEasing)) +
                fadeOut(animationSpec = tween(160)),
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                val manualHost = ipInput.trim().removePrefix("http://").removePrefix("https://").substringBefore(':')
                val manualTrusted = trustedDevices.any { it.address == manualHost }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                ) {
                    OutlinedTextField(
                        value = ipInput,
                        onValueChange = onIpChange,
                        modifier = Modifier.fillMaxWidth().focusRequester(ipFocusRequester),
                        label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
                        placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
                        singleLine = true,
                        // 用 Ascii 键盘：IP 需要小数点（以及可选的 :端口），Number 键盘常没有点号。
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        shape = RoundedCornerShape(14.dp),
                        colors = lanTextFieldColors(),
                    )
                    Spacer(Modifier.height(10.dp))
                    LanPairKeyPanel(
                        pin = pinInput,
                        cleanPin = cleanPin,
                        trusted = manualTrusted,
                        connectLabel = when {
                            cleanPin != null -> "配对并直连"
                            manualTrusted -> "免码直连"
                            else -> "先输入配对码"
                        },
                        onPinChange = onPinChange,
                        onConnect = onManualConnect,
                        compact = true,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = feedback.isNotBlank(),
            enter = expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) +
                fadeIn(animationSpec = tween(200)),
            exit = shrinkVertically(animationSpec = tween(220)) + fadeOut(animationSpec = tween(160)),
        ) {
            Column {
                if (feedback.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MobileColors.SoftAccent)
                            .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(feedback, color = MobileColors.Accent, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
    }
}

/**
 * 配对密钥牌：6 格数字槽 + 连接主按钮。
 * 手机是配对码输入端，不显示倒计时（真实剩余时间只有电视端知道，以电视显示为准）。
 * 视觉上逐格显示数字与自绘光标，底层仍用单个透明 BasicTextField 承载数字键盘与粘贴，
 * 所以「点哪格都能输入、粘贴 6 位码一次填满」的体验与单个输入框完全一致。
 */
@Composable
private fun LanPairKeyPanel(
    pin: String,
    cleanPin: String?,
    trusted: Boolean,
    connectLabel: String,
    onPinChange: (String) -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val ready = cleanPin != null || trusted
    // 自绘光标只在配对码输入框真正拿到焦点时才呼吸；点 IP 行或收起手动输入后立即熄灭，
    // 避免「光标还在配对码第一位闪、键盘却是别的输入框」的错位。
    val focusInteraction = remember { MutableInteractionSource() }
    val pinFocused by focusInteraction.collectIsFocusedAsState()
    val motion = rememberInfiniteTransition(label = "lanPairKey")
    val caretAlpha by motion.animateFloat(
        initialValue = 0.92f,
        targetValue = 0.10f,
        animationSpec = infiniteRepeatable(tween(760, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanCaretAlpha",
    )
    val slotGlow by motion.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanSlotGlow",
    )
    Column(modifier.fillMaxWidth()) {
        if (!compact) {
            Text(
                "输入电视上显示的 6 位配对码",
                color = MobileColors.Ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
        }
        Box(Modifier.fillMaxWidth().height(54.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            ) {
                repeat(6) { i ->
                    LanPinSlot(
                        char = pin.getOrNull(i),
                        current = pinFocused && i == pin.length.coerceAtMost(5),
                        caretAlpha = if (pinFocused) caretAlpha else 0f,
                        glowAlpha = if (pinFocused) slotGlow else 0f,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            BasicTextField(
                value = pin,
                onValueChange = { text: String -> onPinChange(text.filter { c -> c.isDigit() }.take(6)) },
                modifier = Modifier.matchParentSize(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                cursorBrush = SolidColor(Color.Transparent),
                interactionSource = focusInteraction,
            )
        }
        Spacer(Modifier.height(10.dp))
        LanConnectButton(
            label = connectLabel,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            filled = ready,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            if (trusted) "这台电视已配对过：配对码留空可直接连接"
            else "配对码显示在电视「互联」页「手机互动」，以电视当前显示为准",
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
    }
}

/** 单格配对码：已填数字轻微弹入，当前格呼吸描边 + 闪烁光标。 */
@Composable
private fun RowScope.LanPinSlot(
    char: Char?,
    current: Boolean,
    caretAlpha: Float,
    glowAlpha: Float,
    modifier: Modifier = Modifier,
) {
    val digitScale by animateFloatAsState(
        targetValue = if (char != null) 1f else 0.72f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "lanDigitScale",
    )
    Box(
        modifier
            .height(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (char != null) MobileColors.SoftAccent else MobileColors.CanvasDeep)
            .border(
                if (current) 1.4.dp else 1.dp,
                when {
                    current -> MobileColors.Accent.copy(alpha = glowAlpha)
                    char != null -> MobileColors.AccentBorder
                    else -> MobileColors.Line
                },
                RoundedCornerShape(12.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (char != null) {
            Text(
                char.toString(),
                color = MobileColors.Ink,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer { scaleX = digitScale; scaleY = digitScale },
            )
        } else if (current) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MobileColors.Accent.copy(alpha = caretAlpha)),
            )
        }
    }
}

/** 连接前的能力横排徽章：不是按钮，只安静地告诉用户连上后能做什么。 */
@Composable
private fun LanCapabilityStrip() {
    LanSectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("连上后可以", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("全程局域网 · 不经云端", color = MobileColors.Subtle, fontSize = 10.5.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CapabilityBadge(Icons.Rounded.CastConnected, "视频流转", Modifier.weight(1f))
            CapabilityBadge(Icons.Rounded.PlayArrow, "副屏播控", Modifier.weight(1f))
            CapabilityBadge(Icons.Rounded.CloudSync, "数据同步", Modifier.weight(1f))
            CapabilityBadge(Icons.Rounded.FolderOpen, "传送文件", Modifier.weight(1f))
        }
    }
}

/** 连接前：沿用原「已连接说明 chip」的透明底灰字样式，明确不可点。 */
@Composable
private fun RowScope.CapabilityBadge(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Transparent)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MobileColors.Muted, modifier = Modifier.size(17.dp))
        Spacer(Modifier.height(3.dp))
        Text(title, color = MobileColors.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 仅手机版本高于已连电视时出现的一栏入口：与「连接其他电视」同构，点击弹确认后走局域网推本机 APK。 */
@Composable
private fun LanUpdateTvRow(
    tvVersionName: String,
    localVersionName: String,
    onClick: () -> Unit,
) {
    LanSectionCard {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "更新电视红果TV",
                color = MobileColors.Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "$tvVersionName → $localVersionName",
                color = MobileColors.Muted,
                fontSize = 11.5.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MobileColors.Muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 已连接后切换其他电视：默认收起，展开后是设备列表 + 手动 IP。 */
@Composable
private fun LanSwitchTvCard(
    connected: LanProtocol.Device,
    devices: List<LanProtocol.Device>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onConnect: (LanProtocol.Device) -> Unit,
    pinInput: String,
    onPinChange: (String) -> Unit,
    ipInput: String,
    onIpChange: (String) -> Unit,
    onManualConnect: () -> Unit,
    feedback: String,
) {
    LanSectionCard {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "收起其他电视" else "连接其他电视",
                color = MobileColors.Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MobileColors.Muted,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 90f else 0f),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            val others = devices.filter { it.id != connected.id }
            if (others.isEmpty()) {
                Text(
                    "还没有发现其他电视；可扫描或在下方输入电视 IP。",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                )
            } else {
                others.forEach { device ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Tv, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.name, color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("${device.address}:${device.tcpPort}", color = MobileColors.Muted, fontSize = 11.sp)
                        }
                        LanConnectButton("连接", compact = true, onClick = { onConnect(device) })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = onPinChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("配对码（首次连接）", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    colors = lanTextFieldColors(),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ipInput,
                    onValueChange = onIpChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
                    placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    shape = RoundedCornerShape(14.dp),
                    colors = lanTextFieldColors(),
                )
                Spacer(Modifier.width(8.dp))
                LanConnectButton("直连", onClick = onManualConnect)
            }
            if (feedback.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(feedback, color = MobileColors.Accent, fontSize = 12.sp)
            }
        }
    }
}

/**
 * 主播控卡：剧名 / 进度 / 播控 / 选集 / 弹幕 / 快捷动作全部收在一张卡里，用细分隔线分层。
 * 音量与方向键移入遥控抽屉，主卡只留「正在播什么」与「发什么弹幕」。
 */
@Composable
private fun LanConnectedPanel(
    vm: AppViewModel,
    state: LanState,
    danmakuInput: String,
    onDanmakuChange: (String) -> Unit,
    remoteExpanded: Boolean,
    onRemoteToggle: () -> Unit,
    onHandoff: () -> Unit,
    onSync: () -> Unit,
    onPickFile: () -> Unit,
) {
    val pb = state.remotePlayback
    val pulse = rememberInfiniteTransition(label = "lanPlayingDot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "lanPlayingDotAlpha",
    )
    LanSectionCard {
        // 状态行：呼吸小点 + 正在电视播放
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(MobileColors.Accent.copy(alpha = dotAlpha)),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                if (pb != null && pb.seriesId.isNotBlank()) "正在电视播放" else "手机副屏 · 播控",
                color = MobileColors.AccentText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            )
        }
        if (pb != null && pb.seriesId.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text("《${pb.title}》", color = MobileColors.Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("${pb.episodeLabel} · 共 ${pb.episodeCount} 集", color = MobileColors.Muted, fontSize = 12.sp)
            if (pb.durationMs > 0L) {
                Spacer(Modifier.height(14.dp))
                // 进度按电视心跳锚点逐帧线性外推，拖动跟手 seek 到电视对应秒数。
                LanGlassProgressCapsule(
                    positionMs = pb.positionMs,
                    durationMs = pb.durationMs,
                    playing = pb.playing,
                    onSeek = { target -> vm.lan.sendCommand(LanProtocol.Action.SEEK, positionMs = target) },
                )
            }
            // 播控三键：主播放键实心突出，两侧切集用浅底圆钮托住，层次更稳
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LanGhostIconButton(Icons.Rounded.SkipPrevious, "上一集") {
                    vm.lan.sendCommand(LanProtocol.Action.PREV)
                }
                Spacer(Modifier.width(26.dp))
                LanPrimaryPlayButton(playing = pb.playing) {
                    vm.lan.sendCommand(if (pb.playing) LanProtocol.Action.PAUSE else LanProtocol.Action.PLAY)
                }
                Spacer(Modifier.width(26.dp))
                LanGhostIconButton(Icons.Rounded.SkipNext, "下一集") {
                    vm.lan.sendCommand(LanProtocol.Action.NEXT)
                }
            }
            // 选集轻入口：独立浅底条，不与播控挤压
            if (pb.episodes.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                var episodeSheetOpen by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(13.dp))
                        .clickable { episodeSheetOpen = true }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("选集", color = MobileColors.Muted, fontSize = 12.5.sp)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "第 ${pb.episodeIndex + 1} / ${pb.episodes.size} 集",
                        color = MobileColors.Ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = MobileColors.Muted,
                        modifier = Modifier.size(16.dp),
                    )
                }
                if (episodeSheetOpen) {
                    LanEpisodeSheet(
                        vm = vm,
                        seriesId = pb.seriesId,
                        episodes = pb.episodes,
                        currentIndex = pb.episodeIndex,
                        onPick = { idx ->
                            vm.lan.sendCommand(LanProtocol.Action.EPISODE, episodeIndex = idx)
                            episodeSheetOpen = false
                        },
                        onSeason = { targetSeriesId, idx ->
                            vm.lan.sendCommand(
                                LanProtocol.Action.SERIES,
                                episodeIndex = idx,
                                seriesId = targetSeriesId,
                            )
                            episodeSheetOpen = false
                        },
                        onDismiss = { episodeSheetOpen = false },
                    )
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text("电视端尚未开始播放", color = MobileColors.Muted, fontSize = 13.sp)
        }

        // 弹幕：与 42dp 发送键等高的紧凑输入行，不再用默认 56dp 的 OutlinedTextField 撑高整块
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))
        Spacer(Modifier.height(10.dp))
        var repeatText by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanCompactField(
                value = danmakuInput,
                onValueChange = { onDanmakuChange(it.take(80)) },
                modifier = Modifier.weight(1f),
                placeholder = "发条弹幕到电视",
            )
            Spacer(Modifier.width(7.dp))
            LanCompactField(
                value = repeatText,
                // 初值为空、× 仅作前缀占位：点进去就是空的，输入几就是几，删得掉也不回填。
                onValueChange = { v -> repeatText = v.filter { it.isDigit() }.take(3) },
                modifier = Modifier.width(64.dp),
                prefix = "×",
                placeholder = "1",
                textAlign = TextAlign.Center,
                keyboardType = KeyboardType.Number,
            )
            Spacer(Modifier.width(7.dp))
            LanSendButton(enabled = danmakuInput.isNotBlank()) {
                val repeat = repeatText.toIntOrNull()?.let { LanModels.danmakuRepeat(it) } ?: 1
                vm.lan.sendDanmaku(
                    text = danmakuInput,
                    position = LanPrefs.danmakuPosition,
                    repeat = repeat,
                )
                onDanmakuChange("")
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.CanvasDeep)
                .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                .padding(vertical = 6.dp),
        ) {
            LanActionChip(Icons.Rounded.Cast, "视频流转", Modifier.weight(1f), onClick = onHandoff)
            LanActionChip(Icons.Rounded.CloudSync, "数据同步", Modifier.weight(1f), onClick = onSync)
            LanActionChip(Icons.Rounded.FolderOpen, "传送文件", Modifier.weight(1f), onClick = onPickFile)
            LanActionChip(
                Icons.Rounded.Tv,
                "遥控",
                Modifier.weight(1f),
                active = remoteExpanded,
                onClick = onRemoteToggle,
            )
        }
    }
}

@Composable
private fun LanGhostIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, tween(120, easing = FastOutSlowInEasing), label = "lanGhostPress")
    Box(
        Modifier
            .size(40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, CircleShape)
            .clickable(onClick = onClick, interactionSource = interaction, indication = null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = MobileColors.InkSoft, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun LanPrimaryPlayButton(playing: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, tween(130, easing = FastOutSlowInEasing), label = "lanPlayPress")
    Box(
        Modifier
            .size(54.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(MobileColors.Accent)
            .clickable(onClick = onClick, interactionSource = interaction, indication = null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (playing) "暂停" else "播放",
            tint = Color.White,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** 44dp 紧凑胶囊输入框：与 42dp 发送键等高，避免 OutlinedTextField 默认的 56dp 撑高弹幕行。 */
@Composable
private fun LanCompactField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    prefix: String = "",
    textAlign: TextAlign = TextAlign.Start,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(MobileColors.CanvasDeep)
            .border(
                1.dp,
                if (focused) MobileColors.Accent else MobileColors.Line.copy(alpha = 0.55f),
                RoundedCornerShape(99.dp),
            )
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefix.isNotEmpty()) {
            Text(prefix, color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(2.dp))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            interactionSource = interaction,
            textStyle = LocalTextStyle.current.copy(
                fontSize = 12.5.sp,
                color = MobileColors.Ink,
                textAlign = textAlign,
            ),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth(),
                    contentAlignment = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(placeholder, color = MobileColors.Subtle, fontSize = 12.sp, textAlign = textAlign)
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun LanSendButton(enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, tween(120, easing = FastOutSlowInEasing), label = "lanSendPress")
    Box(
        Modifier
            .size(42.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (enabled) MobileColors.Accent else MobileColors.CanvasDeep)
            .border(1.dp, if (enabled) MobileColors.Accent else MobileColors.Line, CircleShape)
            .clickable(onClick = onClick, interactionSource = interaction, indication = null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.Send,
            contentDescription = "发送弹幕",
            tint = if (enabled) Color.White else MobileColors.Subtle,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 已连接后的 4 个功能入口：沿用原「连接前卡片徽章」的实体卡片样式，明确可点。 */
@Composable
private fun LanActionChip(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) MobileColors.SoftAccent else MobileColors.CanvasDeep)
            .border(
                0.8.dp,
                if (active) MobileColors.AccentBorder else MobileColors.Line,
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) MobileColors.Accent else MobileColors.SoftAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (active) MobileColors.AccentText else MobileColors.Accent,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            label,
            color = if (active) MobileColors.AccentText else MobileColors.Ink,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * 方案 C · 悬浮玻璃胶囊进度条：
 * 时间与进度包进同一枚磨砂玻璃胶囊，1dp 细描边 + 顶部内高光 + 双环游标；
 * 进度以电视心跳（1.5s）为锚点逐帧线性外推，单调不回撤，缓冲/暂停立即冻结，
 * 不出现「前冲又回撤」；拖动时游标放大、时间高亮并节流下发 SEEK 到电视对应秒数。
 */
@Composable
private fun LanGlassProgressCapsule(
    positionMs: Long,
    durationMs: Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
) {
    val latest = rememberUpdatedState(Triple(positionMs, durationMs, playing))
    val shownMs = remember { mutableLongStateOf(positionMs) }
    var dragging by remember { mutableStateOf(false) }
    var dragRatio by remember { mutableFloatStateOf(0f) }
    val draggingNow = rememberUpdatedState(dragging)
    // 松手后先钉在用户拖到的位置，等电视心跳把新 pos 追上来再交还外推，
    // 避免「松手→弹回旧位置→下一拍心跳再猛跳到目标」的回跳。
    var settleTargetMs by remember { mutableLongStateOf(-1L) }
    var settleUntil by remember { mutableLongStateOf(0L) }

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
            val (pos, dur, isPlaying) = latest.value
            if (dur <= 0L) {
                displayMs = -1L
                lastDur = 0L
                lastPos = -1L
                posStallMs = 0L
                shownMs.value = 0L
            } else if (settleTargetMs >= 0L) {
                // 心跳已追到目标附近或接管超时，交还正常线性外推
                if (kotlin.math.abs(pos - settleTargetMs) < 2_000L ||
                    System.currentTimeMillis() > settleUntil
                ) {
                    settleTargetMs = -1L
                    displayMs = pos
                    lastDur = dur
                    lastPos = pos
                    posStallMs = 0L
                } else {
                    displayMs = settleTargetMs
                    shownMs.value = displayMs.coerceIn(0L, dur)
                    withFrameNanos { }
                    continue
                }
            }
            if (dur > 0L) {
                // 首次、切集（时长变化）或大幅跳变（seek / 跨端同步）才重新锚定真实位置
                if (lastDur != dur || displayMs < 0L || kotlin.math.abs(pos - displayMs) > 3_000L) {
                    displayMs = pos
                    lastDur = dur
                }
                // 心跳正常时（1.5s 一拍）posStallMs 不超过 1.5s，显示最多领先 1.6s；
                // 心跳偶发漏拍/调度停顿时（STATE_REQUEST 兜底要 4.5s 才触发），
                // 允许继续按帧外推最多领先 5s，避免电视还在播而手机连接面板进度条被钉死；
                // 暂停/缓冲/拖动仍严格冻结。
                posStallMs = if (pos == lastPos) posStallMs + dt else 0L
                lastPos = pos
                val normalCeiling = (pos + 1_600L).coerceAtMost(dur)
                val ceiling = if (isPlaying && !draggingNow.value && posStallMs > 1_500L)
                    (pos + 5_000L).coerceAtMost(dur)
                else normalCeiling
                displayMs = if (isPlaying && !draggingNow.value) (displayMs + dt).coerceAtMost(ceiling)
                else displayMs.coerceAtMost(normalCeiling)
                shownMs.value = displayMs.coerceIn(0L, dur)
            }
            withFrameNanos { }
        }
    }

    val ratio = if (dragging) dragRatio.coerceIn(0f, 1f)
    else if (durationMs > 0L) (shownMs.value.toFloat() / durationMs).coerceIn(0f, 1f)
    else 0f
    val displayTime = if (dragging) (ratio * durationMs).toLong() else shownMs.value
    val gold = MobileColors.Gold
    val accentBright = MobileColors.AccentBright
    val ink = MobileColors.Ink
    val muted = MobileColors.Muted
    val line = MobileColors.Line
    val isDark = LocalMobilePalette.current.isDark

    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, line, RoundedCornerShape(24.dp))
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 内高光：胶囊顶部一条极细柔光，玻璃质感（日间换成主题浅色以免发白）
        Box(
            Modifier
                .fillMaxWidth(0.86f)
                .height(1.dp)
                .clip(RoundedCornerShape(1.dp))
                .align(Alignment.TopCenter)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.85f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        // 时间 · 进度条 · 时间
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatLanTime(displayTime),
                color = if (dragging) ink else ink.copy(alpha = 0.92f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(10.dp))
            // 命中区与 Canvas 完全同宽同坐标：pointerInput 挂在进度条 Box 上，
            // 不再把外层胶囊的 16dp 左右 padding 算进去，拖动定位与游标视觉零偏移。
            Box(
                Modifier
                    .weight(1f)
                    .height(28.dp)
                    .pointerInput(durationMs) {
                        // 位置(target) 与发送时刻(now) 必须分开记录：曾混用一个变量，
                        // 导致 epoch 毫秒与视频毫秒相减恒大于阈值，节流失效、拖拽刷屏 SEEK。
                        var lastSentTarget = -1L
                        var lastSentAt = 0L
                        fun seekAt(x: Float, width: Int) {
                            val r = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            dragRatio = r
                            val target = (r * durationMs).toLong()
                            val now = System.currentTimeMillis()
                            if (kotlin.math.abs(target - lastSentTarget) > 800L && now - lastSentAt > 120L) {
                                lastSentTarget = target
                                lastSentAt = now
                                onSeek(target)
                            }
                        }
                        fun settle() {
                            dragging = false
                            // 松手钉住目标：先顶住不弹回，等心跳把新 pos 追上来再无缝交还外推。
                            val target = (dragRatio * durationMs).toLong()
                            if (target >= 0L) {
                                shownMs.value = target.coerceIn(0L, durationMs)
                                settleTargetMs = target
                                settleUntil = System.currentTimeMillis() + 4_000L
                                // 最后落点若与上次节流发送不同，补发一次，确保与电视最终对齐。
                                if (kotlin.math.abs(target - lastSentTarget) > 200L) onSeek(target)
                            }
                            lastSentTarget = -1L
                            lastSentAt = 0L
                        }
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragging = true
                                settleTargetMs = -1L
                                lastSentTarget = -1L
                                lastSentAt = 0L
                                seekAt(it.x, size.width)
                            },
                            onDragEnd = { settle() },
                            onDragCancel = { settle() },
                        ) { change, _ -> seekAt(change.position.x, size.width) }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cy = size.height / 2f
                    val barH = 4.dp.toPx()
                    drawRoundRect(
                        color = line.copy(alpha = 0.9f),
                        topLeft = Offset(0f, cy - barH / 2f),
                        size = Size(size.width, barH),
                        cornerRadius = CornerRadius(barH / 2f),
                    )
                    val filled = (size.width * ratio).coerceIn(0f, size.width)
                    if (filled > 0f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(gold, accentBright)),
                            topLeft = Offset(0f, cy - barH / 2f),
                            size = Size(filled, barH),
                            cornerRadius = CornerRadius(barH / 2f),
                        )
                    }
                    val cx = filled.coerceIn(0f, size.width)
                    val outerR = if (dragging) 8.5.dp.toPx() else 6.5.dp.toPx()
                    val innerR = if (dragging) 4.5.dp.toPx() else 3.dp.toPx()
                    // 双环游标：外环半透柔光 + 内环实心
                    drawCircle(color = Color.White.copy(alpha = 0.28f), radius = outerR, center = Offset(cx, cy))
                    drawCircle(color = Color.White, radius = innerR, center = Offset(cx, cy))
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                formatLanTime(durationMs),
                color = muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 遥控抽屉：环形方向盘 + 确定 + 音量 + 返回，凑齐一台实体遥控器。 */
@Composable
private fun LanRemoteCard(
    volume: Int,
    onVolume: (Int) -> Unit,
    onKey: (Int) -> Unit,
    onCollapse: () -> Unit,
) {
    LanSectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("遥控", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text("滑动圆盘移动焦点，下方调音量", color = MobileColors.Muted, fontSize = 11.sp)
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(99.dp))
                    .clickable(onClick = onCollapse)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("收起", color = MobileColors.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(16.dp))
        LanRemoteDial(onKey = onKey)
        Spacer(Modifier.height(14.dp))
        LanRemoteVolumeRow(volume = volume, onVolume = onVolume)
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .height(38.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(MobileColors.CanvasDeep)
                .border(1.dp, MobileColors.Line, RoundedCornerShape(99.dp))
                .clickable { onKey(KeyEvent.KEYCODE_BACK) }
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = MobileColors.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("返回", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** 环形触控盘：在盘上滑动即连续发方向键，中心实心「确定」；手势节流 140ms 连发。 */
@Composable
private fun ColumnScope.LanRemoteDial(onKey: (Int) -> Unit) {
    var activeDir by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun fire(code: Int, dir: Int) {
        activeDir = dir
        onKey(code)
        scope.launch {
            delay(260)
            if (activeDir == dir) activeDir = 0
        }
    }
    val accentColor = MobileColors.Accent
    val mutedColor = MobileColors.Muted
    val dirColor = { dir: Int -> if (activeDir == dir) accentColor else mutedColor }
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .size(188.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(MobileColors.SoftAccent.copy(alpha = 0.55f), MobileColors.CanvasDeep),
                ),
            )
            .border(1.dp, MobileColors.Line, CircleShape)
            .pointerInput(onKey) {
                var accX = 0f
                var accY = 0f
                var lastAt = 0L
                detectDragGestures(
                    onDragStart = { accX = 0f; accY = 0f; lastAt = 0L },
                    onDragEnd = { accX = 0f; accY = 0f },
                    onDragCancel = { accX = 0f; accY = 0f },
                ) { change, dragAmount ->
                    change.consume()
                    accX += dragAmount.x
                    accY += dragAmount.y
                    val now = System.currentTimeMillis()
                    val threshold = 20.dp.toPx()
                    if (now - lastAt >= 140L &&
                        (kotlin.math.abs(accX) >= threshold || kotlin.math.abs(accY) >= threshold)
                    ) {
                        val code: Int
                        val dir: Int
                        if (kotlin.math.abs(accX) >= kotlin.math.abs(accY)) {
                            if (accX > 0) { code = KeyEvent.KEYCODE_DPAD_RIGHT; dir = 4 } else { code = KeyEvent.KEYCODE_DPAD_LEFT; dir = 3 }
                            accX = 0f
                        } else {
                            if (accY > 0) { code = KeyEvent.KEYCODE_DPAD_DOWN; dir = 2 } else { code = KeyEvent.KEYCODE_DPAD_UP; dir = 1 }
                            accY = 0f
                        }
                        lastAt = now
                        fire(code, dir)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("⌃", color = dirColor(1), fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        Text("⌄", color = dirColor(2), fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        Text("‹", color = dirColor(3), fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp))
        Text("›", color = dirColor(4), fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp))
        Box(
            Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(MobileColors.Accent)
                .clickable { onKey(KeyEvent.KEYCODE_DPAD_CENTER) },
            contentAlignment = Alignment.Center,
        ) {
            Text("确定", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 音量并入遥控：3dp 细轨 + 双环游标 + 两端 ±5 微调 + 图标静音，与进度条同一套视觉语言。 */
@Composable
private fun LanRemoteVolumeRow(
    volume: Int,
    onVolume: (Int) -> Unit,
) {
    var local by remember { mutableIntStateOf(if (volume in 0..100) volume else 50) }
    var lastNonZero by remember { mutableIntStateOf(if (volume in 1..100) volume else 50) }
    var lastInteractAt by remember { mutableStateOf(0L) }
    LaunchedEffect(volume) {
        if (volume in 0..100 && System.currentTimeMillis() - lastInteractAt > 1_500L) {
            local = volume
            if (volume > 0) lastNonZero = volume
        }
    }
    fun apply(target: Int) {
        val v = target.coerceIn(0, 100)
        local = v
        if (v > 0) lastNonZero = v
        lastInteractAt = System.currentTimeMillis()
        onVolume(v)
    }
    val lineColor = MobileColors.Line
    val accentColor = MobileColors.Accent
    val softAccent = MobileColors.SoftAccent
    val inkColor = MobileColors.Ink
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LanVolumeStepButton("−") { apply(local - 5) }
        Spacer(Modifier.width(8.dp))
        Icon(
            if (local == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = if (local == 0) "取消静音" else "静音",
            tint = MobileColors.Muted,
            modifier = Modifier
                .size(17.dp)
                .clickable { apply(if (local == 0) lastNonZero else 0) },
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(26.dp)
                .pointerInput(Unit) {
                    var lastSent = -1
                    var lastAt = 0L
                    fun applyAt(x: Float, width: Int) {
                        val target = ((x / width.coerceAtLeast(1)).coerceIn(0f, 1f) * 100).toInt()
                        val now = System.currentTimeMillis()
                        local = target
                        if (target > 0) lastNonZero = target
                        lastInteractAt = now
                        if (target != lastSent && now - lastAt > 100L) {
                            lastSent = target
                            lastAt = now
                            onVolume(target)
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { lastSent = -1; lastAt = 0L; applyAt(it.x, size.width) },
                        onDragEnd = { onVolume(local) },
                        onDragCancel = { onVolume(local) },
                    ) { change, _ -> applyAt(change.position.x, size.width) }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cy = size.height / 2f
                val barH = 3.dp.toPx()
                drawRoundRect(
                    color = lineColor,
                    topLeft = Offset(0f, cy - barH / 2f),
                    size = Size(size.width, barH),
                    cornerRadius = CornerRadius(barH / 2f),
                )
                val filled = (size.width * (local / 100f)).coerceIn(0f, size.width)
                if (filled > 0f) {
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(0f, cy - barH / 2f),
                        size = Size(filled, barH),
                        cornerRadius = CornerRadius(barH / 2f),
                    )
                }
                val cx = filled.coerceIn(0f, size.width)
                drawCircle(color = softAccent, radius = 6.dp.toPx(), center = Offset(cx, cy))
                drawCircle(color = inkColor, radius = 2.5.dp.toPx(), center = Offset(cx, cy))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "$local%",
            color = MobileColors.AccentText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(36.dp),
            textAlign = TextAlign.Right,
        )
        Spacer(Modifier.width(8.dp))
        LanVolumeStepButton("+") { apply(local + 5) }
    }
}

@Composable
private fun LanVolumeStepButton(symbol: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * 手机副屏选集弹窗：
 * 顶部多季时先给选季签（点季签只换面板列表、点集才让电视真正切季），
 * 再用横排「段胶囊」做导航指示器（1–42 / 43–84 …），点哪段下方立即平滑滚到哪段；
 * 下方是 6 列 LazyVerticalGrid 全量连续滚动，滚动时段胶囊自动跟随高亮，
 * 打开即定位当前集，不再需要点 ◀/▶ 反复翻段。
 */
@Composable
private fun LanEpisodeSheet(
    vm: AppViewModel,
    seriesId: String,
    episodes: List<String>,
    currentIndex: Int,
    onPick: (Int) -> Unit,
    onSeason: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var seasons by remember(seriesId) { mutableStateOf(emptyList<com.hongguotv.core.SeasonEntry>()) }
    var previewSeason by remember(seriesId) { mutableStateOf<com.hongguotv.core.SeasonEntry?>(null) }
    var previewEpisodes by remember(seriesId) { mutableStateOf(emptyList<String>()) }
    var previewLoading by remember(seriesId) { mutableStateOf(false) }
    val detailScope = rememberCoroutineScope()
    var previewToken by remember(seriesId) { mutableIntStateOf(0) }
    LaunchedEffect(seriesId) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { vm.repository.seasons(seriesId) }.getOrDefault(emptyList())
        }
        seasons = loaded
    }
    val shownEpisodes = if (previewSeason != null) previewEpisodes else episodes
    val columns = 6
    val cellHeight = 40.dp
    val cellGap = 8.dp
    val maxGridHeight = 352.dp
    // 取能完整放下的最大行数：n 行占 n*cellHeight + (n-1)*cellGap，
    // 352dp 下是 7 行 = 328dp；网格高度精确到整行，杜绝底部露出半行集按钮。
    val visibleRows = ((maxGridHeight + cellGap) / (cellHeight + cellGap)).toInt().coerceAtLeast(1)
    val gridHeight = cellHeight * visibleRows + cellGap * (visibleRows - 1)
    // 一段正好对应面板一屏能完整看到的集数：6 列 × 7 行 = 42 集，
    // 段胶囊上的「1–42 / 43–84 …」与实际一屏一致，不会错位。
    val segmentSize = columns * visibleRows
    val segmentCount = (shownEpisodes.size + segmentSize - 1) / segmentSize
    val gridState = rememberLazyGridState()
    val segmentListState = rememberLazyListState()
    var activeSegment by remember { mutableIntStateOf(0) }
    var suppressSegmentSync by remember { mutableStateOf(false) }
    // 向下连续滑集时，让横滚段胶囊自动跟随当前段滚进可视区；
    // 到达最后一段时 animateScrollToItem 会滚到横滚最右端，让最右那枚胶囊完整露出。
    LaunchedEffect(activeSegment, segmentCount) {
        if (segmentCount > 1) {
            segmentListState.animateScrollToItem(activeSegment.coerceIn(0, segmentCount - 1))
        }
    }
    // 打开即定位当前集；切换预览季时回到顶部
    LaunchedEffect(previewSeason, shownEpisodes.size) {
        if (previewSeason == null && shownEpisodes.isNotEmpty()) {
            val target = currentIndex.coerceIn(0, shownEpisodes.lastIndex)
            gridState.scrollToItem(target / columns * columns)
            activeSegment = target / segmentSize
        } else {
            gridState.scrollToItem(0)
            activeSegment = 0
        }
    }
    // 连续滚动时按「最后可见的一集」推导当前段，并在滑到底部时强制高亮最后一段：
    // 若沿用 firstVisibleItemIndex，最后一屏的首行往往还在倒数第二段，
    // 最后一段胶囊就永远亮不起来、也滚不到最右。
    LaunchedEffect(gridState, segmentSize, segmentCount, shownEpisodes.size) {
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (shownEpisodes.isNotEmpty() && lastVisible >= shownEpisodes.lastIndex) {
                segmentCount - 1
            } else {
                (lastVisible / segmentSize).coerceIn(0, (segmentCount - 1).coerceAtLeast(0))
            }
        }.collect { seg ->
            if (!suppressSegmentSync) activeSegment = seg
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 580.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MobileColors.Card)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("选集", color = MobileColors.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "共 ${shownEpisodes.size} 集 · 当前第 ${currentIndex + 1} 集",
                        color = MobileColors.Muted,
                        fontSize = 12.sp,
                    )
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MobileColors.CanvasDeep)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, null, tint = MobileColors.Muted, modifier = Modifier.size(18.dp))
                }
            }
            // 选季签：多季才显示。当前季高亮；点其它可播季只换面板列表，点集才切季播放。
            if (seasons.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    seasons.forEach { entry ->
                        val isPlayingSeason = entry.series.id == seriesId
                        val isPreview = previewSeason?.series?.id == entry.series.id
                        val active = if (previewSeason != null) isPreview else isPlayingSeason
                        val playable = !entry.upcoming
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        active -> MobileColors.Accent
                                        playable -> MobileColors.CanvasDeep
                                        else -> Color.Transparent
                                    },
                                )
                                .border(
                                    1.dp,
                                    if (active) MobileColors.Accent else MobileColors.Line,
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable(enabled = playable) {
                                    val token = ++previewToken
                                    if (isPlayingSeason) {
                                        previewSeason = null
                                        previewEpisodes = emptyList()
                                        previewLoading = false
                                    } else {
                                        previewSeason = entry
                                        previewLoading = true
                                        detailScope.launch {
                                            val detail = withContext(Dispatchers.IO) {
                                                runCatching { vm.repository.detail(entry.series.id) }.getOrNull()
                                            }
                                            // 迟到结果丢弃：用户可能已点别的季或关掉面板。
                                            if (previewToken == token) {
                                                previewLoading = false
                                                if (!detail?.episodes.isNullOrEmpty()) previewEpisodes = detail.episodes
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                if (entry.upcoming) "${entry.label} · 待上线" else entry.label,
                                color = when {
                                    active -> Color.White
                                    playable -> MobileColors.Ink
                                    else -> MobileColors.Subtle
                                },
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                if (previewSeason != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (previewLoading) "正在加载 ${previewSeason?.label}…" else "预览 ${previewSeason?.label} · 点下方集数即让电视切季播放",
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            // 段胶囊导航：点哪段下方直接平滑滚到哪段，向下滑集时当前段胶囊自动进入可视区
            if (segmentCount > 1) {
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    state = segmentListState,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    items(segmentCount) { seg ->
                        val segStart = seg * segmentSize + 1
                        val segEnd = minOf((seg + 1) * segmentSize, shownEpisodes.size)
                        val active = seg == activeSegment
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (active) MobileColors.Accent else MobileColors.CanvasDeep)
                                .border(
                                    1.dp,
                                    if (active) MobileColors.Accent else MobileColors.Line,
                                    RoundedCornerShape(99.dp),
                                )
                                .clickable {
                                    // 平滑滚段期间暂不按中间可见项改高亮，避免胶囊来回跳。
                                    suppressSegmentSync = true
                                    activeSegment = seg
                                    detailScope.launch {
                                        gridState.animateScrollToItem(seg * segmentSize)
                                        suppressSegmentSync = false
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "$segStart–$segEnd",
                                color = if (active) Color.White else MobileColors.Ink,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // 6 列全量懒加载：连续无缝滚动，跨段无断点
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(gridHeight),
                verticalArrangement = Arrangement.spacedBy(cellGap),
                horizontalArrangement = Arrangement.spacedBy(cellGap),
            ) {
                items(shownEpisodes.size) { idx ->
                    val current = previewSeason == null && idx == currentIndex
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(cellHeight)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (current) MobileColors.Accent else MobileColors.CanvasDeep)
                            .border(1.dp, if (current) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(10.dp))
                            .clickable {
                                val p = previewSeason
                                if (p != null && p.series.id != seriesId) onSeason(p.series.id, idx)
                                else onPick(idx)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${idx + 1}",
                            color = if (current) Color.White else MobileColors.Ink,
                            fontSize = 13.sp,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LanSectionCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        content()
    }
}

@Composable
private fun LanPrimaryButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        // 实心 Accent 上必须用白字，否则浅色主题 AccentText 与背景几乎同色、看不清。
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** 高对比实心连接按钮：白字 + 图标，就绪时流光轻扫、按下微缩回弹；未就绪降为灰底但仍可点出提示。 */
@Composable
private fun LanConnectButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    filled: Boolean = true,
) {
    val fg = if (filled) Color.White else MobileColors.Muted
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "lanConnectPress",
    )
    val shine = rememberInfiniteTransition(label = "lanConnectShine")
    val shimmer by shine.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "lanConnectShimmer",
    )
    Box(
        modifier
            .heightIn(min = if (compact) 40.dp else 50.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(RoundedCornerShape(12.dp))
            .background(if (filled) MobileColors.Accent else MobileColors.CanvasDeep)
            .border(
                1.dp,
                if (filled) MobileColors.Accent else MobileColors.Line,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick, interactionSource = interaction, indication = null),
        contentAlignment = Alignment.Center,
    ) {
        if (filled) {
            Canvas(Modifier.matchParentSize()) {
                val x = (-0.35f + shimmer * 1.7f) * size.width
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.16f),
                            Color.Transparent,
                        ),
                        startX = x - size.width * 0.22f,
                        endX = x + size.width * 0.22f,
                    ),
                    topLeft = Offset(x - size.width * 0.22f, 0f),
                    size = Size(size.width * 0.44f, size.height),
                )
            }
        }
        Row(
            Modifier.padding(horizontal = if (compact) 14.dp else 18.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Cast, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = fg, fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun lanTextFieldColors() = TextFieldDefaults.colors(
    focusedTextColor = MobileColors.Ink,
    unfocusedTextColor = MobileColors.Ink,
    focusedContainerColor = MobileColors.CanvasDeep,
    unfocusedContainerColor = MobileColors.CanvasDeep,
    focusedIndicatorColor = MobileColors.Accent,
    // 未聚焦也要有可见描边，与下方 6 格配对码的边框保持一致，否则用户看不出这是输入框。
    unfocusedIndicatorColor = MobileColors.Muted.copy(alpha = 0.55f),
    focusedLabelColor = MobileColors.Accent,
    unfocusedLabelColor = MobileColors.Muted,
    cursorColor = MobileColors.Accent,
)

private fun formatLanTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val m = total / 60L
    val s = total % 60L
    return "%02d:%02d".format(m, s)
}

/** 连接电视页常驻入口：连接任意安卓电视（ADB 直连），连接后直接显示 ADB 状态，与主页不割裂。 */
@Composable
private fun AdbEntryCard(onClick: () -> Unit) {
    val adb by com.hongguotv.nativeapp.AdbLink.status.collectAsStateWithLifecycle()
    Row(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.SoftAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Tv, null, tint = MobileColors.Accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (adb.connected) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Accent),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (adb.connected) "ADB 已连接 · ${adb.deviceModel.ifBlank { "Android TV" }}" else "连接任意安卓电视",
                    color = MobileColors.Ink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                if (adb.connected) "遥控与安装已就绪，点此管理" else "开启电视 ADB / 无线调试，未装红果TV 也能遥控与安装",
                color = MobileColors.Muted,
                fontSize = 11.sp,
            )
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Accent, modifier = Modifier.size(17.dp))
    }
}
