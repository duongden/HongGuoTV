// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.nativeapp.DisplayMode
import com.hongguotv.nativeapp.HeroSource
import com.hongguotv.nativeapp.ui.player.FeedHistoryPolicy

/**
 * 主题样式页：三套界面主题 + 外观模式（跟随系统 / 浅色 / 深色），点选即时生效并持久化。
 * 布局参照参考设计的「主题样式」：上方三张配色预览卡，下方当前主题说明与外观模式分段条。
 */
@Composable
fun MobileThemeScreen(
    style: MobileThemeStyle,
    mode: MobileThemeMode,
    systemDark: Boolean,
    navBarStyle: MobileNavBarStyle,
    navBarHeightDp: Int,
    navBarLabelMode: MobileNavBarLabelMode,
    displayMode: DisplayMode,
    heroSource: String,
    feedHistoryPolicy: FeedHistoryPolicy,
    onPickStyle: (MobileThemeStyle) -> Unit,
    onPickMode: (MobileThemeMode) -> Unit,
    onPickNavBar: (MobileNavBarStyle) -> Unit,
    onAdjustNavBarHeight: (Int) -> Unit,
    onPickNavBarLabelMode: (MobileNavBarLabelMode) -> Unit,
    onPickDisplayMode: (DisplayMode) -> Unit,
    onPickHero: (HeroSource) -> Unit,
    onPickFeedHistoryPolicy: (FeedHistoryPolicy) -> Unit,
    onBack: () -> Unit,
) {
    val previewDark = resolveMobileDark(mode, systemDark)
    var heroPicker by remember { mutableStateOf(false) }
    var feedHistoryPicker by remember { mutableStateOf(false) }
    // 首页主视觉只在暖白精修(WARM)显示：只有它是顶部大海报布局；
    // 沉浸暗场(IMMERSIVE)是上下刷剧流、内容卡片(CARDS)是双列卡片，均无顶部大海报，隐藏该入口。
    val showHeroSource = style == MobileThemeStyle.WARM
    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            MobileTopBar(title = "外观设置", onBack = onBack)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 40.dp),
            ) {
                Text(
                    "选择喜欢的界面风格，点选后立即生效。收藏、历史与播放设置不受影响。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MobileThemeStyle.entries.forEach { item ->
                        ThemeChoiceCard(
                            style = item,
                            selected = item == style,
                            previewDark = previewDark,
                            onClick = { onPickStyle(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))

                // 当前主题说明
                Column(
                    Modifier
                        .fillMaxWidth()
                        .mobileCard(20.dp)
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MobileColors.Accent),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(style.label, style = MaterialTheme.typography.titleMedium, color = MobileColors.Ink)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(style.summary, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                }
                Spacer(Modifier.height(12.dp))

                // 首页视频流记入历史：仅沉浸暗场（上下刷剧流）有意义，放在「外观模式」上面；
                // 其他主题是常规页面、没有视频流，隐藏该入口（与「首页主视觉」正好互补）。
                if (style == MobileThemeStyle.IMMERSIVE) {
                    SettingsGroup("视频流观看记录") {
                        SettingsValueRow(
                            title = "首页视频流记入历史",
                            value = feedHistoryPolicy.label,
                            onClick = { feedHistoryPicker = true },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // 首页主视觉：仅暖白精修(WARM)显示，放在「外观模式」上面；与「视频流观看记录」互补。
                if (showHeroSource) {
                    SettingsGroup("首页主视觉") {
                        SettingsValueRow(
                            title = "海报内容来源",
                            value = HeroSource.fromStored(heroSource).label,
                            onClick = { heroPicker = true },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // 外观模式
                Column(
                    Modifier
                        .fillMaxWidth()
                        .mobileCard(20.dp)
                        .padding(16.dp),
                ) {
                    Text("外观模式", style = MaterialTheme.typography.titleMedium, color = MobileColors.Ink)
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MobileColors.Cream)
                            .padding(4.dp),
                    ) {
                        MobileThemeMode.entries.forEach { item ->
                            val selected = item == mode
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) MobileColors.SoftAccent else Color.Transparent)
                                    .clickable { onPickMode(item) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    item.label,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MobileColors.AccentText else MobileColors.Muted,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "三套主题都有浅色和深色。选择「跟随系统」后，会随系统自动切换。沉浸暗场的刷剧画面始终保持深色。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MobileColors.Muted,
                        lineHeight = 19.sp,
                    )
                }
                Spacer(Modifier.height(12.dp))

                // 底栏样式：切换后底栏立即变化，无需重启。
                ThemeOptionCard(
                    title = "底栏样式",
                    trailing = navBarStyle.label,
                    options = MobileNavBarStyle.entries,
                    selected = navBarStyle,
                    label = { it.label },
                    onSelect = onPickNavBar,
                    summary = navBarStyle.summary,
                )
                Spacer(Modifier.height(12.dp))

                // 底栏高度：−/+ 与手动输入均可调节，两种底栏样式共用一个值；页面内容随之自动让位。
                NavBarHeightCard(
                    heightDp = navBarHeightDp,
                    onSet = onAdjustNavBarHeight,
                )
                Spacer(Modifier.height(12.dp))

                // 底栏显示：每个 Tab 显示图标+文字 / 仅图标 / 仅文字，默认仅文字。
                ThemeOptionCard(
                    title = "底栏显示",
                    trailing = navBarLabelMode.label,
                    options = MobileNavBarLabelMode.entries,
                    selected = navBarLabelMode,
                    label = { it.label },
                    onSelect = onPickNavBarLabelMode,
                    summary = "选择底部每个 Tab 展示图标、文字还是两者；更改后立即生效并记住。",
                )
                Spacer(Modifier.height(12.dp))

                // 界面模式：同一安装包可在手机界面与电视大屏界面之间切换。
                ThemeOptionCard(
                    title = "界面模式",
                    trailing = displayMode.label,
                    options = DisplayMode.entries,
                    selected = displayMode,
                    label = { it.label },
                    onSelect = onPickDisplayMode,
                    summary = "自动识别电视与机顶盒；选择「电视」会立即切到遥控器大屏界面，在电视版里也能随时切回手机。",
                )
            }
        }

        // 首页主视觉来源的单项选择面板（仅暖白精修主题可达）。
        if (showHeroSource) {
            MobileSheet(visible = heroPicker, onDismiss = { heroPicker = false }) {
                MobileSheetTitle("首页主视觉来源", "决定首页顶部大海报展示哪一类内容")
                Spacer(Modifier.height(6.dp))
                HeroSource.entries.forEach { source ->
                    MobileOptionRow(
                        label = source.label,
                        selected = source.storedValue == heroSource,
                        onClick = {
                            onPickHero(source)
                            heroPicker = false
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }

        // 首页视频流记入历史：展开式单选面板，选项来自 FeedHistoryPolicy.userOptions。
        MobileSheet(visible = feedHistoryPicker, onDismiss = { feedHistoryPicker = false }) {
            MobileSheetTitle("首页视频流记入历史", "控制沉浸刷剧时哪些短剧写入观看历史，仅影响手机端首页视频流")
            Spacer(Modifier.height(6.dp))
            FeedHistoryPolicy.userOptions.forEach { policy ->
                MobileOptionRow(
                    label = policy.label,
                    subtitle = policy.summary,
                    selected = policy == feedHistoryPolicy,
                    onClick = {
                        onPickFeedHistoryPolicy(policy)
                        feedHistoryPicker = false
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

/** 主题页通用选项卡：标题 + 当前值 + 分段单选 + 说明。 */
@Composable
private fun <T> ThemeOptionCard(
    title: String,
    trailing: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    summary: String,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MobileColors.Ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                trailing,
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.AccentText,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MobileColors.Cream)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { item ->
                val active = item == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) MobileColors.SoftAccent else Color.Transparent)
                        .border(
                            1.dp,
                            if (active) MobileColors.Accent else Color.Transparent,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { onSelect(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(item),
                        fontSize = 13.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) MobileColors.AccentText else MobileColors.Muted,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            summary,
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
            lineHeight = 19.sp,
        )
    }
}

/** 底栏高度调节卡：标题 + 圆形 −/+ + 中间可手动输入的数值框，范围 40–80、步进 1。 */
@Composable
private fun NavBarHeightCard(
    heightDp: Int,
    onSet: (Int) -> Unit,
) {
    val focusManager: FocusManager = LocalFocusManager.current
    // 输入框文本跟随外部高度（+/− 或重置）；手动输入期间由本地状态持有。
    var text by remember(heightDp) { mutableStateOf(heightDp.toString()) }
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "底栏高度",
                style = MaterialTheme.typography.titleMedium,
                color = MobileColors.Ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                "40–80 dp",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val canDecrease = heightDp > 40
            val canIncrease = heightDp < 80
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (canDecrease) MobileColors.SoftAccent else MobileColors.Cream)
                    .clickable(enabled = canDecrease) { onSet(heightDp - 1) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Remove, "减小高度", tint = if (canDecrease) MobileColors.AccentText else MobileColors.Muted)
            }
            Spacer(Modifier.width(16.dp))
            Row(
                Modifier
                    .width(84.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.Cream)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(2)
                        text = digits
                    },
                    modifier = Modifier.width(46.dp),
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MobileColors.Ink,
                        textAlign = TextAlign.Center,
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        val parsed = text.toIntOrNull()
                        if (parsed != null) onSet(parsed) else text = heightDp.toString()
                        focusManager.clearFocus()
                    }),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { inner() }
                    },
                )
                Text("dp", fontSize = 12.sp, color = MobileColors.Muted)
            }
            Spacer(Modifier.width(16.dp))
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (canIncrease) MobileColors.SoftAccent else MobileColors.Cream)
                    .clickable(enabled = canIncrease) { onSet(heightDp + 1) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, "增大高度", tint = if (canIncrease) MobileColors.AccentText else MobileColors.Muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "点 −/+ 或直接输入数字调节，范围 40–80dp；页面内容与弹层会自动让位。经典与玻璃底栏共用一个高度。",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun ThemeChoiceCard(
    style: MobileThemeStyle,
    selected: Boolean,
    previewDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.56f)
                .clip(RoundedCornerShape(16.dp))
                .background(MobileColors.Card)
                .border(
                    width = if (selected) 1.6.dp else 1.dp,
                    color = if (selected) MobileColors.Accent else MobileColors.Line,
                    shape = RoundedCornerShape(16.dp),
                )
                .padding(5.dp),
        ) {
            ThemePreview(
                style = style,
                dark = previewDark,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(11.dp)),
            )
        }
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, if (selected) MobileColors.Accent else MobileColors.Subtle, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Accent),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                style.label,
                fontSize = 13.sp,
                color = if (selected) MobileColors.Ink else MobileColors.Muted,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/** 三套主题的缩略配色预览，用 Canvas 直接绘制关键版式特征。 */
@Composable
private fun ThemePreview(
    style: MobileThemeStyle,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        when (style) {
            MobileThemeStyle.WARM -> {
                val p = if (dark) WarmDarkPalette else WarmLightPalette
                drawRect(p.canvas)
                // 顶部主视觉色块
                drawRoundRect(
                    color = if (dark) Color(0xFF8A6D3E) else Color(0xFFDCC38C),
                    topLeft = Offset(w * 0.08f, h * 0.08f),
                    size = Size(w * 0.84f, h * 0.16f),
                    cornerRadius = CornerRadius(6.dp.toPx()),
                )
                // 三列封面
                val blocks = listOf(
                    0xFFC87862, 0xFFB05F76, 0xFF9D8060,
                    0xFF6E86A8, 0xFF4E8B7F, 0xFFB99B5C,
                )
                val gap = w * 0.045f
                val cellW = (w * 0.84f - gap * 2) / 3f
                val cellH = h * 0.155f
                blocks.forEachIndexed { index, color ->
                    val col = index % 3
                    val row = index / 3
                    drawRoundRect(
                        color = Color(color),
                        topLeft = Offset(w * 0.08f + col * (cellW + gap), h * 0.275f + row * (cellH + gap)),
                        size = Size(cellW, cellH),
                        cornerRadius = CornerRadius(5.dp.toPx()),
                    )
                }
                // 底部分页点
                repeat(4) { i ->
                    drawRoundRect(
                        color = if (i == 0) p.accent else p.line,
                        topLeft = Offset(w * 0.08f + i * w * 0.065f, h * 0.87f),
                        size = Size(w * 0.045f, h * 0.018f),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            }

            MobileThemeStyle.IMMERSIVE -> {
                // 沉浸暗场：竖向渐变的刷剧画面 + 右侧操作点 + 底部文案条
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF7C2A20), Color(0xFF3A1613), Color(0xFF0D0A0A)),
                    ),
                )
                repeat(3) { i ->
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f),
                        radius = w * 0.026f,
                        center = Offset(w * 0.86f, h * (0.40f + i * 0.065f)),
                    )
                }
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.95f),
                    topLeft = Offset(w * 0.08f, h * 0.78f),
                    size = Size(w * 0.32f, h * 0.035f),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.45f),
                    topLeft = Offset(w * 0.08f, h * 0.845f),
                    size = Size(w * 0.52f, h * 0.02f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.60f),
                    topLeft = Offset(w * 0.34f, h * 0.92f),
                    size = Size(w * 0.32f, h * 0.015f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }

            MobileThemeStyle.CARDS -> {
                val p = if (dark) CardsDarkPalette else CardsLightPalette
                drawRect(p.canvas)
                // 顶部搜索框
                drawRoundRect(
                    color = p.card,
                    topLeft = Offset(w * 0.08f, h * 0.06f),
                    size = Size(w * 0.84f, h * 0.085f),
                    cornerRadius = CornerRadius(h * 0.045f),
                )
                // 频道标签与下划线
                repeat(3) { i ->
                    drawRoundRect(
                        color = if (i == 2) p.accent else p.muted.copy(alpha = 0.5f),
                        topLeft = Offset(w * 0.10f + i * w * 0.18f, h * 0.20f),
                        size = Size(w * 0.10f, h * 0.02f),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                }
                drawRoundRect(
                    color = p.accent,
                    topLeft = Offset(w * 0.46f, h * 0.245f),
                    size = Size(w * 0.10f, h * 0.008f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
                // 双列卡片块
                drawRoundRect(
                    color = if (dark) Color(0xFF8A7444) else Color(0xFFD8C08A),
                    topLeft = Offset(w * 0.08f, h * 0.30f),
                    size = Size(w * 0.40f, h * 0.40f),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
                drawRoundRect(
                    color = if (dark) Color(0xFF7A3F4E) else Color(0xFFB05F76),
                    topLeft = Offset(w * 0.52f, h * 0.30f),
                    size = Size(w * 0.40f, h * 0.185f),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
                drawRoundRect(
                    color = if (dark) Color(0xFF474263) else Color(0xFF6E6690),
                    topLeft = Offset(w * 0.52f, h * 0.515f),
                    size = Size(w * 0.40f, h * 0.185f),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
                // 底部指示点
                repeat(3) { i ->
                    drawRoundRect(
                        color = if (i == 0) p.accent else p.line,
                        topLeft = Offset(w * 0.08f + i * w * 0.065f, h * 0.88f),
                        size = Size(w * 0.045f, h * 0.018f),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            }
        }
    }
}
