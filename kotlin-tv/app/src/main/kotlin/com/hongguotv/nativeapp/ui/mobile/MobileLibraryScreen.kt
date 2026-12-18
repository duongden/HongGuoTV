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
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.ProgressText
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

@Composable
fun MobileLibraryScreen(
    state: AppState,
    vm: AppViewModel,
    initialSection: LibrarySection?,
    onSectionConsumed: () -> Unit,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onDiscover: () -> Unit,
) {
    var section by remember { mutableStateOf(initialSection ?: LibrarySection.HISTORY) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.syncIfStale()
        vm.refreshLibraryState()
        vm.loadCloudReservations()
    }
    LaunchedEffect(initialSection) {
        if (initialSection != null) {
            section = initialSection
            onSectionConsumed()
        }
    }
    val library = state.library

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            if (section == LibrarySection.HISTORY && library.history.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "清空历史",
                        style = MaterialTheme.typography.bodySmall,
                        color = MobileColors.Muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { confirmClear = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
            LibrarySegmentedTabs(
                current = section,
                onSelect = { section = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 8.dp),
            )
            Spacer(Modifier.height(14.dp))
            when (section) {
                LibrarySection.HISTORY -> HistoryList(
                    items = library.history,
                    onResume = { onResume(it.series) },
                    onRemove = { vm.removeHistory(it.series.id) },
                    onDiscover = onDiscover,
                )
                LibrarySection.FAVORITES -> FavoritesGrid(
                    items = library.favorites,
                    onDetail = onDetail,
                    onRemove = { series ->
                        val added = vm.toggleFavorite(series)
                        if (added) vm.toast("已取消收藏《${series.title}》")
                    },
                    onDiscover = onDiscover,
                )
                LibrarySection.LATER -> LaterList(
                    items = library.later,
                    onDetail = onDetail,
                    onDiscover = onDiscover,
                )
                LibrarySection.RESERVATIONS -> Unit
                LibrarySection.CACHE -> Unit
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

@Composable
private fun LibrarySegmentedTabs(
    current: LibrarySection,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MobileColors.Cream)
            .padding(4.dp),
    ) {
        LibrarySection.entries.forEach { tab ->
            val selected = tab == current
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MobileColors.Card else Color.Transparent)
                    .clickable { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.label,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MobileColors.AccentText else MobileColors.Muted,
                )
            }
        }
    }
}

@Composable
private fun HistoryList(
    items: List<BackupProgress>,
    onResume: (BackupProgress) -> Unit,
    onRemove: (BackupProgress) -> Unit,
    onDiscover: () -> Unit,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有观看记录",
            subtitle = "看过的剧会出现在这里，随时接着上次的进度继续",
            icon = Icons.Rounded.History,
            actionText = "去发现好剧",
            onAction = onDiscover,
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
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
                        entry.completed && (total <= 0 || entry.episodeIndex >= total - 1) ->
                            "$episodeText · ${ProgressText.FINISHED}"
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
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有收藏",
            subtitle = "在剧集详情页点亮收藏，喜欢的剧都会出现在这里",
            icon = Icons.Rounded.Star,
            actionText = "去发现好剧",
            onAction = onDiscover,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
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
private fun LaterList(
    items: List<Series>,
    onDetail: (Series) -> Unit,
    onDiscover: () -> Unit,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "稍后看是空的",
            subtitle = "把想看但还没开始的剧加入稍后看，有空再慢慢挑",
            icon = Icons.Rounded.WatchLater,
            actionText = "去发现好剧",
            onAction = onDiscover,
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.id }) { series ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(20.dp)
                    .clickable { onDetail(series) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MobileImage(
                    series.cover,
                    Modifier.width(58.dp).height(78.dp).clip(RoundedCornerShape(12.dp)),
                    fallback = series.title,
                )
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(series.title, style = MaterialTheme.typography.titleMedium, color = MobileColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    val count = series.badgeEpisodeCount()
                    Text(
                        buildString {
                            series.contentType.label.let { append(it) }
                            if (count > 0) append(" · 共 $count 集")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MobileColors.Muted,
                    )
                    if (series.tags.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(series.tags.take(26), style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle, maxLines = 1)
                    }
                }
                Icon(Icons.Rounded.BookmarkBorder, null, tint = MobileColors.Subtle, modifier = Modifier.size(20.dp))
            }
        }
    }
}
