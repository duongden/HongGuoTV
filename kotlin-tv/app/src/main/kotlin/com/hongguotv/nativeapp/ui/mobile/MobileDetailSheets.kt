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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Creator
import com.hongguotv.core.Review
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.data.CreatorState
import com.hongguotv.nativeapp.ui.data.ReviewState

/**
 * 详情页「缓存」范围面板：
 * - M 集-N 集：M（默认当前集）、N 均可手动输入；
 * - M+X 集：从 M 起再缓存 X 集（即 M ~ M+X）；
 * - 全部：缓存整部。
 * 确认回调的集号均为 1 基、含端点。
 */
@Composable
internal fun MobileCacheRangeSheet(
    visible: Boolean,
    episodeCount: Int,
    currentEpisode: Int,
    onDismiss: () -> Unit,
    onConfirm: (from: Int, to: Int) -> Unit,
) {
    if (!visible) return
    BackHandler { onDismiss() }
    val total = episodeCount.coerceAtLeast(0)
    val current = currentEpisode.coerceIn(1, total.coerceAtLeast(1))

    var mode by remember(visible) { mutableIntStateOf(0) } // 0=M-N 1=M+X 2=全部
    var mText by remember(visible) { mutableStateOf(current.toString()) }
    var nText by remember(visible) { mutableStateOf(total.toString()) }
    var xText by remember(visible) { mutableStateOf("5") }

    val m = mText.toIntOrNull()
    val n = nText.toIntOrNull()
    val x = xText.toIntOrNull()

    val preview: Pair<Int, Int>? = when (mode) {
        0 -> if (m != null && n != null && m >= 1 && n >= m && n <= total) m to n else null
        1 -> if (m != null && x != null && m >= 1 && x >= 1 && m + x <= total) m to (m + x) else null
        else -> 1 to total
    }
    val valid = preview != null && total > 0

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x9A000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(MobileColors.Line))
            }
            Spacer(Modifier.height(10.dp))
            Text("缓存剧集", color = MobileColors.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("共 $total 集 · 当前第 $current 集", color = MobileColors.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))

            val modes = listOf("M 集-N 集", "M+X 集", "全部")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                modes.forEachIndexed { index, label ->
                    val selected = mode == index
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MobileColors.Accent else MobileColors.Cream)
                            .border(1.dp, if (selected) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(10.dp))
                            .clickable { mode = index }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) Color.White else MobileColors.InkSoft)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            when (mode) {
                0 -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RangeInput("起始集 M", mText, Modifier.weight(1f)) { mText = it.filter(Char::isDigit) }
                    RangeInput("结束集 N", nText, Modifier.weight(1f)) { nText = it.filter(Char::isDigit) }
                }
                1 -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RangeInput("起始集 M", mText, Modifier.weight(1f)) { mText = it.filter(Char::isDigit) }
                    RangeInput("集数 X", xText, Modifier.weight(1f)) { xText = it.filter(Char::isDigit) }
                }
                else -> Text("将缓存全部 $total 集", color = MobileColors.InkSoft, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            val hint = when {
                total <= 0 -> "暂时拿不到分集信息"
                preview == null -> when (mode) {
                    0 -> "请输入 1 ~ $total 之间、且 M ≤ N 的集号"
                    1 -> "请输入 1 ~ $total 之间、且 M+X ≤ $total 的集号"
                    else -> ""
                }
                else -> "将缓存第 ${preview.first} 集 ~ 第 ${preview.second} 集（共 ${preview.second - preview.first + 1} 集）"
            }
            Text(hint, color = if (valid) MobileColors.AccentText else MobileColors.Danger, fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text("取消", color = MobileColors.InkSoft, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (valid) MobileColors.Accent else MobileColors.Subtle)
                        .clickable(enabled = valid) { preview?.let { onConfirm(it.first, it.second) } },
                    contentAlignment = Alignment.Center,
                ) { Text("确定缓存", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun RangeInput(label: String, value: String, modifier: Modifier = Modifier, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

/** 手机端剧评底部弹层：对齐 TV 端剧评内容，数据复用 AppState.reviews。 */
@Composable
internal fun MobileReviewSheet(
    state: ReviewState,
    onDismiss: () -> Unit,
    onLoadMore: () -> Unit,
) {
    BackHandler { onDismiss() }
    val list = rememberLazyListState()
    LaunchedEffect(list, state.items.size, state.hasMore) {
        if (state.items.isEmpty() || !state.hasMore) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (last >= state.items.size - 3) onLoadMore() }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xA6000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding(),
        ) {
            SheetHandleTitle(title = "剧评", meta = if (state.total > 0) "共 ${state.total} 条" else null, onDismiss = onDismiss)
            when {
                state.loading && state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    MobileLoading("正在加载剧评…")
                }
                state.error != null && state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    MobileError(state.error, onRetry = onLoadMore)
                }
                state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    MobileEmpty("暂无剧评", "这部剧还没有公开剧评。")
                }
                else -> LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
                ) {
                    listItems(state.items, key = { it.id }) { review -> ReviewRow(review) }
                    if (state.loadingMore) {
                        item {
                            Box(Modifier.fillMaxWidth().height(40.dp), Alignment.Center) {
                                Text("正在加载更多…", color = MobileColors.Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewRow(review: Review) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MobileColors.Cream)
            .padding(12.dp),
    ) {
        MobileImage(
            review.userAvatar,
            Modifier.size(38.dp).clip(CircleShape).background(MobileColors.Card),
            fallback = review.userName.take(1).ifBlank { "评" },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(review.userName.ifBlank { "红果用户" }, color = MobileColors.Ink,
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (review.createTime > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(formatReviewTime(review.createTime), color = MobileColors.Muted, fontSize = 10.5.sp)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(review.text, color = MobileColors.InkSoft, fontSize = 13.sp, lineHeight = 19.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            val stats = buildList {
                if (review.diggCount > 0) add("${review.diggCount} 赞")
                if (review.replyCount > 0) add("${review.replyCount} 回复")
            }.joinToString("  ·  ")
            if (stats.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(stats, color = MobileColors.Muted, fontSize = 10.5.sp)
            }
        }
    }
}

/** 手机端出品方底部弹层：身份卡 + 出品作品网格，数据复用 AppState.creator。 */
@Composable
internal fun MobileCreatorSheet(
    state: CreatorState,
    onDismiss: () -> Unit,
    onFollow: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    onLoadMoreWorks: () -> Unit,
) {
    val creator: Creator = state.creator ?: return
    BackHandler { onDismiss() }
    val grid = rememberLazyGridState()
    LaunchedEffect(grid, state.works.size, state.hasMore) {
        if (state.works.isEmpty() || !state.hasMore) return@LaunchedEffect
        val threshold = maxOf(state.works.size - 6, 3)
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (last >= threshold) onLoadMoreWorks() }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xA6000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding(),
        ) {
            SheetHandleTitle(title = "出品方", meta = null, onDismiss = onDismiss)
            // 身份卡
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MobileImage(
                    creator.avatar,
                    Modifier.size(58.dp).clip(CircleShape).background(MobileColors.Cream)
                        .border(1.dp, MobileColors.AccentBorder, CircleShape),
                    fallback = creator.name.take(1).ifBlank { "出" },
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(creator.name.ifBlank { "出品方" }, color = MobileColors.Ink,
                        fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = when {
                        creator.worksCount > 0 -> "出品 ${creator.worksCount} 部作品"
                        creator.description.isNotBlank() -> creator.description
                        else -> "出品方"
                    }
                    Text(sub, color = MobileColors.Muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (creator.canFollow) {
                    val following = creator.following == true
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (following) MobileColors.Cream else MobileColors.Accent)
                            .border(1.dp, MobileColors.Line, RoundedCornerShape(10.dp))
                            .clickable(onClick = onFollow)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (following) Icons.Rounded.Check else Icons.Rounded.Add, null,
                                tint = if (following) MobileColors.InkSoft else Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (following) "已关注" else "关注", color = if (following) MobileColors.InkSoft else Color.White,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            if (creator.description.isNotBlank()) {
                Text(creator.description, color = MobileColors.InkSoft, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
            }
            Text("出品作品", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 4.dp))
            when {
                state.loadingWorks && state.works.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    MobileLoading("正在加载作品…")
                }
                state.works.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    MobileEmpty("暂无作品", "这位出品方暂时没有收录到的作品。")
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = grid,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.works, key = { it.id }) { series ->
                        MobilePosterCard(series = series, onClick = { onOpenSeries(series) },
                            modifier = Modifier.fillMaxWidth(), titleLines = 2)
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().height(40.dp), Alignment.Center) {
                                Text("正在加载更多…", color = MobileColors.Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetHandleTitle(title: String, meta: String?, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 9.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(MobileColors.Line))
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        if (!meta.isNullOrBlank()) {
            Text(meta, color = MobileColors.Muted, fontSize = 11.5.sp)
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(MobileColors.Cream).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Close, "关闭", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
        }
    }
}

private fun formatReviewTime(seconds: Long): String {
    val millis = if (seconds < 1_000_000_000_000L) seconds * 1000 else seconds
    val delta = System.currentTimeMillis() - millis
    val day = 86_400_000L
    return when {
        delta < 0 -> "刚刚"
        delta < 3_600_000L -> "${(delta / 60_000L).coerceAtLeast(1)} 分钟前"
        delta < day -> "${delta / 3_600_000L} 小时前"
        delta < 30 * day -> "${delta / day} 天前"
        else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(java.util.Date(millis))
    }
}
