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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.data.ActorState

/**
 * 手机端演员档案底部弹层：头像、简介、本剧角色与参演作品网格。
 * 对应 TV 端演员弹窗，数据完全复用 AppState 的 actor 状态。
 */
@Composable
internal fun MobileActorSheet(
    state: ActorState,
    onDismiss: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    val actor = state.actor ?: return
    val grid = rememberLazyGridState()
    var introExpanded by remember(actor.id) { mutableStateOf(false) }
    BackHandler { onDismiss() }

    // 触底续页：提前一行发起，滑到底时下一批已经接上。
    val columns = 3
    LaunchedEffect(grid, state.items.size, state.hasMore) {
        if (state.items.isEmpty() || !state.hasMore) return@LaunchedEffect
        val threshold = maxOf(state.items.size - columns, columns)
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (last >= threshold) onLoadMore() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xA6000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {}
                .navigationBarsPadding(),
        ) {
            Box(
                Modifier.fillMaxWidth().padding(top = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Line),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "演员档案",
                    color = MobileColors.Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, "关闭", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
                }
            }

            // ── 演员资料 ─────────────────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MobileImage(
                    actor.avatar,
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .border(1.dp, MobileColors.AccentBorder, CircleShape),
                    fallback = actor.name.take(1),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        actor.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MobileColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (actor.role.isNotBlank()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(MobileColors.SoftAccent)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                "本剧饰 ${actor.role}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MobileColors.AccentText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val count = if (state.total > 0) state.total else state.items.size
                    val metaText = when {
                        actor.meta.isNotBlank() -> actor.meta
                        count > 0 -> "参演 $count 部作品"
                        else -> "作品整理中"
                    }
                    Text(
                        metaText,
                        fontSize = 11.5.sp,
                        color = MobileColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (actor.intro.isNotBlank() || !state.loading) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 2.dp)) {
                    val intro = actor.intro.ifBlank { "暂无公开简介。" }
                    Text(
                        intro,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = if (actor.intro.isBlank()) MobileColors.Subtle else MobileColors.InkSoft,
                        maxLines = if (introExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = intro.length > 54) { introExpanded = !introExpanded },
                    )
                    if (intro.length > 54) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (introExpanded) "收起" else "展开全部",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MobileColors.Accent,
                            modifier = Modifier.clickable { introExpanded = !introExpanded },
                        )
                    }
                }
            }

            // ── 参演作品 ─────────────────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "参演作品",
                    style = MaterialTheme.typography.titleMedium,
                    color = MobileColors.Ink,
                    modifier = Modifier.weight(1f),
                )
                val count = if (state.total > 0) state.total else state.items.size
                if (count > 0) {
                    Text(
                        "共 $count 部",
                        fontSize = 11.5.sp,
                        color = MobileColors.Muted,
                    )
                }
            }

            val loadError = state.error
            when {
                state.loading && state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f)) {
                    MobileLoading("正在加载作品…")
                }

                loadError != null && state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f)) {
                    MobileError(loadError, onRetry = onRetry)
                }

                state.items.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f)) {
                    MobileEmpty("暂无作品", "这位演员暂时没有收录到的作品。")
                }

                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = grid,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.items, key = { it.id }) { series ->
                        MobilePosterCard(
                            series = series,
                            onClick = { onOpenSeries(series) },
                            modifier = Modifier.fillMaxWidth(),
                            titleLines = 2,
                        )
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                Modifier.fillMaxWidth().height(44.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("正在加载更多…", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                            }
                        }
                    } else if (!state.hasMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                Modifier.fillMaxWidth().height(40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("— 已经到底了 —", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                            }
                        }
                    }
                }
            }
        }
    }
}
