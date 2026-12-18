// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MobileSearchScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
) {
    val search = state.search
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    var focused by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val trending = remember(state.home, search.hot) {
        val fromHome = (state.home.hero + state.home.visibleShelves.flatMap { shelf ->
            shelf.entries.map { it.series }
        }).distinctBy { it.id }
        (if (fromHome.isNotEmpty()) fromHome else search.hot).take(10)
    }

    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, search.hasMore, search.searching, search.results.size) {
        if (nearEnd && search.hasMore && !search.searching && search.results.isNotEmpty()) vm.loadMoreSearch()
    }

    fun submit(word: String = search.query) {
        if (word.isBlank()) return
        keyboard?.hide()
        vm.submitSearch(word.trim(), null)
    }

    fun pickKeyword(word: String) {
        keyboard?.hide()
        vm.updateQuery(word)
        submit(word)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .imePadding(),
    ) {
        // 顶部搜索条：返回 + 胶囊输入框（聚焦描边）+ 内嵌渐变「搜索」按钮
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.ArrowBackIosNew, "返回", tint = MobileColors.Ink, modifier = Modifier.size(19.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(MobileColors.Card)
                    .border(
                        1.dp,
                        if (focused) MobileColors.Accent.copy(alpha = 0.7f) else MobileColors.Line,
                        CircleShape,
                    )
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = MobileColors.Muted, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (search.query.isEmpty()) {
                        Text(
                            "搜索剧名、演员或关键词",
                            color = MobileColors.Subtle,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = search.query,
                        onValueChange = { vm.updateQuery(it) },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 14.sp, color = MobileColors.Ink),
                        cursorBrush = SolidColor(MobileColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (search.query.isNotBlank()) submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                            .focusRequester(focusRequester),
                    )
                }
                if (search.query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Cream)
                            .clickable {
                                vm.updateQuery("")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, "清空搜索词", tint = MobileColors.Muted, modifier = Modifier.size(13.dp))
                    }
                }
                val canSubmit = search.query.isNotBlank()
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(
                            if (canSubmit) {
                                Brush.horizontalGradient(listOf(Color(0xFFFF7A4D), MobileColors.Accent))
                            } else {
                                Brush.horizontalGradient(listOf(MobileColors.Cream, MobileColors.Cream))
                            },
                        )
                        .clickable(enabled = canSubmit) { submit() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "搜索",
                        color = if (canSubmit) Color.White else MobileColors.Subtle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        when {
            // 输入中：联想词（命中片段高亮）
            search.query.isNotBlank() && !search.submitted && search.suggestions.isNotEmpty() -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .mobileCard(18.dp),
                    ) {
                        search.suggestions.forEachIndexed { index, word ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { pickKeyword(word) }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Search, null, tint = MobileColors.Muted, modifier = Modifier.size(17.dp))
                                Text(
                                    highlightQueryText(word, search.query, MobileColors.AccentText),
                                    color = MobileColors.Ink,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.Rounded.ChevronRight,
                                    null,
                                    tint = MobileColors.Subtle,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            if (index < search.suggestions.lastIndex) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .height(0.8.dp)
                                        .background(MobileColors.Line),
                                )
                            }
                        }
                    }
                }
            }
            // 未提交：历史 + 热门搜剧榜
            !search.submitted -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    if (search.history.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "最近搜索",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MobileColors.Ink,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { vm.clearSearchHistory() }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, null, tint = MobileColors.Muted, modifier = Modifier.size(14.dp))
                                Text("清空", color = MobileColors.Muted, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            search.history.take(12).forEach { item ->
                                Row(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(MobileColors.Cream)
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        item.query,
                                        fontSize = 13.sp,
                                        color = MobileColors.Ink,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clickable { pickKeyword(item.query) }
                                            .padding(vertical = 3.dp),
                                    )
                                    Box(
                                        Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .clickable { vm.removeSearchHistory(item.query) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Close, "删除", tint = MobileColors.Muted, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                    }
                    SearchTrendingSection(
                        trending = trending,
                        loading = search.hotLoading && trending.isEmpty(),
                        onOpen = onDetail,
                        onPick = { pickKeyword(it) },
                    )
                    Spacer(Modifier.height(40.dp))
                }
            }
            // 搜索结果（列表卡片）
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        when {
                            search.searching && search.results.isEmpty() -> Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    color = MobileColors.Accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("正在寻找相关短剧…", color = MobileColors.Muted, fontSize = 14.sp)
                            }
                            search.results.isNotEmpty() || search.error == null -> Row(
                                Modifier.fillMaxWidth().padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "“${search.query}”的搜索结果",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    color = MobileColors.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(MobileColors.SoftAccent)
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        "${search.results.size} 部",
                                        color = MobileColors.AccentText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                    if (search.error != null && search.results.isEmpty()) {
                        item { MobileError(search.error, onRetry = { submit(search.query) }) }
                    } else if (search.results.isEmpty() && !search.searching) {
                        item {
                            MobileEmpty(
                                title = "没有找到相关剧集",
                                subtitle = "试试缩短关键词，或换个剧名再搜索",
                                icon = Icons.Rounded.Search,
                            )
                        }
                    }
                    items(search.results.size, key = { search.results[it].id }) { index ->
                        val series = search.results[index]
                        SearchResultCard(
                            series = series,
                            highlightQuery = search.query,
                            onClick = { onDetail(series) },
                            onPlay = { onPlay(series) },
                        )
                    }
                    if (search.results.isNotEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                when {
                                    search.searching -> MobileLoading("正在加载更多…")
                                    search.hasMore -> Text("上拉加载更多", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                                    else -> Text("已经到底了", style = MaterialTheme.typography.bodySmall, color = MobileColors.Subtle)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTrendingSection(
    trending: List<Series>,
    loading: Boolean,
    onOpen: (Series) -> Unit,
    onPick: (String) -> Unit,
) {
    val topRail = trending.take(5)
    val moreTitles = trending.drop(5)
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.LocalFireDepartment, null, tint = MobileColors.Accent, modifier = Modifier.size(16.dp))
                Text(
                    "热门搜剧榜",
                    color = MobileColors.Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (topRail.isNotEmpty()) {
                    Text("滑动看更多", color = MobileColors.Muted, fontSize = 11.sp)
                }
            }
            if (loading) {
                MobileLoading("正在获取热门搜剧…")
            } else if (topRail.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(topRail.size, key = { topRail[it].id }) { idx ->
                        val card = topRail[idx]
                        val numColor = when (idx) {
                            0 -> Color(0xFFFF8B74)
                            1 -> Color(0xFFFBBF24)
                            2 -> Color(0xFFE2E8F0)
                            else -> Color.White.copy(alpha = 0.9f)
                        }
                        Column(
                            Modifier
                                .width(98.dp)
                                .clickable { onOpen(card) },
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MobileColors.CanvasDeep),
                            ) {
                                MobileImage(card.cover, Modifier.fillMaxSize(), fallback = card.title)
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(54.dp)
                                        .align(Alignment.BottomCenter)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.76f)),
                                            ),
                                        ),
                                )
                                Text(
                                    "${idx + 1}",
                                    color = numColor,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Black,
                                    fontStyle = FontStyle.Italic,
                                    style = TextStyle(
                                        shadow = Shadow(Color.Black.copy(alpha = 0.65f), Offset(0f, 3f), 10f),
                                    ),
                                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 7.dp, bottom = 2.dp),
                                )
                            }
                            Text(
                                card.title,
                                color = MobileColors.Ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (moreTitles.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("更多热搜剧名", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    moreTitles.forEach { card ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MobileColors.Card)
                                .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
                                .clickable { onPick(card.title) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                card.title,
                                color = MobileColors.Ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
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

@Composable
private fun SearchResultCard(
    series: Series,
    highlightQuery: String,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(76.dp)
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.CanvasDeep),
        ) {
            MobileImage(series.cover, Modifier.fillMaxSize(), fallback = series.title)
            val episodes = series.badgeEpisodeCount()
            if (episodes > 0) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))),
                        ),
                )
                Text(
                    "全${episodes}集",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        Column(
            Modifier.weight(1f).heightIn(min = 108.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                highlightQueryText(series.title, highlightQuery, MobileColors.AccentText),
                color = MobileColors.Ink,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (series.description.isNotBlank()) {
                Text(
                    series.description,
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("详情", color = MobileColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Muted, modifier = Modifier.size(15.dp))
                }
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(MobileColors.Accent)
                        .clickable(onClick = onPlay)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Text("立即看", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun highlightQueryText(text: String, query: String, highlightColor: Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    val start = text.indexOf(q, ignoreCase = true)
    if (start < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, start))
        withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
            append(text.substring(start, start + q.length))
        }
        append(text.substring(start + q.length))
    }
}
