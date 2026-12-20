// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.core.UpcomingItem
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.components.genreLabel
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

// ─────────────────────────────────────────────────────────────────────────────
// 剧场四入口下的三个独立页面：筛选 / 新剧 / 预约。
// 数据全部复用 AppViewModel 现成接口；这里只负责手机端触控形态与截图对齐的版式。
// ─────────────────────────────────────────────────────────────────────────────

/** 统一页头：返回箭头 + 居中标题（可选副标题）+ 右侧操作位。 */
@Composable
private fun DiscoverPageHeader(
    title: String,
    subtitle: String = "",
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MobileColors.Canvas)
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.ArrowBackIosNew, "返回", tint = MobileColors.Ink, modifier = Modifier.size(19.dp))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, color = MobileColors.Muted, fontSize = 10.5.sp, maxLines = 1)
                }
            }
            Box(Modifier.width(40.dp), contentAlignment = Alignment.CenterEnd) { actions() }
        }
    }
}

/** 段落式 tab：截图里「新剧推荐 | 上新日历」「新剧预约 | 我的预约」的淡入淡出切换。 */
@Composable
private fun DiscoverTextTabTrack(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Text(
                label,
                color = if (active) MobileColors.Ink else MobileColors.Subtle,
                fontSize = if (active) 17.sp else 15.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { if (!active) onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (index != labels.lastIndex) {
                Text("|", color = MobileColors.Line, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 2.dp))
            }
        }
    }
}

/** 胶囊筛选 chip（选中=强调色实心，未选=浅底描边）。 */
@Composable
private fun DiscoverFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) MobileColors.Accent else MobileColors.Cream)
            .border(1.dp, if (selected) Color.Transparent else MobileColors.Line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (selected) Color.White else MobileColors.InkSoft,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

// ─────────────────────────────────────────────── 筛选页（截图2） ──────────

@Composable
fun MobileTheaterFilterScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
) {
    // 筛选页用独立状态：进页面直接走 landpage 筛选接口拿 groups + 结果，
    // 与剧场首页 theater 完全解耦——从任意 tab 进来都只影响本页，返回后首页 tab 不变。
    val panel = state.filterPanel
    var draft by remember(panel.selection) { mutableStateOf(panel.selection) }
    var expanded by remember { mutableStateOf(false) }
    val groups = if (expanded) panel.groups else panel.groups.take(4)
    val gridState = rememberLazyGridState()
    LaunchedEffect(Unit) { vm.loadFilterPanel() }
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, panel.hasMore, panel.loadingMore, panel.loading, panel.items.size) {
        if (nearEnd && panel.hasMore && !panel.loadingMore && !panel.loading && panel.items.isNotEmpty()) {
            vm.loadMoreFilterPanel()
        }
    }

    Column(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        DiscoverPageHeader(title = "筛选", onBack = onBack)
        // 筛选条件区和海报共用同一个滚动容器：向上滚动时筛选区一起滚出屏幕，
        // 海报顶上来占满，不单独固定占位挤压海报（对齐官方「向上滚动不妨碍海报」的效果）。
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize().weight(1f),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 90.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 筛选条件区（作为网格头部，随海报一起滚动）
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (panel.loading && panel.groups.isEmpty()) {
                        Text("正在加载筛选条件…", color = MobileColors.Muted, fontSize = 12.5.sp, modifier = Modifier.padding(vertical = 16.dp))
                    } else if (panel.groups.isEmpty()) {
                        Text("当前内容暂无筛选条件", color = MobileColors.Muted, fontSize = 12.5.sp, modifier = Modifier.padding(vertical = 16.dp))
                    } else {
                        groups.forEach { group ->
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DiscoverFilterChip(
                                    group.label,
                                    selected = draft[group.type].isNullOrBlank(),
                                    onClick = { draft = draft - group.type },
                                )
                                group.options.filter { it.id.isNotBlank() }.forEach { opt ->
                                    DiscoverFilterChip(
                                        opt.label,
                                        selected = draft[group.type] == opt.id,
                                        onClick = { draft = draft + (group.type to opt.id) },
                                    )
                                }
                            }
                        }
                        if (panel.groups.size > 4) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { expanded = !expanded }
                                    .padding(vertical = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (expanded) "收起 ↑" else "展开 ↓",
                                    color = MobileColors.AccentText,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp).background(MobileColors.Line))
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("筛选结果", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "共 ${panel.items.size} 部",
                        color = MobileColors.Muted,
                        fontSize = 11.5.sp,
                    )
                }
            }
            if (panel.loading && panel.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { MobileLoading("正在筛选…") }
            } else if (panel.error != null && panel.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    MobileError(panel.error, onRetry = { vm.applyFilterPanelFilters(panel.selection) })
                }
            } else if (panel.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { MobileEmpty("没有符合条件的剧目", "试试减少筛选条件") }
            }
            itemsIndexed(panel.items, key = { _, s -> s.id }) { _, series ->
                MobileTheaterPosterCard(
                    series = series,
                    onClick = { onDetail(series) },
                    modifier = Modifier.fillMaxWidth(),
                    rank = series.rank,
                )
            }
        }
        // 底部操作条：两个各自带边框的独立胶囊（重置=未选浅底描边，查看结果=选中强调色实心）。
        // 不要外层长方形框和中间竖线，胶囊彼此分开。逻辑不变：重置清空并应用，查看结果应用草稿。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DiscoverPillButton(
                label = "重置",
                selected = false,
                modifier = Modifier.weight(1f),
                onClick = {
                    draft = emptyMap()
                    vm.applyFilterPanelFilters(emptyMap())
                },
            )
            DiscoverPillButton(
                label = if (draft.isEmpty()) "查看结果" else "查看结果 · ${draft.count { it.value.isNotBlank() }}",
                selected = true,
                modifier = Modifier.weight(1.4f),
                onClick = { vm.applyFilterPanelFilters(draft) },
            )
        }
    }
}

@Composable
private fun DiscoverPillButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) MobileColors.Accent else MobileColors.Cream)
            .border(1.dp, if (selected) Color.Transparent else MobileColors.Line, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) Color.White else MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ─────────────────────────────────────────────── 新剧页（截图3） ──────────

@Composable
fun MobileNewDramaScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
    onOpenAccount: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) } // 0=新剧推荐 1=上新日历
    val newDrama = state.newDrama
    val calendar = state.calendar

    LaunchedEffect(tab) {
        when (tab) {
            0 -> vm.ensureNewDramaTabLoaded(0)
            1 -> vm.ensureNewDramaTabLoaded(1)
        }
    }

    Column(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        DiscoverPageHeader(title = "新剧", onBack = onBack)
        DiscoverTextTabTrack(listOf("新剧推荐", "上新日历"), selected = tab, onSelect = { tab = it })
        Spacer(Modifier.height(4.dp))

        if (tab == 0) {
            // 性别筛选
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("全部性别", "男生", "女生").forEachIndexed { index, label ->
                    DiscoverFilterChip(label, selected = newDrama.genderIndex == index) {
                        vm.setNewSeriesGender(index)
                    }
                }
            }
            val gridState = rememberLazyGridState()
            val nearEnd by remember {
                derivedStateOf {
                    val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    last >= gridState.layoutInfo.totalItemsCount - 5
                }
            }
            LaunchedEffect(nearEnd, newDrama.hasMore, newDrama.loadingMore, newDrama.loading, newDrama.items.size) {
                if (nearEnd && newDrama.hasMore && !newDrama.loadingMore && !newDrama.loading && newDrama.items.isNotEmpty()) {
                    vm.loadMoreNewSeries()
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 90.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (newDrama.loading && newDrama.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileLoading("正在整理新剧…") }
                } else if (newDrama.error != null && newDrama.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileError(newDrama.error, onRetry = { vm.loadNewSeries(reset = true) }) }
                } else if (newDrama.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileEmpty("暂无新剧推荐", "过几天再来看看") }
                }
                itemsIndexed(newDrama.items, key = { _, s -> s.id }) { _, series ->
                    MobileTheaterPosterCard(
                        series = series,
                        onClick = { onDetail(series) },
                        modifier = Modifier.fillMaxWidth(),
                        // 不再伪造「新剧」运营角标：右上角只显示脚本真实下发的 badgeInfo，
                        // 没有就不显示（剧场/新剧等所有海报统一口径）。
                    )
                }
                if (newDrama.items.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            when {
                                newDrama.loadingMore -> CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                newDrama.hasMore -> Text("上拉加载更多", color = MobileColors.Subtle, fontSize = 11.5.sp)
                                else -> Text("— 已经到底了 —", color = MobileColors.Subtle, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }
        } else {
            // 上新日历：复用独立日历页的完整内容（可左右滑动的日期轨 + 首推大卡 + 三列海报 + 预约）。
            // 这样「新剧推荐/上新日历」tab 与新剧日历页样式、交互完全一致，日期可手动左右切换。
            CalendarTabContent(
                state = state,
                vm = vm,
                isToday = calendar.selectedDate == todayCalendarStamp(),
                onDetail = onDetail,
                onPlay = onPlay,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ─────────────────────────────────────────────── 预约页（截图4） ──────────

@Composable
fun MobileReserveScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
    onOpenAccount: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) } // 0=新剧预约 1=我的预约
    val upcoming = state.upcoming
    val signedIn = state.account.signedIn
    val useLocalData = state.account.syncEnabled
    // 与「我的」页 / TV 端同口径：同步开→读本机库（云端预约由 runSync 拉回），
    // 同步关→读云端缓存。此前固定读缓存，开启同步后缓存被清空，导致「我的预约」永远空白。
    val myReservations = if (useLocalData) state.library.reservations else state.account.cloudCacheReservations
    val reservedIds = remember(state.library.reservations, state.account.cloudCacheReservations) {
        (state.library.reservations + state.account.cloudCacheReservations).map { it.series.id }.toSet()
    }

    LaunchedEffect(Unit) {
        vm.loadUpcomingPanel()
        vm.loadUpcoming()
    }
    LaunchedEffect(tab, signedIn, useLocalData) {
        if (tab == 1 && signedIn && myReservations.isEmpty()) vm.loadCloudReservations()
    }

    Column(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        DiscoverPageHeader(title = "预约", onBack = onBack)
        DiscoverTextTabTrack(listOf("新剧预约", "我的预约"), selected = tab, onSelect = { tab = it })
        Spacer(Modifier.height(4.dp))

        if (tab == 0) {
            val gridState = rememberLazyGridState()
            val nearEnd by remember {
                derivedStateOf {
                    val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    last >= gridState.layoutInfo.totalItemsCount - 4
                }
            }
            LaunchedEffect(nearEnd, upcoming.hasMore, upcoming.loadingMore, upcoming.loading, upcoming.items.size) {
                if (nearEnd && upcoming.hasMore && !upcoming.loadingMore && !upcoming.loading && upcoming.items.isNotEmpty()) {
                    vm.loadMoreUpcoming()
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 90.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 筛选条件区作为网格头部，随预约列表一起滚动（与筛选页一致）。
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        upcoming.rows.forEach { row ->
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DiscoverFilterChip(
                                    row.label,
                                    selected = upcoming.selected[row.key].isNullOrBlank(),
                                    onClick = { vm.selectUpcoming(row.key, "") },
                                )
                                row.options.forEach { opt ->
                                    DiscoverFilterChip(
                                        opt.label,
                                        selected = upcoming.selected[row.key] == opt.id,
                                        onClick = { vm.selectUpcoming(row.key, opt.id) },
                                    )
                                }
                            }
                        }
                    }
                }
                if (upcoming.loading && upcoming.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileLoading("正在读取预约榜…") }
                } else if (upcoming.error != null && upcoming.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileError(upcoming.error, onRetry = { vm.loadUpcoming(reset = true) }) }
                } else if (upcoming.items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileEmpty("暂无即将上线的新剧", "过几天再来看看") }
                }
                itemsIndexed(upcoming.items, key = { _, it -> it.show.series.id }) { _, item ->
                    ReserveCard(
                        item = item,
                        reserved = item.show.subscribed || item.show.series.id in reservedIds,
                        canReserve = item.show.reservationId.isNotBlank(),
                        onOpen = { onDetail(item.show.series) },
                        onToggleReserve = {
                            if (!signedIn) {
                                onOpenAccount()
                            } else if (item.show.reservationId.isNotBlank() || item.show.subscribed ||
                                item.show.series.id in reservedIds
                            ) {
                                vm.toggleReserveWithId(item.show.series, item.show.reservationId)
                            }
                        },
                    )
                }
                if (upcoming.items.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            when {
                                upcoming.loadingMore -> CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                upcoming.hasMore -> Text("上拉加载更多", color = MobileColors.Subtle, fontSize = 11.5.sp)
                                else -> Text("— 已经到底了 —", color = MobileColors.Subtle, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }
        } else {
            // 我的预约：按云同步口径取本机库或云端缓存
            val reservations = myReservations
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 90.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("我的预约", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                if (!signedIn) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("登录后可查看我的预约", color = MobileColors.Muted, fontSize = 13.sp)
                                DiscoverPillButton("去登录", selected = true, modifier = Modifier.width(120.dp), onClick = onOpenAccount)
                            }
                        }
                    }
                } else if (reservations.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { MobileEmpty("还没有预约", "去「新剧预约」看看吧") }
                }
                itemsIndexed(reservations, key = { _, r -> r.series.id }) { _, r ->
                    // 左上角统一状态牌：已上线「已上线」/ 未上线「已预约」，与「我的」页预约分区一致；
                    // 不再叠「取消预约」胶囊，取消统一进详情页或用「我的」页管理模式。
                    BoxWithConstraints {
                        // 状态牌按海报卡实测宽度自适应，与卡内自有角标同一口径。
                        val spec = badgeSpecFor(maxWidth)
                        MobileTheaterPosterCard(
                            series = r.series,
                            onClick = { onDetail(r.series) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ReservationStateTag(
                            r.online,
                            Modifier.align(Alignment.TopStart).padding(spec.inset),
                            spec = spec,
                        )
                    }
                }
            }
        }
    }
}

/** 截图4的双列预约大卡：海报铺满整卡，预告文案/预约人数/立即预约全部叠在海报上。 */
@Composable
private fun ReserveCard(
    item: UpcomingItem,
    reserved: Boolean,
    canReserve: Boolean,
    onOpen: () -> Unit,
    onToggleReserve: () -> Unit,
) {
    val show = item.show
    Box(
        Modifier
            .fillMaxWidth()
            .height(218.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Card)
            .clickable(onClick = onOpen),
    ) {
        // 海报铺满整卡（不再只占上半截）。
        MobileImage(
            show.series.cover,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            fallback = show.series.title,
        )
        // 底部渐变遮罩：从上到下逐渐加深，保证叠在海报上的白字清晰可读。
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0x33000000), Color(0xD9000000)),
                    )
                ),
        )
        // 中部播放标记（表达「预告」可播放），弱化不抢字。
        Box(
            Modifier
                .align(Alignment.Center)
                .size(38.dp)
                .clip(CircleShape)
                .background(Color(0x55000000)),
            contentAlignment = Alignment.Center,
        ) {
            Text("▶", color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp)
        }
        if (reserved) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(MobileColors.Accent)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text("已预约", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
        }
        // 信息区覆盖在海报底部。
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val preview = item.subInfo.ifBlank { show.note }.ifBlank { "预告" }
            Text(
                "预告 $preview",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${item.anticipation.ifBlank { "期待" }} · ${item.category.ifBlank { show.series.genreLabel() }}",
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val release = item.expectedRelease.ifBlank { item.subInfo }
            if (release.isNotBlank()) {
                Text(
                    "预计 $release 上线",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
            // 三态：未预约「预约」/ 已预约显示角标并给「取消预约」/ 无凭证「敬请期待」。
            val reserveLabel = when {
                reserved -> "取消预约"
                !canReserve -> "敬请期待"
                else -> "预约"
            }
            // 可预约用实心主色；已预约用描边高亮（表示可取消）；无凭证置灰不可点。
            val actionable = canReserve || reserved
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            reserved -> MobileColors.SoftAccent
                            actionable -> MobileColors.Accent
                            else -> Color(0x66000000)
                        },
                    )
                    .border(
                        1.dp,
                        when {
                            reserved -> MobileColors.AccentBorder
                            actionable -> Color.Transparent
                            else -> Color.White.copy(alpha = 0.35f)
                        },
                        RoundedCornerShape(10.dp),
                    )
                    .clickable(enabled = actionable, onClick = onToggleReserve)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    reserveLabel,
                    color = when {
                        reserved -> MobileColors.AccentText
                        actionable -> Color.White
                        else -> Color.White.copy(alpha = 0.85f)
                    },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
