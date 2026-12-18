// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.graphics.RenderEffect as PlatformRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

internal fun MobileTab.icon(): ImageVector = when (this) {
    MobileTab.HOME -> Icons.Rounded.Home
    MobileTab.DISCOVER -> Icons.Rounded.Explore
    MobileTab.MINE -> Icons.Rounded.Person
}

/**
 * 页面录制层：页面内容每帧录进 [layer]，液态玻璃底栏从同一份录制里按胶囊坐标截取内容做模糊，
 * 不需要把页面再组合一次。
 */
@Stable
class MobileBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
    /** 页面每次重新录制 +1，让玻璃层随之重绘（即使页面本身没换页面）。 */
    var version by mutableIntStateOf(0)
}

@Composable
fun rememberMobileBackdrop(): MobileBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { MobileBackdrop(layer) }
}

/** 把页面内容标记为玻璃底图；Android 12 以下没有实时模糊，直接跳过录制以免无谓开销。 */
fun Modifier.mobileBackdropSource(backdrop: MobileBackdrop): Modifier =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        this
    } else {
        this
            .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
            .drawWithContent {
                backdrop.layer.record { this@drawWithContent.drawContent() }
                drawLayer(backdrop.layer)
                Snapshot.withoutReadObservation { backdrop.version++ }
            }
    }

/** 手机端底部导航：按「底栏样式」在经典通栏与液态玻璃胶囊之间切换。 */
@Composable
internal fun MobileBottomBar(
    current: MobileTab,
    onSelect: (MobileTab) -> Unit,
    style: MobileNavBarStyle,
    heightDp: Int,
    labelMode: MobileNavBarLabelMode,
    backdrop: MobileBackdrop?,
    showTopDivider: Boolean = true,
    modifier: Modifier = Modifier,
) {
    when (style) {
        MobileNavBarStyle.CLASSIC -> ClassicBottomBar(current, onSelect, heightDp, labelMode, showTopDivider, modifier)
        MobileNavBarStyle.GLASS -> GlassBottomBar(current, onSelect, backdrop, heightDp, labelMode, modifier)
    }
}

/** 是否显示底栏图标 / 文字，由「导航栏显示」选项决定。 */
private data class NavBarVisibility(val icon: Boolean, val text: Boolean)

private fun labelVisibility(mode: MobileNavBarLabelMode) = when (mode) {
    MobileNavBarLabelMode.ICON_TEXT -> NavBarVisibility(icon = true, text = true)
    MobileNavBarLabelMode.ICON -> NavBarVisibility(icon = true, text = false)
    MobileNavBarLabelMode.TEXT -> NavBarVisibility(icon = false, text = true)
}

/** 经典底栏：贴底通栏，顶部细分割线，背景铺进导航栏区域。 */
@Composable
private fun ClassicBottomBar(
    current: MobileTab,
    onSelect: (MobileTab) -> Unit,
    heightDp: Int,
    labelMode: MobileNavBarLabelMode,
    showTopDivider: Boolean,
    modifier: Modifier = Modifier,
) {
    val visibility = labelVisibility(labelMode)
    Column(
        modifier
            .fillMaxWidth()
            .background(MobileColors.Card)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        // 沉浸首页「观看完整」横条要与此底栏连成一片，隐藏分割线避免中间一条缝。
        if (showTopDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.7.dp)
                    .background(MobileColors.Line),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobileTab.entries.forEach { item ->
                val selected = item == current
                val tint by animateColorAsState(
                    targetValue = if (selected) MobileColors.Accent else MobileColors.Muted,
                    label = "classicTabTint",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(item) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (visibility.icon) {
                        val iconSize = if (visibility.text) 23.dp else 30.dp
                        Icon(item.icon(), null, tint = tint, modifier = Modifier.size(iconSize))
                    }
                    if (visibility.icon && visibility.text) Spacer(Modifier.height(3.dp))
                    if (visibility.text) {
                        val soloText = !visibility.icon
                        Text(
                            item.label,
                            fontSize = if (soloText) 15.sp else 11.sp,
                            fontWeight = if (soloText) FontWeight.SemiBold
                            else if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 液态玻璃底栏：悬浮胶囊里截取页面同位置的内容，半分辨率录制后模糊，再盖一层主题卡片色与高光。
 * Android 12 以下退化为半透明磨砂底；图标文字始终在玻璃层之上保持清晰。
 */
@Composable
private fun GlassBottomBar(
    current: MobileTab,
    onSelect: (MobileTab) -> Unit,
    backdrop: MobileBackdrop?,
    heightDp: Int,
    labelMode: MobileNavBarLabelMode,
    modifier: Modifier = Modifier,
) {
    val visibility = labelVisibility(labelMode)
    var capsuleOrigin by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(26.dp)
    val glass = rememberGraphicsLayer()
    val cardColor = MobileColors.Card
    val softAccent = MobileColors.SoftAccent
    val accent = MobileColors.Accent
    val muted = MobileColors.Muted
    val accentBorder = MobileColors.AccentBorder
    val line = MobileColors.Line
    val isDark = MobileColors.Ink.luminance() < 0.5f
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 10.dp)
            .height(heightDp.dp)
            .onGloballyPositioned { capsuleOrigin = it.positionInRoot() }
            .shadow(
                elevation = 18.dp,
                shape = shape,
                ambientColor = Color(0x14000000),
                spotColor = Color(0x22000000),
            )
            .clip(shape),
    ) {
        // 玻璃层：只画背景，不包含图标与文字。
        Spacer(
            Modifier
                .matchParentSize()
                .drawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@drawBehind
                    if (canBlur && backdrop != null) {
                        // 读取版本号即订阅页面录制：页面每次重绘，玻璃背景都跟着重绘。
                        val version = backdrop.version
                        drawGlassBackdrop(
                            glass = glass,
                            backdrop = backdrop,
                            origin = capsuleOrigin,
                            width = size.width,
                            height = size.height,
                            cardColor = cardColor,
                            version = version,
                        )
                    } else {
                        // Android 12 以下没有实时模糊：用更透的磨砂底，避免看起来像实心块。
                        drawRect(cardColor.copy(alpha = if (isDark) 0.82f else 0.88f))
                    }
                    // 顶部高光：让玻璃面上缘有一层透亮的反光（加强，制造通透质感）。
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = if (isDark) 0.22f else 0.58f),
                            0.42f to Color.White.copy(alpha = 0f),
                            1f to Color.White.copy(alpha = if (isDark) 0.05f else 0.14f),
                        ),
                    )
                    // 内侧一圈高光描边：模拟液态玻璃边缘的折射亮线，让胶囊轮廓更立体。
                    val edge = CornerRadius(26.dp.toPx())
                    drawRoundRect(
                        cornerRadius = edge,
                        style = Stroke(width = 1.4.dp.toPx()),
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = if (isDark) 0.30f else 0.85f),
                            0.5f to Color.White.copy(alpha = if (isDark) 0.05f else 0.18f),
                            1f to Color.White.copy(alpha = if (isDark) 0.14f else 0.42f),
                        ),
                    )
                },
        )
        // 玻璃外描边（不参与模糊，保持边缘干净）
        Box(
            Modifier
                .matchParentSize()
                .border(1.dp, line.copy(alpha = 0.55f), shape),
        )
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobileTab.entries.forEach { item ->
                val selected = item == current
                val tint by animateColorAsState(
                    targetValue = if (selected) accent else muted,
                    label = "glassTabTint",
                )
                val pill by animateColorAsState(
                    targetValue = if (selected) softAccent.copy(alpha = 0.9f) else Color.Transparent,
                    label = "glassTabPill",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onSelect(item) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (visibility.icon) {
                        // 仅图标时放大胶囊与图标，填补去掉文字后的空白。
                        val pillHeight = if (visibility.text) 27.dp else 34.dp
                        val pillRadius = if (visibility.text) 14.dp else 17.dp
                        val iconSize = if (visibility.text) 21.dp else 26.dp
                        val pillShape = RoundedCornerShape(pillRadius)
                        Box(
                            Modifier
                                .width(44.dp)
                                .height(pillHeight)
                                .clip(pillShape)
                                .background(pill)
                                .then(
                                    if (selected) {
                                        Modifier.border(0.8.dp, accentBorder.copy(alpha = 0.45f), pillShape)
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(item.icon(), null, tint = tint, modifier = Modifier.size(iconSize))
                        }
                    }
                    if (visibility.icon && visibility.text) Spacer(Modifier.height(3.dp))
                    if (visibility.text) {
                        val soloText = !visibility.icon
                        Text(
                            item.label,
                            fontSize = if (soloText) 15.sp else 11.sp,
                            fontWeight = if (soloText) FontWeight.SemiBold
                            else if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}

/** 录制并模糊胶囊背后的页面片段，然后按原比例铺回胶囊内。 */
private fun DrawScope.drawGlassBackdrop(
    glass: GraphicsLayer,
    backdrop: MobileBackdrop,
    origin: Offset,
    width: Float,
    height: Float,
    cardColor: Color,
    @Suppress("UNUSED_PARAMETER") version: Int,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val scaleFactor = 0.5f
    // 加大模糊 + 留出更大取景余量，让背后滚过的画面更明显地透进来。
    val blurPx = 26.dp.toPx()
    val pad = blurPx * 2.2f + 2.dp.toPx()
    val offset = origin - backdrop.origin
    val recW = ceil((width + pad * 2f) * scaleFactor).toInt().coerceAtLeast(1)
    val recH = ceil((height + pad * 2f) * scaleFactor).toInt().coerceAtLeast(1)
    glass.record(IntSize(recW, recH)) {
        scale(scaleFactor, scaleFactor, pivot = Offset.Zero) {
            translate(pad - offset.x, pad - offset.y) {
                drawLayer(backdrop.layer)
            }
        }
        // 原 0.46 太厚，把透进来的画面糊成一片纯色，玻璃感全无；减到 0.26。
        drawRect(cardColor.copy(alpha = 0.26f))
    }
    glass.renderEffect = PlatformRenderEffect.createBlurEffect(
        blurPx * scaleFactor,
        blurPx * scaleFactor,
        Shader.TileMode.CLAMP,
    ).asComposeRenderEffect()
    scale(1f / scaleFactor, 1f / scaleFactor, pivot = Offset.Zero) {
        translate(-pad * scaleFactor, -pad * scaleFactor) {
            drawLayer(glass)
        }
    }
    // 面上一层薄染色保证文字对比度即可，原 0.30 过厚；减到 0.16。
    drawRect(cardColor.copy(alpha = 0.16f))
}

/** 用相对亮度近似判断当前主题明暗（避免在 draw 相关工具里读取组合局部变量）。 */
private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
