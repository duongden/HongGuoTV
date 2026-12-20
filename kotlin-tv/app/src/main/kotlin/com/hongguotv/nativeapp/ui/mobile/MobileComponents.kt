// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hongguotv.core.ProgressText
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.data.NoticeKind
import com.hongguotv.nativeapp.ui.components.OfficialBadge
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.components.genreLabel
import com.hongguotv.nativeapp.ui.components.heatLabel
import com.hongguotv.nativeapp.ui.components.isEpisodeOnlyText

/** 页面通用卡片外观：主题卡片底色、细线描边、柔和大圆角（颜色随主题切换）。 */
@Composable
fun Modifier.mobileCard(radius: Dp = 22.dp): Modifier = this
    .shadow(0.6.dp, RoundedCornerShape(radius), clip = false, ambientColor = Color(0x14000000), spotColor = Color(0x14000000))
    .clip(RoundedCornerShape(radius))
    .background(MobileColors.Card)
    .border(0.6.dp, MobileColors.Line, RoundedCornerShape(radius))

/** 网络图片统一入口：圆角由调用方裁切，缺图时给出柔和的暖色占位与首字。 */
@Composable
fun MobileImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallback: String = "",
) {
    val context = LocalContext.current
    Box(modifier.background(MobileColors.CanvasDeep)) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(url).crossfade(220).build(),
                contentDescription = fallback.ifBlank { null },
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    fallback.take(1).ifBlank { "剧" },
                    color = MobileColors.Subtle,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * 海报角标的自适应规格。
 *
 * 手机端此前把角标字号/内边距写死成绝对值，导致同一枚角标在不同列数、不同主题、
 * 不同界面缩放下大小恒定：2 列大卡上显得小、3 列小卡上显得大，缩放设置对角标无效。
 * 这里改为「按海报卡实测宽度等比缩放」——卡宽是唯一的真实输入，无论几列、哪套主题、
 * 是否缩放，角标与海报的比例都恒定。
 *
 * @param scale 卡宽 / 基准宽（[BASE_POSTER_WIDTH]），已夹在合理区间。所有尺寸乘它。
 */
data class BadgeSpec(val scale: Float) {
    /** 角标字号：基准 8.5sp（3 列小卡）。 */
    val fontSize: TextUnit get() = (8.5f * scale).sp
    /** 行盒：基准 10.5sp，保证 8.5sp 的字有呼吸感；配合上下内边距把宽高比收到约 2.7:1，不再显扁。 */
    val lineHeight: TextUnit get() = (10.5f * scale).sp
    /** 上下内边距：基准 2.2dp（原 1dp 太扁，三列基准卡宽下尤其明显）。 */
    val vertical: Dp get() = (2.2f * scale).dp
    /** 左右内边距：基准 4.5dp。 */
    val horizontal: Dp get() = (4.5f * scale).dp
    /** 圆角：基准 4.5dp。 */
    val radius: Dp get() = (4.5f * scale).dp
    /** 角标到海报边缘的距离：基准 4.5dp。 */
    val inset: Dp get() = (4.5f * scale).dp
}

/** 基准海报卡宽：3 列网格（WARM 主题 / 我的 / 剧场 / 预约）下一张卡约 103dp。 */
private const val BASE_POSTER_WIDTH = 103f

/**
 * 由海报卡实测宽度算角标缩放系数。夹在 0.62~1.9：
 * 下限防极端窄卡（缩放 80% + 窄屏）角标糊成一团，上限防 2 列大卡角标喧宾夺主。
 */
@Composable
@ReadOnlyComposable
fun badgeSpecFor(cardWidth: Dp): BadgeSpec {
    val scale = (cardWidth.value / BASE_POSTER_WIDTH).coerceIn(0.62f, 1.9f)
    return BadgeSpec(scale)
}

/** 手机端竖版海报卡：封面 + 剧名两行 + 集数一行，可带底部观看进度条。 */
@Composable
fun MobilePosterCard(
    series: Series,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    progress: Float? = null,
    cornerLabel: String? = null,
    tailText: String? = null,
    titleLines: Int = 2,
    contentScale: ContentScale = ContentScale.Crop,
    /** 三列网格用的紧凑规格：角标、底部集数牌、进度条与文字同比缩小。 */
    compact: Boolean = false,
) {
    val episodes = series.badgeEpisodeCount()
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.74f)
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.CanvasDeep),
        ) {
            // 角标按海报卡实测宽度自适应：3 列基准宽下 spec.scale≈1，外观与原先一致；
            // 2 列大卡、界面缩放、窄屏都按同一比例缩放，不再依赖调用方的 compact 开关。
            val spec = badgeSpecFor(maxWidth)
            MobileImage(series.cover, Modifier.fillMaxSize(), contentScale = contentScale, fallback = series.title)
            // 右上角官方运营角标（爆剧/新剧/红果首发）：内容与配色是官方下发的，保持原样不缩放；
            // 这里只把它到边缘的距离按卡宽微调，避免大卡上贴得过紧。
            val official = series.badgeInfo.takeIf { it.isUsable }
            if (official != null) {
                Box(Modifier.align(Alignment.TopEnd).padding(spec.inset)) {
                    OfficialBadge(official, compact = compact)
                }
            }
            // 底部轻渐变让角标与进度更清晰，同时不压暗整张封面。
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(if (compact) 36.dp else 46.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0x66000000))),
                    ),
            )
            val label = cornerLabel ?: if (episodes > 0) "共 $episodes 集" else series.badge.takeIf { it.isNotBlank() }
            if (!label.isNullOrBlank()) {
                Text(
                    label,
                    color = Color.White,
                    // 自有角标全部按卡宽自适应：字号、行盒、内边距、圆角同比缩放，
                    // 宽高比恒定，任何列数/主题/缩放下都贴合文字、不扁不厚。
                    fontSize = spec.fontSize,
                    lineHeight = spec.lineHeight,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = spec.inset, bottom = spec.inset)
                        .clip(RoundedCornerShape(spec.radius))
                        .background(Color(0x99000000))
                        .padding(horizontal = spec.horizontal, vertical = spec.vertical),
                )
            }
            if (progress != null && progress > 0f) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(if (compact) 2.5.dp else 3.dp)
                        .background(Color(0x33FFFFFF)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(MobileColors.AccentBright),
                    )
                }
            }
        }
        if (showTitle) {
            // 外层 Column 带 16dp 圆角裁剪；文字若贴着左下角，最后一行「体裁/集数」
            // 的首字左下会被圆弧切掉一个角。给文字块留出水平内边距和底部留白，
            // 避开圆角裁剪区（封面本身已有 14dp 圆角，不依赖外层裁剪）。
            Column(
                modifier = Modifier.padding(start = 5.dp, end = 4.dp, bottom = 5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    series.title,
                    style = if (compact) {
                        MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp, lineHeight = 16.sp)
                    } else {
                        MaterialTheme.typography.titleSmall
                    },
                    color = MobileColors.Ink,
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                )
                // 海报内角标已显示「共 N 集」时，名字下方不再重复集数：
                // 列表页常把 remark（「全 80 集」）直接当副标题传进来，按 TV 端口径
                // isEpisodeOnlyText 过滤掉，统一回落到题材标签，一张卡集数只说一遍。
                // cornerLabel 自定义角标（如热度/运营标）时角标不是集数，此时保留第二行集数。
                val posterShowsEpisode = cornerLabel == null && episodes > 0
                val genre = series.genreLabelOrNull().orEmpty()
                val tail = if (posterShowsEpisode) {
                    when {
                        tailText.isNullOrBlank() -> genre
                        tailText.isEpisodeOnlyText() -> genre
                        else -> tailText
                    }
                } else {
                    tailText?.takeIf { it.isNotBlank() }
                        ?: if (episodes > 0) "$episodes 集" else genre
                }
                if (tail.isNotBlank()) {
                    Text(
                        tail,
                        style = if (compact) {
                            MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 13.sp)
                        } else {
                            MaterialTheme.typography.bodySmall
                        },
                        color = MobileColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 剧场专用海报卡，对齐红果三列网格样式：
 *   1. 封面右上角运营角标（爆剧/新剧/红果首发，取 badgeInfo），没有则用 [cornerLabel]；
 *   2. 剧名单行省略（红果是单行，不是两行）；
 *   3. 下方一行灰色小字：优先「第N季 · 🔥热度」，无季号则「🔥热度 · 题材」，
 *      再无热度则「🔥热度」/「题材」/「榜 No.N」。
 * 与通用 [MobilePosterCard] 的区别：通用卡是「左下共N集 + 剧名两行 + 集数」，
 * 用在首页/详情/我的等；本卡只用在剧场四页，不改全局，避免牵连其他页面。
 */
/**
 * 预约海报左上角状态牌：已上线（绿色实心）/ 已预约（浅强调色）。
 * 「我的」页预约分区与剧场「预约 → 我的预约」共用，避免两处口径不一致。
 */
@Composable
fun ReservationStateTag(
    online: Boolean,
    modifier: Modifier = Modifier,
    /** 角标自适应规格，由调用方按海报卡实测宽度算出；默认 3 列基准规格。 */
    spec: BadgeSpec = BadgeSpec(1f),
) {
    Box(
        modifier
            .clip(RoundedCornerShape(spec.radius))
            .background(if (online) Color(0xFF3BB273) else MobileColors.SoftAccent)
            // 与海报卡内自有角标同一套自适应规格：字号、行盒、内边距随卡宽等比缩放。
            .padding(horizontal = spec.horizontal, vertical = spec.vertical),
    ) {
        Text(
            if (online) "已上线" else "已预约",
            color = if (online) Color.White else MobileColors.AccentText,
            fontSize = spec.fontSize,
            lineHeight = spec.lineHeight,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun MobileTheaterPosterCard(
    series: Series,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerLabel: String? = null,
    seasonText: String? = null,
    rank: Int = 0,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val heat = series.heatLabel()
    val genre = series.genreLabel()
    val episodes = series.badgeEpisodeCount()
    // 下方介绍：对齐红果的「第1季 · 🔥4398万」「🔥4118万 · 玄幻」「热播榜 No.6」。
    val subtitle = when {
        !heat.isBlank() && !seasonText.isNullOrBlank() -> "$seasonText · 🔥$heat"
        !heat.isBlank() && !genre.isBlank() -> "🔥$heat · $genre"
        !heat.isBlank() -> "🔥$heat"
        rank > 0 -> "热播榜 No.$rank"
        genre.isNotBlank() -> genre
        episodes > 0 -> "共 $episodes 集"
        else -> ""
    }
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.74f)
                .clip(RoundedCornerShape(10.dp))
                .background(MobileColors.CanvasDeep),
        ) {
            // 角标按海报卡实测宽度自适应，口径与 MobilePosterCard 完全一致。
            val spec = badgeSpecFor(maxWidth)
            MobileImage(series.cover, Modifier.fillMaxSize(), contentScale = contentScale, fallback = series.title)
            // 右上角运营角标：官方 badgeInfo 优先（爆剧/新剧/红果首发），内容保持官方原样；
            // 没有再退回调用方给的文案，此时按卡宽自适应。
            val official = series.badgeInfo.takeIf { it.isUsable }
            if (official != null) {
                Box(Modifier.align(Alignment.TopEnd).padding(spec.inset)) {
                    OfficialBadge(official, compact = true)
                }
            } else if (!cornerLabel.isNullOrBlank()) {
                Text(
                    cornerLabel,
                    color = Color.White,
                    fontSize = spec.fontSize,
                    lineHeight = spec.lineHeight,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(spec.inset)
                        .clip(RoundedCornerShape(spec.radius))
                        .background(MobileColors.Accent)
                        .padding(horizontal = spec.horizontal, vertical = spec.vertical),
                )
            }
            // 左下角集数角标：与首页/历史/收藏的通用卡一致。剧场卡此前把集数只放在下方小字、
            // 且优先级最低（有热度就被挤掉），海报内压根没画；这里补上，复用同一套自适应规格，
            // 与右上角官方运营角标分处对角、互不遮挡。
            if (episodes > 0) {
                Text(
                    "共 $episodes 集",
                    color = Color.White,
                    fontSize = spec.fontSize,
                    lineHeight = spec.lineHeight,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = spec.inset, bottom = spec.inset)
                        .clip(RoundedCornerShape(spec.radius))
                        .background(Color(0x99000000))
                        .padding(horizontal = spec.horizontal, vertical = spec.vertical),
                )
            }
        }
        Text(
            series.title,
            color = MobileColors.Ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                color = MobileColors.Muted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun Series.genreLabelOrNull(): String? = tags.split(' ', '·', ',', '/')
    .map { it.trim() }
    .firstOrNull { it.isNotBlank() }

/** 主按钮：暖橘红胶囊，白字，带播放三角。 */
@Composable
fun MobilePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = Icons.Rounded.PlayArrow,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(if (enabled) MobileColors.Accent else MobileColors.Subtle)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 次级按钮：白底描边胶囊。 */
@Composable
fun MobileGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    contentColor: Color = MobileColors.Ink,
    /** true 时图标持续旋转，用于「立即同步」等进行中状态。 */
    spinning: Boolean = false,
) {
    val spin = rememberInfiniteTransition(label = "ghostSpin")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "ghostSpinAngle",
    )
    Row(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(25.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                icon, null, tint = contentColor,
                modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = if (spinning) angle else 0f },
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = contentColor, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 圆形图标按钮（返回、关闭等）。 */
@Composable
fun MobileCircleButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    background: Color = Color(0x66000000),
    tint: Color = Color.White,
    contentDescription: String? = null,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.44f))
    }
}

@Composable
fun MobileTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.ArrowBackIosNew, "返回", tint = MobileColors.Ink, modifier = Modifier.size(20.dp))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = MobileColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        trailing()
    }
}

@Composable
fun MobileSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MobileColors.Ink,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null && onAction != null) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(actionText, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun MobileLoading(label: String = "正在加载…", modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.6.dp, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(12.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
    }
}

/**
 * 页面/标签切换时的加载提示：一条细槽里扫过一段渐变光带（对齐 TV 端 LoadingSweep）。
 *
 * 用无限动画而非静态百分比——静态条看着「永远差一截」像卡住；匀速扫动的光带
 * 一眼就能看出「还活着、在干活」。光带两端全透明，Restart 回起点无接缝。
 * 只放在「旧列表还在、新数据没回来」的窗口；首屏空态仍由 MobileLoading 负责。
 */
@Composable
fun MobileLoadingSweep(
    modifier: Modifier = Modifier,
    label: String = "mobile-loading-sweep",
) {
    val accent = MobileColors.Accent
    val transition = rememberInfiniteTransition(label = label)
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "$label-progress",
    )
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        // 轨道底色
        drawRect(color = accent.copy(alpha = 0.12f))
        // 光带：两端透明、中段渐亮，扫到边界自然淡出。
        val band = size.width * 0.34f
        val x = -band + (size.width + band) * progress
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.35f),
                    accent,
                    accent.copy(alpha = 0.35f),
                    Color.Transparent,
                ),
                startX = x,
                endX = x + band,
            ),
            topLeft = Offset(x, 0f),
            size = Size(band, size.height),
        )
    }
}

@Composable
fun MobileError(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.ErrorOutline, null, tint = MobileColors.Subtle, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(10.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MobileColors.Muted, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(16.dp))
            MobileGhostButton("重新加载", onRetry, icon = Icons.Rounded.Refresh)
        }
    }
}

@Composable
fun MobileEmpty(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.Inbox,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 64.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MobileColors.Cream),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = MobileColors.Subtle, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MobileColors.Ink)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            MobilePrimaryButton(actionText, onAction, icon = null)
        }
    }
}

/**
 * 主框架底部导航栏的占位高度（应用内自定义 TabBar，不是系统 navigationBars）。
 * 主 tab 页的底栏悬浮绘制在页面内容之上，页面内部的 [MobileSheet] 面板贴底时会被它盖住，
 * 因此面板需据此把底部内容整体上移。二级页/播放页没有底栏，由 compositionLocalOf 默认给 0.dp。
 */
val LocalMobileBottomInset = compositionLocalOf { 0.dp }

/**
 * 底部弹出面板：半透明遮罩 + 大圆角白底面板，支持下滑手势由内容列表/系统返回关闭。
 * 必须放在 fillMaxSize 的 Box 中（覆盖全屏），会拦截返回键。
 */
@Composable
fun BoxScope.MobileSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeightFraction: Float = 0.82f,
    /** 面板整体是否自带纵向滚动；内部有 Lazy 列表的页面需传 false，自行用 weight 约束高度。 */
    scrollable: Boolean = true,
    containerColor: Color = MobileColors.Card,
    handleColor: Color = MobileColors.Line,
    /**
     * 横屏侧滑面板：从右边缘滑入、贴右侧、左侧圆角、宽度受限。
     * 竖屏播放页与其它页面保持默认的「从下方弹入」不变。
     */
    fromRight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * maxHeightFraction).dp
    BackHandler(enabled = visible) { onDismiss() }
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x8C000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
    val enter = if (fromRight) {
        slideInHorizontally(tween(280)) { it } + fadeIn(tween(140))
    } else {
        slideInVertically(tween(280)) { it } + fadeIn(tween(140))
    }
    val exit = if (fromRight) {
        slideOutHorizontally(tween(220)) { it } + fadeOut(tween(140))
    } else {
        slideOutVertically(tween(220)) { it } + fadeOut(tween(140))
    }
    AnimatedVisibility(
        visible = visible,
        enter = enter,
        exit = exit,
        modifier = modifier.align(if (fromRight) Alignment.CenterEnd else Alignment.BottomCenter),
    ) {
        Surface(
            shape = if (fromRight) {
                RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp)
            } else {
                RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            },
            color = containerColor,
            shadowElevation = 0.dp,
            modifier = Modifier
                .then(if (fromRight) Modifier.fillMaxHeight().fillMaxWidth(0.62f) else Modifier.fillMaxWidth())
                // 防止点击面板穿透到遮罩
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    // 主 tab 页的底栏悬浮在内容之上，把面板底部内容抬到它上方，
                    // 避免「确定/取消」「查看结果」等按钮被盖住。横屏侧滑面板无底栏，不加。
                    .padding(top = 10.dp, bottom = if (fromRight) 0.dp else LocalMobileBottomInset.current)
                    .then(if (fromRight) Modifier.fillMaxHeight() else Modifier.heightIn(max = maxHeight))
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(handleColor),
                )
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
fun MobileSheetTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(horizontal = 22.dp, vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
        }
    }
}

/** 选项面板通用行：文字 + 选中态勾与高亮底色。 */
@Composable
fun MobileOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MobileColors.SoftAccent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MobileColors.AccentText else MobileColors.Ink,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
            }
        }
        if (selected) {
            Icon(Icons.Rounded.Check, null, tint = MobileColors.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

/** 设置/菜单行：左侧彩色图标块 + 标题/副标题 + 右侧箭头或自定义尾部。 */
@Composable
fun MobileMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = MobileColors.Accent,
    iconBackground: Color = MobileColors.SoftAccent,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MobileColors.Ink, maxLines = 1)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun MobileSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MobileColors.Ink)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MobileColors.Accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = MobileColors.Line,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/**
 * 提示条：全局统一提示通道的呈现层（数据来自 AppViewModel 的提示队列）。
 *
 * 统一样式：深色圆角胶囊 + 左侧类型图标（信息/成功/失败三色），入场轻上滑、退场淡出；
 * 长文案自动换行、最大宽度 340dp。退场动画期间缓存最后一条非空文案，文字不会先消失。
 */
@Composable
fun MobileToast(message: String?, kind: NoticeKind = NoticeKind.INFO, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(240)) { it / 3 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 3 },
        modifier = modifier,
    ) {
        // 三态配色：信息=品牌暖橘，成功=青翠，失败=珊瑚红；与深色底融合出各自的气泡质感。
        val (tint, tintDeep, icon) = when (kind) {
            NoticeKind.SUCCESS -> Triple(Color(0xFF4FD692), Color(0xFF2FAE6B), Icons.Rounded.Check)
            NoticeKind.ERROR -> Triple(Color(0xFFFF7A63), Color(0xFFE2503A), Icons.Rounded.ErrorOutline)
            NoticeKind.INFO -> Triple(Color(0xFFFF9A6B), Color(0xFFE2583A), Icons.Rounded.Info)
        }
        val shape = RoundedCornerShape(20.dp)
        Row(
            Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 340.dp)
                .shadow(
                    elevation = 18.dp,
                    shape = shape,
                    clip = false,
                    ambientColor = Color(0x66000000),
                    spotColor = Color(0x73000000),
                )
                .clip(shape)
                .background(Color(0xF51C1816))
                // 顶部透出对应状态的柔光，底部保持沉稳的暖黑
                .background(
                    Brush.verticalGradient(
                        listOf(tint.copy(alpha = 0.22f), tintDeep.copy(alpha = 0.04f)),
                    ),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color(0x33FFFFFF),
                            tint.copy(alpha = 0.45f),
                            tintDeep.copy(alpha = 0.18f),
                        ),
                    ),
                    shape = shape,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(tint, tintDeep)))
                    .border(0.6.dp, Color(0x40FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(
                message.orEmpty(),
                color = Color(0xFFFDF8F4),
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.1.sp,
                textAlign = TextAlign.Start,
            )
        }
    }
}

@Composable
fun ProgressLabel(positionMs: Long, durationMs: Long): String =
    "${ProgressText.clock(positionMs)} / ${ProgressText.clock(durationMs)}"
