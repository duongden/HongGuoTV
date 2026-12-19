// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.ContentType
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

/** 剧种标签：去掉「找剧」综合，只保留真人剧/漫剧/AI剧，默认真人剧。 */
internal val DiscoverGenres: List<Pair<ContentType, String>> = listOf(
    ContentType.SHORT to "真人剧",
    ContentType.COMIC to "漫剧",
    ContentType.AI to "AI 剧",
)

@Composable
fun MobileDiscoverScreen(
    state: AppState,
    vm: AppViewModel,
    onDetail: (Series) -> Unit,
    onSearch: () -> Unit,
    onOpenRank: () -> Unit,
    onOpenFilter: () -> Unit,
    onOpenNewDrama: () -> Unit,
    onOpenReserve: () -> Unit,
) {
    val theater = state.theater
    val gridState = rememberLazyGridState()

    LaunchedEffect(Unit) {
        // 去掉「找剧」后剧场只按剧种展示：进入时若残留综合态（之前点过找剧），
        // 或列表为空，一律以「真人剧」为默认频道。
        if (theater.comprehensive || (theater.items.isEmpty() && !theater.loading)) {
            vm.loadTheater(ContentType.SHORT)
        }
    }
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, theater.hasMore, theater.loadingMore, theater.items.size) {
        if (nearEnd && theater.hasMore && !theater.loadingMore && !theater.loading && theater.items.isNotEmpty()) {
            vm.loadMoreTheater()
        }
    }

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶部：剧种频道（选中放大加粗）+ 搜索胶囊
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            DiscoverGenres.forEach { (type, label) ->
                                val selected = !theater.comprehensive && type == theater.type
                                DiscoverGenreTab(
                                    label = label,
                                    selected = selected,
                                    onClick = {
                                        if (!selected) vm.loadTheater(type)
                                    },
                                )
                            }
                        }
                        Row(
                            Modifier
                                .height(38.dp)
                                .clip(CircleShape)
                                .background(MobileColors.Cream)
                                .clickable(onClick = onSearch)
                                .padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.Search, "搜索", tint = MobileColors.Muted, modifier = Modifier.size(16.dp))
                            Text("搜索", color = MobileColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    // 切剧种时旧列表还在、新数据没回来：扫动光带给即时反馈（对齐 TV 端 LoadingSweep）。
                    if (theater.loading && theater.items.isNotEmpty()) {
                        Spacer(Modifier.height(7.dp))
                        MobileLoadingSweep(label = "theater-sweep")
                    }
                }
            }

            // 四个功能入口：筛选 / 排行榜 / 新剧 / 预约（对齐截图1）
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    val dark = LocalMobilePalette.current.isDark
                    DiscoverQuickEntry(
                        label = "筛选",
                        icon = Icons.Rounded.FilterList,
                        container = if (dark) Color(0xFF2B2140) else Color(0xFFEFE9FB),
                        tint = if (dark) Color(0xFFC9A6FF) else Color(0xFF6E43C6),
                        onClick = onOpenFilter,
                        modifier = Modifier.weight(1f),
                    )
                    DiscoverQuickEntry(
                        label = "排行榜",
                        icon = Icons.Rounded.EmojiEvents,
                        container = if (dark) Color(0xFF3A2718) else Color(0xFFFFEBD6),
                        tint = if (dark) Color(0xFFFFB455) else Color(0xFFB2620A),
                        onClick = onOpenRank,
                        modifier = Modifier.weight(1f),
                    )
                    DiscoverQuickEntry(
                        label = "新剧",
                        icon = Icons.Rounded.AutoAwesome,
                        container = if (dark) Color(0xFF15322E) else Color(0xFFDDF3EC),
                        tint = if (dark) Color(0xFF6FE0C0) else Color(0xFF0E8A6A),
                        onClick = onOpenNewDrama,
                        modifier = Modifier.weight(1f),
                    )
                    DiscoverQuickEntry(
                        label = "预约",
                        icon = Icons.Rounded.BookmarkAdd,
                        container = if (dark) Color(0xFF3A2016) else Color(0xFFFFE5D6),
                        tint = if (dark) Color(0xFFFFA26B) else Color(0xFFC2521B),
                        onClick = onOpenReserve,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (theater.loading && theater.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { MobileLoading("正在加载剧目…") }
            } else if (theater.error != null && theater.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    MobileError(theater.error, onRetry = { vm.loadTheater(theater.type) })
                }
            } else if (theater.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    MobileEmpty(
                        "没有找到符合条件的剧目",
                        "试试减少筛选条件，或切换内容类型",
                        actionText = "清空筛选",
                        onAction = { vm.clearTheaterFilters() },
                    )
                }
            }
            itemsIndexed(theater.items, key = { _, s -> s.id }) { _, series ->
                MobileTheaterPosterCard(
                    series = series,
                    onClick = { onDetail(series) },
                    modifier = Modifier.fillMaxWidth(),
                    rank = series.rank,
                )
            }
            if (theater.items.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        when {
                            theater.loadingMore -> MobileLoading("正在加载更多…")
                            theater.hasMore -> Text("上拉加载更多", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                            else -> Text("— 已经到底了 —", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverGenreTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val emphasis by animateFloatAsState(if (selected) 1f else 0f, tween(220), label = "discover_genre")
    val color by animateColorAsState(
        if (selected) MobileColors.Ink else MobileColors.Muted,
        tween(180),
        label = "discover_genre_color",
    )
    Text(
        label,
        color = color,
        fontSize = (16f + 8f * emphasis).sp,
        fontWeight = if (selected) FontWeight.Black else FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun DiscoverEntryCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    gradient: List<Color>,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(gradient))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
                Text(title, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Text(
                subtitle,
                color = tint.copy(alpha = 0.78f),
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier.padding(start = 21.dp),
            )
        }
    }
}

/** 剧场四入口小卡：圆角色块 + 上方图标 + 文案，对齐截图1的彩色胶囊入口。 */
@Composable
private fun DiscoverQuickEntry(
    label: String,
    icon: ImageVector,
    container: Color,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = if (LocalMobilePalette.current.isDark) 0.18f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Text(label, color = LocalMobilePalette.current.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

