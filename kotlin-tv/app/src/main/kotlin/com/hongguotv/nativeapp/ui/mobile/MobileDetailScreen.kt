// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Creator
import com.hongguotv.core.Review
import com.hongguotv.core.SeasonEntry
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.components.heatLabel
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.CreatorState
import com.hongguotv.nativeapp.ui.data.ReviewState
import kotlinx.coroutines.launch

@Composable
fun MobileDetailScreen(
    state: AppState,
    vm: AppViewModel,
    seed: Series,
    onBack: () -> Unit,
    onPlay: (series: Series, episodes: List<String>, index: Int, positionMs: Long) -> Unit,
    onOpenSeries: (Series) -> Unit,
) {
    val detailState = state.detail
    val detail = detailState.detail?.takeIf { it.series.id == seed.id || detailState.series?.id == seed.id }
    val series = detailState.series?.takeIf { it.id == seed.id } ?: seed
    var synopsisExpanded by remember(seed.id) { mutableStateOf(false) }

    // 出品方 / 剧评弹层（数据由 openDetail 并发加载，见 AppViewModel.loadDetailSocial）。
    var socialSheet by remember(seed.id) { mutableIntStateOf(0) } // 0 关闭 / 1 出品方 / 2 剧评
    // 缓存范围面板：0 关闭，弹出后选择 M 集-N 集 / M+X / 全部。
    var showCacheRange by remember(seed.id) { mutableStateOf(false) }

    BackHandler(enabled = socialSheet != 0 || showCacheRange) {
        if (showCacheRange) showCacheRange = false
        else socialSheet = 0
    }

    LaunchedEffect(seed.id) {
        if (detailState.series?.id != seed.id) vm.openDetail(seed)
        vm.refreshDetailResume()
    }

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 72.dp),
        ) {
            // ── 顶部沉浸海报区 ────────────────────────────────────────────
            item {
                Box(Modifier.fillMaxWidth().height(388.dp)) {
                    MobileImage(series.cover, Modifier.fillMaxSize(), fallback = series.title)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color(0x99000000),
                                    0.36f to Color(0x33000000),
                                    0.72f to MobileColors.Canvas.copy(alpha = 0.8f),
                                    1f to MobileColors.Canvas,
                                ),
                            ),
                    )
                    MobileCircleButton(
                        icon = Icons.Rounded.ArrowBackIosNew,
                        onClick = onBack,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(start = 12.dp, top = 6.dp),
                    )
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            MobileImage(
                                series.cover,
                                Modifier
                                    .width(102.dp)
                                    .height(142.dp)
                                    .shadow(8.dp, RoundedCornerShape(16.dp))
                                    .clip(RoundedCornerShape(16.dp))
                                    .border(2.dp, Color.White, RoundedCornerShape(16.dp)),
                                fallback = series.title,
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
                                Text(
                                    series.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MobileColors.Ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(7.dp))
                                val count = detail?.episodes?.size?.takeIf { it > 0 } ?: series.badgeEpisodeCount()
                                val rating = detail?.social?.rating ?: 0.0
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (count > 0) MetaTag("全 $count 集")
                                    // 热度前的标签：下方已单独展示题材，这里不再重复题材。
                                    // 改为「评分 / 官方运营标签」二选一：优先评分，其次接口下发的运营角标，
                                    // 两者都没有就留空，有也只显示一个。
                                    val officialTag = series.badgeInfo.takeIf { it.isUsable }?.text?.takeIf { it.isNotBlank() }
                                    val leadingTag = when {
                                        rating > 0.0 -> "评分 ${"%.1f".format(rating)}"
                                        officialTag != null -> officialTag
                                        else -> null
                                    }
                                    if (leadingTag != null) MetaTag(leadingTag, accent = true)
                                    val heat = series.heatLabel()
                                    if (heat.isNotBlank()) MetaTag(heat, accent = true)
                                }
                                val tags = listOfNotNull(
                                    series.tags.trim().takeIf { it.isNotBlank() }?.take(22),
                                )
                                if (tags.isNotEmpty()) {
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        tags.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MobileColors.Muted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── 操作按钮 + 简介 ──────────────────────────────────────────
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    val episodes = detail?.episodes.orEmpty()
                    val isTrailer = episodes.size == 1 && episodes[0] == series.id
                    val playLabel = when {
                        detailState.resumeCompleted && detailState.resumeIndex >= episodes.lastIndex -> "从头观看"
                        detailState.resumePosition > 0 -> "继续第 ${detailState.resumeIndex + 1} 集"
                        detailState.resumeIndex > 0 -> "继续第 ${detailState.resumeIndex + 1} 集"
                        else -> "立即播放"
                    }
                    // 主播放按钮独占整行：文字再长（继续第 N 集）也不会被右侧按钮挤到显示不全。
                    MobilePrimaryButton(
                        text = if (isTrailer) "暂无正片" else playLabel,
                        onClick = {
                            if (!isTrailer && episodes.isNotEmpty()) {
                                val index = detailState.resumeIndex.coerceIn(0, episodes.lastIndex)
                                val pos = if (detailState.resumeCompleted && index >= episodes.lastIndex) 0L else detailState.resumePosition
                                onPlay(series, episodes, index, pos)
                            }
                        },
                        enabled = !isTrailer && episodes.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    // 功能按钮均分一行：收藏 / 预约 / 缓存 / 出品方 / 剧评。
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        ActionToggle(
                            icon = if (detailState.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            label = if (detailState.favorite) "已收藏" else "收藏",
                            active = detailState.favorite,
                            onClick = { vm.toggleFavorite(series) },
                        )
                        if (detailState.reserveId.isNotBlank() || detailState.reserved) {
                            ActionToggle(
                                icon = Icons.Rounded.NotificationsActive,
                                // 三态文案：未预约「预约」→ 已预约后显示状态「已预约」且按钮可「取消预约」。
                                label = if (detailState.reserved) "取消预约" else "预约",
                                active = detailState.reserved,
                                onClick = { vm.toggleDetailReserve() },
                            )
                        }
                        ActionToggle(
                            icon = Icons.Rounded.Download,
                            label = "缓存",
                            active = false,
                            onClick = { showCacheRange = true },
                        )
                        if (state.creator.creator != null || state.creator.loading) {
                            ActionToggle(
                                icon = Icons.Rounded.Person,
                                label = "出品方",
                                active = false,
                                onClick = { socialSheet = 1 },
                            )
                        }
                        ActionToggle(
                            icon = Icons.Rounded.StarBorder,
                            label = "剧评",
                            active = false,
                            onClick = { socialSheet = 2 },
                        )
                    }
                    val synopsis = series.description.trim().ifBlank { detail?.series?.description?.trim().orEmpty() }
                    if (synopsis.isNotBlank()) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            synopsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MobileColors.InkSoft,
                            maxLines = if (synopsisExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (synopsisExpanded) "收起" else "展开全部",
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Accent,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { synopsisExpanded = !synopsisExpanded }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                        )
                    }
                }
            }

            // ── 加载 / 错误 ───────────────────────────────────────────────
            if (detail == null && detailState.loading) {
                item { MobileLoading("正在获取剧集详情…") }
            } else if (detail == null && detailState.error != null) {
                item { MobileError(detailState.error, onRetry = { vm.openDetail(seed) }) }
            }

            // ── 选集 ─────────────────────────────────────────────────────
            val rawEpisodes = detail?.episodes.orEmpty()
            val episodes = rawEpisodes.filter { !(rawEpisodes.size == 1 && rawEpisodes[0] == series.id) }
            if (episodes.isNotEmpty()) {
                item {
                    // 每 30 集一页，横向分页滚动；上方 m-n 胶囊与它双向联动：
                    // 点胶囊滚到对应页，滑动选集页时胶囊高亮并自动滚到可见。
                    val pageCount = (episodes.size + 29) / 30
                    // 换剧时重建分页状态，避免沿用上一部剧的页码导致越界/错位。
                    val pagerState = key(seed.id) { rememberPagerState(pageCount = { pageCount }) }
                    val rangeListState = rememberLazyListState()
                    val selectScope = rememberCoroutineScope()

                    // 选集页滑动停稳后，把上方 m-n 胶囊条滚到对应位置并高亮。
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.settledPage }.collect { page ->
                            runCatching { rangeListState.animateScrollToItem(page) }
                        }
                    }

                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        MobileSectionTitle(title = "选集", actionText = "共 ${episodes.size} 集", onAction = null)
                        if (pageCount > 1) {
                            Spacer(Modifier.height(10.dp))
                            LazyRow(
                                state = rangeListState,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(pageCount) { index ->
                                    val start = index * 30
                                    val rangeEnd = minOf(episodes.size, start + 30)
                                    val selected = index == pagerState.currentPage
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(if (selected) MobileColors.Ink else MobileColors.Cream)
                                            .clickable {
                                                selectScope.launch { pagerState.animateScrollToPage(index) }
                                            }
                                            .padding(horizontal = 13.dp, vertical = 7.dp),
                                    ) {
                                        Text(
                                            "${start + 1}-$rangeEnd",
                                            fontSize = 12.5.sp,
                                            color = if (selected) MobileColors.Card else MobileColors.InkSoft,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        // 「上次观看」只在真实有进度时才标：全新剧 resumeIndex 默认 0，
                        // 若不看这一层判据就会把第 1 集误标成上次观看。
                        val hasResume = detailState.resumePosition > 0L ||
                            detailState.resumeIndex > 0 ||
                            detailState.resumeCompleted ||
                            detailState.episodeProgress.isNotEmpty()
                        // 横向分页容器：每页 30 集，5 列排布，左右滑动切换分段。
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxWidth(),
                        ) { page ->
                            val from = page * 30
                            val to = minOf(episodes.size, from + 30)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                (from until to).toList().chunked(5).forEach { rowItems ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        rowItems.forEach { index ->
                                            EpisodeCell(
                                                index = index,
                                                current = hasResume && index == detailState.resumeIndex,
                                                progress = detailState.episodeProgress[index] ?: 0f,
                                                onClick = {
                                                    val pos = if (index == detailState.resumeIndex) detailState.resumePosition else 0L
                                                    onPlay(series, episodes, index, pos)
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(5 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 其他季 ───────────────────────────────────────────────────
            val seasons = detailState.seasons
            if (seasons.size > 1) {
                item {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        MobileSectionTitle(
                            title = "其他季",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(seasons, key = { it.series.id }) { entry ->
                                val current = entry.series.id == series.id
                                SeasonPill(
                                    entry = entry,
                                    current = current,
                                    onClick = {
                                        when {
                                            current -> Unit
                                            entry.reservable -> vm.toggleSeasonReserve(entry)
                                            entry.upcoming -> vm.toast("《${entry.label}》尚未上线")
                                            else -> onOpenSeries(entry.series)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // ── 演员 ─────────────────────────────────────────────────────
            val actors = detail?.actors.orEmpty()
            if (actors.isNotEmpty()) {
                item {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        MobileSectionTitle(
                            title = "演员",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(actors, key = { it.id.ifBlank { it.name } }) { actor ->
                                Column(
                                    Modifier
                                        .width(68.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { vm.openActor(actor) }
                                        .padding(vertical = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    MobileImage(
                                        actor.avatar,
                                        Modifier.size(56.dp).clip(CircleShape).background(MobileColors.Cream),
                                        fallback = actor.name,
                                    )
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        actor.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MobileColors.Ink,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (actor.role.isNotBlank()) {
                                        Text(
                                            "饰 ${actor.role}",
                                            fontSize = 10.5.sp,
                                            color = MobileColors.Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 相关作品 ──────────────────────────────────────────────────
            val related = detail?.related.orEmpty()
                .filter { it.id != series.id }
                .distinctBy { it.id }
            if (related.isNotEmpty()) {
                item {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        MobileSectionTitle(
                            title = "相关作品",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(related, key = { it.id }) { item ->
                                MobilePosterCard(
                                    series = item,
                                    onClick = { onOpenSeries(item) },
                                    modifier = Modifier.width(118.dp),
                                    titleLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 底部弹层：缓存范围 / 剧评 / 出品方 ──────────────────────────
        MobileCacheRangeSheet(
            visible = showCacheRange,
            episodeCount = detail?.episodes?.size ?: series.badgeEpisodeCount(),
            currentEpisode = detailState.resumeIndex + 1,
            onDismiss = { showCacheRange = false },
            onConfirm = { from, to ->
                showCacheRange = false
                vm.cacheSeriesRange(series, from, to, knownEpisodes = detail?.episodes.orEmpty())
            },
        )
        if (socialSheet == 2) {
            MobileReviewSheet(
                state = state.reviews,
                onDismiss = { socialSheet = 0 },
                onLoadMore = { vm.loadMoreReviews() },
            )
        }
        if (socialSheet == 1) {
            MobileCreatorSheet(
                state = state.creator,
                onDismiss = { socialSheet = 0 },
                onFollow = { vm.toggleCreatorFollow() },
                onOpenSeries = { picked ->
                    socialSheet = 0
                    onOpenSeries(picked)
                },
                onLoadMoreWorks = { vm.loadMoreCreatorWorks() },
            )
        }
    }
}

@Composable
private fun SeasonPill(
    entry: SeasonEntry,
    current: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val text = when {
        current -> "${entry.label} · 当前"
        entry.reservable -> if (entry.subscribed) "${entry.label} · 取消预约" else "${entry.label} · 立即预约"
        entry.upcoming -> "${entry.label} · 待上线"
        else -> entry.label
    }
    val background = when {
        current -> MobileColors.Accent
        entry.upcoming -> MobileColors.SoftAccent
        else -> MobileColors.Cream
    }
    val border = when {
        current -> Color.Transparent
        entry.upcoming -> MobileColors.AccentBorder
        else -> MobileColors.Line
    }
    val foreground = when {
        current -> Color.White
        entry.upcoming -> MobileColors.AccentText
        else -> MobileColors.InkSoft
    }
    Row(
        Modifier
            .clip(shape)
            .background(background)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (current) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
        }
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = if (current || entry.reservable || entry.upcoming) FontWeight.SemiBold else FontWeight.Medium,
            color = foreground,
            maxLines = 1,
        )
    }
}

@Composable
private fun MetaTag(text: String, accent: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) MobileColors.SoftAccent else MobileColors.Cream)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            fontSize = 11.sp,
            color = if (accent) MobileColors.AccentText else MobileColors.InkSoft,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActionToggle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val dark = LocalMobilePalette.current.isDark
    Column(
        Modifier
            .width(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (active) MobileColors.SoftAccent else MobileColors.Card)
                .border(1.dp, if (active) (if (dark) MobileColors.Accent else MobileColors.AccentBorder) else MobileColors.Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = if (active) MobileColors.Accent else MobileColors.InkSoft, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = if (active) MobileColors.AccentText else MobileColors.Muted)
    }
}

@Composable
private fun EpisodeCell(
    index: Int,
    current: Boolean,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = LocalMobilePalette.current.isDark
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    current -> if (dark) MobileColors.Accent.copy(alpha = 0.24f) else MobileColors.SoftAccent
                    progress > 0f -> MobileColors.CanvasDeep
                    else -> MobileColors.Cream
                },
            )
            .border(
                if (current) 1.5.dp else 1.dp,
                if (current) (if (dark) MobileColors.AccentBright else MobileColors.AccentBorder) else Color.Transparent,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                (index + 1).toString().padStart(2, '0'),
                fontSize = 14.sp,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                color = if (current) MobileColors.AccentText else MobileColors.InkSoft,
            )
            if (current) {
                Text("上次观看", fontSize = 8.5.sp, color = if (dark) MobileColors.AccentText else MobileColors.Accent, maxLines = 1)
            }
        }
        if (progress > 0f && !current) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(MobileColors.Cream),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(2.5.dp)
                        .background(MobileColors.Accent),
                )
            }
        }
    }
}
