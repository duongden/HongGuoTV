// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.ErrorState
import com.hongguotv.nativeapp.ui.components.FocusSurface
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.LoadingSweep
import com.hongguotv.nativeapp.ui.components.SelectChip
import com.hongguotv.nativeapp.ui.components.SmartImage
import com.hongguotv.nativeapp.ui.components.focusUpTo
import com.hongguotv.nativeapp.ui.data.RankingState
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun RankingScreen(
    state: RankingState,
    onKind: (RankKind) -> Unit,
    onBoard: (RankBoard) -> Unit,
    /** 打开演员榜：那是「人」的榜，换的是对象而不是口径，所以单独一页。 */
    onActorRank: () -> Unit,
    onDetail: (Series) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    entryFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null,
    /** 焦点回到顶栏时递增：把列表滚回顶部初始位置。 */
    returnToTopTick: Int = 0,
) {
    val listState = rememberLazyListState()
    // 无限滚动：订阅布局信息而不是用 derivedStateOf 当 key——
    // 之前列表长度不变时状态变化不会重启副作用，滚到底也不会再补页。
    LaunchedEffect(listState, state.hasMore, state.items.size, state.page, state.board, state.kind) {
        if (!state.hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            state.items.isNotEmpty() && last >= info.totalItemsCount - 5
        }.collect { nearEnd -> if (nearEnd) onLoadMore() }
    }

    // 第一行是「剧种」（主控，行尾带演员榜），第二行是「榜」（次级筛选），焦点默认落第一行。
    val boardFoci = remember(entryFocus) {
        RankBoard.entries.associateWith { board ->
            if (board == RankBoard.entries.first() && entryFocus != null) entryFocus else FocusRequester()
        }
    }
    val kindFoci = remember { RankKind.entries.associateWith { FocusRequester() } }

    // 只跟着「剧种」走：切榜时焦点本来就在榜签上，没必要把它抢回第一行。
    // items 从空变非空也要再试一次——首屏加载时签还没进组合树，requestFocus 会失败。
    LaunchedEffect(state.board, state.items.isEmpty()) {
        repeat(6) {
            val target = boardFoci[state.board]
            if (target != null && target.tryRequestFocus()) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    // 换剧种/换榜都回顶部：旧榜的滚动位置留在这里会让人以为「榜单没切换」。
    LaunchedEffect(state.kind, state.board) { listState.scrollToItem(0) }
    // 焦点回到顶栏时回顶：只在确实偏离顶部时滚，避免无谓触发。
    LaunchedEffect(returnToTopTick) {
        if (returnToTopTick > 0 &&
            (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)
        ) {
            listState.scrollToItem(0)
        }
    }

    Box(modifier.fillMaxSize()) {
        when {
            state.loading && state.items.isEmpty() -> LoadingState(label = "正在拉取榜单")
            state.error != null && state.items.isEmpty() -> ErrorState(
                state.error,
                onRetry,
                focusRequester = entryFocus,
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().focusGroup().focusRestorer(),
                contentPadding = PaddingValues(start = ui.gutter, end = ui.gutter, top = d(96), bottom = d(60)),
                verticalArrangement = Arrangement.spacedBy(d(22)),
            ) {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Column {
                                Text("排行榜", style = MaterialTheme.typography.displaySmall, color = Paper.Pure, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(d(6)))
                                Text(
                                    // 脚本给的描述跟着榜走（「11月26日已更新·基于…顺序」），
                                    // 拿不到才用本地兜底文案，避免五个榜共用一个写死的标题。
                                    state.updatedText.ifBlank { state.kind.sourceText },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.Tertiary,
                                )
                            }
                        }
                        Spacer(Modifier.height(d(18)))
                        // 第一行 = 剧种（主控）：细描边小签，综合→系列剧→漫剧→真人剧→AI剧。
                        // 与手机端同款顺序：上排剧种、下排榜类型，演员榜挪到剧种行末尾。
                        // 剧种行常驻（不再随 availableBoards 隐藏）——演员榜入口必须一直在，
                        // 否则切到只覆盖单一剧种的榜（臻果/预约）时入口会跟着消失。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(d(8)),
                        ) {
                            RankBoard.entries.forEach { board ->
                                TypeChip(
                                    text = board.label,
                                    selected = state.board == board,
                                    onClick = { onBoard(board) },
                                    accent = Gold.Core,
                                    focusRequester = boardFoci[board],
                                    upFocus = upFocus,
                                )
                            }
                            // 竖线把「换剧种」和「换到人榜」隔开：金色实心、图标开场，
                            // 一眼能看出它不是剧种签，按下去是另一页。
                            Box(
                                Modifier
                                    .padding(horizontal = d(4))
                                    .width(d(1))
                                    .height(d(18))
                                    .background(Ink.LineSoft),
                            )
                            ActorRankChip(onClick = onActorRank, upFocus = upFocus)
                        }
                        Spacer(Modifier.height(d(12)))
                        // 第二行 = 榜（次级）：实心胶囊，选中红底。
                        // 按当前剧种过滤：系列剧只有推荐/新季、漫剧没有臻果/追更/必看/收藏，
                        // 不支持的榜自动隐藏（对齐手机端 filter { it.supports(board) }）。
                        // VM 保证当前 kind 一定 supports 当前 board，选中态不会落到被隐藏的签上。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(d(10)),
                        ) {
                            RankKind.entries.filter { it.supports(state.board) }.forEach { kind ->
                                SelectChip(
                                    text = kind.label,
                                    selected = state.kind == kind,
                                    onClick = { onKind(kind) },
                                    accent = Rouge.Core,
                                    focusRequester = kindFoci[kind],
                                    upFocus = boardFoci[state.board],
                                )
                            }
                        }
                        // 切榜/切内容时旧列表还在，标签下方给一条流光带作反馈——
                        // 与剧场同款，避免加载那几秒「点了没反应」。首屏空态走 LoadingState，不叠加。
                        if (state.loading && state.items.isNotEmpty()) {
                            Spacer(Modifier.height(d(10)))
                            LoadingSweep(label = "ranking-sweep")
                        }
                    }
                }
                if (state.items.size >= 1) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(d(18))) {
                            val top = state.items.take(3)
                            top.forEachIndexed { index, series ->
                                PodiumCard(
                                    series = series,
                                    rank = index + 1,
                                    heat = state.heat[series.id]?.takeIf { it.isNotBlank() } ?: series.heat,
                                    onClick = { onDetail(series) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (top.size < 3) {
                                repeat(3 - top.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = d(4)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .width(d(3))
                                .height(d(16))
                                .clip(RoundedCornerShape(2.dp))
                                .background(Rouge.Core),
                        )
                        Spacer(Modifier.width(d(9)))
                        Text("榜单 4 - 20", style = MaterialTheme.typography.titleMedium, color = Paper.Primary)
                        Spacer(Modifier.weight(1f))
                        Text("左右键浏览 · 上下键滚动", style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary)
                    }
                }
                val rest = state.items.drop(3)
                items(rest.chunked(2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(d(16))) {
                        row.forEachIndexed { index, series ->
                            val rank = state.items.indexOfFirst { it.id == series.id } + 1
                            RankRow(
                                series = series,
                                rank = rank,
                                heat = state.heat[series.id]?.takeIf { it.isNotBlank() } ?: series.heat,
                                onClick = { onDetail(series) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (state.loadingMore || !state.hasMore) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(vertical = d(6)), contentAlignment = Alignment.Center) {
                            Text(
                                if (state.loadingMore) "正在加载更多…" else "已经到底了",
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper.Tertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PodiumCard(
    series: Series,
    rank: Int,
    heat: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = when (rank) {
        1 -> Gold.Bright
        // 亚军亮银蓝（冷色），季军暖橙铜（暖色）——与冠军浅金形成金/银蓝/铜三色区分，
        // 亮度都足够，在深色海报上不发灰。
        2 -> Color(0xFF9FCFFF)
        else -> Color(0xFFF0A878)
    }
    // 聚焦外框/光晕用各自名次色：冠军沿用 Gold.Core（与 Bright 同色系、更沉稳），
    // 亚军/季军直接用 accent，做到「选中外框 = 数字/徽章/主指标同色」，不再统一红色。
    val glowColor = if (rank == 1) Gold.Core else accent
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(d(20)),
        focusScale = 1.03f,
        glow = glowColor,
        borderWidth = d(1.4f),
    ) { focused ->
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            ) {
                SmartImage(series.cover, Modifier.fillMaxSize(), fallbackTitle = series.title)
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.35f to Color.Transparent,
                                1f to Color(0xE6080A10),
                            ),
                        ),
                )
                Text(
                    rank.toString(),
                    style = MaterialTheme.typography.displayLarge,
                    color = accent.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(start = d(16), top = d(6)),
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(d(12))
                        .clip(RoundedCornerShape(d(999)))
                        .background(Color(0xCC0A0C12))
                        .border(d(1f), accent.copy(0.45f), RoundedCornerShape(d(999)))
                        .padding(horizontal = d(10), vertical = d(4)),
                ) {
                    Text(if (rank == 1) "冠军" else if (rank == 2) "亚军" else "季军", style = MaterialTheme.typography.labelSmall, color = accent)
                }
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(d(16)),
                ) {
                    Text(
                        series.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Paper.Pure,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                    )
                    // 副信息：题材 + 集数或预约/上线文案（如「AI剧·古代 · 616.3万人预约 · 预计12月18日上线」）。
                    val sub = listOf(series.tags, series.badge)
                        .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    if (sub.isNotBlank()) {
                        Spacer(Modifier.height(d(3)))
                        Text(
                            sub.take(42),
                            style = MaterialTheme.typography.labelSmall,
                            color = Paper.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!heat.isNullOrBlank()) {
                        Spacer(Modifier.height(d(3)))
                        // 主指标自带语义（热度/期待/评分/推荐），不再加「热度」前缀。
                        Text(heat, style = MaterialTheme.typography.labelSmall, color = accent.copy(0.9f))
                    }
                }
                if (focused) {
                    // 聚焦叠层也用名次色（冠军金/亚军银蓝/季军铜），与外框光晕同色系，
                    // 不再统一叠 Rouge 红，避免第2、3名外框与内部高亮串色。
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x0FFFFFFF), glowColor.copy(alpha = 0.18f)),
                                ),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RankRow(
    series: Series,
    rank: Int,
    heat: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(d(14)),
        focusScale = 1.02f,
        borderWidth = d(1.2f),
    ) { focused ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                rank.toString().padStart(2, '0'),
                style = MaterialTheme.typography.titleLarge,
                color = if (focused) Gold.Bright else Paper.Tertiary,
                fontWeight = FontWeight.Black,
                modifier = Modifier.width(d(38)),
            )
            Box(
                Modifier
                    .size(width = d(54), height = d(76))
                    .clip(RoundedCornerShape(d(8)))
                    .background(Ink.SurfaceHigh),
            ) {
                SmartImage(series.cover, Modifier.fillMaxSize(), fallbackTitle = series.title)
            }
            Spacer(Modifier.width(d(14)))
            Column(Modifier.weight(1f)) {
                Text(
                    series.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (focused) Paper.Pure else Paper.Primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(d(5)))
                // 题材 + 集数或预约/上线文案；预约榜 sub_title 为空，靠 badge(remark) 带出预约人数/上线日期。
                val sub = listOf(series.tags, series.badge)
                    .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                Text(
                    sub.take(34),
                    style = MaterialTheme.typography.bodySmall,
                    color = Paper.Tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!heat.isNullOrBlank()) {
                Text(heat, style = MaterialTheme.typography.labelSmall, color = Gold.Core.copy(0.85f))
            }
        }
    }
}

/**
 * 次级「内容」签：比榜签小一号、无填充、细描边。
 *
 * 两个选中态不能打架——榜签实心红、内容签只亮描边，
 * 一眼能看出「当前是哪个榜」和「当前看哪一类内容」。
 */
@Composable
private fun TypeChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    accent: Color,
    focusRequester: FocusRequester?,
    upFocus: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusUpTo(upFocus)
            .clip(RoundedCornerShape(d(999)))
            .background(
                when {
                    selected -> accent.copy(alpha = 0.16f)
                    focused -> Color(0x14FFFFFF)
                    else -> Color.Transparent
                },
            )
            .border(
                d(1f),
                when {
                    focused -> accent
                    selected -> accent.copy(alpha = 0.55f)
                    else -> Ink.LineSoft
                },
                RoundedCornerShape(d(999)),
            )
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(14), vertical = d(6)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                selected || focused -> Paper.Pure
                else -> Paper.Secondary
            },
            maxLines = 1,
        )
    }
}

/**
 * 「演员榜」入口。
 *
 * 金色实心 + 图标，与上方的红底榜签刻意不同：它不切换当前榜单，而是去另一页看「人」。
 * 放在五个榜签同一行的末尾，是因为它回答的是同一个问题「谁在火」，
 * 只是主体从剧换成了演员，连着按左右键就能到，不用另找入口。
 */
@Composable
private fun ActorRankChip(onClick: () -> Unit, upFocus: FocusRequester?) {
    FocusSurface(
        onClick = onClick,
        modifier = Modifier.focusUpTo(upFocus),
        shape = RoundedCornerShape(d(999)),
        focusScale = 1.08f,
        glow = Gold.Core,
        borderWidth = d(1.2f),
    ) { focused ->
        Row(
            Modifier
                .background(
                    Brush.horizontalGradient(
                        if (focused) {
                            listOf(Gold.Deep.copy(alpha = 0.95f), Gold.Core.copy(alpha = 0.55f))
                        } else {
                            listOf(Gold.Deep.copy(alpha = 0.50f), Gold.Core.copy(alpha = 0.20f))
                        },
                    ),
                )
                .padding(horizontal = d(16), vertical = d(7)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Star,
                contentDescription = null,
                tint = Gold.Bright,
                modifier = Modifier.size(d(15)),
            )
            Spacer(Modifier.width(d(7)))
            Text(
                "演员榜",
                style = MaterialTheme.typography.labelMedium,
                color = Gold.Bright,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
