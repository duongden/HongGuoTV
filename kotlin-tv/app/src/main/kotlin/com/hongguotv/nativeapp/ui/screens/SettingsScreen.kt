// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.DnsProvider
import com.hongguotv.core.DnsSettings
import com.hongguotv.core.JsConcurrency
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.core.VideoRotation
import com.hongguotv.core.RotationScope
import com.hongguotv.nativeapp.DeviceForm
import com.hongguotv.nativeapp.DeviceFormDetector
import com.hongguotv.nativeapp.DeviceFormPrefs
import com.hongguotv.nativeapp.DisplayMode
import com.hongguotv.nativeapp.HeroSource
import com.hongguotv.nativeapp.PlaybackExtras
import com.hongguotv.nativeapp.ui.components.AppDialog
import com.hongguotv.nativeapp.ui.components.ButtonTone
import com.hongguotv.nativeapp.ui.components.PulseDots
import com.hongguotv.nativeapp.ui.components.Choice
import com.hongguotv.nativeapp.ui.components.ChoiceDialog
import com.hongguotv.nativeapp.ui.components.RotationDialog
import com.hongguotv.nativeapp.ui.components.SliderDialog
import com.hongguotv.nativeapp.ui.components.ComponentLicenseDialog
import com.hongguotv.nativeapp.ui.components.SoftwareInfoDialog
import com.hongguotv.nativeapp.ui.components.TvButton
import com.hongguotv.nativeapp.ui.data.ApiStatusState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.RemoteKey
import com.hongguotv.nativeapp.ui.data.ScriptUpdateState
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot
import com.hongguotv.nativeapp.ui.data.videoInfoLabel
import com.hongguotv.nativeapp.ui.nav.Tab
import com.hongguotv.nativeapp.ui.player.FeedHistoryPolicy
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private enum class SettingsSection(val label: String, val icon: ImageVector) {
    PLAYBACK("播放", Icons.Rounded.PlayCircle),
    DANMAKU("弹幕", Icons.Rounded.Subtitles),
    APPEARANCE("显示", Icons.Rounded.Palette),
    CONTROL("按键", Icons.Rounded.Gamepad),
    LAYOUT("布局", Icons.Rounded.Dashboard),
    NETWORK("网络", Icons.Rounded.Wifi),
    DATA("数据", Icons.Rounded.Storage),
    ABOUT("关于", Icons.Rounded.Info),
}

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    snapshot: SettingsSnapshot,
    versionName: String,
    modifier: Modifier = Modifier,
    onApiStatus: () -> Unit = {},
    /** 从播放页「弹幕设置」进来时直接落到弹幕栏；消费后由调用方清空。 */
    initialSection: String? = null,
    onInitialSectionConsumed: () -> Unit = {},
    /** 顶栏「设置」按「下」进入时的落点：分类导轨的当前项。 */
    entryFocus: FocusRequester? = null,
    /** 分类导轨最上面一项按「上」回到顶栏导航项。 */
    upFocus: FocusRequester? = null,
) {
    var section by remember { mutableStateOf(SettingsSection.PLAYBACK) }
    LaunchedEffect(initialSection) {
        if (!initialSection.isNullOrBlank()) {
            section = SettingsSection.entries.firstOrNull { it.name.equals(initialSection, ignoreCase = true) }
                ?: SettingsSection.PLAYBACK
            onInitialSectionConsumed()
        }
    }
    val context = LocalContext.current
    var showPlaybackDiagnostics by remember { mutableStateOf(false) }
    var diagnosticsText by remember { mutableStateOf("") }
    val apiStatus by vm.apiStatus.collectAsStateWithLifecycle()
    val feedHistoryPolicy by vm.feedHistoryPolicy.collectAsStateWithLifecycle()
    val scriptUpdate by vm.scriptUpdate.collectAsStateWithLifecycle()
    val navLayout by vm.navLayout.collectAsStateWithLifecycle()
    val rotation by vm.rotation.collectAsStateWithLifecycle()
    val rotationProgress by vm.rotationProgress.collectAsStateWithLifecycle()
    val rotationCountdown by vm.rotationRestartCountdown.collectAsStateWithLifecycle()
    // 冷启动那次检测被系统打断时，进入网络栏补一次。
    LaunchedEffect(section) {
        if (section == SettingsSection.NETWORK && !apiStatus.running && apiStatus.okCount == 0 && apiStatus.failedCount == 0) {
            vm.refreshApiStatus()
        }
    }
    var choice by remember { mutableStateOf<ChoiceRequest?>(null) }
    // 界面模式用 Compose 状态驱动，写入偏好后立即同步这里，保证「电视 / 自动」这类
    // 不重建 Activity 的选项也能当场刷新 SettingRow 的显示值（不再依赖组合期直读
    // SharedPreferences 恰好被重组到）。退出设置页再进来仍从偏好读取，保持一致。
    var displayMode by remember { mutableStateOf(DeviceFormPrefs.readMode(context)) }
    var showMergeRules by remember { mutableStateOf(false) }
    var showFocusDetail by remember { mutableStateOf(false) }
    var showRotationDialog by remember { mutableStateOf(false) }
    // 设备身份轮换专用弹窗：拉取耗时，点确定后不关闭，内部走「确定→加载中→完成/失败」。
    var showDeviceRotation by remember { mutableStateOf(false) }
    var slider by remember { mutableStateOf<SliderRequest?>(null) }
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    var blockEditor by remember { mutableStateOf(false) }
    var customDns by remember { mutableStateOf(false) }
    var showComponents by remember { mutableStateOf(false) }
    var showSoftwareInfo by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var shortcutPicker by remember { mutableStateOf(false) }
    var shortcutRename by remember { mutableStateOf<com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut?>(null) }

    // 导航次序「抓起-放下」：grabbedKey 为当前被抓起的条目；其余条目焦点正常流动。
    var grabbedKey by remember { mutableStateOf<String?>(null) }
    // 抓起那一刻的原始位置；返回键要「放回原位 + 焦点跟随回原位」时用它。
    var grabOriginIndex by remember { mutableStateOf(-1) }
    // 次序行按显示位置绑定 FocusRequester：条目移动后用「新位置」的 requester 把光标带回
    // 被抓条目（无 key item 按位置复用，必须显式指定，否则光标停在旧位置）。
    val orderRequesters = remember { mutableMapOf<Int, FocusRequester>() }
    // 抓起移动后要聚焦的「新位置」；用 LaunchedEffect 在重组完成后再请求，
    // 直接按键回调里请求时 requester 仍 attach 在旧节点，焦点会落错位置。
    var grabFocusIndex by remember { mutableStateOf(-1) }
    LaunchedEffect(grabFocusIndex) {
        val target = grabFocusIndex
        if (target >= 0) {
            runCatching { orderRequesters[target]?.requestFocus() }
            grabFocusIndex = -1
        }
    }
    // 分类/显隐变化会让次序条目增减，及时清掉失效的抓起态，避免悬空 requester。
    LaunchedEffect(section) {
        grabbedKey = null
        grabOriginIndex = -1
    }
    // 抓起态的分层返回：本 BackHandler 比 HongguoApp 顶层那个 route 返回更深、注册更晚，
    // 优先消费返回键。第一下只「放回原位」（条目移回、焦点跟随），不退出设置页；
    // 抓起态已清空后，返回键才会冒泡到顶层退出，形成有层次的返回。
    BackHandler(enabled = grabbedKey != null) {
        val key = grabbedKey
        if (key != null) {
            val keys = navLayout.orderedKeys().toMutableList()
            val current = keys.indexOf(key)
            val origin = grabOriginIndex
            if (current >= 0 && origin >= 0 && current != origin) {
                val step = if (current > origin) -1 else 1
                repeat(kotlin.math.abs(current - origin)) { vm.moveNavKey(key, step) }
            }
            grabbedKey = null
            if (origin >= 0) grabFocusIndex = origin
        }
    }

    // 右侧内容区焦点锚点：分类导轨按「右/下」时精确落到内容区首个可聚焦项；
    // 聚焦组内请求焦点会自动交给组内第一个可聚焦子项。
    val contentFocus = remember { FocusRequester() }
    // 应用直达操作完成后回焦：新增/改名落到「那一条」直达应用，取消/失败再退回添加按钮。
    val shortcutReturnFocus = remember { FocusRequester() }
    // 每条直达应用按 id 绑定 requester，供操作后精确落回该项。
    val shortcutRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var shortcutFocusId by remember { mutableStateOf<String?>(null) }
    var shortcutFocusTick by remember { mutableStateOf(0) }
    LaunchedEffect(shortcutFocusTick) {
        if (shortcutFocusTick > 0) {
            val id = shortcutFocusId
            // 优先落到指定直达项；没有指定或 attach 失败时退回添加按钮，再退回内容区锚点。
            var ok = false
            if (id != null) {
                val req = shortcutRequesters[id]
                if (req != null) ok = runCatching { req.requestFocus() }.isSuccess
            }
            if (!ok) ok = runCatching { shortcutReturnFocus.requestFocus() }.isSuccess
            if (!ok) runCatching { contentFocus.requestFocus() }
            shortcutFocusId = null
        }
    }
    // 切换反馈只在绘制层做(alpha)，动画值仅在 graphicsLayer lambda 内读取，
    // 不参与 measure/placement、不触发重组，避免重现 LazyList 二次 place 崩溃。
    val sectionEnter = remember { Animatable(0f) }
    LaunchedEffect(section) {
        sectionEnter.snapTo(0f)
        sectionEnter.animateTo(1f, tween(220))
    }
    val sections = SettingsSection.entries
    val railScroll = rememberScrollState()

    Row(modifier.fillMaxSize()) {
        // 左侧分类导轨：标题区固定不滚，只有下方分类列表可滚。
        // 界面缩放放大（userScale 可达 200%）时分类项总高超屏，滚动容器会在焦点项
        // 移出视口时自动 bringIntoView，上下键照常遍历、光标所在项始终可见；
        // 标题固定则避免整栏跟着滚走、视觉上晃动。
        Column(
            Modifier
                .width(d(240))
                .fillMaxHeight()
                .padding(start = ui.gutter, top = d(96), bottom = d(40)),
        ) {
            Text("设置", style = MaterialTheme.typography.displaySmall, color = Paper.Pure, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(d(4)))
            Text("偏好会保存在本机", style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
            Spacer(Modifier.height(d(24)))
            // 只有分类列表滚动；weight(1f) 占满标题以下的剩余高度，滚动约束在此层生效。
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(railScroll),
                verticalArrangement = Arrangement.spacedBy(d(6)),
            ) {
                sections.forEachIndexed { index, item ->
                    val atTop = index == 0
                    val atBottom = index == sections.lastIndex
                    SectionTab(
                        section = item,
                        selected = item == section,
                        onClick = { section = item },
                        // 「设置」按「下」时落在当前分类项上；分类项本身是导轨的焦点入口。
                        requester = if (item == section) entryFocus else null,
                        rightFocus = contentFocus,
                        // 末项按下没有下一个分类，直接交给内容区，避免焦点掉出去。
                        downFocus = if (atBottom) contentFocus else null,
                        // 首项按上回到顶栏导航项。
                        upFocus = if (atTop) upFocus else null,
                    )
                }
                Spacer(Modifier.height(d(12)))
                Text("红果 TV · $versionName", style = MaterialTheme.typography.labelSmall, color = Paper.Disabled)
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(end = ui.gutter, top = d(96), bottom = d(30))
                // 内容区自成焦点组：切换分类时旧行被移除，focusRestorer 会把焦点
                // 收回到组内仍存在的项，避免「换一栏后光标消失」。
                .focusRequester(contentFocus)
                // 焦点锁在内容区：上下方向走到顶/底时不再外逃到顶栏导航。
                // 只在"离开本组"时拦截 Up/Down，组内(次序↔显隐)的正常上下移动、
                // 以及左右切分类都不受影响，也不吞任何按键事件。
                .focusProperties {
                    onExit = {
                        when (requestedFocusDirection) {
                            FocusDirection.Up, FocusDirection.Down -> cancelFocusChange()
                            else -> Unit
                        }
                    }
                }
                .focusGroup()
                .focusRestorer()
                // 分类切换淡入：纯绘制层，不参与布局与焦点几何。
                .graphicsLayer { alpha = sectionEnter.value },
        ) {
            Text(
                section.label,
                style = MaterialTheme.typography.headlineMedium,
                color = Paper.Primary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(d(16)))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(d(8))) {
                when (section) {
                    SettingsSection.PLAYBACK -> playbackPanel(snapshot, vm, feedHistoryPolicy, { choice = it }, { slider = it })
                    SettingsSection.DANMAKU -> danmakuPanel(snapshot, vm, { choice = it }, { slider = it }, { blockEditor = true }, { confirm = it }, { showMergeRules = true })
                    SettingsSection.APPEARANCE -> appearancePanel(
                        snapshot = snapshot,
                        vm = vm,
                        displayMode = displayMode,
                        onChoice = { choice = it },
                        onSlider = { slider = it },
                        onRotation = { showRotationDialog = true },
                        onDisplayMode = { mode ->
                            // 真电视设备上切到「手机」界面：先弹确认，让用户选「试用一次」
                            // （下次冷启动自动回电视）还是「长期使用」（下次启动仍是手机）。
                            // 手机/平板硬件本就两端都能用，不必弹——选「手机」直接切回即可。
                            if (mode == DisplayMode.PHONE &&
                                DeviceFormDetector.hardwareForm(context) == DeviceForm.TV
                            ) {
                                choice = ChoiceRequest(
                                    title = "切换界面模式",
                                    description = "手机界面更适合触屏操作，当前设备用遥控器可能无法操作设置。请确认下次启动应用的界面：",
                                    choices = listOf(
                                        Choice("trial", "试用一次", "下次自动恢复到电视界面"),
                                        Choice("stay", "长期使用", "下次保持手机界面"),
                                    ),
                                    selected = "trial",
                                ) { answer ->
                                    DeviceFormPrefs.markPhoneTrial(context, answer == "trial")
                                    DeviceFormPrefs.writeMode(context, DisplayMode.PHONE)
                                    displayMode = DisplayMode.PHONE
                                    (context as? androidx.activity.ComponentActivity)?.recreate()
                                }
                            } else {
                                DeviceFormPrefs.markPhoneTrial(context, false)
                                DeviceFormPrefs.writeMode(context, mode)
                                displayMode = mode
                                // 选到手机界面时重建 Activity：TV 大屏界面切回触控界面。
                                if (DeviceFormDetector.resolveForm(context, mode) == DeviceForm.PHONE) {
                                    (context as? androidx.activity.ComponentActivity)?.recreate()
                                }
                            }
                        },
                    )
                    SettingsSection.CONTROL -> controlPanel(snapshot, vm) { choice = it }
                    SettingsSection.LAYOUT -> layoutPanel(
                        snapshot = snapshot,
                        navLayout = navLayout,
                        vm = vm,
                        onChoice = { choice = it },
                        grabbedKey = grabbedKey,
                        orderRequesters = orderRequesters,
                        onGrab = { key, fromIndex ->
                            grabbedKey = key
                            // 抓起瞬间记下原始位置，返回键据此放回原位。
                            if (key != null) grabOriginIndex = fromIndex
                        },
                        onMove = { key, delta, toIndex ->
                            vm.moveNavKey(key, delta)
                            grabFocusIndex = toIndex
                        },
                        shortcutReturnFocus = shortcutReturnFocus,
                        shortcutRequesters = shortcutRequesters,
                        onPickShortcut = { shortcutPicker = true },
                        onRename = { shortcutRename = it },
                        onShortcutChanged = { shortcutFocusTick++ },
                    )
                    SettingsSection.NETWORK -> networkPanel(
                        apiStatus = apiStatus,
                        script = scriptUpdate,
                        snapshot = snapshot,
                        vm = vm,
                        onApiStatus = onApiStatus,
                        onChoice = { choice = it },
                        onCustomDns = { customDns = true },
                    )
                    SettingsSection.DATA -> dataPanel(vm, rotation, { confirm = it }, { message = it }, { diagnosticsText = PlaybackDiagnostics.readAll(); showPlaybackDiagnostics = true }, { vm.resetRotationProgress(); showDeviceRotation = true })
                    SettingsSection.ABOUT -> aboutPanel(versionName, vm, { showSoftwareInfo = true }) { showComponents = true }
                }
            }
        }
    }

    if (showRotationDialog) {
        RotationDialog(
            scope = RotationScope.fromStored(snapshot.rotationScope),
            rotation = VideoRotation.fromStored(snapshot.screenRotation),
            onScope = { vm.setRotationScope(it) },
            onRotation = { vm.setScreenRotation(it) },
            onDismiss = { showRotationDialog = false },
        )
    }
    if (showMergeRules) {
        MergeRulesDialog(
            snapshot = snapshot,
            vm = vm,
            onChoice = { choice = it },
            onSlider = { slider = it },
            onOpenFocusDetail = { showFocusDetail = true },
            onDismiss = { showMergeRules = false },
        )
    }
    if (showFocusDetail) {
        FocusDetailDialog(
            snapshot = snapshot,
            vm = vm,
            onChoice = { choice = it },
            onSlider = { slider = it },
            onDismiss = { showFocusDetail = false },
        )
    }
    choice?.let { request ->
        ChoiceDialog(
            title = request.title,
            description = request.description,
            choices = request.choices,
            selected = request.selected,
            onSelect = { key ->
                // 先关当前弹窗，再执行回调：界面模式选「手机」时 onPick 会弹出
                // 「试用一次 / 长期使用」二级确认，若先 onPick 再置 null 会把二级弹窗冲掉。
                choice = null
                request.onPick(key)
            },
            onDismiss = { choice = null },
        )
    }
    slider?.let { request ->
        SliderDialog(
            title = request.title,
            value = request.value,
            min = request.min,
            max = request.max,
            step = request.step,
            format = request.format,
            onPreview = request.onPreview,
            stepLabel = request.stepLabel,
            onDismiss = {
                request.onDismiss()
                slider = null
            },
        )
    }
    confirm?.let { request ->
        AppDialog(
            title = request.title,
            message = request.message,
            confirmText = "确定",
            onConfirm = {
                request.onConfirm()
                confirm = null
            },
            onDismiss = { confirm = null },
        )
    }
    // 设备身份轮换专用弹窗：拉取要走 6 线路竞速、耗时数秒，点确定后不关闭，
    // 按钮依次显示「确认 → 加载中… → 完成（点击才重启）/重试」，让每一步都有反馈。
    if (showDeviceRotation) {
        val (messageText, confirmLabel, confirmEnabled, dismissLabel) = when (val p = rotationProgress) {
            is AppViewModel.RotationProgress.Idle ->
                RotationDialogCopy(
                    "将从云端设备身份池挑一个更不容易被接口限制的设备身份。重启应用后生效，收藏与观看历史不受影响。",
                    "确认", true, "取消"
                )
            is AppViewModel.RotationProgress.Loading ->
                RotationDialogCopy("正在从云端设备身份池挑一个更不容易被限制的设备身份，请稍候…", "加载中…", false, null)
            is AppViewModel.RotationProgress.Success ->
                RotationDialogCopy(
                    "${p.message}\n轮换设备身份成功，${rotationCountdown} 秒后自动重启，或点「完成」立即重启",
                    if (rotationCountdown > 0) "完成($rotationCountdown)" else "完成",
                    rotationCountdown >= 0,
                    null,
                )
            is AppViewModel.RotationProgress.Failure ->
                RotationDialogCopy("轮换失败：${p.message}\n可重试，或关闭后检查网络。", "重试", true, "关闭")
        }
        val busy = rotationProgress is AppViewModel.RotationProgress.Loading ||
            rotationProgress is AppViewModel.RotationProgress.Success
        val dialogContent: (@Composable () -> Unit)? = when (rotationProgress) {
            is AppViewModel.RotationProgress.Loading -> ({ PulseDots() })
            is AppViewModel.RotationProgress.Success -> ({ Text("✓", style = MaterialTheme.typography.headlineMedium, color = Paper.Pure) })
            is AppViewModel.RotationProgress.Failure -> ({ Text("✕", style = MaterialTheme.typography.headlineMedium, color = Rouge.Bright) })
            is AppViewModel.RotationProgress.Idle -> null
        }
        AppDialog(
            title = "轮换设备身份",
            message = messageText,
            confirmText = confirmLabel,
            dismissText = dismissLabel,
            confirmEnabled = confirmEnabled,
            onConfirm = {
                when (rotationProgress) {
                    is AppViewModel.RotationProgress.Failure,
                    is AppViewModel.RotationProgress.Idle -> vm.rotateDeviceIdentity()
                    // 成功态点「完成」才重启：把重启时机交给用户，不再自动 kill。
                    is AppViewModel.RotationProgress.Success -> vm.restartForRotation()
                    else -> Unit
                }
            },
            // 加载中/成功态禁止关闭（含返回键），避免用户以为中断了任务。
            onDismiss = {
                if (!busy) {
                    showDeviceRotation = false
                    vm.resetRotationProgress()
                }
            },
            content = dialogContent,
        )
    }
    if (blockEditor) {
        BlockedWordsDialog(
            words = snapshot.blockedWords,
            onAdd = { vm.addBlockedWord(it) },
            onRemove = { vm.removeBlockedWord(it) },
            onDismiss = { blockEditor = false },
        )
    }
    if (customDns) {
        DnsCustomDialog(
            current = snapshot.dnsCustom,
            onSave = { vm.setDnsCustom(it) },
            onDismiss = { customDns = false },
        )
    }
    if (shortcutPicker) {
        ShortcutPickerDialog(
            apps = remember { vm.launchableApps() },
            onPick = { label, pkg ->
                // 新增成功后直接落到新加的那一条直达应用；失败则清空目标退回添加按钮。
                shortcutFocusId = vm.addShortcut(label, pkg)
                shortcutFocusTick++
            },
            onDismiss = {
                // 不清 shortcutFocusId：点选应用时 onPick 会先设目标、紧接着走这里关闭弹窗，
                // 若在此清空会把新增项的回焦目标抹掉。成功回焦后 LaunchedEffect 会自行清零；
                // 纯取消时目标本就是 null，落到添加按钮，行为一致。
                shortcutPicker = false
                shortcutFocusTick++
            },
        )
    }
    shortcutRename?.let { target ->
        ShortcutRenameDialog(
            current = target.label,
            onSave = {
                vm.renameShortcut(target.id, it)
                // 改名后落回刚改的那一条直达应用。
                shortcutFocusId = target.id
                shortcutFocusTick++
            },
            onDismiss = {
                // 同上：保存时 onSave 已设回焦目标，这里不清空，避免抹掉目标。
                shortcutRename = null
                shortcutFocusTick++
            },
        )
    }
    if (showPlaybackDiagnostics) {
        AppDialog(
            title = "播放诊断记录",
            message = "仅记录播放器运行现场；若上次未正常结束，会保留最后一段记录。",
            confirmText = "关闭",
            dismissText = null,
            onConfirm = { showPlaybackDiagnostics = false },
            onDismiss = { showPlaybackDiagnostics = false },
        ) {
            Column(Modifier.fillMaxWidth()) {
                val diagnosticLines = remember(diagnosticsText) { diagnosticsText.lineSequence().toList() }
                LazyColumn(
                    Modifier.fillMaxWidth().height(d(360)),
                    verticalArrangement = Arrangement.spacedBy(d(4)),
                ) {
                    items(diagnosticLines.size) { lineIndex ->
                        Text(
                            diagnosticLines[lineIndex],
                            modifier = Modifier.fillMaxWidth().focusable(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Paper.Secondary,
                        )
                    }
                }
                Spacer(Modifier.height(d(12)))
                Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
                    TvButton("一键复制", onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("播放诊断记录", diagnosticsText))
                        showPlaybackDiagnostics = false
                        message = "播放诊断记录已复制"
                    }, tone = ButtonTone.Primary)
                    TvButton("清空记录", onClick = {
                        PlaybackDiagnostics.clear()
                        diagnosticsText = "暂无播放诊断记录"
                    }, tone = ButtonTone.Ghost)
                }
            }
        }
    }

    if (showSoftwareInfo) {
        SoftwareInfoDialog(onDismiss = { showSoftwareInfo = false })
    }
    if (showComponents) {
        ComponentLicenseDialog(onDismiss = { showComponents = false })
    }

    message?.let { text ->
        AppDialog(
            title = "提示",
            message = text,
            confirmText = "知道了",
            dismissText = null,
            onConfirm = { message = null },
            onDismiss = { message = null },
        )
    }
}

// ------------------------------------------------------------------ 播放

private fun androidx.compose.foundation.lazy.LazyListScope.playbackPanel(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    feedHistoryPolicy: FeedHistoryPolicy,
    onChoice: (ChoiceRequest) -> Unit,
    onSlider: (SliderRequest) -> Unit,
) {
    item {
        SettingRow(
            title = "默认清晰度",
            description = "进入播放时优先选择的清晰度",
            value = PlaybackQuality.label(snapshot.quality),
            onClick = {
                onChoice(
                    ChoiceRequest("默认清晰度", PlaybackQuality.options.map { Choice(it.toString(), PlaybackQuality.label(it)) }, snapshot.quality.toString()) {
                        vm.setQuality(it.toIntOrNull() ?: snapshot.quality)
                    },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "自动降低分辨率",
            description = "可能引起绿屏的视频，自动降低分辨率",
            toggle = snapshot.autoDowngradeNonAligned,
            onToggle = { vm.setAutoDowngradeNonAligned(it) },
        )
    }
    item {
        SettingRow(
            title = "默认倍速",
            description = "左右键逐档调节 · 不影响已开始的播放",
            value = PlaybackSpeed.label(snapshot.speed),
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "默认倍速",
                        value = PlaybackSpeed.indexOf(snapshot.speed),
                        min = 0,
                        max = PlaybackSpeed.options.lastIndex,
                        step = 1,
                        format = { PlaybackSpeed.label(PlaybackSpeed.valueAt(it)) },
                        onPreview = { vm.previewSpeed(PlaybackSpeed.valueAt(it)) },
                        onDismiss = { vm.commitSpeed() },
                        stepLabel = "0.25×",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "无感连播",
            description = "开启：第二个播放器预渲染下一集首帧，切换即出画；关闭：同一播放器预载下一集。部分电视盒子同时开两路硬解会中断播放，遇到可关闭此项",
            toggle = snapshot.seamlessPlayback,
            onToggle = { vm.setSeamlessPlayback(it) },
        )
    }
    item {
        SettingRow(
            title = "自动连播",
            description = "一集结束后自动播放下一集",
            toggle = snapshot.autoNext,
            onToggle = { vm.setAutoNext(it) },
        )
    }
    item {
        SettingRow(
            title = "跨季连播",
            description = "本季结束后继续播放下一季",
            toggle = snapshot.autoSeason,
            onToggle = { vm.setAutoSeason(it) },
        )
    }
    item {
        SettingRow(
            title = "快进步长",
            description = "左右键逐档调节 · 单次快进的秒数",
            value = "${snapshot.seekStepSeconds} 秒",
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "快进步长",
                        value = PlaybackExtras.SEEK_STEPS.indexOf(snapshot.seekStepSeconds).coerceAtLeast(0),
                        min = 0,
                        max = PlaybackExtras.SEEK_STEPS.lastIndex,
                        step = 1,
                        format = { "${PlaybackExtras.SEEK_STEPS[it]} 秒" },
                        onPreview = { vm.previewSeekStep(PlaybackExtras.SEEK_STEPS[it]) },
                        onDismiss = { vm.commitSeekStep() },
                        stepLabel = "一档",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "视频流记录历史",
            description = "首页放映时哪些短剧写入观看历史",
            value = feedHistoryPolicy.label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "视频流记录历史",
                        FeedHistoryPolicy.userOptions.map { Choice(it.key, it.label, it.summary) },
                        feedHistoryPolicy.key,
                        description = "控制沉浸放映时哪些短剧写入观看历史，仅影响首页视频流",
                    ) { key ->
                        FeedHistoryPolicy.fromKey(key).let { policy ->
                            if (policy != FeedHistoryPolicy.LEGACY) vm.setFeedHistoryPolicy(policy)
                        }
                    },
                )
            },
        )
    }
}

// ------------------------------------------------------------------ 弹幕

private fun androidx.compose.foundation.lazy.LazyListScope.danmakuPanel(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onChoice: (ChoiceRequest) -> Unit,
    onSlider: (SliderRequest) -> Unit,
    onBlockedWords: () -> Unit,
    onConfirm: (ConfirmRequest) -> Unit,
    onMergeRules: () -> Unit,
) {
    item {
        SettingRow(
            title = "显示弹幕",
            description = "播放页叠加观众弹幕，关闭后所有剧集都不显示",
            toggle = snapshot.danmaku,
            onToggle = { vm.setDanmaku(it) },
        )
    }
    item {
        SettingRow(
            title = "弹幕合并",
            description = "刷屏弹幕聚合去重，可自定义时间窗、条数与焦点高亮",
            value = if (snapshot.danmakuMergeRepeat) "已开启" else "已关闭",
            onClick = onMergeRules,
        )
    }

    item {
        SettingRow(
            title = "不透明度",
            description = "左右键逐档调节 · 越大越挡画面，越小越淡越清爽",
            value = "${snapshot.danmakuOpacity}%",
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "弹幕不透明度",
                        value = snapshot.danmakuOpacity,
                        min = 25,
                        max = 100,
                        step = 5,
                        format = { "$it%" },
                        onPreview = { vm.setDanmakuOpacity(it, silent = true) },
                        onDismiss = { vm.commitSliderSetting() },
                        stepLabel = "5%",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "字号",
            description = "左右键逐档调节 · 越大看得越清但越挡画面",
            value = DanmakuPrefs.fontLabel(snapshot.danmakuFont),
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "弹幕字号",
                        value = snapshot.danmakuFont,
                        min = 0,
                        max = DanmakuPrefs.FONT_LABELS.lastIndex,
                        step = 1,
                        format = { DanmakuPrefs.fontLabel(it) },
                        onPreview = { vm.setDanmakuFont(it, silent = true) },
                        onDismiss = { vm.commitSliderSetting() },
                        stepLabel = "一档",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "颜色",
            description = "默认保留接口原色，也可以统一成一种颜色",
            value = danmakuColorLabel(snapshot.danmakuColor),
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "弹幕颜色",
                        (0..1).map { Choice(it.toString(), danmakuColorLabel(it)) } +
                            DanmakuPrefsColor.names.mapIndexed { index, name -> Choice((index + 2).toString(), name) },
                        snapshot.danmakuColor.toString(),
                    ) { vm.setDanmakuColor(it.toIntOrNull() ?: 0) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "移动速度",
            description = "左右键逐档调节 · 越大滚动越快、弹幕丢失越少",
            value = DanmakuPrefs.speedLabel(snapshot.danmakuSpeed),
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "弹幕速度",
                        value = snapshot.danmakuSpeed,
                        min = 0,
                        max = DanmakuPrefs.SPEED_LABELS.lastIndex,
                        step = 1,
                        format = { DanmakuPrefs.speedLabel(it) },
                        onPreview = { vm.setDanmakuSpeed(it, silent = true) },
                        onDismiss = { vm.commitSliderSetting() },
                        stepLabel = "一档",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "展示行数",
            description = "左右键逐档调节 · 越多同屏越满但压画面",
            value = "${snapshot.danmakuRows} 行",
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "弹幕行数",
                        value = snapshot.danmakuRows,
                        min = DanmakuPrefs.ROWS_MIN,
                        max = DanmakuPrefs.ROWS_MAX,
                        step = 1,
                        format = { "$it 行" },
                        onPreview = { vm.setDanmakuRows(it, silent = true) },
                        onDismiss = { vm.commitSliderSetting() },
                        stepLabel = "一行",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "屏蔽词",
            description = if (snapshot.blockedWords.isEmpty()) "还没有屏蔽词" else "已屏蔽 ${snapshot.blockedWords.size} 个词",
            value = "管理",
            onClick = onBlockedWords,
        )
    }
    item {
        SettingRow(
            title = "恢复弹幕默认",
            description = "不透明度、字号、颜色、速度、行数恢复出厂值",
            value = "恢复",
            onClick = {
                onConfirm(ConfirmRequest("恢复弹幕默认", "弹幕显示效果会恢复为默认值，屏蔽词不会删除。") { vm.resetDanmakuPreferences() })
            },
        )
    }
}

/**
 * 弹幕合并主面板（方案 C 的第一层）：只保留最核心的三个开关与统计时间窗，
 * 焦点弹幕的全部细节收进二级「焦点设置」弹窗，主界面保持清爽。
 * - 合并弹幕：是否把同文案弹幕聚合去重；关闭后每条独立显示。
 * - 统计时间窗：合并去重与焦点峰值共用的窗口，两开关全关也生效。
 * - 滚动 ×N：只控制滚动弹幕；焦点弹幕永远带 ×N，不受此项影响。
 * - 焦点弹幕：是否把刷屏文案升格定格；开时可进二级面板调细节。
 */
@Composable
private fun MergeRulesDialog(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onChoice: (ChoiceRequest) -> Unit,
    onSlider: (SliderRequest) -> Unit,
    onOpenFocusDetail: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusOn = snapshot.danmakuFocus
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .widthIn(min = d(480), max = d(600))
                .clip(RoundedCornerShape(d(24)))
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(horizontal = d(24), vertical = d(22)),
        ) {
            Text("弹幕合并", style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(4)))
            Text(
                "刷屏文案聚合去重，焦点高亮与定格时长可单独调",
                style = MaterialTheme.typography.bodySmall,
                color = Paper.Tertiary,
            )
            Spacer(Modifier.height(d(16)))
            // 初始焦点落在第一行选项，而不是底部「完成」按钮。
            val firstRowFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            SettingRow(
                title = "合并弹幕",
                description = "关闭后完全不合并，每条弹幕独立显示",
                toggle = snapshot.danmakuMergeRepeat,
                onToggle = { vm.setDanmakuMergeRepeat(it) },
                focusRequester = firstRowFocus,
            )
            SettingRow(
                title = "统计时间窗",
                description = "左右键逐档调节 · 越大越容易攒够刷屏条数",
                value = "${snapshot.danmakuWindowSec} 秒",
                onClick = {
                    onSlider(
                        SliderRequest(
                            title = "统计时间窗",
                            value = DanmakuPrefs.WINDOW_SEC_OPTIONS.indexOf(snapshot.danmakuWindowSec).coerceAtLeast(0),
                            min = 0,
                            max = DanmakuPrefs.WINDOW_SEC_OPTIONS.lastIndex,
                            step = 1,
                            format = { "${DanmakuPrefs.WINDOW_SEC_OPTIONS[it]} 秒" },
                            onPreview = { vm.setDanmakuWindowSec(DanmakuPrefs.WINDOW_SEC_OPTIONS[it], silent = true) },
                            onDismiss = { vm.commitSliderSetting() },
                            stepLabel = "一档",
                        ),
                    )
                },
            )
            SettingRow(
                title = "滚动弹幕 ×N",
                description = "仅在滚动弹幕显示条数；焦点弹幕不受影响",
                toggle = snapshot.danmakuShowN,
                onToggle = { vm.setDanmakuShowN(it) },
            )
            SettingRow(
                title = "焦点弹幕",
                description = "刷屏文案居中放大定格，始终带 ×N",
                toggle = focusOn,
                onToggle = { vm.setDanmakuFocus(it) },
            )
            // 焦点弹幕关闭时整行隐藏，打开时才显示入口。
            if (focusOn) {
                Spacer(Modifier.height(d(12)))
                SettingRow(
                    title = "焦点弹幕设置",
                    description = "触发条数、字号、配色等高亮细节",
                    value = "进入 ››",
                    onClick = onOpenFocusDetail,
                )
            }
            Spacer(Modifier.height(d(14)))
            val doneInteraction = remember { MutableInteractionSource() }
            val doneFocused by doneInteraction.collectIsFocusedAsState()
            val doneFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(13)))
                    .background(if (doneFocused) Rouge.Core else Color(0x14FFFFFF))
                    .border(d(1f), if (doneFocused) Rouge.Bright else Color(0x1AFFFFFF), RoundedCornerShape(d(13)))
                    .clickable(interactionSource = doneInteraction, indication = null, onClick = onDismiss)
                    .focusRequester(doneFocus)
                    .focusable(interactionSource = doneInteraction)
                    .padding(vertical = d(11)),
                contentAlignment = Alignment.Center,
            ) {
                Text("完成", style = MaterialTheme.typography.titleSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            }
            // 打开弹窗时焦点落在第一行选项，不再抢占底部「完成」。
            LaunchedEffect(Unit) { runCatching { firstRowFocus.requestFocus() } }
        }
    }
}

/**
 * 焦点设置面板（方案 C 的第二层 + 方案 A 的卡片分组）：把焦点相关的 6 项
 * 按「触发与节奏 / 外观」分成两张卡片，用 01/02 编号与左侧金线建立层级。
 * 整个内容区可滚动，界面缩放放大时也不会顶出屏幕；焦点项自动 bringIntoView。
 */
@Composable
private fun FocusDetailDialog(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onChoice: (ChoiceRequest) -> Unit,
    onSlider: (SliderRequest) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .widthIn(min = d(500), max = d(640))
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(d(24)))
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(horizontal = d(24), vertical = d(22)),
        ) {
            Text("焦点弹幕设置", style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(4)))
            Text(
                "刷屏文案居中放大定格，调出你要的高亮效果",
                style = MaterialTheme.typography.bodySmall,
                color = Paper.Tertiary,
            )
            Spacer(Modifier.height(d(14)))
            // 初始焦点落在第一行选项（触发条数），而不是底部「完成」按钮。
            val firstRowFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(d(12)),
            ) {
                // ---- 卡片 01：触发与节奏 ----
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(d(16)))
                        .background(Color(0x0AFFFFFF))
                        .border(d(1f), Color(0x1AFFFFFF), RoundedCornerShape(d(16)))
                        .padding(horizontal = d(14), vertical = d(12)),
                ) {
                    Text(
                        "触发与节奏",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFD4AF6E),
                        modifier = Modifier.padding(bottom = d(6)),
                    )
                    SettingRow(
                        title = "触发条数",
                        description = "左右键逐档调节 · 越小焦点越多，越大越少",
                        value = DanmakuPrefs.focusThresholdLabel(snapshot.danmakuFocusThreshold),
                        onClick = {
                            onSlider(
                                SliderRequest(
                                    title = "焦点触发条数",
                                    value = DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS.indexOf(snapshot.danmakuFocusThreshold).coerceAtLeast(0),
                                    min = 0,
                                    max = DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS.lastIndex,
                                    step = 1,
                                    format = { DanmakuPrefs.focusThresholdLabel(DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS[it]) },
                                    onPreview = { vm.setDanmakuFocusThreshold(DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS[it], silent = true) },
                                    onDismiss = { vm.commitSliderSetting() },
                                    stepLabel = "一档",
                                ),
                            )
                        },
                        focusRequester = firstRowFocus,
                    )
                    SettingRow(
                        title = "定格时长",
                        description = "左右键逐档调节 · 越大停留越久越醒目",
                        value = DanmakuPrefs.holdLabel(snapshot.danmakuHoldSteps),
                        onClick = {
                            onSlider(
                                SliderRequest(
                                    title = "焦点定格时长",
                                    value = snapshot.danmakuHoldSteps,
                                    min = DanmakuPrefs.HOLD_STEPS_MIN,
                                    max = DanmakuPrefs.HOLD_STEPS_MAX,
                                    step = 1,
                                    format = { DanmakuPrefs.holdLabel(it) },
                                    onPreview = { vm.setDanmakuHoldSteps(it, silent = true) },
                                    onDismiss = { vm.commitSliderSetting() },
                                    stepLabel = "0.5 秒",
                                ),
                            )
                        },
                    )
                    SettingRow(
                        title = "剧集评论参与互动",
                        description = "焦点弹幕量少时，可以补充上屏",
                        toggle = snapshot.danmakuCommentFocus,
                        onToggle = { vm.setDanmakuCommentFocus(it) },
                    )
                }

                // ---- 卡片 02：外观 ----
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(d(16)))
                        .background(Color(0x0AFFFFFF))
                        .border(d(1f), Color(0x1AFFFFFF), RoundedCornerShape(d(16)))
                        .padding(horizontal = d(14), vertical = d(12)),
                ) {
                    Text(
                        "外观",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFD4AF6E),
                        modifier = Modifier.padding(bottom = d(6)),
                    )
                    SettingRow(
                        title = "焦点字号",
                        description = "越大越醒目但越挡画面，越小越低调",
                        value = DanmakuPrefs.focusScaleLabel(snapshot.danmakuFocusScale),
                        onClick = {
                            onSlider(
                                SliderRequest(
                                    title = "焦点字号",
                                    value = snapshot.danmakuFocusScale,
                                    min = 0,
                                    max = DanmakuPrefs.FOCUS_SCALE_OPTIONS.lastIndex,
                                    step = 1,
                                    format = { DanmakuPrefs.focusScaleLabel(it) },
                                    onPreview = { vm.setDanmakuFocusScale(it) },
                                    onDismiss = {},
                                    stepLabel = "0.1×",
                                ),
                            )
                        },
                    )
                    SettingRow(
                        title = "同屏数量",
                        description = "左右键逐档调节 · 越多越热闹但越挡画面",
                        value = DanmakuPrefs.focusSlotsLabel(snapshot.danmakuFocusSlots),
                        onClick = {
                            onSlider(
                                SliderRequest(
                                    title = "同屏焦点数量",
                                    value = snapshot.danmakuFocusSlots,
                                    min = 0,
                                    max = DanmakuPrefs.FOCUS_SLOTS_OPTIONS.lastIndex,
                                    step = 1,
                                    format = { DanmakuPrefs.focusSlotsLabel(it) },
                                    onPreview = { vm.setDanmakuFocusSlots(it, silent = true) },
                                    onDismiss = { vm.commitSliderSetting() },
                                    stepLabel = "一档",
                                ),
                            )
                        },
                    )
                    SettingRow(
                        title = "位置样式",
                        description = "四面环绕均衡，随机铺满最热闹也最挡画面",
                        value = DanmakuPrefs.focusPositionLabel(snapshot.danmakuFocusPosition),
                        onClick = {
                            onChoice(
                                ChoiceRequest(
                                    "焦点位置样式",
                                    DanmakuPrefs.FOCUS_POSITION_LABELS.indices.map { i -> Choice(i.toString(), DanmakuPrefs.focusPositionLabel(i)) },
                                    snapshot.danmakuFocusPosition.toString(),
                                ) { vm.setDanmakuFocusPosition(it.toIntOrNull() ?: DanmakuPrefs.FOCUS_POSITION_DEFAULT) },
                            )
                        },
                    )
                    SettingRow(
                        title = "字体颜色",
                        description = "跟随原色可保留弹幕自身颜色",
                        value = DanmakuPrefs.FOCUS_FONT_COLOR_LABELS.getOrElse(snapshot.danmakuFocusFontColor) { "默认" },
                        onClick = {
                            onChoice(
                                ChoiceRequest(
                                    "焦点字体颜色",
                                    DanmakuPrefs.FOCUS_FONT_COLOR_LABELS.mapIndexed { i, l -> Choice(i.toString(), l) },
                                    snapshot.danmakuFocusFontColor.toString(),
                                ) { vm.setDanmakuFocusFontColor(it.toIntOrNull() ?: DanmakuPrefs.FOCUS_FONT_COLOR_DEFAULT) },
                            )
                        },
                    )
                    SettingRow(
                        title = "背景配色",
                        description = "推荐 / 随机 / 32 组渐变",
                        value = DanmakuPrefs.FOCUS_BG_LABELS.getOrElse(snapshot.danmakuFocusBg) { "默认" },
                        onClick = {
                            // 鎏金字配暖色底对比偏低，用 hint 提醒但不强制禁止（用户偏好自由组合）。
                            val gold = DanmakuPrefs.focusFontColor(snapshot.danmakuFocusFontColor) == 2
                            val warmIdx = setOf(0, 1, 2, 3, 4, 5, 6, 19, 21, 22, 30, 32)
                            onChoice(
                                ChoiceRequest(
                                    "焦点背景配色",
                                    DanmakuPrefs.FOCUS_BG_DISPLAY_ORDER.map { i ->
                                        Choice(i.toString(), DanmakuPrefs.FOCUS_BG_LABELS[i], if (gold && i in warmIdx) "鎏金字对比偏低" else null)
                                    },
                                    snapshot.danmakuFocusBg.toString(),
                                ) { vm.setDanmakuFocusBg(it.toIntOrNull() ?: DanmakuPrefs.FOCUS_BG_DEFAULT) },
                            )
                        },
                    )
                    SettingRow(
                        title = "背景透明度",
                        description = "越大底色越实，越小越通透，均不影响文字",
                        value = DanmakuPrefs.focusBgAlphaLabel(snapshot.danmakuFocusBgAlpha),
                        onClick = {
                            onSlider(
                                SliderRequest(
                                    title = "背景透明度",
                                    value = snapshot.danmakuFocusBgAlpha,
                                    min = 0,
                                    max = DanmakuPrefs.FOCUS_BG_ALPHA_OPTIONS.lastIndex,
                                    step = 1,
                                    format = { DanmakuPrefs.focusBgAlphaLabel(it) },
                                    onPreview = { vm.setDanmakuFocusBgAlpha(it) },
                                    onDismiss = {},
                                    stepLabel = "10%",
                                ),
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(d(14)))
            val doneInteraction = remember { MutableInteractionSource() }
            val doneFocused by doneInteraction.collectIsFocusedAsState()
            val doneFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(13)))
                    .background(if (doneFocused) Rouge.Core else Color(0x14FFFFFF))
                    .border(d(1f), if (doneFocused) Rouge.Bright else Color(0x1AFFFFFF), RoundedCornerShape(d(13)))
                    .clickable(interactionSource = doneInteraction, indication = null, onClick = onDismiss)
                    .focusRequester(doneFocus)
                    .focusable(interactionSource = doneInteraction)
                    .padding(vertical = d(11)),
                contentAlignment = Alignment.Center,
            ) {
                Text("完成", style = MaterialTheme.typography.titleSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            }
            // 打开弹窗时焦点落在第一行选项，不再抢占底部「完成」。
            LaunchedEffect(Unit) { runCatching { firstRowFocus.requestFocus() } }
        }
    }
}

private object DanmakuPrefsColor {
    val names = listOf("白色", "红色", "橙色", "黄色", "绿色", "青色", "蓝色", "紫色")
}

private fun danmakuColorLabel(mode: Int): String = when (mode) {
    0 -> "默认"
    1 -> "多彩"
    else -> DanmakuPrefsColor.names.getOrElse(mode - 2) { "默认" }
}

// ------------------------------------------------------------------ 显示

private fun androidx.compose.foundation.lazy.LazyListScope.appearancePanel(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    displayMode: DisplayMode,
    onChoice: (ChoiceRequest) -> Unit,
    onSlider: (SliderRequest) -> Unit,
    onRotation: () -> Unit,
    onDisplayMode: (DisplayMode) -> Unit,
) {
    item {
        SettingRow(
            title = "界面模式",
            description = "自动识别电视与机顶盒；选择「手机」立即切回触控界面",
            value = displayMode.label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "界面模式",
                        DisplayMode.entries.map { Choice(it.key, it.label) },
                        displayMode.key,
                    ) { onDisplayMode(DisplayMode.fromKey(it)) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "海报列数",
            description = "左右键逐档调节 · 剧场与首页每行放几部，自动跟随屏幕宽度",
            value = if (snapshot.posterColumns == 0) "自动" else "${snapshot.posterColumns} 列",
            onClick = {
                val options = listOf(0) + (3..8).toList()
                onSlider(
                    SliderRequest(
                        title = "海报列数",
                        value = options.indexOf(snapshot.posterColumns).coerceAtLeast(0),
                        min = 0,
                        max = options.lastIndex,
                        step = 1,
                        format = { if (options[it] == 0) "自动" else "${options[it]} 列" },
                        onPreview = { vm.setPosterColumns(options[it], silent = true) },
                        onDismiss = { vm.commitSliderSetting() },
                        stepLabel = "一档",
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "首页大海报",
            description = "选择首页大海报的内容类型",
            value = HeroSource.fromStored(snapshot.heroSource).label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "首页大海报",
                        HeroSource.entries.map { Choice(it.storedValue, it.label) },
                        snapshot.heroSource,
                    ) { vm.setHeroSource(HeroSource.fromStored(it)) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "界面缩放",
            description = "左右键 10% 逐档调节，即时预览；100% 为原始大小",
            value = if (snapshot.uiScale == 100) "默认" else "${snapshot.uiScale}%",
            onClick = {
                onSlider(
                    SliderRequest(
                        title = "界面缩放",
                        value = snapshot.uiScale,
                        min = 80,
                        max = 200,
                        step = 10,
                        format = { if (it == 100) "默认" else "$it%" },
                        onPreview = { vm.previewUiScale(it) },
                        onDismiss = { vm.commitUiScale() },
                    ),
                )
            },
        )
    }
    item {
        SettingRow(
            title = "播放信息",
            description = "播放页叠加分辨率、码率或全屏诊断",
            value = videoInfoLabel(snapshot.videoInfoMode),
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "播放信息",
                        listOf(
                            Choice("0", "关闭"),
                            Choice("1", "简要（分辨率）"),
                            Choice("2", "详细（码率与帧率）"),
                            Choice("3", "调试模式（全屏诊断）"),
                        ),
                        snapshot.videoInfoMode.toString(),
                    ) { vm.setVideoInfoMode(it.toIntOrNull() ?: 0) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "画面模式",
            description = "完整画面保留字幕，铺满模式填满屏幕",
            value = VideoFrameMode.fromStored(snapshot.frameMode).label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        "画面模式",
                        VideoFrameMode.entries.map { Choice(it.name, it.label) },
                        snapshot.frameMode,
                    ) { vm.setFrameMode(VideoFrameMode.fromStored(it)) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "画面旋转",
            description = "旋转范围与播放页默认角度，仅作用于播放器",
            value = "${RotationScope.fromStored(snapshot.rotationScope).label} · ${VideoRotation.fromStored(snapshot.screenRotation).label}",
            onClick = onRotation,
        )
    }
    item {
        // 紧挨「画面旋转」：两者是同一个显示问题（画面怎么摆、界面跟不跟着摆），
        // 放一起用户不用在两个分组之间来回找。
        SettingRow(
            title = "播控跟随画面旋转",
            // 说明行 maxLines = 1：这行字在 100% 缩放下有 350px 余量，130% 也放得下；
            // 再长会在高缩放下被裁掉后半句（而「关闭则只有画面转」正是最需要看到的对比）。
            description = "开启后播控与弹幕随画面一起转，竖屏操作不必歪头；关闭则只有画面转",
            toggle = snapshot.controlFollowRotation,
            onToggle = { vm.setControlFollowRotation(it) },
        )
    }
    item {
        SettingRow(
            title = "实时网速",
            description = "播放页显示当前下载速度",
            toggle = snapshot.showNetworkSpeed,
            onToggle = { vm.setShowNetworkSpeed(it) },
        )
    }
    item {
        SettingRow(
            title = "进度条常驻",
            description = "屏幕最底部显示一条极细进度线，随时看到进度，不影响画面",
            toggle = snapshot.persistentProgress,
            onToggle = { vm.setPersistentProgress(it) },
        )
    }
    item {
        SettingRow(
            title = "顶部时钟",
            description = "在顶栏显示当前时间",
            toggle = snapshot.showClock,
            onToggle = { vm.setShowClock(it) },
        )
    }
}

// ------------------------------------------------------------------ 按键

private val remoteActionChoices = PlaybackExtras.REMOTE_ACTION_LABELS.map { (key, label) -> Choice(key, label) }
private val homeIndicatorChoices = PlaybackExtras.HOME_INDICATOR_LABELS.map { (key, label) ->
    Choice(
        key,
        label,
        if (key == PlaybackExtras.INDICATOR_RECOMMEND) "即刻放映" else "链路诊断",
    )
}

private fun remoteActionLabel(action: String): String = PlaybackExtras.actionLabel(action)

private fun androidx.compose.foundation.lazy.LazyListScope.controlPanel(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onChoice: (ChoiceRequest) -> Unit,
) {
    item {
        SettingRow(
            title = "上键",
            description = "播放中按遥控器上键",
            value = remoteActionLabel(snapshot.remoteUp),
            onClick = {
                onChoice(
                    ChoiceRequest("上键行为", remoteActionChoices, snapshot.remoteUp) {
                        vm.setRemoteAction(RemoteKey.UP, it)
                    },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "下键",
            description = "播放中按遥控器下键",
            value = remoteActionLabel(snapshot.remoteDown),
            onClick = {
                onChoice(
                    ChoiceRequest("下键行为", remoteActionChoices, snapshot.remoteDown) {
                        vm.setRemoteAction(RemoteKey.DOWN, it)
                    },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "菜单键",
            description = "播放中按遥控器菜单键",
            value = remoteActionLabel(snapshot.remoteMenu),
            onClick = {
                onChoice(
                    ChoiceRequest("菜单键行为", remoteActionChoices, snapshot.remoteMenu) {
                        vm.setRemoteAction(RemoteKey.MENU, it)
                    },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "屏幕返回按钮",
            description = "各页面顶部显示可点击的返回箭头；遥控器返回键始终可用",
            toggle = snapshot.showScreenBack,
            onToggle = { vm.setShowScreenBack(it) },
        )
    }
}

// ------------------------------------------------------------------ 布局

private fun androidx.compose.foundation.lazy.LazyListScope.layoutPanel(
    snapshot: SettingsSnapshot,
    navLayout: com.hongguotv.nativeapp.ui.nav.NavLayout,
    vm: AppViewModel,
    onChoice: (ChoiceRequest) -> Unit,
    grabbedKey: String?,
    orderRequesters: MutableMap<Int, FocusRequester>,
    onGrab: (String?, Int) -> Unit,
    onMove: (String, Int, Int) -> Unit,
    shortcutReturnFocus: FocusRequester,
    shortcutRequesters: MutableMap<String, FocusRequester>,
    onPickShortcut: () -> Unit,
    onRename: (com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut) -> Unit,
    onShortcutChanged: () -> Unit,
) {
    // 启动页面选项：五个内置 tab + 推荐放映 + 搜索 + 投播 + 用户已配置且启用的外部应用快捷方式。
    val startupChoices = buildList {
        add(Choice("HOME", "首页", "冷启动进入首页"))
        add(Choice("THEATER", "剧场", "冷启动进入剧场"))
        add(Choice("RANK", "排行榜", "冷启动进入排行榜"))
        add(Choice("LIBRARY", "追剧", "冷启动进入追剧页"))
        add(Choice("SETTINGS", "设置", "冷启动进入设置页"))
        add(Choice(PlaybackExtras.STARTUP_RECOMMEND, "推荐放映", "打开即进选剧画面，返回键回首页"))
        add(Choice(PlaybackExtras.STARTUP_SEARCH, "搜索", "冷启动进入搜索页"))
        add(Choice(PlaybackExtras.STARTUP_CAST, "互联", "冷启动进入互联页（扫码投播 / 局域网直连）"))
        navLayout.shortcuts.filter { it.enabled }.forEach { s ->
            add(Choice("${PlaybackExtras.STARTUP_SHORTCUT_PREFIX}${s.id}", s.label, "启动应用 · ${s.packageName}"))
        }
    }

    // 第一栏：启动页面。第二栏：首页信标。两者从播放/按键栏移入布局栏，与导航次序归组。
    item {
        SettingRow(
            title = "启动页面",
            description = "冷启动进入的页面；选外部应用时若未安装则留在首页",
            value = vm.startupTargetLabel(snapshot.startupTarget),
            onClick = {
                onChoice(
                    ChoiceRequest("启动页面", startupChoices, snapshot.startupTarget) {
                        vm.setStartupTarget(it)
                    },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "首页信标",
            description = "轻触顶栏四叶信标的响应",
            value = PlaybackExtras.homeIndicatorLabel(snapshot.homeIndicatorAction),
            onClick = {
                onChoice(
                    ChoiceRequest("首页信标", homeIndicatorChoices, snapshot.homeIndicatorAction) {
                        vm.setHomeIndicatorAction(it)
                    },
                )
            },
        )
    }

    val shortcutById = navLayout.shortcuts.associateBy { "shortcut:${it.id}" }

    item {
        // 标题与下方选项左对齐：选项行内边距 d(16)，标题同步缩进，避免向左突出来。
        Text("导航次序", Modifier.padding(start = d(16)), style = MaterialTheme.typography.titleMedium, color = Gold.Bright, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(d(4)))
        Text(
            "确定键抓起，上下键移动，再按确定放下；顶栏按此顺序排列。",
            Modifier.padding(start = d(16)),
            style = MaterialTheme.typography.bodySmall,
            color = Paper.Tertiary,
        )
        Spacer(Modifier.height(d(12)))
    }
    val ordered = navLayout.orderedKeys()
    ordered.forEachIndexed { index, key ->
        item {
            // 次序调整的视觉反馈：绘制层淡入微滑，仅在 graphicsLayer lambda 读数，
            // 不参与 measure/placement(替代会二次 place 崩溃的 animateItem)。
            val rowEnter = remember { Animatable(0f) }
            LaunchedEffect(key) {
                rowEnter.snapTo(0f)
                rowEnter.animateTo(1f, tween(200))
            }
            val isShortcut = key.startsWith("shortcut:")
            val locked = key in com.hongguotv.nativeapp.ui.nav.NavLayout.LOCKED_KEYS
            val hidden = if (isShortcut) shortcutById[key]?.enabled == false else !locked && key in navLayout.hidden
            val label = when {
                isShortcut -> shortcutById[key]?.label ?: key
                else -> Tab.entries.firstOrNull { it.name == key }?.label ?: key
            } + if (hidden) " · 隐藏" else ""
            val grabbed = grabbedKey == key
            // 三态：聚焦待命=红框+默认底(与其它设置项同步)，抓起中=红底红框，普通=暗。
            // 金色只作小提示点缀，不铺大面积。
            val rowInteraction = remember { MutableInteractionSource() }
            val rowFocused by rowInteraction.collectIsFocusedAsState()
            val accent = when {
                grabbed -> Rouge.Bright
                rowFocused -> Rouge.Bright
                else -> Color.Transparent
            }
            val rowBg = when {
                grabbed -> Color(0x26F2415A)
                rowFocused -> Color(0x14FFFFFF)
                else -> Color(0x08FFFFFF)
            }
            val requester = orderRequesters.getOrPut(index) { FocusRequester() }
            Row(
                Modifier
                    .focusRequester(requester)
                    .graphicsLayer {
                        alpha = rowEnter.value
                        translationY = (1f - rowEnter.value) * 12f
                    }
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(13)))
                    .background(rowBg)
                    .border(
                        d(if (grabbed || rowFocused) 1.6f else 1.2f),
                        accent,
                        RoundedCornerShape(d(13)),
                    )
                    .clickable(interactionSource = rowInteraction, indication = null) {
                        onGrab(if (grabbed) null else key, index)
                    }
                    // 仅抓起态消费上下键做连续移动，光标跟随被抓条目；放下态完全不拦截，
                    // 焦点照常从次序流到显隐区。绘制层相关，不参与 measure/placement。
                    .onPreviewKeyEvent { event ->
                        if (grabbed && event.type == KeyEventType.KeyDown &&
                            (event.key == Key.DirectionUp || event.key == Key.DirectionDown)
                        ) {
                            val delta = if (event.key == Key.DirectionUp) -1 else 1
                            val to = index + delta
                            if (to in ordered.indices) {
                                // 确保新位置的 requester 已建好；实际请求焦点由外层 LaunchedEffect
                                // 在重组完成后执行，保证焦点跟随被抓条目。
                                orderRequesters.getOrPut(to) { FocusRequester() }
                                onMove(key, delta, to)
                            }
                            true
                        } else {
                            false
                        }
                    }
                    .padding(horizontal = d(16), vertical = d(10)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(d(30))
                        .clip(CircleShape)
                        .background(
                            when {
                                grabbed -> Color(0x40F2415A)
                                rowFocused -> Color(0x18FFFFFF)
                                isShortcut -> Color(0x26E7BE7C)
                                else -> Color(0x18FFFFFF)
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            grabbed -> Rouge.Bright
                            rowFocused -> Rouge.Bright
                            isShortcut -> Gold.Bright
                            else -> Paper.Primary
                        },
                    )
                }
                Spacer(Modifier.width(d(14)))
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (isShortcut) "↗ " else "") + label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (hidden) Paper.Disabled else Paper.Primary,
                    )
                    when {
                        grabbed -> Text(
                            "↑↓ 移动中 · 确定放下",
                            style = MaterialTheme.typography.labelSmall,
                            color = Gold.Bright,
                        )
                        rowFocused -> Text(
                            "确定抓起 · 上下键排序",
                            style = MaterialTheme.typography.labelSmall,
                            color = Gold.Bright,
                        )
                    }
                }
                Icon(
                    Icons.Rounded.DragIndicator,
                    contentDescription = null,
                    tint = when {
                        grabbed -> Rouge.Bright
                        rowFocused -> Rouge.Bright
                        else -> Paper.Disabled
                    },
                    modifier = Modifier.size(d(20)),
                )
            }
            Spacer(Modifier.height(d(6)))
        }
    }

    item {
        Spacer(Modifier.height(d(16)))
        Text("导航显隐", Modifier.padding(start = d(16)), style = MaterialTheme.typography.titleMedium, color = Gold.Bright, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(d(4)))
        Text("首页与设置固定显示；其余内置页与直达项可隐藏。", Modifier.padding(start = d(16)), style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
        Spacer(Modifier.height(d(12)))
    }
    com.hongguotv.nativeapp.ui.nav.NavLayout.BUILTIN_KEYS.forEach { key ->
        if (key in com.hongguotv.nativeapp.ui.nav.NavLayout.LOCKED_KEYS) return@forEach
        val tab = Tab.entries.firstOrNull { it.name == key } ?: return@forEach
        val hidden = key in navLayout.hidden
        item {
            SettingRow(
                title = tab.label,
                description = if (hidden) "已隐藏 · 顶栏不显示" else "显示在顶栏",
                toggle = !hidden,
                onToggle = { vm.setNavHidden(key, !it) },
            )
            Spacer(Modifier.height(d(6)))
        }
    }
    navLayout.shortcuts.forEach { s ->
        item {
            SettingRow(
                title = "↗ ${s.label}",
                description = if (s.enabled) "显示在顶栏" else "已隐藏 · 顶栏不显示",
                toggle = s.enabled,
                onToggle = { vm.setShortcutEnabled(s.id, it) },
            )
            Spacer(Modifier.height(d(6)))
        }
    }

    item {
        Spacer(Modifier.height(d(16)))
        Text("导航直达", Modifier.padding(start = d(16)), style = MaterialTheme.typography.titleMedium, color = Gold.Bright, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(d(4)))
        Text(
            "点顶栏直达项唤起对应应用，退出后回到红果 TV。最多 ${com.hongguotv.nativeapp.ui.nav.NavLayout.MAX_SHORTCUTS} 个。",
            Modifier.padding(start = d(16)),
            style = MaterialTheme.typography.bodySmall,
            color = Paper.Tertiary,
        )
        Spacer(Modifier.height(d(12)))
    }
    navLayout.shortcuts.forEach { s ->
        item {
            SettingRow(
                title = "↗ ${s.label}",
                description = s.packageName,
            )
            Spacer(Modifier.height(d(8)))
            Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
                TvButton(
                    "改名",
                    onClick = { onRename(s) },
                    tone = ButtonTone.Ghost,
                    // 作为该条直达应用的回焦落点：新增/改名后焦点回到这里，而不是添加按钮。
                    focusRequester = shortcutRequesters.getOrPut(s.id) { FocusRequester() },
                )
                TvButton("删除", onClick = {
                    vm.removeShortcut(s.id)
                    onShortcutChanged()
                }, tone = ButtonTone.Ghost)
            }
            Spacer(Modifier.height(d(10)))
        }
    }
    item {
        val full = navLayout.shortcuts.size >= com.hongguotv.nativeapp.ui.nav.NavLayout.MAX_SHORTCUTS
        TvButton(
            "＋ 添加直达应用",
            onClick = onPickShortcut,
            tone = ButtonTone.Primary,
            enabled = !full,
            focusRequester = shortcutReturnFocus,
        )
        Spacer(Modifier.height(d(6)))
    }
}

/** 从设备已安装应用里挑一个作为直达；搜索框支持按名字/包名过滤与手动包名。 */
@Composable
private fun ShortcutPickerDialog(
    apps: List<Pair<String, String>>,
    onPick: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, apps) {
        val q = query.trim()
        if (q.isEmpty()) apps else apps.filter { (label, pkg) ->
            label.contains(q, ignoreCase = true) || pkg.contains(q, ignoreCase = true)
        }
    }
    AppDialog(
        title = "添加直达应用",
        message = "选择设备上的应用，或输入包名。点顶栏该应用名即可唤起。",
        confirmText = "返回",
        dismissText = null,
        onConfirm = onDismiss,
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(12)))
                    .background(Color(0x0FFFFFFF))
                    .padding(horizontal = d(16), vertical = d(12)),
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Paper.Pure, fontSize = MaterialTheme.typography.titleSmall.fontSize),
                    cursorBrush = SolidColor(Rouge.Bright),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("搜索应用名或包名", style = MaterialTheme.typography.titleSmall, color = Paper.Disabled)
                        inner()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(d(12)))
            val showManual = query.trim().contains('.')
            if (showManual) {
                TvButton("使用包名「${query.trim()}」", onClick = {
                    onPick(query.trim().substringAfterLast('.'), query.trim())
                    onDismiss()
                }, tone = ButtonTone.Primary)
                Spacer(Modifier.height(d(10)))
            }
            LazyColumn(Modifier.fillMaxWidth().height(d(300)), verticalArrangement = Arrangement.spacedBy(d(6))) {
                items(filtered.size) { i ->
                    val (label, pkg) = filtered[i]
                    SettingRow(title = label, description = pkg, onClick = {
                        onPick(label, pkg)
                        onDismiss()
                    })
                }
                if (filtered.isEmpty() && !showManual) {
                    item {
                        Text("没有匹配的应用，可输入完整包名。", style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutRenameDialog(
    current: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(current) }
    val ime = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    AppDialog(
        title = "修改直达名称",
        message = "这个名字显示在顶栏导航里。",
        confirmText = "保存",
        onConfirm = {
            focusManager.clearFocus(); ime?.hide()
            onSave(draft)
            onDismiss()
        },
        onDismiss = { focusManager.clearFocus(); ime?.hide(); onDismiss() },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(d(12)))
                .background(Color(0x0FFFFFFF))
                .padding(horizontal = d(16), vertical = d(12)),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle = TextStyle(color = Paper.Pure, fontSize = MaterialTheme.typography.titleSmall.fontSize),
                cursorBrush = SolidColor(Rouge.Bright),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ------------------------------------------------------------------ 网络

private fun androidx.compose.foundation.lazy.LazyListScope.networkPanel(
    apiStatus: ApiStatusState,
    script: ScriptUpdateState,
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onApiStatus: () -> Unit,
    onChoice: (ChoiceRequest) -> Unit,
    onCustomDns: () -> Unit,
) {
    item {
        SettingRow(
            title = "DNS 服务商",
            description = "首页、搜索、播放地址的域名解析；切换后立即生效",
            value = DnsProvider.of(snapshot.dnsProvider).label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        title = "DNS 服务商",
                        choices = DnsProvider.entries.map { Choice(it.key, it.label, it.hint) },
                        selected = snapshot.dnsProvider,
                    ) { key ->
                        vm.setDnsProvider(key)
                        // 选到「自定义」时直接接着让用户填服务器，少一次往返操作。
                        if (key == DnsProvider.CUSTOM.key) onCustomDns()
                    },
                )
            },
        )
    }
    if (snapshot.dnsProvider == DnsProvider.CUSTOM.key) {
        item {
            SettingRow(
                title = "自定义 DNS 服务器",
                description = "填 IPv4 地址，多个用逗号分隔",
                value = snapshot.dnsCustom.ifBlank { "未设置" },
                onClick = onCustomDns,
            )
        }
    }
    item { InfoRow("当前 DNS", DnsSettings.describe()) }
    item {
        val level = JsConcurrency.of(snapshot.jsConcurrency)
        SettingRow(
            title = "任务并发",
            description = "路数越多越快，但内存开销越大、稳定性越低；切换后立即生效",
            value = level.label,
            onClick = {
                onChoice(
                    ChoiceRequest(
                        title = "任务并发",
                        choices = JsConcurrency.entries.map { Choice(it.key, it.label, it.hint) },
                        selected = level.key,
                    ) { key -> vm.setJsConcurrency(key) },
                )
            },
        )
    }
    item {
        SettingRow(
            title = "接口状态",
            description = "首页、搜索、播放与剧场四项接口的连通性",
            value = apiStatus.summary,
            onClick = onApiStatus,
        )
    }
    item {
        SettingRow(
            title = "接口版本",
            description = "点击检测是否有新版本",
            value = script.manualHint ?: scriptVersionLabel(script),
            onClick = { vm.checkScriptUpdateManually() },
        )
    }
}

/** 「v1.0.3 · 2026-11-29 20:00 · b0eb02f0」这种一眼能看出跑的是哪一版。 */
private fun scriptVersionLabel(state: ScriptUpdateState): String {
    val version = state.version.ifBlank { "未知版本" }
    // 清单 builtAt 形如「2026-11-29 20:00:24 +08:00」，显示到分钟即可，去掉时区后缀。
    val builtAt = state.builtAt.takeIf { it.isNotBlank() }
        ?.let { it.removeSuffix(" +08:00").take(16) }
        ?.let { " · $it" }.orEmpty()
    val digest = state.digest.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    return "$version$builtAt$digest"
}

/** 自定义 DNS：常用地址一键填入，也可用系统输入法手输。 */
@Composable
private fun DnsCustomDialog(
    current: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(current) }
    val ime = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    fun closeKeyboard() {
        focusManager.clearFocus()
        ime?.hide()
    }

    AppDialog(
        title = "自定义 DNS",
        message = "填写 IPv4 服务器地址，多个用逗号分隔；留空则回退系统解析。",
        confirmText = "保存",
        onConfirm = {
            closeKeyboard()
            onSave(draft)
            onDismiss()
        },
        onDismiss = {
            closeKeyboard()
            onDismiss()
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(12)))
                    .background(Color(0x0FFFFFFF))
                    .padding(horizontal = d(16), vertical = d(12)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Paper.Pure, fontSize = MaterialTheme.typography.titleSmall.fontSize),
                    cursorBrush = SolidColor(Rouge.Bright),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { closeKeyboard() }),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    "例如 119.29.29.29",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Paper.Disabled,
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(d(12)))
            Text("常用地址", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
            Spacer(Modifier.height(d(8)))
            listOf(
                listOf("119.29.29.29", "223.5.5.5"),
                listOf("114.114.114.114", "8.8.8.8"),
            ).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(d(8))) {
                    row.forEach { ip ->
                        DnsChip(ip) {
                            draft = if (draft.isBlank()) ip else "${draft.trim().trimEnd(',')}, $ip"
                        }
                    }
                }
                Spacer(Modifier.height(d(8)))
            }
        }
    }
}

@Composable
private fun DnsChip(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (focused) Rouge.Veil else Color(0x0AFFFFFF))
            .border(d(1.2f), if (focused) Rouge.Bright else Color(0x14FFFFFF), shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(14), vertical = d(8)),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (focused) Paper.Pure else Paper.Secondary)
    }
}

// ------------------------------------------------------------------ 数据

private fun androidx.compose.foundation.lazy.LazyListScope.dataPanel(
    vm: AppViewModel,
    rotation: AppViewModel.RotationState,
    onConfirm: (ConfirmRequest) -> Unit,
    onMessage: (String) -> Unit,
    onPlaybackDiagnostics: () -> Unit,
    onRotateDevice: () -> Unit,
) {
    item {
        SettingRow(
            title = "播放诊断记录",
            description = "查看播放状态、切集、预载、解码器、Surface、内存与异常中断现场",
            value = "查看",
            onClick = onPlaybackDiagnostics,
        )
    }
    item {
        SettingRow(
            title = "恢复播放偏好",
            description = "清晰度、倍速、连播等恢复默认，保留收藏与历史",
            value = "恢复",
            onClick = {
                onConfirm(ConfirmRequest("恢复播放偏好", "播放相关设置会恢复为默认值，收藏与观看历史不会受影响。") { vm.resetPlaybackPreferences() })
            },
        )
    }
    item {
        SettingRow(
            title = "清空观看历史",
            description = "本机所有观看进度将被删除",
            value = "清空",
            onClick = {
                onConfirm(ConfirmRequest("清空观看历史", "此操作不可恢复，确定清空全部观看记录？") { vm.clearHistory() })
            },
        )
    }
    item {
        SettingRow(
            title = "清空搜索历史",
            description = "只清除本机保存的搜索词",
            value = "清空",
            onClick = {
                onConfirm(ConfirmRequest("清空搜索历史", "清除本机保存的全部搜索词？") { vm.clearSearchHistory() })
            },
        )
    }
    item {
        SettingRow(
            title = "重置设备身份",
            description = "重新注册一台新设备，可解决接口被风控限制",
            value = "重置",
            onClick = {
                onConfirm(ConfirmRequest("重置设备身份", "将清除本机保存的设备注册信息，下次联网时重新注册一台新设备。收藏与观看历史不受影响。") { vm.resetDeviceIdentity() })
            },
        )
    }
    item {
        SettingRow(
            title = "轮换设备身份",
            description = if (rotation.last != null)
                "从云端设备身份池换一个更不容易被限制的设备身份（已用 ${rotation.used} 台，上次 ${rotation.last}）"
            else
                "从云端设备身份池换一个更不容易被限制的设备身份",
            value = "抽取",
            onClick = onRotateDevice,
        )
    }
    item {
        SettingRow(
            title = "重置轮换记录",
            description = "清空已抽过的身份记录，让设备池里全部身份重新可抽",
            value = "重置",
            onClick = { vm.resetDeviceRotation() },
        )
    }
    item {
        SettingRow(
            title = "清除缓存",
            description = "清理更新包与脚本字节码，收藏、历史与设置保留",
            value = "清除",
            onClick = { vm.clearCache() },
        )
    }
    item {
        SettingRow(
            title = "清除全部数据",
            description = "系统级清除本机全部应用数据，APP 保留安装状态",
            value = "清除",
            onClick = {
                onConfirm(ConfirmRequest("清除全部数据", "将清除本机全部应用数据，包括收藏、观看历史、设置、账号、缓存、诊断记录和数据脚本。应用会先保存尚未保存完成的数据，再由 Android 系统执行完整清除。APP 不会卸载，但下次打开会像首次安装一样重新初始化并下载脚本。此操作不可恢复，确定继续？") { vm.clearAllData() })
            },
        )
    }
}

// ------------------------------------------------------------------ 关于

private fun androidx.compose.foundation.lazy.LazyListScope.aboutPanel(
    versionName: String,
    vm: AppViewModel,
    onSoftwareInfo: () -> Unit,
    onComponents: () -> Unit,
) {
    item {
        SettingRow(
            title = "检查更新",
            description = "检查官方发布通道，可直接下载并安装新版",
            value = "检查",
            onClick = { vm.openUpdateDialog() },
        )
    }
    item { InfoRow("版本", versionName) }
    item {
        SettingRow(
            title = "软件说明",
            description = "免责声明与使用须知",
            onClick = onSoftwareInfo,
        )
    }
    item {
        SettingRow(
            title = "组件列表",
            description = "开源组件、版本与许可详情",
            onClick = onComponents,
        )
    }
    item {
        val context = LocalContext.current
        SettingRow(
            title = "开源许可",
            description = "GPL-3.0-only · 点击访问仓库",
            value = "查看",
            onClick = {
                val url = "https://github.com/xycvip/HongGuoTV"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = runCatching { context.startActivity(intent) }.isSuccess
                if (!opened) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("仓库地址", url))
                    vm.toast("无法打开浏览器，仓库地址已复制")
                }
            },
        )
    }
}

// ------------------------------------------------------------------ 通用

private data class ChoiceRequest(
    val title: String,
    val choices: List<Choice>,
    val selected: String,
    val description: String? = null,
    val onPick: (String) -> Unit,
)

private data class SliderRequest(
    val title: String,
    val value: Int,
    val min: Int,
    val max: Int,
    val step: Int,
    val format: (Int) -> String,
    val onPreview: (Int) -> Unit,
    val onDismiss: () -> Unit,
    /** 左右键每档真实变化文案；档位型滑块传它，避免刻度提示把档位当成百分比。 */
    val stepLabel: String? = null,
)

private data class ConfirmRequest(
    val title: String,
    val message: String,
    val onConfirm: () -> Unit,
)

/** 设备轮换弹窗四种状态的文案配置：正文、确认按钮文案、确认按钮是否可点、关闭按钮文案。 */
private data class RotationDialogCopy(
    val message: String,
    val confirmLabel: String,
    val confirmEnabled: Boolean,
    val dismissLabel: String?,
)

@Composable
private fun SectionTab(
    section: SettingsSection,
    selected: Boolean,
    onClick: () -> Unit,
    requester: FocusRequester? = null,
    rightFocus: FocusRequester? = null,
    downFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            // 焦点属性放在 clickable 之前（官方推荐顺序）。
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            // 显式连线：右/下进入右侧内容区首行，首项向上回到顶栏，末项向下也交给内容区，
            // 避免几何搜索在「导轨已到底」时找不到目标而导致焦点丢失。
            .focusProperties {
                if (rightFocus != null) right = rightFocus
                if (downFocus != null) down = downFocus
                if (upFocus != null) up = upFocus
            }
            .clip(RoundedCornerShape(d(12)))
            .background(
                when {
                    focused -> Color(0x14FFFFFF)
                    selected -> Rouge.Veil
                    else -> Color.Transparent
                },
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    selected -> Rouge.Core.copy(0.35f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(d(12)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(16), vertical = d(11)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            section.icon,
            null,
            tint = if (focused || selected) Rouge.Bright else Paper.Tertiary,
            modifier = Modifier.size(d(18)),
        )
        Spacer(Modifier.width(d(12)))
        Text(
            section.label,
            style = MaterialTheme.typography.titleSmall,
            color = if (focused || selected) Paper.Pure else Paper.Secondary,
        )
    }
}

@Composable
private fun SettingRow(
    title: String,
    description: String,
    value: String? = null,
    toggle: Boolean? = null,
    onClick: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val active = focused && onClick != null
    Row(
        Modifier
            .fillMaxWidth()
            // 焦点属性放在 clickable 之前（官方推荐顺序）；仅弹窗首行需要外部指定初始焦点。
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(13)))
            .background(
                when {
                    active -> Color(0x1AFFFFFF)
                    focused -> Color(0x14FFFFFF)
                    else -> Color(0x08FFFFFF)
                },
            )
            .border(
                d(1.2f),
                if (focused) Rouge.Bright else Color(0x0AFFFFFF),
                RoundedCornerShape(d(13)),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = onClick != null || onToggle != null,
            ) {
                if (onToggle != null && toggle != null) onToggle(!toggle) else onClick?.invoke()
            }
            .padding(horizontal = d(18), vertical = d(12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Paper.Primary)
            Spacer(Modifier.height(d(3)))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = Paper.Tertiary,
                maxLines = 1,
                // 默认 overflow 是 Clip，超宽会从字腰切断；高缩放（130% 以上）时
                // 长说明一定会超，给省略号至少让它读起来是「还有下文」而不是坏掉。
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (toggle != null) {
            TogglePill(toggle, focused)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value.orEmpty(), style = MaterialTheme.typography.labelMedium, color = if (focused) Gold.Bright else Paper.Secondary)
                if (onClick != null) {
                    Spacer(Modifier.width(d(6)))
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = if (focused) Paper.Primary else Paper.Tertiary,
                        modifier = Modifier.size(d(17)),
                    )
                }
            }
        }
    }
}

@Composable
private fun TogglePill(on: Boolean, focused: Boolean) {
    val offset by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 500f), label = "toggle")
    val travel = with(androidx.compose.ui.platform.LocalDensity.current) { (d(46) - d(26)).toPx() }
    val bg by animateColorAsState(
        when {
            on && focused -> Rouge.Bright
            on -> Rouge.Core
            focused -> Color(0x33FFFFFF)
            else -> Color(0x1AFFFFFF)
        },
        tween(160),
        label = "toggle-bg",
    )
    Box(
        Modifier
            .width(d(46))
            .height(d(26))
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(d(1f), if (focused) Color.White.copy(0.65f) else Color.Transparent, RoundedCornerShape(999.dp))
            .padding(horizontal = d(3)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .graphicsLayer { translationX = offset * travel }
                .size(d(20))
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(13)))
            .background(Color(0x06FFFFFF))
            .padding(horizontal = d(18), vertical = d(13)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Paper.Secondary)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
    }
}

/** 屏蔽词管理：列表删除 + 输入框添加。遥控器用系统输入法输入。 */
@Composable
private fun BlockedWordsDialog(
    words: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val addFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    var fieldFocused by remember { mutableStateOf(false) }

    fun closeKeyboard() {
        focusManager.clearFocus()
        ime?.hide()
    }

    // 输入态下返回键只收键盘，不关闭弹窗；输入框失焦后返回键恢复正常关闭。
    // 之前的做法缺了这一层：返回直接把 Dialog 关掉，输入法窗口却留在屏幕上。
    BackHandler(enabled = fieldFocused) { closeKeyboard() }
    // 弹窗退出时兜底收键盘，避免 Dialog 销毁后输入法残留。
    DisposableEffect(Unit) { onDispose { ime?.hide() } }

    AppDialog(
        title = "弹幕屏蔽词",
        message = if (words.isEmpty()) "还没有屏蔽词，命中任意一个词的弹幕都不会显示。" else null,
        confirmText = "完成",
        dismissText = null,
        onConfirm = {
            closeKeyboard()
            onDismiss()
        },
        onDismiss = {
            closeKeyboard()
            onDismiss()
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(d(12)))
                    .background(Color(0x0FFFFFFF))
                    .padding(horizontal = d(16), vertical = d(12)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Paper.Pure, fontSize = MaterialTheme.typography.titleSmall.fontSize),
                    cursorBrush = SolidColor(Rouge.Bright),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (draft.isNotBlank()) {
                            onAdd(draft)
                            draft = ""
                        }
                    }),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text("输入要屏蔽的词", style = MaterialTheme.typography.titleSmall, color = Paper.Disabled)
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .onFocusChanged { info ->
                            fieldFocused = info.isFocused
                            if (!info.isFocused) ime?.hide()
                        }
                        // 遥控器不会困在输入框里：按「下」直接到「添加」，再按 OK 入列。
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                                addFocus.tryRequestFocus()
                            } else {
                                false
                            }
                        },
                )
                Spacer(Modifier.width(d(10)))
                TvButton(
                    text = "添加",
                    onClick = {
                        if (draft.isNotBlank()) {
                            onAdd(draft)
                            draft = ""
                        }
                    },
                    tone = ButtonTone.Primary,
                    focusRequester = addFocus,
                )
            }
            if (words.isNotEmpty()) {
                Spacer(Modifier.height(d(12)))
                LazyColumn(Modifier.fillMaxWidth().height(d(220)), verticalArrangement = Arrangement.spacedBy(d(6))) {
                    words.forEach { word ->
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(d(10)))
                                    .background(Color(0x0AFFFFFF))
                                    .padding(horizontal = d(14), vertical = d(10)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(word, style = MaterialTheme.typography.bodyMedium, color = Paper.Secondary)
                                Spacer(Modifier.weight(1f))
                                TvButton(text = "移除", onClick = { onRemove(word) }, tone = ButtonTone.Ghost)
                            }
                        }
                    }
                }
            }
        }
    }
}
