// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.HeroSource
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import kotlinx.coroutines.launch

@Composable
fun MobileHomeScreen(
    state: AppState,
    vm: AppViewModel,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onSearch: () -> Unit,
    onOpenLibrary: (LibrarySection) -> Unit,
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var feed by rememberSaveable { mutableStateOf(HomeFeed.RECOMMEND) }
    val home = state.home
    val hero = home.hero
    val history = state.library.history.take(6)
    // 首页主视觉若已设为「接着看」，顶部大海轮播就是这批观影记录；下方「继续观看」
    // 再展示同一批剧会重复（TV 端同样用 !resumeShownAsHero 抑制该货架）。改设置会触发
    // settingsRevision 自增 + publishHome 重组，这里每次读取快照都是最新值。
    val heroIsResume = HeroSource.fromStored(vm.settingsSnapshot().heroSource) == HeroSource.RESUME

    // 进入某分区时按需拉取对应数据源（复用 ViewModel 已有加载链路）。
    LaunchedEffect(feed) {
        when (feed) {
            HomeFeed.HEAT -> {
                val r = state.ranking
                if (r.kind != RankKind.HEAT || r.board != RankBoard.TOTAL || r.items.isEmpty()) {
                    vm.loadRanking(board = RankBoard.TOTAL, kind = RankKind.HEAT)
                }
            }
            HomeFeed.COMIC -> {
                val r = state.ranking
                if (r.kind != RankKind.HEAT || r.board != RankBoard.COMIC || r.items.isEmpty()) {
                    vm.loadRanking(board = RankBoard.COMIC, kind = RankKind.HEAT)
                }
            }
            HomeFeed.LATEST -> {
                if (state.newDrama.items.isEmpty() && !state.newDrama.loading) vm.loadNewSeries(reset = true)
            }
            HomeFeed.RECOMMEND -> Unit
        }
    }

    val feedItems: List<Series> = when (feed) {
        HomeFeed.RECOMMEND -> home.visibleShelves.flatMap { it.entries }.map { it.series }.distinctBy { it.id }
        HomeFeed.HEAT, HomeFeed.COMIC -> state.ranking.items
        HomeFeed.LATEST -> state.newDrama.items
    }
    val feedLoading = when (feed) {
        HomeFeed.RECOMMEND -> home.loading && feedItems.isEmpty()
        HomeFeed.HEAT, HomeFeed.COMIC -> state.ranking.loading && feedItems.isEmpty()
        HomeFeed.LATEST -> state.newDrama.loading && feedItems.isEmpty()
    }
    val feedError = when (feed) {
        HomeFeed.RECOMMEND -> home.error.takeIf { feedItems.isEmpty() }
        HomeFeed.HEAT, HomeFeed.COMIC -> state.ranking.error.takeIf { feedItems.isEmpty() }
        HomeFeed.LATEST -> state.newDrama.error.takeIf { feedItems.isEmpty() }
    }
    val loadMoreBusy = when (feed) {
        HomeFeed.HEAT, HomeFeed.COMIC -> state.ranking.loadingMore
        HomeFeed.LATEST -> state.newDrama.loadingMore
        else -> false
    }
    val hasMore = when (feed) {
        HomeFeed.HEAT, HomeFeed.COMIC -> state.ranking.hasMore
        HomeFeed.LATEST -> state.newDrama.hasMore
        else -> false
    }
    val totalCount = if (feed == HomeFeed.RECOMMEND) 7 + feedItems.size else 8 + feedItems.size

    // 接近底部自动翻页
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, feed, hasMore, loadMoreBusy) {
        if (nearEnd && hasMore && !loadMoreBusy && feedItems.isNotEmpty()) {
            when (feed) {
                HomeFeed.HEAT, HomeFeed.COMIC -> vm.loadMoreRanking()
                HomeFeed.LATEST -> vm.loadMoreNewSeries()
                else -> Unit
            }
        }
    }

    fun refreshCurrent() {
        vm.toast("正在刷新…")
        when (feed) {
            HomeFeed.RECOMMEND -> vm.loadHome(refresh = true)
            HomeFeed.HEAT -> vm.loadRanking(board = RankBoard.TOTAL, kind = RankKind.HEAT)
            HomeFeed.COMIC -> vm.loadRanking(board = RankBoard.COMIC, kind = RankKind.HEAT)
            HomeFeed.LATEST -> vm.loadNewSeries(reset = true)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .windowInsetsPadding(WindowInsets.statusBars),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 120.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            HomeHeroCarousel(
                items = hero,
                loading = home.loading && hero.isEmpty(),
                onDetail = onDetail,
                onPlay = onResume,
            )
        }
        if (history.isNotEmpty() && !heroIsResume) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    MobileSectionTitle(
                        title = "继续观看",
                        actionText = "全部",
                        onAction = { onOpenLibrary(LibrarySection.HISTORY) },
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(history.size) { index ->
                            val item = history[index]
                            ContinueWatchingCard(
                                title = item.series.title,
                                cover = item.series.cover,
                                episodeIndex = item.episodeIndex,
                                episodeCount = item.episodeCount,
                                position = item.position,
                                duration = item.duration,
                                completed = item.completed,
                                onClick = { onResume(item.series) },
                            )
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            HomeFeedTabs(
                current = feed,
                onSelect = { selected ->
                    feed = selected
                    scope.launch { gridState.animateScrollToItem(0) }
                },
                onRefresh = { refreshCurrent() },
                refreshing = feedLoading,
            )
        }
        if (feedLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) { MobileLoading("正在加载剧集…") }
        } else if (feedError != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                MobileError(feedError, onRetry = { refreshCurrent() })
            }
        } else if (feedItems.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                MobileEmpty("暂时没有内容", "下拉或点击刷新再试一次", actionText = "刷新", onAction = { refreshCurrent() })
            }
        }
        itemsIndexed(feedItems, key = { _, s -> s.id }, span = { _, _ -> GridItemSpan(1) }) { _, series ->
            MobilePosterCard(
                series = series,
                onClick = { onDetail(series) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (feedItems.isNotEmpty() && hasMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (loadMoreBusy) {
                        MobileLoading("正在加载更多…")
                    } else {
                        Text("上拉加载更多", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                    }
                }
            }
        } else if (feedItems.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text("— 已经到底了 —", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                }
            }
        }
    }
}

@Composable
private fun HomeHeroCarousel(
    items: List<Series>,
    loading: Boolean,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
) {
    val height = 330.dp

    // 首次进入的一次性淡入上浮，只播放一次（不循环）
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val intro by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(620, easing = FastOutSlowInEasing),
        label = "hero-intro",
    )
    val introModifier = Modifier.graphicsLayer {
        alpha = intro
        translationY = (1f - intro) * 22f
    }

    if (items.isEmpty()) {
        Box(
            introModifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.linearGradient(listOf(MobileColors.Cream, MobileColors.CanvasDeep)),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (loading) "正在为你准备今日推荐…" else "暂无推荐内容",
                style = MaterialTheme.typography.bodyMedium,
                color = MobileColors.Muted,
            )
        }
        return
    }

    val pagerState = rememberPagerState(pageCount = { items.size })
    BoxWithConstraints(introModifier.fillMaxWidth().height(height)) {
        // 竖版海报卡片，像手里摊开的一叠扑克：主卡居中、左右各露一张。
        // 卡片宽度随屏宽浮动并封顶，两侧 padding = 半屏减半卡宽，保证主卡永远居中。
        val cardWidth = (maxWidth * 0.62f).coerceAtMost(226.dp)
        val cardHeight = 300.dp
        val sidePad = (maxWidth - cardWidth) / 2f
        HorizontalPager(
            state = pagerState,
            pageSize = PageSize.Fixed(cardWidth),
            contentPadding = PaddingValues(horizontal = sidePad),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val series = items[page]
            // 该页相对视口中心的连续偏移（负=左，0=主，正=右），offsetFraction 做到跟手连续
            val offset = (page - pagerState.currentPage).toFloat() - pagerState.currentPageOffsetFraction
            val absOffset = kotlin.math.abs(offset)
            // 左右邻牌向外翻开：左侧转 +、右侧转 −，主牌正立；越远越小越暗、略微下沉。
            val rotation = (-offset * 26f).coerceIn(-44f, 44f)
            val scale = 1f - (absOffset * 0.12f).coerceAtMost(0.24f)
            val pageAlpha = 1f - (absOffset * 0.30f).coerceAtMost(0.72f)
            val drop = (absOffset * 12f).coerceAtMost(24f)
            val textAlpha = (1f - absOffset * 1.6f).coerceIn(0f, 1f)
            // 主牌在最上层，避免邻牌压住主牌边缘
            Box(
                Modifier
                    .width(cardWidth)
                    .height(cardHeight)
                    .zIndex(-absOffset)
                    .graphicsLayer {
                        cameraDistance = 12f * density
                        rotationY = rotation
                        scaleX = scale
                        scaleY = scale
                        alpha = pageAlpha
                        translationY = drop
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onDetail(series) },
            ) {
                // 海报铺满整张牌，不留白、无背景框（卡片比例≈竖版海报，Crop 只做极少量收边）
                MobileImage(
                    series.cover,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    fallback = series.title,
                )
                // 底部渐变托住文案与按钮，上半部海报保持原样不压暗
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color(0x00000000),
                                0.48f to Color(0x1A000000),
                                0.74f to Color(0xB3000000),
                                1f to Color(0xF20B0806),
                            ),
                        ),
                )
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .graphicsLayer { alpha = textAlpha }
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                ) {
                    Text(
                        "今日推荐",
                        color = Color(0xFFF3D9C8),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x4D000000))
                            .border(0.5.dp, Color(0x40FFFFFF), RoundedCornerShape(8.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        series.title,
                        color = Color.White,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val count = series.badgeEpisodeCount()
                    val sub = buildString {
                        if (count > 0) append("全 $count 集")
                        val tags = series.tags.trim()
                        if (tags.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(tags.take(14))
                        }
                    }
                    if (sub.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(sub, color = Color(0xD9FFFFFF), fontSize = 11.5.sp, maxLines = 1)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(39.dp)
                            .shadow(8.dp, RoundedCornerShape(20.dp))
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(MobileColors.AccentBright, MobileColors.Accent),
                                ),
                            )
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(20.dp))
                            .clickable { onPlay(series) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("播放", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        // 页码指示条：置于卡片下方留白处，不遮挡海报
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x33000000))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.take(8).forEachIndexed { index, _ ->
                Box(
                    Modifier
                        .size(width = if (index == pagerState.currentPage) 12.dp else 5.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (index == pagerState.currentPage) Color.White else Color(0x88FFFFFF)),
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    title: String,
    cover: String,
    episodeIndex: Int,
    episodeCount: Int,
    position: Long,
    duration: Long,
    completed: Boolean,
    onClick: () -> Unit,
) {
    val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Row(
        Modifier
            .width(252.dp)
            .height(88.dp)
            .mobileCard(18.dp)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MobileImage(
            cover,
            Modifier
                .width(50.dp)
                .height(68.dp)
                .clip(RoundedCornerShape(10.dp)),
            fallback = title,
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MobileColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            val episode = (episodeIndex + 1).coerceAtLeast(1)
            val line = when {
                completed && (episodeCount <= 0 || episodeIndex >= episodeCount - 1) -> "已看完"
                position > 0 -> "看到第 $episode 集 · ${com.hongguotv.core.ProgressText.clock(position)}"
                else -> "看到第 $episode 集"
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 1)
            Spacer(Modifier.height(8.dp))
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
    }
}

@Composable
private fun HomeFeedTabs(
    current: HomeFeed,
    onSelect: (HomeFeed) -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeFeed.entries.forEach { tab ->
            val selected = tab == current
            Column(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    tab.label,
                    fontSize = 15.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MobileColors.Accent else MobileColors.Muted,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .width(18.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (selected) MobileColors.Accent else Color.Transparent),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        val spin by rememberInfiniteTransition(label = "home-refresh-spin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
            label = "home-refresh-rotation",
        )
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(enabled = !refreshing, onClick = onRefresh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Refresh,
                "刷新",
                tint = if (refreshing) MobileColors.Accent else MobileColors.Muted,
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer { rotationZ = if (refreshing) spin else 0f },
            )
        }
    }
}
