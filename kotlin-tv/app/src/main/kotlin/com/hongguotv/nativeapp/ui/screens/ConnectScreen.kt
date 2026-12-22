// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.RoundIconButton
import com.hongguotv.nativeapp.ui.components.ScreenTopBar
import com.hongguotv.nativeapp.ui.components.SmartImage
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.CastPhase
import com.hongguotv.nativeapp.ui.data.CastState
import com.hongguotv.nativeapp.ui.data.LanState
import com.hongguotv.nativeapp.ui.idleAware
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import kotlinx.coroutines.delay

private enum class ConnectTab { CAST, PHONE }

/**
 * 电视端「互联」页：一个入口，两页可切换。
 *
 * - 「投播」：分享文案识别播放（扫码打开投播页 + 手机访问地址），与手机 App 配对无关；
 * - 「手机互动」：与手机互动（6 位配对码 + 已连手机 + 甩屏/播控/一起看/同步/互传），
 *   与分享文案无关。
 *
 * 顶栏下方一条分段切换条，遥控器左右键直接切页；配对码 60 秒自动换新并显示倒计时，
 * 因此不再需要右上角刷新键。
 */
@Composable
fun ConnectScreen(
    vm: AppViewModel,
    state: CastState,
    onBack: () -> Unit,
    showBack: Boolean = true,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onDismissCandidates: () -> Unit,
    onPick: (Series) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 不在此处订阅 lan：局域网心跳/倒计时每 250ms 刷新一次，若顶层订阅会连带
    // 重组整个投播页（含二维码票根）。把订阅下沉到真正用到 lan 的状态胶囊与手机互动页。
    var tab by remember { mutableStateOf(ConnectTab.CAST) }
    // 未切过去时页面完全不组合（静止零负载）；切过去先播一次轻量进场动画，
    // 进场完成后才把 settled 置 true、启动扫光/倒计时等常驻动画，避免瞬间叠加掉帧。
    var settled by remember { mutableStateOf(false) }

    val castTabFocus = remember { FocusRequester() }
    val phoneTabFocus = remember { FocusRequester() }
    val castContentFocus = remember { FocusRequester() }
    val phoneContentFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        onStart()
        vm.lan.start()
        vm.lan.reconcile()
        // 等首帧布局完成后把初始焦点落到分段切换条，遥控器立刻可用。
        withFrameNanos { }
        withFrameNanos { }
        runCatching { castTabFocus.requestFocus() }
    }
    DisposableEffect(Unit) {
        onDispose { onStop() }
    }
    // 切页后保证焦点稳定落在新选中项，避免遥控器焦点丢失到页面外。
    LaunchedEffect(tab) {
        settled = false
        withFrameNanos { }
        runCatching {
            (if (tab == ConnectTab.CAST) castTabFocus else phoneTabFocus).requestFocus()
        }
    }

    Column(modifier.fillMaxSize()) {
        ScreenTopBar(
            title = "互联",
            subtitle = "ONE LINK · 投播 / 手机互动",
            onBack = onBack,
            showBack = showBack,
            actions = { ConnectStatusPill(state, vm) },
        )

        // 顶栏下方居中的分段切换条：遥控器左右键切换两页，各自独占整屏。
        ConnectSegmentBar(
            tab = tab,
            onTab = { tab = it },
            castFocus = castTabFocus,
            phoneFocus = phoneTabFocus,
        )

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = ui.gutter, vertical = d(14)),
            contentAlignment = Alignment.Center,
        ) {
            // key(tab)：每次切页重新组合一个只播一次的进场容器（0→1 淡入 + 轻微上浮），
            // 进场结束后回调 onEntered 启动该页的常驻动画。未选中的页不在此组合 = 静止。
            key(tab) {
                ConnectPageEnter(onEntered = { settled = true }) {
                    when (tab) {
                        ConnectTab.CAST -> CastPage(
                            state = state,
                            focusRequester = castContentFocus,
                            onRestart = onRestart,
                            animate = settled,
                        )
                        ConnectTab.PHONE -> PhonePage(
                            vm = vm,
                            focusRequester = phoneContentFocus,
                            animate = settled,
                        )
                    }
                }
            }
        }
    }

    if (state.candidates.isNotEmpty()) {
        ConnectCandidateDialog(
            candidates = state.candidates,
            headline = state.lastTitle,
            onPick = onPick,
            onDismiss = onDismissCandidates,
        )
    }
}

// ------------------------------------------------------------------ 顶栏下方分段切换条

@Composable
private fun ConnectSegmentBar(
    tab: ConnectTab,
    onTab: (ConnectTab) -> Unit,
    castFocus: FocusRequester,
    phoneFocus: FocusRequester,
) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .widthIn(max = d(620))
                .fillMaxWidth(0.62f)
                .clip(RoundedCornerShape(d(999)))
                .background(Color(0x0FFFFFFF))
                .border(d(1f), Ink.LineSoft, RoundedCornerShape(d(999)))
                .padding(d(5)),
        ) {
            ConnectSegmentItem(
                label = "投播",
                icon = Icons.Rounded.Cast,
                selected = tab == ConnectTab.CAST,
                focusRequester = castFocus,
                switchKey = Key.DirectionRight,
                onSelect = { onTab(ConnectTab.CAST) },
                onSwitch = { onTab(ConnectTab.PHONE) },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(d(6)))
            ConnectSegmentItem(
                label = "手机互动",
                icon = Icons.Rounded.CastConnected,
                selected = tab == ConnectTab.PHONE,
                focusRequester = phoneFocus,
                switchKey = Key.DirectionLeft,
                onSelect = { onTab(ConnectTab.PHONE) },
                onSwitch = { onTab(ConnectTab.CAST) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ConnectSegmentItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    focusRequester: FocusRequester,
    switchKey: Key,
    onSelect: () -> Unit,
    onSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val active = selected || focused
    Row(
        modifier
            .clip(RoundedCornerShape(d(999)))
            .background(
                when {
                    selected -> Gold.Core.copy(alpha = 0.18f)
                    focused -> Color(0x18FFFFFF)
                    else -> Color.Transparent
                },
            )
            .border(
                d(1.2f),
                if (active) Gold.Core else Color.Transparent,
                RoundedCornerShape(d(999)),
            )
            .focusRequester(focusRequester)
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onSelect)
            // 遥控器左右键直接在两页之间切换，不必退回主页再选入口。
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == switchKey) {
                    onSwitch()
                    true
                } else {
                    false
                }
            }
            .padding(vertical = d(11)),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            tint = if (active) Gold.Core else Paper.Tertiary,
            modifier = Modifier.size(d(19)),
        )
        Spacer(Modifier.width(d(10)))
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            color = if (active) Paper.Pure else Paper.Secondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

// ------------------------------------------------------------------ 切页进场动画

/**
 * 单次进场动画：透明度 0→1 + 12dp 轻微上浮，260ms 完成。
 * 只在切到本页时由 key(tab) 触发一次；结束后回调 onEntered，由父级启动常驻动画。
 * 进场期间不跑任何无限动画，避免切页瞬间掉帧。
 */
@Composable
private fun ConnectPageEnter(
    onEntered: () -> Unit,
    content: @Composable () -> Unit,
) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, animationSpec = tween(260, easing = FastOutSlowInEasing))
        onEntered()
    }
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 12.dp.toPx()
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

// ------------------------------------------------------------------ 页一：投播（分享文案识别播放）

@Composable
private fun CastPage(
    state: CastState,
    focusRequester: FocusRequester,
    onRestart: () -> Unit,
    animate: Boolean = true,
) {
    // 「登机牌」大气横构图：左边大字与状态、右边可撕的二维码票根，底部四步流程。
    // 复用旧 CastScreen 的成熟版式，只把重复的「局域网互动」入口换成通道重启键。
    Column(Modifier.widthIn(max = d(1180)).fillMaxWidth()) {
        Row(
            Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CastCopy(
                state,
                Modifier.weight(1f).padding(end = d(44)),
                showLanEntry = false,
                onRestart = onRestart,
                restartFocus = focusRequester,
            )
            TicketQr(state, animate = animate)
        }
        Spacer(Modifier.height(d(20)))
        StepStrip(state)
    }
}

// ------------------------------------------------------------------ 页二：手机互动（与手机配对互动）

@Composable
private fun PhonePage(
    vm: AppViewModel,
    focusRequester: FocusRequester,
    animate: Boolean = true,
) {
    // 与投播页完全同构的「登机牌」横构图：左栏大字与状态，右栏可撕的 6 位配对码票根，
    // 底部四步流程条。倒计时只在票根内的最小组件里秒级刷新，不触发整页重组。
    val lan by vm.lan.state.collectAsStateWithLifecycle()
    Column(Modifier.widthIn(max = d(1180)).fillMaxWidth()) {
        Row(
            Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneCopy(
                lan = lan,
                modifier = Modifier.weight(1f).padding(end = d(44)),
                onSync = { vm.lan.syncNow() },
                actionFocus = focusRequester,
            )
            PinTicket(lan = lan, vm = vm, animate = animate)
        }
        Spacer(Modifier.height(d(20)))
        PhoneStepStrip(lan = lan)
    }
}

/** 左栏：与投播页 CastCopy 同样的远看大字 + 状态块 + 访问/操作条。 */
@Composable
private fun PhoneCopy(
    lan: LanState,
    modifier: Modifier = Modifier,
    onSync: () -> Unit,
    actionFocus: FocusRequester? = null,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(d(28))
                    .height(d(1.5f))
                    .background(Brush.horizontalGradient(listOf(Gold.Core, Color.Transparent))),
            )
            Spacer(Modifier.width(d(10)))
            Text(
                "配对直连 · 同一 Wi-Fi",
                style = MaterialTheme.typography.labelSmall,
                color = Gold.Core,
                letterSpacing = 2.sp,
            )
        }
        Spacer(Modifier.height(d(18)))
        Text(
            "手机连电视",
            style = MaterialTheme.typography.displaySmall,
            color = Paper.Pure,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        )
        Text(
            "甩屏与同看",
            style = MaterialTheme.typography.displaySmall,
            color = Gold.Core,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        )
        Spacer(Modifier.height(d(16)))
        Text(
            "手机打开红果 App，进入「我的 → 连接电视」\n输入 6 位配对码即可直连，甩屏、播控、一起看与同步",
            style = MaterialTheme.typography.bodyLarge,
            color = Paper.Secondary,
            modifier = Modifier.widthIn(max = d(560)),
        )
        Spacer(Modifier.height(d(26)))

        val peer = lan.connected
        Row(verticalAlignment = Alignment.CenterVertically) {
            ConnectDot(if (peer != null) Gold.Core else if (lan.available) Gold.Core else Rouge.Bright)
            Spacer(Modifier.width(d(12)))
            Column {
                Text(
                    if (peer != null) "已连接 · ${peer.name}" else lan.message.ifBlank { "等待手机连接…" },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (peer == null && !lan.available) Rouge.Bright else Paper.Primary,
                )
                if (peer != null) {
                    Spacer(Modifier.height(d(3)))
                    Text(
                        "一起看：${if (lan.watchParty) "进行中" else "未开启"} · 同步：${lan.syncStatus.ifBlank { "已就绪" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Paper.Tertiary,
                    )
                }
            }
        }
        Spacer(Modifier.height(d(16)))
        Row(
            Modifier
                .clip(RoundedCornerShape(d(14)))
                .background(Color(0x0DFFFFFF))
                .border(d(1f), Ink.LineSoft, RoundedCornerShape(d(14)))
                .padding(horizontal = d(18), vertical = d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("连接状态", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
                Spacer(Modifier.height(d(4)))
                Text(
                    if (peer != null) "直连已建立 · 不经云端" else "配对码 60 秒自动换新",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    color = if (peer != null) Gold.Core else Paper.Primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (peer != null) {
                Spacer(Modifier.width(d(12)))
                ConnectAction("同步资料", Icons.Rounded.CloudSync, actionFocus, onSync)
            }
        }
    }
}

/** 右栏：与投播票根同款的暖白「配对票根」——6 位配对码 + 60 秒倒计时环。 */
@Composable
private fun PinTicket(lan: LanState, vm: AppViewModel, animate: Boolean = true) {
    val notch = Color(0xFF07080D)
    val connected = lan.connected != null
    Box {
        Column(
            Modifier
                .width(d(338))
                .clip(RoundedCornerShape(d(24)))
                .background(TicketPaper)
                .border(d(1f), Gold.Core.copy(alpha = 0.55f), RoundedCornerShape(d(24)))
                .padding(horizontal = d(22), vertical = d(18)),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "HONGGUO TV",
                    style = MaterialTheme.typography.labelSmall,
                    color = QrInk.copy(alpha = 0.72f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.4.sp,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "配对票根",
                    style = MaterialTheme.typography.labelSmall,
                    color = QrInk.copy(alpha = 0.42f),
                )
            }
            Spacer(Modifier.height(d(14)))
            DashedDivider(QrInk.copy(alpha = 0.2f))
            Spacer(Modifier.height(d(18)))

            // 6 位配对码：分成 3 + 3 两组，远看清晰、近看不刺眼。
            val pin = lan.pin
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(6) { i ->
                    val ch = pin.getOrNull(i)
                    Box(
                        Modifier
                            .size(d(40), d(56))
                            .clip(RoundedCornerShape(d(10)))
                            .background(Color.White)
                            .border(d(1f), Gold.Core.copy(alpha = 0.45f), RoundedCornerShape(d(10))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            ch?.toString() ?: "·",
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Monospace,
                            color = if (ch == null) QrInk.copy(alpha = 0.22f) else QrInk,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (i == 2) Spacer(Modifier.width(d(12)))
                    else if (i < 5) Spacer(Modifier.width(d(5)))
                }
            }

            Spacer(Modifier.height(d(16)))
            // 倒计时隔离在独立组件里：每秒最多一次状态变化，只重组这个小圆环。
            if (!connected) {
                PinCountdown(lan = lan, vm = vm, animate = animate)
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ConnectDot(Gold.Core)
                    Spacer(Modifier.width(d(10)))
                    Text(
                        "已连接 · ${lan.connected.name}",
                        style = MaterialTheme.typography.titleSmall,
                        color = QrInk.copy(alpha = 0.8f),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(d(14)))
            Text(
                "手机「我的 → 连接电视」输入配对码",
                style = MaterialTheme.typography.titleSmall,
                color = QrInk.copy(alpha = 0.82f),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(d(4)))
            Text(
                "与手机连同一个 Wi-Fi · 60 秒自动换新",
                style = MaterialTheme.typography.labelSmall,
                color = QrInk.copy(alpha = 0.45f),
            )
            Spacer(Modifier.height(d(14)))
            DashedDivider(QrInk.copy(alpha = 0.2f))
            Spacer(Modifier.height(d(12)))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "直连 · 不经云端",
                    style = MaterialTheme.typography.labelSmall,
                    color = QrInk.copy(alpha = 0.5f),
                    letterSpacing = 0.8.sp,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (pin.isBlank()) "—" else if (connected) "LINKED" else "READY",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pin.isBlank()) QrInk.copy(alpha = 0.3f) else Gold.Deep,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.2.sp,
                )
            }
        }

        TicketNotch(notch, Alignment.TopStart, Modifier.offset(x = -d(8), y = d(39)))
        TicketNotch(notch, Alignment.TopEnd, Modifier.offset(x = d(8), y = d(39)))
        ScanSweep(active = animate && !connected && lan.pin.isNotBlank())
    }
}

/**
 * 60 秒倒计时环：独立组件，循环 250ms 读一次真实剩余毫秒，但只在「整秒」变化时写状态，
 * 避免每 250ms 重组整页。归零时主动换新，与 LanHub 心跳上的过期换新互为兜底。
 */
@Composable
private fun PinCountdown(lan: LanState, vm: AppViewModel, animate: Boolean = true) {
    val pin = lan.pin
    val connected = lan.connected != null
    // 进场动画完成前静默显示当前真实剩余秒数，不启动 250ms 循环、不触发任何重组。
    var remainSec by remember(pin) {
        mutableStateOf(((vm.lan.pinRemainingMs() + 999) / 1000).coerceIn(0L, 60L))
    }
    LaunchedEffect(pin, connected, animate) {
        if (!animate) return@LaunchedEffect
        while (true) {
            val left = vm.lan.pinRemainingMs()
            val sec = ((left + 999) / 1000).coerceIn(0L, 60L)
            if (sec != remainSec) remainSec = sec
            if (left <= 0L && !connected) {
                vm.lan.refreshPin()
                delay(400L)
            }
            delay(250L)
        }
    }
    val progress = (remainSec / 60f).coerceIn(0f, 1f)
    val stroke = d(4)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(d(60)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val style = Stroke(width = stroke.toPx())
                drawArc(
                    color = QrInk.copy(alpha = 0.12f),
                    startAngle = -90f, sweepAngle = 360f, useCenter = false,
                    topLeft = Offset.Zero, size = Size(size.width, size.height),
                    style = style,
                )
                drawArc(
                    color = if (remainSec <= 10) Rouge.Bright else Gold.Deep,
                    startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                    topLeft = Offset.Zero, size = Size(size.width, size.height),
                    style = style,
                )
            }
            Text(
                "$remainSec",
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                color = if (remainSec <= 10) Rouge.Bright else QrInk.copy(alpha = 0.82f),
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(d(12)))
        Text(
            "秒后自动换新配对码",
            style = MaterialTheme.typography.labelSmall,
            color = QrInk.copy(alpha = 0.5f),
        )
    }
}

/** 底部四步流程条：与投播页 StepStrip 同款视觉，随连接进度点亮。 */
@Composable
private fun PhoneStepStrip(lan: LanState, modifier: Modifier = Modifier) {
    val steps = listOf(
        "连同一 Wi-Fi" to "手机与电视在同一网络",
        "输入配对码" to "手机「我的 → 连接电视」",
        "配对直连" to "6 位码 · 60 秒自动换新",
        "甩屏与同看" to "接力 · 播控 · 同步",
    )
    val active = when {
        lan.connected != null -> 3
        lan.pin.isNotBlank() -> 1
        lan.available -> 0
        else -> 0
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(18)))
            .background(Color(0x0FFFFFFF))
            .border(d(1f), Ink.LineSoft, RoundedCornerShape(d(18)))
            .padding(horizontal = d(22), vertical = d(14)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        steps.forEachIndexed { index, (title, hint) ->
            val done = index < active
            val current = index == active
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "0${index + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = when {
                        current -> Gold.Core
                        done -> Gold.Deep
                        else -> Paper.Tertiary
                    },
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.width(d(10)))
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (current) Paper.Pure else Paper.Secondary,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(d(2)))
                    Text(
                        hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = Paper.Tertiary,
                        maxLines = 1,
                    )
                }
            }
            if (index < steps.lastIndex) {
                Box(
                    Modifier
                        .width(d(1))
                        .height(d(28))
                        .background(if (done) Gold.Core.copy(alpha = 0.5f) else Ink.LineSoft),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 交互小件

@Composable
private fun ConnectAction(
    label: String,
    icon: ImageVector,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(d(12)))
            .background(if (focused) Color(0x24FFFFFF) else Color(0x0BFFFFFF))
            .border(d(1.2f), if (focused) Gold.Core else Ink.LineSoft, RoundedCornerShape(d(12)))
            .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(16), vertical = d(9)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Gold.Core else Paper.Secondary, modifier = Modifier.size(d(17)))
        Spacer(Modifier.width(d(7)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Paper.Pure, maxLines = 1)
    }
}

/** 状态点：静态渲染，不用逐帧无限动画——TV 端常驻 60fps 重组是切页卡顿的隐形负载。 */
@Composable
private fun ConnectDot(color: Color, active: Boolean = true) {
    Box(Modifier.size(d(9)).clip(CircleShape).background(color.copy(alpha = if (active) 0.9f else 0.45f)))
}

@Composable
private fun ConnectStatusPill(state: CastState, vm: AppViewModel) {
    val lan by vm.lan.state.collectAsStateWithLifecycle()
    val (label, color) = when {
        lan.connected != null -> "已连接手机" to Gold.Core
        state.phase == CastPhase.READY -> "通道已开启" to Gold.Core
        state.phase == CastPhase.STARTING -> "正在开启" to Paper.Secondary
        state.phase == CastPhase.RECEIVING -> "正在识别" to Rouge.Bright
        state.phase == CastPhase.FAILED -> "通道异常" to Rouge.Bright
        else -> "已停止" to Paper.Tertiary
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(d(999)))
            .background(color.copy(alpha = 0.12f))
            .border(d(1f), color.copy(alpha = 0.35f), RoundedCornerShape(d(999)))
            .padding(horizontal = d(14), vertical = d(7)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConnectDot(color, active = state.running || lan.connected != null)
        Spacer(Modifier.width(d(8)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

// ------------------------------------------------------------------ 候选弹窗（投播匹配）

@Composable
private fun ConnectCandidateDialog(
    candidates: List<Series>,
    headline: String,
    onPick: (Series) -> Unit,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(candidates) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { firstFocus.requestFocus() }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val rows = ((candidates.size + 1) / 2).coerceIn(1, 3)
        Column(
            Modifier
                .fillMaxWidth(0.82f)
                .widthIn(max = d(980))
                .idleAware()
                .clip(RoundedCornerShape(d(26)))
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0C0F17))))
                .border(d(1f), Gold.Core.copy(alpha = 0.22f), RoundedCornerShape(d(26)))
                .padding(d(26)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.width(d(22)).height(d(2)).clip(RoundedCornerShape(99.dp))
                                .background(Brush.horizontalGradient(listOf(Rouge.Bright, Gold.Core))),
                        )
                        Spacer(Modifier.width(d(8)))
                        Text("投播匹配", style = MaterialTheme.typography.labelSmall, color = Gold.Core, letterSpacing = 1.6.sp)
                    }
                    Spacer(Modifier.height(d(10)))
                    Text("选择要播放的剧集", style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(d(6)))
                    Text(
                        if (headline.isBlank()) "找到 ${candidates.size} 个可能匹配的剧集，确认后再开播。"
                        else "「$headline」匹配到 ${candidates.size} 部剧，确认后再开播。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Paper.Tertiary,
                    )
                }
                RoundIconButton(Icons.Rounded.Close, onDismiss, size = d(40), iconSize = d(17), contentDescription = "关闭")
            }
            Spacer(Modifier.height(d(18)))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().height(d(rows * 132)),
                horizontalArrangement = Arrangement.spacedBy(d(12)),
                verticalArrangement = Arrangement.spacedBy(d(12)),
            ) {
                items(candidates, key = { it.id }) { series ->
                    ConnectCandidateRow(series, if (series.id == candidates.firstOrNull()?.id) firstFocus else null) { onPick(series) }
                }
            }
        }
    }
}

@Composable
private fun ConnectCandidateRow(
    series: Series,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(d(16)))
            .background(if (focused) Color(0x1FFFFFFF) else Color(0x0AFFFFFF))
            .border(d(1.2f), if (focused) Gold.Core else Ink.LineSoft, RoundedCornerShape(d(16)))
            .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(d(8)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(d(68), d(98)).clip(RoundedCornerShape(d(10))).background(Ink.SurfaceHigh)) {
            SmartImage(series.cover, Modifier.fillMaxSize(), fallbackTitle = series.title)
        }
        Spacer(Modifier.width(d(12)))
        Column(Modifier.weight(1f)) {
            Text(series.title, style = MaterialTheme.typography.titleSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(d(5)))
            Text(
                series.tags.ifBlank { series.badge }.take(18).ifBlank { "剧集" },
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = if (focused) Gold.Core else Paper.Disabled, modifier = Modifier.size(d(18)))
    }
}
