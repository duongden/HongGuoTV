// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot

/** 设置子页。总览页点入后在本组件内部切换，返回键逐级退回总览。 */
private enum class SettingsSection {
    PLAYBACK, DANMAKU, NETWORK, STORAGE, ABOUT
}

/**
 * 设置页滚动位置持有者。存活在 [MobileSettingsScreen] 这一层，
 * 切换子页/关闭弹窗导致子页被移出 composition 时不会被销毁，从而保住滚动位置。
 * key 用各页的稳定标识（总览固定 "hub"，子页用标题），从入射入的弹层返回后仍停在原处。
 */
internal class SettingsScrollHolder {
    private val states = mutableMapOf<String, ScrollState>()
    fun stateFor(key: String): ScrollState = states.getOrPut(key) { ScrollState(0) }
}

/** 向设置各页提供共享的滚动状态持有者。 */
private val LocalSettingsScroll = staticCompositionLocalOf<SettingsScrollHolder> {
    error("SettingsScrollHolder 未在 MobileSettingsScreen 提供")
}

/** 设置总览行的图标色调，深浅主题各有一套柔和的底色与图标色。 */
internal enum class SettingsTone { ACCENT, BLUE, AMBER, GREEN, VIOLET, NEUTRAL }

@Composable
fun MobileSettingsScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenTheme: () -> Unit = {},
    /** 为 true 时直接落在「网络与下载」子页（缓存页设置图标入口），不经过总览。 */
    openNetwork: Boolean = false,
    onNetworkConsumed: () -> Unit = {},
) {
    // 滚动状态提升到本层：子页/弹层被移出 composition 也不会销毁，返回后停在原位。
    val scrollHolder = remember { SettingsScrollHolder() }
    CompositionLocalProvider(LocalSettingsScroll provides scrollHolder) {
        SettingsScreenBody(state, vm, onBack, onOpenTheme, openNetwork, onNetworkConsumed)
    }
}

@Composable
private fun SettingsScreenBody(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenTheme: () -> Unit,
    openNetwork: Boolean,
    onNetworkConsumed: () -> Unit,
) {
    val snapshot: SettingsSnapshot = remember(state.settingsRevision) { vm.settingsSnapshot() }
    // 首帧就落到目标子页，避免先闪一下总览再跳网络。
    var section by remember {
        mutableStateOf<SettingsSection?>(if (openNetwork) SettingsSection.NETWORK else null)
    }
    // 一次性入口标志用后即清，避免下次从「我的」右上角进设置又误落到网络页。
    // 同时显式把 section 兜底设到网络子页：缓存页设置图标置位与切 route 在同一帧，
    // 首帧 remember 有可能先以 openNetwork=false 组合（落在总览），这里补一次确保
    // 一定落到「网络与下载」，避免"点了设置却停在总览"。
    LaunchedEffect(openNetwork) {
        if (openNetwork) {
            section = SettingsSection.NETWORK
            onNetworkConsumed()
        }
    }
    BackHandler(enabled = section != null) { section = null }

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        when (section) {
            null -> SettingsHub(
                snapshot = snapshot,
                vm = vm,
                onBack = onBack,
                onOpenTheme = onOpenTheme,
                onOpenSection = { section = it },
            )
            SettingsSection.PLAYBACK -> PlaybackSettingsPage(
                snapshot = snapshot,
                vm = vm,
                onBack = { section = null },
            )
            SettingsSection.DANMAKU -> DanmakuSettingsPage(
                snapshot = snapshot,
                vm = vm,
                onBack = { section = null },
            )
            SettingsSection.NETWORK -> NetworkSettingsPage(
                snapshot = snapshot,
                vm = vm,
                onBack = { section = null },
            )
            SettingsSection.STORAGE -> StorageSettingsPage(
                vm = vm,
                onBack = { section = null },
            )
            SettingsSection.ABOUT -> AboutSettingsPage(
                vm = vm,
                onBack = { section = null },
            )
        }
    }
}

@Composable
private fun SettingsHub(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        MobileTopBar(title = "设置", onBack = onBack)
        val hubScroll = LocalSettingsScroll.current.stateFor("hub")
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(hubScroll)
                .padding(horizontal = 16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "所有偏好点选即时生效，仅保存在本机。",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
            )

            SettingsGroup("外观与播放") {
                SettingsHubRow(
                    icon = Icons.Rounded.Palette,
                    title = "主题样式",
                    subtitle = "主题样式、外观模式、底栏样式与界面模式",
                    tone = SettingsTone.ACCENT,
                    onClick = onOpenTheme,
                )
                RowDivider()
                SettingsHubRow(
                    icon = Icons.Rounded.PlayCircle,
                    title = "播放设置",
                    subtitle = "连播、清晰度、倍速、手势与沉浸",
                    tone = SettingsTone.BLUE,
                    onClick = { onOpenSection(SettingsSection.PLAYBACK) },
                )
                RowDivider()
                SettingsHubRow(
                    icon = Icons.Rounded.Subtitles,
                    title = "弹幕设置",
                    subtitle = "字号、颜色、合并焦点与屏蔽词",
                    tone = SettingsTone.AMBER,
                    onClick = { onOpenSection(SettingsSection.DANMAKU) },
                )
            }

            SettingsGroup("网络与系统") {
                SettingsHubRow(
                    icon = Icons.Rounded.Wifi,
                    title = "网络与下载",
                    subtitle = "DNS、任务并发与离线缓存",
                    tone = SettingsTone.GREEN,
                    onClick = { onOpenSection(SettingsSection.NETWORK) },
                )
                RowDivider()
                SettingsHubRow(
                    icon = Icons.Rounded.Storage,
                    title = "存储与重置",
                    subtitle = "缓存占用、清理、历史与设备身份",
                    tone = SettingsTone.BLUE,
                    onClick = { onOpenSection(SettingsSection.STORAGE) },
                )
                RowDivider()
                SettingsHubRow(
                    icon = Icons.Rounded.Info,
                    title = "关于与更新",
                    subtitle = "版本信息与检查更新",
                    tone = SettingsTone.NEUTRAL,
                    onClick = { onOpenSection(SettingsSection.ABOUT) },
                )
            }
        }
    }
}

/** 设置总览行：彩色图标块 + 标题/副标题 + 箭头。 */
@Composable
private fun SettingsHubRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tone: SettingsTone,
    onClick: () -> Unit,
) {
    val colors = settingsToneColors(tone)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.first),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = colors.second, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MobileColors.Ink,
                maxLines = 1,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(20.dp))
    }
}

/** 设置分组：小标题 + 一张圆角卡片。 */
@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MobileColors.Muted,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp)
                .padding(vertical = 4.dp),
            content = content,
        )
    }
}

/** 可点击的设置值行：标题 + 当前值 + 箭头。 */
@Composable
internal fun SettingsValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MobileColors.Ink, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MobileColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
        Spacer(Modifier.width(2.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.6.dp)
            .background(MobileColors.Line),
    )
}

/** 设置子页通用骨架：背景 + 状态栏安全区 + 顶栏 + 可滚动内容。 */
@Composable
internal fun SettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        MobileTopBar(title = title, onBack = onBack)
        val pageScroll = LocalSettingsScroll.current.stateFor(title)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(pageScroll)
                .padding(horizontal = 16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

/** 选项卡片：标题 + 说明 + 右侧当前值，下面放选项条或滑块。 */
@Composable
internal fun SettingsChoiceCard(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(22.dp)
            .padding(vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MobileColors.Ink)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                }
            }
            if (!trailing.isNullOrBlank()) {
                Text(
                    trailing,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MobileColors.AccentText,
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MobileColors.SoftAccent)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
        content()
    }
}

/** 分段选项条：浅底圆角块，选中项填充主题浅色并描边。 */
@Composable
internal fun SettingsChips(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 0,
) {
    val perRow = if (columns > 0) columns else options.size.coerceAtLeast(1)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.chunked(perRow).forEachIndexed { rowIndex, rowOptions ->
            val start = rowIndex * perRow
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEachIndexed { colIndex, label ->
                    val index = start + colIndex
                    val selected = index == selectedIndex
                    val shape = RoundedCornerShape(13.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(shape)
                            .background(if (selected) MobileColors.SoftAccent else MobileColors.Canvas)
                            .border(1.dp, if (selected) MobileColors.Accent else MobileColors.Line, shape)
                            .clickable { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MobileColors.AccentText else MobileColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                // 最后一行不足时补齐占位，保持芯片等宽。
                repeat(perRow - rowOptions.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun settingsToneColors(tone: SettingsTone): Pair<Color, Color> {
    val dark = LocalMobilePalette.current.isDark
    return when (tone) {
        SettingsTone.ACCENT -> MobileColors.SoftAccent to MobileColors.Accent
        SettingsTone.BLUE -> if (dark) Color(0xFF1E2A42) to Color(0xFF8FB4FF) else Color(0xFFE8F0FF) to Color(0xFF2F6BD8)
        SettingsTone.AMBER -> if (dark) Color(0xFF352A1A) to Color(0xFFF0C27A) else Color(0xFFFDF2DF) to Color(0xFFB47412)
        SettingsTone.GREEN -> if (dark) Color(0xFF1A312A) to Color(0xFF7FD3B0) else Color(0xFFE1F5ED) to Color(0xFF178765)
        SettingsTone.VIOLET -> if (dark) Color(0xFF2A2140) to Color(0xFFC6A6FF) else Color(0xFFF0EAFB) to Color(0xFF6E4BC4)
        SettingsTone.NEUTRAL -> MobileColors.Cream to MobileColors.Muted
    }
}

internal fun qualityShortLabel(quality: Int): String {
    val normalized = PlaybackQuality.normalize(quality)
    return if (normalized == PlaybackQuality.AUTO_HIGH) "自动" else "${normalized}P"
}

