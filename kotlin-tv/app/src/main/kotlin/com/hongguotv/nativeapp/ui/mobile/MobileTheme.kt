// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 手机端三套界面主题（对齐参考设计的命名与定位）：
 * - 暖白精修：米白留白的经典布局，推荐位 + 继续观看 + 三列封面；
 * - 沉浸暗场：竖屏沉浸刷剧，首页上下滑动一部接一部；
 * - 内容卡片：热度榜 + 双列封面，卡片化浏览。
 *
 * 与外观模式（跟随系统 / 浅色 / 深色）正交：三套主题各有浅色与深色两套调色板。
 */
enum class MobileThemeStyle(val key: String, val label: String, val summary: String) {
    WARM("warm", "暖白精修", "温暖留白的经典布局：推荐位、继续观看横滑和三列封面，适合日常找剧。"),
    IMMERSIVE("immersive", "沉浸暗场", "竖屏沉浸布局：首页上下滑动刷剧，剧场看榜单，追剧页接着看。"),
    CARDS("cards", "内容卡片", "切换热度、新剧和漫剧频道，用双列卡片浏览剧集。");

    companion object {
        fun fromKey(key: String?): MobileThemeStyle = entries.firstOrNull { it.key == key } ?: IMMERSIVE
    }
}

/** 界面明暗外观模式；默认跟随系统，随系统明暗自动切换。 */
enum class MobileThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromKey(key: String?): MobileThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

fun resolveMobileDark(mode: MobileThemeMode, systemDark: Boolean): Boolean = when (mode) {
    MobileThemeMode.SYSTEM -> systemDark
    MobileThemeMode.LIGHT -> false
    MobileThemeMode.DARK -> true
}

/** 底栏样式：经典贴底通栏，或覆盖在页面上的液态玻璃胶囊。 */
enum class MobileNavBarStyle(val key: String, val label: String, val summary: String) {
    CLASSIC("classic", "经典", "贴底通栏，选中项用主题强调色标示；稳定省电，任何 Android 版本都保持一致。"),
    GLASS("glass", "液态玻璃", "悬浮胶囊覆盖在页面之上，Android 12 及以上带实时模糊与透光质感，随内容滚动透出底色。");

    companion object {
        fun fromKey(key: String?): MobileNavBarStyle = entries.firstOrNull { it.key == key } ?: CLASSIC
    }
}

/** 底栏每个 Tab 的显示内容：图标+文字 / 仅图标 / 仅文字。默认仅文字。 */
enum class MobileNavBarLabelMode(val key: String, val label: String) {
    ICON_TEXT("icon_text", "图标+文字"),
    ICON("icon", "图标"),
    TEXT("text", "文字");

    companion object {
        fun fromKey(key: String?): MobileNavBarLabelMode = entries.firstOrNull { it.key == key } ?: TEXT
    }
}

/** 一套完整的页面配色。界面里所有颜色都从 [MobileColors] 读取，跟随当前主题即时切换。 */
@Immutable
data class MobilePalette(
    val isDark: Boolean,
    val accent: Color,
    val onAccent: Color,
    val accentBright: Color,
    val accentText: Color,
    val accentBorder: Color,
    val softAccent: Color,
    val ink: Color,
    val inkSoft: Color,
    val muted: Color,
    val subtle: Color,
    val canvas: Color,
    val canvasDeep: Color,
    val cream: Color,
    val line: Color,
    val card: Color,
    val danger: Color,
    val gold: Color,
)

// ── 暖白精修 ────────────────────────────────────────────────────────────────
val WarmLightPalette = MobilePalette(
    isDark = false,
    accent = Color(0xFFC94426), onAccent = Color.White, accentBright = Color(0xFFE0542F),
    accentText = Color(0xFFB84428), accentBorder = Color(0xFFE6B6A5), softAccent = Color(0xFFFFEADF),
    ink = Color(0xFF292421), inkSoft = Color(0xFF4A433E), muted = Color(0xFF8A8078), subtle = Color(0xFFB4AAA1),
    canvas = Color(0xFFFCF8F4), canvasDeep = Color(0xFFF6EFE8), cream = Color(0xFFF5EDE5),
    line = Color(0xFFEDE4DC), card = Color(0xFFFFFFFF),
    danger = Color(0xFFD14343), gold = Color(0xFFE7BE7C),
)

val WarmDarkPalette = MobilePalette(
    isDark = true,
    accent = Color(0xFFC94426), onAccent = Color.White, accentBright = Color(0xFFE2583A),
    accentText = Color(0xFFFF9B7A), accentBorder = Color(0xFFA65B45), softAccent = Color(0xFF47261D),
    ink = Color(0xFFF5EEE8), inkSoft = Color(0xFFD6CBC2), muted = Color(0xFFB8ACA3), subtle = Color(0xFF8A7E75),
    canvas = Color(0xFF1A1512), canvasDeep = Color(0xFF14100E), cream = Color(0xFF2C2520),
    line = Color(0xFF3A322C), card = Color(0xFF241E1A),
    danger = Color(0xFFFF7A70), gold = Color(0xFFE7BE7C),
)

// ── 沉浸暗场 ────────────────────────────────────────────────────────────────
val ImmersiveLightPalette = MobilePalette(
    isDark = false,
    accent = Color(0xFFD63A24), onAccent = Color.White, accentBright = Color(0xFFF0543A),
    accentText = Color(0xFFB8301C), accentBorder = Color(0xFFF0B5A8), softAccent = Color(0xFFFDE9E4),
    ink = Color(0xFF17171B), inkSoft = Color(0xFF3C3C44), muted = Color(0xFF62626C), subtle = Color(0xFF9A9AA4),
    canvas = Color(0xFFF6F6F8), canvasDeep = Color(0xFFEDEDF1), cream = Color(0xFFE9E9ED),
    line = Color(0xFFDFDFE5), card = Color(0xFFFFFFFF),
    danger = Color(0xFFD14343), gold = Color(0xFFE7BE7C),
)

val ImmersiveDarkPalette = MobilePalette(
    isDark = true,
    accent = Color(0xFFD63A24), onAccent = Color.White, accentBright = Color(0xFFF0553E),
    accentText = Color(0xFFFF8B74), accentBorder = Color(0xFFA84A35), softAccent = Color(0xFF4A211A),
    ink = Color(0xFFF5F5F7), inkSoft = Color(0xFFC9C9D2), muted = Color(0xFFA3A3AD), subtle = Color(0xFF77777F),
    canvas = Color(0xFF0E0E11), canvasDeep = Color(0xFF0A0A0D), cream = Color(0xFF26262D),
    line = Color(0xFF2E2E35), card = Color(0xFF1A1A1F),
    danger = Color(0xFFFF6B6B), gold = Color(0xFFE7BE7C),
)

// ── 内容卡片 ────────────────────────────────────────────────────────────────
val CardsLightPalette = MobilePalette(
    isDark = false,
    accent = Color(0xFFD42E24), onAccent = Color.White, accentBright = Color(0xFFE8443A),
    accentText = Color(0xFFB8261D), accentBorder = Color(0xFFF0B3AE), softAccent = Color(0xFFFDE8E6),
    ink = Color(0xFF17181B), inkSoft = Color(0xFF3B3E45), muted = Color(0xFF5F646C), subtle = Color(0xFF9BA0A8),
    canvas = Color(0xFFF3F4F6), canvasDeep = Color(0xFFE9EBEE), cream = Color(0xFFE9EBEE),
    line = Color(0xFFE1E4E8), card = Color(0xFFFFFFFF),
    danger = Color(0xFFD14343), gold = Color(0xFFE7BE7C),
)

val CardsDarkPalette = MobilePalette(
    isDark = true,
    accent = Color(0xFFD42E24), onAccent = Color.White, accentBright = Color(0xFFED4A3E),
    accentText = Color(0xFFFF8A80), accentBorder = Color(0xFFA6443A), softAccent = Color(0xFF4A211E),
    ink = Color(0xFFF2F3F5), inkSoft = Color(0xFFC8CCD3), muted = Color(0xFFA5A9B1), subtle = Color(0xFF7C8088),
    canvas = Color(0xFF0F1012), canvasDeep = Color(0xFF0B0C0E), cream = Color(0xFF23252A),
    line = Color(0xFF2C2F35), card = Color(0xFF1A1B1F),
    danger = Color(0xFFFF6B6B), gold = Color(0xFFE7BE7C),
)

fun MobileThemeStyle.palette(dark: Boolean): MobilePalette = when (this) {
    MobileThemeStyle.WARM -> if (dark) WarmDarkPalette else WarmLightPalette
    MobileThemeStyle.IMMERSIVE -> if (dark) ImmersiveDarkPalette else ImmersiveLightPalette
    MobileThemeStyle.CARDS -> if (dark) CardsDarkPalette else CardsLightPalette
}

val LocalMobilePalette = staticCompositionLocalOf { WarmLightPalette }

/**
 * 手机端色板访问入口。除播放器专用深色常量外，其余颜色都读取当前主题的 [LocalMobilePalette]，
 * 因此切换主题 / 外观模式时全部页面即时换肤，无需重启。
 */
object MobileColors {
    val Canvas: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.canvas
    val CanvasDeep: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.canvasDeep
    val Card: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.card
    val Cream: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.cream
    val Ink: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.ink
    val InkSoft: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.inkSoft
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.muted
    val Subtle: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.subtle
    val Line: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.line
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.accent
    val AccentBright: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.accentBright
    val AccentText: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.accentText
    val AccentBorder: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.accentBorder
    val SoftAccent: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.softAccent
    val Danger: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.danger
    val Gold: Color @Composable @ReadOnlyComposable get() = LocalMobilePalette.current.gold

    // 播放器固定深色体系（三套主题共用，不随外观模式变化）
    val PlayerBg = Color(0xFF000000)
    val PlayerPanel = Color(0xE6141417)
    val PlayerPanelSoft = Color(0x99141417)
    val PlayerInk = Color(0xFFF7F4EF)
    val PlayerMuted = Color(0xB3FFFFFF)
}

private fun MobilePalette.colorScheme() = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = softAccent,
        onPrimaryContainer = accentText,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = softAccent,
        onSecondaryContainer = accentText,
        background = canvas,
        onBackground = ink,
        surface = card,
        onSurface = ink,
        surfaceVariant = cream,
        onSurfaceVariant = muted,
        outline = line,
        outlineVariant = line,
        error = danger,
        onError = Color.White,
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = softAccent,
        onPrimaryContainer = accentText,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = softAccent,
        onSecondaryContainer = accentText,
        background = canvas,
        onBackground = ink,
        surface = card,
        onSurface = ink,
        surfaceVariant = cream,
        onSurfaceVariant = muted,
        outline = line,
        outlineVariant = line,
        error = danger,
        onError = Color.White,
    )
}

private fun mobileText(size: Float, weight: FontWeight, lineHeight: Float = size * 1.35f, tracking: Float = 0f) =
    TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = tracking.sp,
    )

private val MobileTypography = Typography(
    displaySmall = mobileText(30f, FontWeight.Bold, 38f, (-0.6f)),
    headlineLarge = mobileText(26f, FontWeight.Bold, 34f, (-0.4f)),
    headlineMedium = mobileText(23f, FontWeight.Bold, 30f, (-0.3f)),
    headlineSmall = mobileText(20f, FontWeight.Bold, 27f, (-0.2f)),
    titleLarge = mobileText(18f, FontWeight.SemiBold, 25f),
    titleMedium = mobileText(16f, FontWeight.SemiBold, 22f),
    titleSmall = mobileText(14f, FontWeight.SemiBold, 20f),
    bodyLarge = mobileText(15f, FontWeight.Normal, 23f),
    bodyMedium = mobileText(14f, FontWeight.Normal, 21f),
    bodySmall = mobileText(12.5f, FontWeight.Normal, 18f),
    labelLarge = mobileText(14f, FontWeight.SemiBold, 18f),
    labelMedium = mobileText(12f, FontWeight.Medium, 16f),
    labelSmall = mobileText(11f, FontWeight.Medium, 14f, 0.2f),
)

private val MobileShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MobileTheme(
    style: MobileThemeStyle = MobileThemeStyle.WARM,
    dark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = style.palette(dark)
    CompositionLocalProvider(LocalMobilePalette provides palette) {
        MaterialTheme(
            colorScheme = palette.colorScheme(),
            typography = MobileTypography,
            shapes = MobileShapes,
            content = content,
        )
    }
}

/** 从任意 Context 找到宿主 Activity（用于窗口/方向控制）。 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 统一管理手机端系统栏：深色页面用浅色图标，浅色页面用深色图标；横屏播放时隐藏状态栏/导航栏。
 * 用 SideEffect 每次重组后同步一次，保证从播放器退出后能立即恢复当前主题的栏位样式。
 */
@Composable
fun ApplySystemBars(lightContent: Boolean, hide: Boolean = false, hideStatusBarOnly: Boolean = false) {
    val view = LocalView.current
    val window = view.context.findActivity()?.window
    SideEffect {
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightStatusBars = !lightContent
            controller.isAppearanceLightNavigationBars = !lightContent
            if (hide) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else if (hideStatusBarOnly) {
                // 竖屏沉浸只隐藏顶部状态栏，保留底部导航栏，避免手势返回和导航手势失效。
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.statusBars())
                controller.show(WindowInsetsCompat.Type.navigationBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}
