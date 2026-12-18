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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

private enum class CardsChannel(val label: String) {
    HEAT("热度"),
    LATEST("新剧"),
    COMIC("漫剧"),
    RECOMMEND("推荐"),
}

/**
 * 内容卡片主题首页：搜索胶囊 + 频道标签 +「继续看」细条 +「为你推荐」编号榜单 +「猜你想看」双列卡片。
 * 与暖白精修共用同一批数据源（首页货架 / 热度榜 / 新剧 / 漫剧榜），只是信息组织方式不同。
 */
@Composable
fun MobileCardsHomeScreen(
    state: AppState,
    vm: AppViewModel,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onSearch: () -> Unit,
) {
    var channel by rememberSaveable { mutableStateOf(CardsChannel.RECOMMEND) }
    val listState = rememberLazyListState()
    val home = state.home
    val history = state.library.history

    LaunchedEffect(channel) {
        when (channel) {
            CardsChannel.HEAT -> {
                val r = state.ranking
                if (r.kind != RankKind.HEAT || r.board != RankBoard.TOTAL || r.items.isEmpty()) {
                    vm.loadRanking(board = RankBoard.TOTAL, kind = RankKind.HEAT)
                }
            }
            CardsChannel.COMIC -> {
                val r = state.ranking
                if (r.kind != RankKind.HEAT || r.board != RankBoard.COMIC || r.items.isEmpty()) {
                    vm.loadRanking(board = RankBoard.COMIC, kind = RankKind.HEAT)
                }
            }
            CardsChannel.LATEST -> {
                if (state.newDrama.items.isEmpty() && !state.newDrama.loading) vm.loadNewSeries(reset = true)
            }
            CardsChannel.RECOMMEND -> {
                if (home.hero.isEmpty() && home.visibleShelves.isEmpty() && !home.loading) vm.loadHome()
            }
        }
    }

    val items: List<Series> = when (channel) {
        CardsChannel.RECOMMEND ->
            (home.hero + home.visibleShelves.flatMap { shelf -> shelf.entries.map { it.series } }).distinctBy { it.id }
        CardsChannel.HEAT, CardsChannel.COMIC -> state.ranking.items
        CardsChannel.LATEST -> state.newDrama.items
    }
    val loading = when (channel) {
        CardsChannel.RECOMMEND -> home.loading && items.isEmpty()
        CardsChannel.HEAT, CardsChannel.COMIC -> state.ranking.loading && items.isEmpty()
        CardsChannel.LATEST -> state.newDrama.loading && items.isEmpty()
    }
    val error = when (channel) {
        CardsChannel.RECOMMEND -> home.error.takeIf { items.isEmpty() }
        CardsChannel.HEAT, CardsChannel.COMIC -> state.ranking.error.takeIf { items.isEmpty() }
        CardsChannel.LATEST -> state.newDrama.error.takeIf { items.isEmpty() }
    }
    val loadMoreBusy = when (channel) {
        CardsChannel.HEAT, CardsChannel.COMIC -> state.ranking.loadingMore
        CardsChannel.LATEST -> state.newDrama.loadingMore
        else -> false
    }
    val hasMore = when (channel) {
        CardsChannel.HEAT, CardsChannel.COMIC -> state.ranking.hasMore
        CardsChannel.LATEST -> state.newDrama.hasMore
        else -> false
    }

    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, channel, hasMore, loadMoreBusy, items.size) {
        if (nearEnd && hasMore && !loadMoreBusy && items.isNotEmpty()) {
            when (channel) {
                CardsChannel.HEAT, CardsChannel.COMIC -> vm.loadMoreRanking()
                CardsChannel.LATEST -> vm.loadMoreNewSeries()
                else -> Unit
            }
        }
    }

    fun refreshCurrent() {
        when (channel) {
            CardsChannel.RECOMMEND -> vm.loadHome(refresh = true)
            CardsChannel.HEAT -> vm.loadRanking(board = RankBoard.TOTAL, kind = RankKind.HEAT)
            CardsChannel.COMIC -> vm.loadRanking(board = RankBoard.COMIC, kind = RankKind.HEAT)
            CardsChannel.LATEST -> vm.loadNewSeries(reset = true)
        }
    }

    val rankedItems = remember(items) { items.take(6) }
    val guessItems = remember(items) { if (items.size > 6) items.drop(6) else items }
    val guessRows = remember(guessItems) { guessItems.chunked(2) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        // 频道标签
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardsChannel.entries.forEach { item ->
                val selected = item == channel
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            channel = item
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        item.label,
                        fontSize = if (selected) 17.sp else 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) MobileColors.Ink else MobileColors.Muted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .width(if (selected) 20.dp else 0.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (selected) MobileColors.Accent else androidx.compose.ui.graphics.Color.Transparent),
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 继续看
            val resume = history.firstOrNull()
            if (resume != null) {
                item(key = "continue") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .mobileCard(18.dp)
                            .clickable { onResume(resume.series) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(MobileColors.SoftAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = MobileColors.Accent, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("继续看", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${resume.series.title} · 第 ${resume.episodeIndex + 1} 集",
                            color = MobileColors.Muted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (loading) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.6.dp, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("正在加载剧集…", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                        }
                    }
                }
            } else if (error != null) {
                item(key = "error") {
                    MobileError(error, onRetry = { refreshCurrent() })
                }
            } else {
                // 为你推荐
                if (rankedItems.isNotEmpty()) {
                    item(key = "rank_title") {
                        MobileSectionTitle(title = "为你推荐", modifier = Modifier.padding(horizontal = 2.dp))
                    }
                    item(key = "rank_card") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .mobileCard(20.dp)
                                .padding(vertical = 4.dp),
                        ) {
                            rankedItems.forEachIndexed { index, series ->
                                if (index > 0) {
                                    Box(
                                        Modifier
                                            .padding(horizontal = 16.dp)
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(MobileColors.Line.copy(alpha = 0.7f)),
                                    )
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onDetail(series) }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${index + 1}",
                                        color = if (index < 3) MobileColors.Accent else MobileColors.Muted,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(22.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        Modifier
                                            .width(42.dp)
                                            .height(56.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                    ) {
                                        MobileImage(series.cover, Modifier.fillMaxSize(), fallback = series.title)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        series.title,
                                        color = MobileColors.Ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val count = series.badgeEpisodeCount()
                                    if (count > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("$count 集", color = MobileColors.Muted, fontSize = 12.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                // 猜你想看
                if (guessItems.isNotEmpty()) {
                    item(key = "guess_title") {
                        MobileSectionTitle(
                            title = "猜你想看",
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
                        )
                    }
                    itemsIndexed(guessRows) { _, pair ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEach { series ->
                                MobilePosterCard(
                                    series = series,
                                    onClick = { onDetail(series) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (items.isNotEmpty() && hasMore) {
                    item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            if (loadMoreBusy) {
                                Text("正在加载更多…", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                            } else {
                                Text("上拉加载更多", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                            }
                        }
                    }
                } else if (items.isNotEmpty()) {
                    item(key = "end") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("— 已经到底了 —", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                        }
                    }
                }
            }
        }
    }
}
