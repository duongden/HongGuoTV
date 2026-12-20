// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hongguotv.nativeapp.ui.data.NoticeKind
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hongguotv.core.RotationScope
import com.hongguotv.core.VideoRotation
import com.hongguotv.nativeapp.ui.idleAware
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d

/** 统一的弹窗容器：深色玻璃卡片 + 顶部细金线，任何页面调用都保持同一气质。 */
@Composable
fun AppDialog(
    title: String,
    message: String? = null,
    confirmText: String = "确定",
    dismissText: String? = "取消",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /**
     * 播控旋转角度（0/90/180/270）：播放页把播控整体转向画面时，弹窗是独立 Window，
     * 不接这个角度就会「主体竖着、弹窗横着」。卡片本身小且居中，绕自身中心转即可，
     * 不需要像全屏覆盖层那样对调尺寸。
     */
    rotation: Int = 0,
    /** 确认按钮是否可点：异步任务进行中传 false，避免重复触发。默认 true 不影响其它调用。 */
    confirmEnabled: Boolean = true,
    content: (@Composable () -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val confirmFocus = remember { FocusRequester() }
        Column(
            Modifier
                .then(
                    if (rotation != 0) Modifier.graphicsLayer { rotationZ = rotation.toFloat() } else Modifier
                )
                .widthIn(min = d(420), max = d(560))
                .clip(RoundedCornerShape(d(24)))
                // 无人观看：Dialog 是独立 Window，主窗口遮罩盖不到，跟着全局阶段压暗；
                // 变暗时第一下按键只点亮、不交给按钮，避免看清前误操作。
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(30)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .width(d(46))
                    .height(d(3))
                    .clip(RoundedCornerShape(99.dp))
                    .background(Brush.horizontalGradient(listOf(Rouge.Bright, Gold.Core))),
            )
            Spacer(Modifier.height(d(20)))
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(d(12)))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper.Secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (content != null) {
                Spacer(Modifier.height(d(18)))
                content()
            }
            Spacer(Modifier.height(d(26)))
            Row(horizontalArrangement = Arrangement.spacedBy(d(12)), verticalAlignment = Alignment.CenterVertically) {
                if (dismissText != null) {
                    TvButton(dismissText, onDismiss, tone = ButtonTone.Ghost)
                }
                TvButton(
                    confirmText,
                    onConfirm,
                    tone = ButtonTone.Primary,
                    focusRequester = confirmFocus,
                    enabled = confirmEnabled,
                )
            }
        }
        LaunchedEffect(Unit) { runCatching { confirmFocus.requestFocus() } }
    }
}

data class Choice(val key: String, val label: String, val hint: String? = null)

/** 单选弹窗：清晰度、倍速、主题等设置共用。 */
@Composable
fun ChoiceDialog(
    title: String,
    choices: List<Choice>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    /** 标题下的说明文字；仅需要在选项前解释后果的场景传入（如界面模式切换）。 */
    description: String? = null,
    /** 播控旋转角度，含义同 [AppDialog.rotation]。 */
    rotation: Int = 0,
) {
    // 打开即把焦点落到当前选中项。原来这里是空的 LaunchedEffect，弹窗没有任何选项获焦，
    // 焦点高亮（选项条）要等用户按几次方向键、焦点偶然落到某项才出现，看起来像「卡了一下」。
    val initialFocus = remember { FocusRequester() }
    val selectedIndex = choices.indexOfFirst { it.key == selected }.coerceAtLeast(0)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints {
            // 选项数量差异极大（3~35 项，例如 32 组焦点配色）。给选项区一个随屏幕自适应的
            // 高度上限：内容未超限时保持紧凑卡片，超出时在容器内滚动；焦点项由 Compose
            // scrollable 的默认 bringIntoView 自动滚入视口，遥控器不会够不到底部选项。
            val listMaxHeight = (maxHeight - d(150)).coerceAtLeast(d(140))
            Column(
                Modifier
                    .then(
                        if (rotation != 0) Modifier.graphicsLayer { rotationZ = rotation.toFloat() } else Modifier
                    )
                    .widthIn(min = d(360), max = d(460))
                    .clip(RoundedCornerShape(d(24)))
                    // 无人观看：独立 Window，跟主窗口一起压暗，并回报按键唤醒。
                    .idleAware()
                    .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                    .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                    .padding(d(26)),
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
                if (description != null) {
                    Spacer(Modifier.height(d(10)))
                    Text(description, style = MaterialTheme.typography.bodyMedium, color = Paper.Secondary)
                }
                Spacer(Modifier.height(d(16)))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(d(8)),
                ) {
                    choices.forEachIndexed { index, choice ->
                        val active = choice.key == selected
                        ChoiceRow(choice, active, if (index == selectedIndex) initialFocus else null) {
                            onSelect(choice.key)
                        }
                    }
                }
                Spacer(Modifier.height(d(12)))
                TextButtonRow("关闭", onDismiss)
            }
        }
        // BoxWithConstraints 是 SubcomposeLayout：选项行在测量阶段才子组合、焦点节点才 attach，
        // 而本 effect 在父组合阶段就执行，单次请求会落空（与选集抽屉首次进入同一个坑）。
        // 跨帧重试直到节点 attach，落点仍是当前选中项，不改变焦点规则。
        LaunchedEffect(Unit) {
            repeat(12) {
                if (initialFocus.tryRequestFocus()) return@LaunchedEffect
                withFrameNanos { }
            }
        }
    }
}

/**
 * 画面旋转弹窗。
 *
 * 造型沿用罗盘（0° 上 / 90° 右 / 180° 下 / 270° 左，遥控器左右键沿表盘顺时针 / 逆时针走），
 * 这一版只修毛病，不动交互骨架：
 *
 * 1. 正八边形：中心圆原来是 `clip(CircleShape)` + `background(brush)`，圆形是靠 RenderNode
 *    的 Outline 蒙版裁出来的，低端电视 GPU 细分不足时就被画成八边形（角度块早前也是这个病，
 *    注释里留过记录）。现在画面里所有圆一律走 `drawCircle` 路径绘制，不再依赖 clip / shadow
 *    的圆形轮廓，八边形无处可生。
 * 2. 色板：并回全局胭脂红 + 鎏金，删掉这套弹窗独占的 #FF5A5F 橙红；从设置页点进来不再换色。
 * 3. 焦点：原来整块罗盘是一个 focusable + 手写方向键状态机，范围栏只能点、OK 键按不进去，
 *    系统焦点遍历与无障碍语义全被绕过。现在每个可选项自己 focusable，用 focusProperties
 *    连边，遥控器走原生焦点。
 * 4. 尺寸：表盘 300→260、角度块 76→60、弹窗收窄，1080p 电视上不再顶天立地。
 *
 * 另补两处体验：切到横竖导致角度被归一（90/180→0）时给明确提示，不再静默改值；
 * 底部加「重置 0°」。中心圆里放一块 16:9 电视示意，竖屏画面按角度实时转，看得见结果。
 *
 * 默认值（重装 / 清除数据后）是「横竖旋转 · 0°」：横竖模式下 90°/180° 置灰不可选，
 * 焦点落在 0°，与 Library 里的出厂默认一致。
 */
@Composable
fun RotationDialog(
    scope: RotationScope,
    rotation: VideoRotation,
    onScope: (RotationScope) -> Unit,
    onRotation: (VideoRotation) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        RotationPanel(scope, rotation, onScope, onRotation, onDismiss)
    }
}

/**
 * 弹窗本体。从 [RotationDialog] 里拆出来，是为了让 JVM 预览测试能把这一屏单独渲染成图片
 * （Dialog 是独立 Window，截 Activity 的 decorView 拿不到它）；正式包行为不变。
 */
@Composable
fun RotationPanel(
    scope: RotationScope,
    rotation: VideoRotation,
    onScope: (RotationScope) -> Unit,
    onRotation: (VideoRotation) -> Unit,
    onDismiss: () -> Unit,
) {
    val slots = listOf(0, 90, 180, 270)

    // 横竖模式下历史若停在 90/180（范围外角度），打开时兜底到 0°，
    // 否则置灰项会直接显示成选中态（红边 + 底色），看着像"还能选"。
    fun fold(angle: VideoRotation) =
        if (scope == RotationScope.HORIZONTAL_VERTICAL && (angle == VideoRotation.R90 || angle == VideoRotation.R180))
            VideoRotation.R0 else angle

    var curScope by remember { mutableStateOf(scope) }
    var curAngle by remember { mutableStateOf(fold(rotation)) }
    // 焦点停在哪个角度，预览就显示哪个 —— 中心圆和游标都读它，OK 才落盘。
    var focusedSlot by remember { mutableIntStateOf(fold(rotation).degree) }
    // 焦点此刻是否真在罗盘上。范围栏也有焦点，切范围时靠它区分「要不要把光标拽回 0°」。
    var dialFocused by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    val angleFocus = remember { List(4) { FocusRequester() } }
    val scopeFocus = remember { List(2) { FocusRequester() } }
    val resetFocus = remember { FocusRequester() }
    val doneFocus = remember { FocusRequester() }

    fun isAvailable(slot: Int) =
        curScope == RotationScope.FULL || slot == 0 || slot == 270

    // 环形相邻：左右键在同一范围里绕圈，跳过置灰项（横竖模式只有 0°/270°，正反都是这两档）。
    fun neighbor(slot: Int, step: Int): Int {
        val list = if (curScope == RotationScope.FULL) slots else listOf(0, 270)
        val i = list.indexOf(slot).let { if (it >= 0) it else 0 }
        return list[(i + step + list.size) % list.size]
    }

    fun applyScope(target: RotationScope) {
        if (target == curScope) return
        // 焦点正停在即将置灰的 90/180 上时，先把焦点挪到 0°，再切范围。
        // 反过来的话，那一帧块已经不可聚焦，焦点会掉到弹窗根节点上，方向键就没反应了。
        val leavingBadSlot = target == RotationScope.HORIZONTAL_VERTICAL &&
            dialFocused && (focusedSlot == 90 || focusedSlot == 180)
        if (leavingBadSlot) {
            focusedSlot = 0
            angleFocus[0].tryRequestFocus()
        }
        curScope = target
        onScope(target)
        if (target == RotationScope.HORIZONTAL_VERTICAL &&
            (curAngle == VideoRotation.R90 || curAngle == VideoRotation.R180)
        ) {
            // 范围收窄后 90/180 没了，角度归 0°。不再静默改值：中心圆跟着归零，下面出一行提示。
            curAngle = VideoRotation.R0
            focusedSlot = 0
            notice = "横竖旋转只含 0° 与 270°，当前角度已回到 0°"
        } else {
            notice = null
        }
    }

    fun confirm(slot: Int) {
        if (!isAvailable(slot)) return
        val target = VideoRotation.fromDegree(slot)
        curAngle = target
        onRotation(target)
    }

    // 提示 2.8 秒后自己退场，不占焦点、不拦按键。
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        kotlinx.coroutines.delay(2800)
        notice = null
    }

    // 预览角度：跟着焦点走，没有焦点时回落到已保存的角度。
    val previewSlot = if (focusedSlot in slots) focusedSlot else curAngle.degree

    // drawBehind / Canvas 里不能调 d()（@Composable），尺寸先按密度换成 px 传进去。
    val density = LocalDensity.current
    val hairPx = with(density) { d(1f).toPx() }
    // 角度块半径 —— 外圈的半径也取这个值：线正好从四个块的圆心穿过。
    val cellRadiusPx = with(density) { d(27f).toPx() }
    val cellStrokePx = with(density) { d(1.4f).toPx() }

    Column(
        Modifier
            .widthIn(min = d(408), max = d(468))
            .clip(RoundedCornerShape(d(24)))
            .idleAware()
            .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
            .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
            .padding(horizontal = d(24), vertical = d(22)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .width(d(46))
                .height(d(3))
                .clip(RoundedCornerShape(99.dp))
                .background(Brush.horizontalGradient(listOf(Rouge.Bright, Gold.Core))),
        )
        Spacer(Modifier.height(d(14)))
        Text("画面旋转", style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(d(6)))
        Text(
            "仅作用于播放画面，遥控器方向键调整",
            style = MaterialTheme.typography.labelSmall,
            color = Paper.Tertiary.copy(0.9f),
        )
        Spacer(Modifier.height(d(14)))

        // 范围栏：单行、居中，选中项后面直接挂当前角度。
        // 原来第二行的 "0° · 270°" 是在给范围做注解，但四个角度块就在下面、用不了的那两个会置灰，
        // 等于把同一件事说两遍；换成「名称 · 当前值」后，信息离眼睛更近，卡片也矮了一截。
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(d(8))) {
            listOf(RotationScope.HORIZONTAL_VERTICAL, RotationScope.FULL).forEachIndexed { index, s ->
                val selected = curScope == s
                val interaction = remember(s) { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                Box(
                    Modifier
                        .weight(1f)
                        .height(d(46))
                        .focusRequester(scopeFocus[index])
                        .focusProperties {
                            down = angleFocus[0]
                            if (index == 0) right = scopeFocus[1] else left = scopeFocus[0]
                        }
                        .clip(RoundedCornerShape(d(12)))
                        .background(if (selected) Rouge.Veil else Color(0x0AFFFFFF))
                        .border(
                            d(1.2f),
                            when {
                                focused -> Rouge.Bright
                                selected -> Rouge.Core.copy(0.55f)
                                else -> Color(0x1FFFFFFF)
                            },
                            RoundedCornerShape(d(12)),
                        )
                        .clickable(interactionSource = interaction, indication = null) { applyScope(s) }
                        .padding(horizontal = d(10)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        buildAnnotatedString {
                            append(s.label)
                            if (selected) {
                                withStyle(SpanStyle(color = Rouge.Bright, fontWeight = FontWeight.SemiBold)) {
                                    append("   ·   ")
                                    append(curAngle.label)
                                }
                            }
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) Paper.Pure else Paper.Secondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        // 给最上面那颗 0° 块留出呼吸：角度块贴着罗盘容器的顶边，
        // 这里只留 6dp 的话，它和范围卡片几乎是连在一起的。
        Spacer(Modifier.height(d(12)))

        // 罗盘：一圈贯穿四个角度块圆心的实线，配一层径向淡晕和 45° 方向的短刻度。
        Box(
            Modifier
                .size(d(260))
                .drawBehind {
                    val r = size.minDimension / 2f
                    // 关键几何：圈的半径 = 角度块圆心距，而不是容器半径。
                    // 原来画在容器边上，正好和四个块外切，看着像「一个圆里摆了四个圆」；
                    // 现在线从块底下穿过去，四个块像铆在圈上的铆钉，整体读作一个罗盘。
                    val ring = r - cellRadiusPx
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x16F2415A), Color(0x00F2415A)),
                            center = center,
                            radius = ring,
                        ),
                        radius = ring,
                    )
                    drawCircle(color = Color(0x3AFFFFFF), radius = ring, style = Stroke(width = hairPx))
                    // 45° 四个方向点一颗很小的刻度，轻到不抢戏，但环不再是一条空线。
                    val k = ring * 0.70711f
                    for (p in listOf(
                        Offset(center.x + k, center.y + k),
                        Offset(center.x - k, center.y + k),
                        Offset(center.x - k, center.y - k),
                        Offset(center.x + k, center.y - k),
                    )) {
                        drawCircle(Color(0x38FFFFFF), radius = hairPx * 1.8f, center = p)
                    }
                },
        ) {
            // 中心圆：16:9 电视框里放一块 9:16 竖屏画面，按角度实时旋转。
            // 旋转的实际效果在这里看得见，不必退出去播放页试。
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(d(108))
                    .drawBehind {
                        val r = size.minDimension / 2f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF262C3A), Color(0xFF11141C)),
                                center = center,
                                radius = r,
                            ),
                            radius = r,
                        )
                        drawCircle(color = Color(0x38FFFFFF), radius = r - hairPx / 2f, style = Stroke(width = hairPx))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RotationScreenPreview(
                        angle = previewSlot,
                        modifier = Modifier.width(d(52)).height(d(29)),
                    )
                    Spacer(Modifier.height(d(4)))
                    Text(
                        VideoRotation.fromDegree(previewSlot).label,
                        color = Rouge.Bright,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text("当前角度", color = Paper.Tertiary.copy(0.86f), style = MaterialTheme.typography.labelSmall)
                }
            }

            // 四个角度块：真圆、真焦点、真按得进去。
            for ((index, slot) in slots.withIndex()) {
                val available = isAvailable(slot)
                val selected = curAngle.degree == slot
                val align = when (slot) {
                    0 -> Alignment.TopCenter
                    90 -> Alignment.CenterEnd
                    180 -> Alignment.BottomCenter
                    else -> Alignment.CenterStart
                }
                val interaction = remember(slot) { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                Box(
                    Modifier
                        .align(align)
                        .size(d(54))
                        .focusRequester(angleFocus[index])
                        .focusProperties {
                            up = if (slot == 0) {
                                scopeFocus[if (curScope == RotationScope.HORIZONTAL_VERTICAL) 0 else 1]
                            } else {
                                angleFocus[0]
                            }
                            left = angleFocus[slots.indexOf(neighbor(slot, -1)).coerceAtLeast(0)]
                            right = angleFocus[slots.indexOf(neighbor(slot, 1)).coerceAtLeast(0)]
                            down = when {
                                slot == 180 -> doneFocus
                                (slot == 0 || slot == 270) && !isAvailable(180) -> doneFocus
                                else -> angleFocus[2]
                            }
                        }
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                focusedSlot = slot
                                dialFocused = true
                            } else {
                                dialFocused = false
                            }
                        }
                        // 整个圆块用 Canvas 绘制：clip(LocalShape) / shadow 的 outline 填充
                        // 在硬件加速下会被光栅化成八边形，drawCircle 走路径，必然是正圆。
                        .drawBehind {
                            val r = size.minDimension / 2f
                            if (focused) {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(Color(0x00F2415A), Rouge.Core.copy(0.40f)),
                                        center = center,
                                        radius = r,
                                    ),
                                    radius = r,
                                )
                            }
                            // 选中态用径向渐变而不是平涂：中间透一点胭脂红，边缘收住，
                            // 看着像一块被点亮的镜片，而不是贴了张红纸。
                            drawCircle(
                                brush = when {
                                    !available -> SolidColor(Color(0x0AFFFFFF))
                                    selected -> Brush.radialGradient(
                                        colors = listOf(Rouge.Core.copy(0.30f), Rouge.Core.copy(0.06f)),
                                        center = center,
                                        radius = r,
                                    )
                                    else -> SolidColor(Color(0x14FFFFFF))
                                },
                                radius = r - cellStrokePx,
                            )
                            drawCircle(
                                color = when {
                                    focused -> Rouge.Bright
                                    selected -> Rouge.Bright.copy(0.85f)
                                    !available -> Color(0x1CFFFFFF)
                                    else -> Color(0x3DFFFFFF)
                                },
                                radius = r - cellStrokePx / 2f,
                                style = Stroke(width = cellStrokePx),
                            )
                        }
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = available,
                        ) { confirm(slot) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${slot}°",
                        color = when {
                            !available -> Paper.Tertiary.copy(0.38f)
                            selected || focused -> Paper.Pure
                            else -> Paper.Secondary
                        },
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Spacer(Modifier.height(d(8)))

        // 说明行：常驻写着「这个范围能切哪几档」，切范围导致角度被改时临时换成金色提示，
        // 2.8 秒后自己淡回去。一行两用 —— 范围卡片里的第二排小字因此可以删掉。
        // 高度固定，文字换行、颜色渐变都不会推着罗盘上下跳。
        val hint = notice ?: if (curScope == RotationScope.FULL) {
            "可用 0° · 90° · 180° · 270°"
        } else {
            "可用 0° · 270°"
        }
        val hintColor by animateColorAsState(
            targetValue = if (notice != null) Gold.Core else Paper.Tertiary.copy(0.62f),
            animationSpec = tween(220),
            label = "rotation-hint",
        )
        Box(Modifier.fillMaxWidth().height(d(18)), contentAlignment = Alignment.Center) {
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                color = hintColor,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(d(10)))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TvButton(
                text = "回到 0°",
                onClick = {
                    confirm(0)
                    focusedSlot = 0
                },
                tone = ButtonTone.Ghost,
                focusRequester = resetFocus,
                upFocus = angleFocus[2],
                enabled = curAngle != VideoRotation.R0,
            )
            Spacer(Modifier.weight(1f))
            TvButton(
                text = "完成",
                onClick = onDismiss,
                tone = ButtonTone.Primary,
                focusRequester = doneFocus,
                upFocus = angleFocus[2],
            )
        }
    }

    LaunchedEffect(Unit) {
        val index = slots.indexOf(previewSlot).coerceAtLeast(0)
        angleFocus[index].tryRequestFocus()
    }
}

/**
 * 中心圆里的画面示意：16:9 电视框 + 一块 9:16 竖屏画面。
 * 竖屏按角度旋转 —— 0° 时两侧留黑边、90° 时躺平铺开，和真机上看到的一致。
 * 画面顶部那条金线用来区分 0° 与 180°（矩形本身中心对称，光看色块分不出正反）。
 */
@Composable
private fun RotationScreenPreview(angle: Int, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.035f).coerceAtLeast(1f)
        drawRoundRect(
            color = Color(0x5AFFFFFF),
            size = Size(w, h),
            cornerRadius = CornerRadius(w * 0.09f),
            style = Stroke(width = stroke),
        )
        val vh = h * 0.70f
        val vw = vh * 9f / 16f
        rotate(degrees = angle.toFloat(), pivot = center) {
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Rouge.Core.copy(0.92f), Gold.Core.copy(0.55f)),
                    start = Offset(center.x - vw / 2, center.y - vh / 2),
                    end = Offset(center.x + vw / 2, center.y + vh / 2),
                ),
                topLeft = Offset(center.x - vw / 2, center.y - vh / 2),
                size = Size(vw, vh),
                cornerRadius = CornerRadius(vw * 0.08f),
            )
            drawRect(
                color = Gold.Bright.copy(0.85f),
                topLeft = Offset(center.x - vw / 2 + vw * 0.22f, center.y - vh / 2 + vh * 0.07f),
                size = Size(vw * 0.56f, vh * 0.05f),
            )
        }
    }
}

@Composable
private fun ChoiceRow(
    choice: Choice,
    selected: Boolean,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(12)))
            .background(
                when {
                    focused -> Color(0x1FFFFFFF)
                    selected -> Rouge.Veil
                    else -> Color(0x08FFFFFF)
                },
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    selected -> Rouge.Core.copy(0.5f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(d(12)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(16), vertical = d(12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(d(18))
                .clip(CircleShape)
                .border(d(1.5f), if (selected) Rouge.Bright else Paper.Tertiary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(d(9)).clip(CircleShape).background(Rouge.Bright))
            }
        }
        Spacer(Modifier.width(d(14)))
        Text(choice.label, style = MaterialTheme.typography.bodyLarge, color = if (selected) Paper.Pure else Paper.Secondary)
        Spacer(Modifier.weight(1f))
        if (choice.hint != null) {
            Text(choice.hint, style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
        }
    }
}

/**
 * 遥控器友好的连续滑块弹窗：焦点自动落在滑轨上，左右键按 step 微调，
 * 确定/完成键提交并关闭。每一步都实时回调 onPreview，用于所见即所得的即时缩放。
 * 用于界面缩放等需要平滑调节（而非离散选项）的场景。
 */
@Composable
fun SliderDialog(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    format: (Int) -> String,
    onPreview: (Int) -> Unit,
    onDismiss: () -> Unit,
    /** 左右键每档的真实变化文案；为空时回退到 step%。档位型滑块每档不是 1% 时要显式传入。 */
    stepLabel: String? = null,
    /** 播控旋转角度，含义同 [AppDialog.rotation]；播放页在旋转画面下调节倍速时对齐方向。 */
    rotation: Int = 0,
) {
    var current by remember(value) { mutableIntStateOf(value) }
    val trackFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(Unit) { runCatching { trackFocus.requestFocus() } }

    fun move(delta: Int) {
        val next = (current + delta).coerceIn(min, max)
        if (next != current) {
            current = next
            onPreview(next)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .then(
                    if (rotation != 0) Modifier.graphicsLayer { rotationZ = rotation.toFloat() } else Modifier
                )
                .widthIn(min = d(360), max = d(480))
                .clip(RoundedCornerShape(d(24)))
                // 无人观看：独立 Window，跟随全局阶段压暗并吞掉唤醒用的第一下输入。
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(26)),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(20)))
            Text(
                format(current),
                style = MaterialTheme.typography.displaySmall,
                color = if (focused) Rouge.Bright else Paper.Pure,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(d(20)))

            // 滑轨：focusable 节点，方向键左右调档；点击轨道任意位置也能直接跳转。
            // onKeyEvent 必须在 focusable 之前，才能拦截焦点节点的按键。
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(d(44))
                    .clip(RoundedCornerShape(d(12)))
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> { move(-step); true }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> { move(step); true }
                            else -> false // 上/下与确定键交给系统做焦点移动 / 触发完成按钮
                        }
                    }
                    .focusRequester(trackFocus)
                    .focusable(interactionSource = interaction)
                    .pointerInput(min, max, step) {
                        detectTapGestures { offset ->
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val raw = min + ratio * (max - min)
                            val snapped = min + ((raw - min) / step + 0.5f).toInt() * step
                            val next = snapped.coerceIn(min, max)
                            if (next != current) {
                                current = next
                                onPreview(next)
                            }
                        }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                val thumb = d(22)
                val fraction = (current - min).toFloat() / (max - min).toFloat()
                // 轨道底线
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(d(8))
                        .clip(RoundedCornerShape(d(4)))
                        .background(Color(0x1FFFFFFF)),
                )
                // 已填充段
                Box(
                    Modifier
                        .width(maxWidth * fraction)
                        .height(d(8))
                        .clip(RoundedCornerShape(d(4)))
                        .background(Rouge.Core),
                )
                // 滑块圆点
                Box(
                    Modifier
                        .offset(x = (maxWidth * fraction) - thumb / 2)
                        .size(thumb)
                        .clip(CircleShape)
                        .background(if (focused) Rouge.Bright else Paper.Pure)
                        .border(d(2f), Rouge.Core, CircleShape),
                )
            }
            // 刻度提示：档位型滑块每档未必是 1%，用调用方传入的真实变化文案。
            val hint = stepLabel ?: "$step%"
            Text(
                "◀ 左键 −$hint　　右键 +$hint ▶",
                style = MaterialTheme.typography.bodySmall,
                color = Paper.Tertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(d(16)))
            TextButtonRow("完成", onDismiss)
        }
    }
}

@Composable
private fun TextButtonRow(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(12)))
            .background(if (focused) Color(0x14FFFFFF) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = d(11)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (focused) Paper.Pure else Paper.Tertiary)
    }
}

/** 轻提示：贴底居中，自动消失，不打断焦点。 */
@Composable
fun ToastHost(message: String?, kind: NoticeKind = NoticeKind.INFO, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn() + slideInVertically { it / 3 },
        exit = fadeOut() + slideOutVertically { it / 3 },
        modifier = modifier,
    ) {
        // 统一提示通道：图标与柔光区分信息/成功/失败，与手机端同一套视觉。
        val (tint, tintDeep, icon) = when (kind) {
            NoticeKind.SUCCESS -> Triple(Color(0xFF4FD692), Color(0xFF2FAE6B), Icons.Rounded.Check)
            NoticeKind.ERROR -> Triple(Color(0xFFFF7A63), Color(0xFFE2503A), Icons.Rounded.ErrorOutline)
            NoticeKind.INFO -> Triple(Color(0xFFFF9A6B), Color(0xFFE2583A), Icons.Rounded.Info)
        }
        val shape = RoundedCornerShape(d(999))
        Row(
            Modifier
                .shadow(
                    elevation = d(20),
                    shape = shape,
                    clip = false,
                    ambientColor = Color(0x66000000),
                    spotColor = Color(0x73000000),
                )
                .clip(shape)
                .background(Color(0xF51A1D24))
                .background(
                    Brush.verticalGradient(
                        listOf(tint.copy(alpha = 0.20f), tintDeep.copy(alpha = 0.04f)),
                    ),
                )
                .border(
                    width = d(1f),
                    brush = Brush.linearGradient(
                        listOf(
                            Color(0x33FFFFFF),
                            tint.copy(alpha = 0.45f),
                            tintDeep.copy(alpha = 0.18f),
                        ),
                    ),
                    shape = shape,
                )
                .padding(horizontal = d(18), vertical = d(10)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(d(24))
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(tint, tintDeep)))
                    .border(d(0.6f), Color(0x40FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(d(15)))
            }
            Spacer(Modifier.width(d(10)))
            Text(
                message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFFDF8F4),
                modifier = Modifier.widthIn(max = d(560)),
            )
        }
    }
}

/**
 * 全局统一的「需要登录」弹窗：主按钮「去登录」跳账号页，次按钮「返回」关闭。
 * 所有需要登录才能执行的动作（预约/取消/收藏等）共用它，避免各页面各写一套提示。
 */
@Composable
fun LoginPromptDialog(
    message: String,
    onGoLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "需要登录",
        message = message.ifBlank { "这个操作需要先登录账号。" },
        confirmText = "去登录",
        dismissText = "返回",
        onConfirm = onGoLogin,
        onDismiss = onDismiss,
    )
}

/** 全屏加载遮罩，用于切集、解析播放地址等不能立即完成的动作。 */
@Composable
fun LoadingOverlay(label: String, visible: Boolean) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x99040508)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PulseDots()
                Spacer(Modifier.height(d(16)))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = Paper.Secondary)
            }
        }
    }
}
