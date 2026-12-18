// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.ProgressText
import com.hongguotv.core.Series
import com.hongguotv.core.WatchState
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

/**
 * 手机端「我的」：把观看历史、收藏与预约整合到同一页。
 *
 * - 顶栏右侧：日间/夜间模式切换 + 设置入口（设置详情仍在设置页）。
 * - 三个主分区：历史（全部/未看完/已看完）、收藏、预约（全部/已上线/未上线）。
 */
@Composable
fun MobileMineScreen(
    state: AppState,
    vm: AppViewModel,
    initialSection: LibrarySection?,
    onSectionConsumed: () -> Unit,
    dark: Boolean,
    onToggleDark: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onDiscover: () -> Unit,
    onOpenSettingsFromCache: () -> Unit,
    onPlayCache: (seriesId: String, videoId: String, episodeIndex: Int) -> Unit,
) {
    val account = state.account
    val library = state.library
    val downloadSummary by vm.downloadManager.summary.collectAsStateWithLifecycle()
    var section by remember {
        mutableStateOf(
            when (initialSection) {
                LibrarySection.FAVORITES -> LibrarySection.FAVORITES
                LibrarySection.RESERVATIONS -> LibrarySection.RESERVATIONS
                else -> LibrarySection.HISTORY
            },
        )
    }
    var historyFilter by remember { mutableIntStateOf(0) }
    var reserveFilter by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (account.signedIn) {
            vm.syncIfStale()
            vm.loadCloudReservations()
        }
        vm.refreshLibraryState()
    }
    LaunchedEffect(initialSection) {
        if (initialSection != null) {
            section = when (initialSection) {
                LibrarySection.FAVORITES -> LibrarySection.FAVORITES
                LibrarySection.RESERVATIONS -> LibrarySection.RESERVATIONS
                else -> LibrarySection.HISTORY
            }
            onSectionConsumed()
        }
    }

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // 顶栏：标题 + 日间/夜间切换 + 设置图标
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "我的",
                    style = MaterialTheme.typography.titleLarge,
                    color = MobileColors.Ink,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                TopIconButton(
                    icon = if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    description = if (dark) "切换到日间模式" else "切换到夜间模式",
                    onClick = onToggleDark,
                )
                Spacer(Modifier.width(6.dp))
                TopIconButton(
                    icon = Icons.Rounded.Settings,
                    description = "设置",
                    onClick = onOpenSettings,
                )
            }

            // 账号卡片
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .mobileCard(22.dp)
                    .clickable(onClick = onOpenAccount)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (account.signedIn && account.avatar.isNotBlank()) {
                        MobileImage(account.avatar, Modifier.fillMaxSize().clip(CircleShape), fallback = account.nickname)
                    } else {
                        Icon(Icons.Rounded.Person, null, tint = MobileColors.Accent, modifier = Modifier.size(28.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (account.signedIn) account.nickname.ifBlank { "红果用户" } else "登录红果账号",
                        style = MaterialTheme.typography.titleMedium,
                        color = MobileColors.Ink,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    val subtitle = if (account.signedIn) {
                        buildString {
                            append("云端收藏 ${account.cloudFavorites} · 看过 ${account.cloudHistory}")
                            if (account.cloudReservationCount > 0) append(" · 预约 ${account.cloudReservationCount}")
                        }
                    } else {
                        "登录后收藏、历史与预约可跨设备同步"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 2)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(22.dp))
            }

            Spacer(Modifier.height(12.dp))
            MineSectionTabs(
                current = section,
                historyCount = library.history.size,
                favoriteCount = library.favorites.size,
                reserveCount = (library.reservations + account.cloudCacheReservations)
                    .distinctBy { it.series.id }.size,
                cacheCount = downloadSummary.inProgressCount,
                onSelect = { picked -> section = picked },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(10.dp))

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (section) {
                    LibrarySection.HISTORY -> {
                        Column(Modifier.fillMaxSize()) {
                            val entries = when (historyFilter) {
                                1 -> library.history.filter { !WatchState.isSeriesFinished(it) }
                                2 -> library.history.filter { WatchState.isSeriesFinished(it) }
                                else -> library.history
                            }
                            MineSubTabs(
                                titles = listOf("全部", "未看完", "已看完"),
                                selected = historyFilter,
                                onSelect = { historyFilter = it },
                                trailing = if (library.history.isNotEmpty()) {
                                    {
                                        Text(
                                            "清空",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MobileColors.Muted,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { confirmClear = true }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                    }
                                } else null,
                            )
                            HistoryList(
                                items = entries,
                                totalCount = library.history.size,
                                onResume = { onResume(it.series) },
                                onRemove = { vm.removeHistory(it.series.id) },
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    }

                    LibrarySection.FAVORITES -> FavoritesGrid(
                        items = library.favorites,
                        onDetail = onDetail,
                        onRemove = { series ->
                            val added = vm.toggleFavorite(series)
                            if (added) vm.toast("已取消收藏《${series.title}》")
                        },
                        onDiscover = onDiscover,
                        modifier = Modifier.fillMaxSize(),
                    )

                    LibrarySection.RESERVATIONS -> {
                        Column(Modifier.fillMaxSize()) {
                            val reservations = remember(
                                library.reservations,
                                account.cloudCacheReservations,
                            ) {
                                (library.reservations + account.cloudCacheReservations)
                                    .distinctBy { it.series.id }
                            }
                            val entries = when (reserveFilter) {
                                1 -> reservations.filter { it.online }
                                2 -> reservations.filter { !it.online }
                                else -> reservations
                            }
                            MineSubTabs(
                                titles = listOf("全部", "已上线", "未上线"),
                                selected = reserveFilter,
                                onSelect = { reserveFilter = it },
                                trailing = if (reservations.isNotEmpty()) {
                                    {
                                        Text(
                                            "刷新",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MobileColors.AccentText,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { vm.loadCloudReservations(force = true) }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                    }
                                } else null,
                            )
                            ReservationList(
                                items = entries,
                                onDetail = onDetail,
                                onCancel = { vm.toggleReserveWithId(it.series, it.reservationId) },
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    }

                    LibrarySection.LATER -> Unit
                    LibrarySection.CACHE -> CacheTabContent(
                        vm = vm,
                        onOpenSettings = onOpenSettingsFromCache,
                        onPlay = onPlayCache,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        MobileSheet(visible = confirmClear, onDismiss = { confirmClear = false }) {
            MobileSheetTitle("清空观看历史", "将清空本机保存的全部观看记录与续播进度，收藏不受影响。")
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MobileGhostButton("取消", { confirmClear = false }, modifier = Modifier.weight(1f))
                MobilePrimaryButton(
                    "确认清空",
                    onClick = {
                        vm.clearHistory()
                        confirmClear = false
                    },
                    icon = null,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 顶栏圆形图标按钮。 */
@Composable
private fun TopIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MobileColors.Cream)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = MobileColors.InkSoft, modifier = Modifier.size(21.dp))
    }
}

/** 三个主分区：历史 / 收藏 / 预约。 */
@Composable
private fun MineSectionTabs(
    current: LibrarySection,
    historyCount: Int,
    favoriteCount: Int,
    reserveCount: Int,
    cacheCount: Int,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        Triple(LibrarySection.HISTORY, "历史", historyCount),
        Triple(LibrarySection.FAVORITES, "收藏", favoriteCount),
        Triple(LibrarySection.RESERVATIONS, "预约", reserveCount),
        Triple(LibrarySection.CACHE, "缓存", cacheCount),
    )
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MobileColors.Cream)
            .padding(4.dp),
    ) {
        tabs.forEach { (tab, label, count) ->
            val selected = tab == current
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MobileColors.Card else Color.Transparent)
                    .clickable { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) MobileColors.AccentText else MobileColors.Muted,
                    )
                    if (count > 0) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            count.toString(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selected) MobileColors.AccentText else MobileColors.Subtle,
                        )
                    }
                }
            }
        }
    }
}

/** 分区内的二级子标签（全部 / 未看完 / 已看完 等）。 */
@Composable
private fun MineSubTabs(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) MobileColors.SoftAccent else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MobileColors.AccentText else MobileColors.Muted,
                )
            }
            if (index != titles.lastIndex) Spacer(Modifier.width(4.dp))
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun HistoryList(
    items: List<BackupProgress>,
    totalCount: Int,
    onResume: (BackupProgress) -> Unit,
    onRemove: (BackupProgress) -> Unit,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有观看记录",
            subtitle = "看过的剧会出现在这里，随时接着上次的进度继续",
            icon = Icons.Rounded.History,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier,
    ) {
        item {
            Text(
                "共 ${items.size} 部 · 按最近观看排序",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.series.id }) { entry ->
            val progress = if (entry.duration > 0) (entry.position.toFloat() / entry.duration).coerceIn(0f, 1f) else 0f
            val episode = (entry.episodeIndex + 1).coerceAtLeast(1)
            val total = entry.episodeCount
            Row(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(20.dp)
                    .clickable { onResume(entry) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(62.dp)
                        .height(84.dp)
                        .clip(RoundedCornerShape(13.dp)),
                ) {
                    MobileImage(entry.series.cover, Modifier.fillMaxSize(), fallback = entry.series.title)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.series.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MobileColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    val episodeText = if (total > 0) "第 $episode 集 / 共 $total 集" else "第 $episode 集"
                    val line = when {
                        WatchState.isSeriesFinished(entry) -> "$episodeText · ${ProgressText.FINISHED}"
                        entry.position > 0 -> "$episodeText · ${ProgressText.clock(entry.position)}"
                        else -> episodeText
                    }
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 1)
                    Spacer(Modifier.height(9.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MobileColors.Cream),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MobileColors.Accent),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MobileColors.SoftAccent)
                            .clickable { onResume(entry) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, "继续观看", tint = MobileColors.Accent, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable { onRemove(entry) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            "移除记录",
                            tint = MobileColors.Subtle,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoritesGrid(
    items: List<Series>,
    onDetail: (Series) -> Unit,
    onRemove: (Series) -> Unit,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有收藏",
            subtitle = "在剧集详情页点亮收藏，喜欢的剧都会出现在这里",
            icon = Icons.Rounded.Star,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "共 ${items.size} 部 · 本机收藏",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.id }) { series ->
            Box {
                MobilePosterCard(
                    series = series,
                    onClick = { onDetail(series) },
                    modifier = Modifier.fillMaxWidth(),
                    tailText = series.badgeEpisodeCount().takeIf { it > 0 }?.let { "$it 集" },
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(0x99000000))
                        .clickable { onRemove(series) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Star, "取消收藏", tint = MobileColors.Gold, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun ReservationList(
    items: List<CloudReservation>,
    onDetail: (Series) -> Unit,
    onCancel: (CloudReservation) -> Unit,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "暂无预约",
            subtitle = "在剧集详情页预约待上线的新剧，上线进度会在这里显示",
            icon = Icons.Rounded.History,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier,
    ) {
        item {
            Text(
                "共 ${items.size} 部 · 来自账号预约",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.series.id }) { entry ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(18.dp)
                    .clickable { onDetail(entry.series) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(58.dp)
                        .height(78.dp)
                        .clip(RoundedCornerShape(12.dp)),
                ) {
                    MobileImage(entry.series.cover, Modifier.fillMaxSize(), fallback = entry.series.title)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.series.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MobileColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    val episodes = entry.series.badgeEpisodeCount()
                    val status = if (entry.online) {
                        buildString {
                            append("已上线")
                            if (episodes > 0) append(" · 全 $episodes 集")
                        }
                    } else {
                        entry.publishText.ifBlank { "待公布上线时间" }
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                MineReserveChip(
                    label = if (entry.online) "去观看" else "取消预约",
                    active = !entry.online,
                    onClick = { if (entry.online) onDetail(entry.series) else onCancel(entry) },
                )
            }
        }
    }
}

@Composable
private fun MineReserveChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(if (active) MobileColors.SoftAccent else MobileColors.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (active) MobileColors.AccentText else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
