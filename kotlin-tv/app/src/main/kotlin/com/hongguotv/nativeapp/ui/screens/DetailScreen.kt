// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hongguotv.core.Actor
import com.hongguotv.core.SeasonEntry
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.ButtonTone
import com.hongguotv.nativeapp.ui.components.ErrorState
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.MetaChip
import com.hongguotv.nativeapp.ui.components.PosterCard
import com.hongguotv.nativeapp.ui.components.RoundIconButton
import com.hongguotv.nativeapp.ui.components.SmartImage
import com.hongguotv.nativeapp.ui.components.ThinProgress
import com.hongguotv.nativeapp.ui.components.TvButton
import com.hongguotv.nativeapp.ui.components.focusDownTo
import com.hongguotv.nativeapp.ui.components.focusUpTo
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.nativeapp.ui.components.genreLabel
import com.hongguotv.nativeapp.ui.data.ActorState
import com.hongguotv.nativeapp.ui.data.CreatorState
import com.hongguotv.nativeapp.ui.data.DetailState
import com.hongguotv.nativeapp.ui.data.ReviewState
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import kotlinx.coroutines.launch

/**
 * 详情页：整幅剧照做底，信息压在画面左下，下面是演职员 / 选集 / 相关推荐。
 *
 * 布局要点：
 *  - 选集按可用宽度均分列宽（固定列数 + weight），不再出现「右边空一大片」；
 *  - 进入页面焦点直接落在「播放/继续观看」上，遥控器一进来就知道按确定会发生什么；
 *  - 系列剧用海报卡 + 第几季标签，当前季带「正在看」标记；
 *  - 点演员头像在本页弹出 [ActorSheet]：档案和作品同屏，返回即回原处，不切路由。
 */
@Composable
fun DetailScreen(
    state: DetailState,
    onBack: () -> Unit,
    onPlay: (Int, Long) -> Unit,
    onNextEpisode: (Int) -> Unit,
    onFavorite: () -> Unit,
    onSeries: (Series) -> Unit,
    /** 点待上线季的「预约」：传整个季条目（含 reservationId），由外层提交预约。 */
    onReserve: (SeasonEntry) -> Unit = {},
    /** 当前剧是否已预约：决定主按钮与季签显示「立即预约」还是「取消预约」。 */
    reserved: Boolean = false,
    /** 主按钮一次点击切换预约态（已约→取消，未约→预约）。 */
    onReserveToggle: () -> Unit = {},
    /** 点演员卡打开其档案弹窗；没有作品 ID 的演员也会弹窗，只是作品区显示「暂无作品」。 */
    onActor: (Actor) -> Unit,
    onExpandSynopsis: () -> Unit,
    modifier: Modifier = Modifier,
    /** 演员弹窗的数据；actor == null 时不显示。 */
    actor: ActorState = ActorState(loading = false, hasMore = false),
    onActorClose: () -> Unit = {},
    onActorDetail: (Series) -> Unit = {},
    onActorLoadMore: () -> Unit = {},
    onActorRetry: () -> Unit = {},
    /** 切季成功后希望落到哪一季的季签上，由上一级设置、请求一次后回清。 */
    focusSeasonId: String? = null,
    onSeasonFocusConsumed: () -> Unit = {},
    /** 屏幕顶部是否显示可点击的返回箭头；遥控器返回键始终可用，不受此开关影响。 */
    showBack: Boolean = true,
    /** 发布作者区块状态。 */
    creator: CreatorState = CreatorState(),
    reviews: ReviewState = ReviewState(),
    onCreatorFollow: () -> Unit = {},
    onCreatorLoadMoreWorks: () -> Unit = {},
    onReviewLoadMore: () -> Unit = {},
) {
    // 出品方 / 剧评弹窗：0 关闭，1 出品方，2 剧评。入口按钮在 hero 内，关掉弹窗要把焦点还给对应按钮。
    val seriesKey = state.detail?.series?.id
    var socialSheet by remember(seriesKey) { mutableIntStateOf(0) }
    var lastSocialSheet by remember(seriesKey) { mutableIntStateOf(0) }
    val creatorChipFocus = remember { FocusRequester() }
    val reviewChipFocus = remember { FocusRequester() }
    LaunchedEffect(socialSheet) {
        if (socialSheet != 0) return@LaunchedEffect
        val target = when (lastSocialSheet) {
            1 -> creatorChipFocus
            2 -> reviewChipFocus
            else -> null
        } ?: return@LaunchedEffect
        lastSocialSheet = 0
        repeat(12) {
            if (target.tryRequestFocus()) return@LaunchedEffect
            withFrameNanos { }
        }
    }
    val openCreator = { lastSocialSheet = 1; socialSheet = 1 }
    val openReview = { lastSocialSheet = 2; socialSheet = 2 }
    // 出品方数据到位才显示「出品方」按钮；没有出品方就不占按钮位。
    // 剧评几乎每部剧都有，按钮常驻。
    val hasCreator = creator.creator != null

    Box(modifier.fillMaxSize()) {
        val detail = state.detail
        when {
            state.loading && detail == null -> LoadingState(label = "正在打开剧集")
            state.error != null && detail == null -> ErrorState(state.error, onBack)
            detail != null -> DetailContent(
                state = state,
                detail = detail,
                onBack = onBack,
                onPlay = onPlay,
                onFavorite = onFavorite,
                onSeries = onSeries,
                onReserve = onReserve,
                reserved = reserved,
                onReserveToggle = onReserveToggle,
                onActor = onActor,
                actorSheetOpen = actor.actor != null,
                onExpandSynopsis = onExpandSynopsis,
                focusSeasonId = focusSeasonId,
                onSeasonFocusConsumed = onSeasonFocusConsumed,
                showBack = showBack,
                onOpenCreator = openCreator,
                onOpenReview = openReview,
                creatorChipFocus = creatorChipFocus,
                reviewChipFocus = reviewChipFocus,
                hasCreator = hasCreator,
            )
        }
        // 弹窗叠在详情页之上：详情页保持在组合里，关掉弹窗时选集/滚动位置原样还在。
        if (actor.actor != null) {
            ActorSheet(
                state = actor,
                onClose = onActorClose,
                onDetail = onActorDetail,
                onLoadMore = onActorLoadMore,
                onRetry = onActorRetry,
            )
        }
        when (socialSheet) {
            1 -> CreatorSheet(
                state = creator,
                onClose = { socialSheet = 0 },
                onFollow = onCreatorFollow,
                onWork = { series ->
                    socialSheet = 0
                    onSeries(series)
                },
                onLoadMoreWorks = onCreatorLoadMoreWorks,
            )
            2 -> ReviewSheet(
                state = reviews,
                onClose = { socialSheet = 0 },
                onLoadMore = onReviewLoadMore,
            )
        }
    }
}

@Composable
private fun DetailContent(
    state: DetailState,
    detail: com.hongguotv.core.Detail,
    onBack: () -> Unit,
    onPlay: (Int, Long) -> Unit,
    onFavorite: () -> Unit,
    onSeries: (Series) -> Unit,
    onReserve: (SeasonEntry) -> Unit,
    reserved: Boolean,
    onReserveToggle: () -> Unit,
    onActor: (Actor) -> Unit,
    /** 演员弹窗是否正开着；关掉时把焦点还给刚才点的头像。 */
    actorSheetOpen: Boolean,
    onExpandSynopsis: () -> Unit,
    focusSeasonId: String?,
    onSeasonFocusConsumed: () -> Unit,
    showBack: Boolean = true,
    onOpenCreator: () -> Unit,
    onOpenReview: () -> Unit,
    creatorChipFocus: FocusRequester,
    reviewChipFocus: FocusRequester,
    hasCreator: Boolean,
) {
    val series = detail.series
    var episodesExpanded by remember(series.id) { mutableIntStateOf(0) }
    val playFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    // 「展开全部 / 收起」按钮的落点：末尾的收起按钮消失后要有人接住焦点。
    val episodeToggleFocus = remember { FocusRequester() }
    // 每个季签一个 requester，切季后能把光标留在「刚点的那一季」上，方便连着换。
    val seasonFoci = remember(state.seasons) {
        state.seasons.associate { it.series.id to FocusRequester() }
    }

    // 入场焦点：等第一帧布局完成再请求，避免 requester 还没 attach。
    LaunchedEffect(series.id) {
        repeat(14) {
            if (playFocus.tryRequestFocus()) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    // 从别的季切过来：等新季数据就绪后把光标交给对应季签，请求一次即清。
    LaunchedEffect(series.id, state.loading, focusSeasonId) {
        val target = focusSeasonId ?: return@LaunchedEffect
        if (state.loading || target != series.id) return@LaunchedEffect
        val request = seasonFoci[target]
        if (request != null) {
            repeat(12) {
                if (request.tryRequestFocus()) {
                    onSeasonFocusConsumed()
                    return@LaunchedEffect
                }
                withFrameNanos { }
            }
        }
        onSeasonFocusConsumed()
    }

    val episodes = detail.episodes
    val shown = if (episodesExpanded == 1) episodes.size else minOf(episodes.size, 24)
    val currentSeason = state.seasons.firstOrNull { it.series.id == series.id }

    // 预告片 / 未上线剧：官方详情只给出 1 个 vid，且该 vid 与剧 ID 相同（因为还没有真正的分集）。
    // 这类内容的 vid 走取流链会拿到空播放响应，点进去只会黑屏报错。识别出来后从详情页拦截，
    // 不让用户踩坑。正常剧的集 vid 与剧 ID 不同，且不止一集，不会被误判。
    val isTrailer = episodes.size == 1 && episodes[0] == series.id
    // 预告片时把播放入口整体拦成空操作：主按钮与选集格子的点击都不再进入播放器。
    val guardedOnPlay: (Int, Long) -> Unit = if (isTrailer) { _, _ -> } else onPlay

    LazyColumn(
        Modifier.fillMaxSize().focusGroup().focusRestorer(),
        contentPadding = PaddingValues(bottom = d(64)),
        verticalArrangement = Arrangement.spacedBy(d(26)),
    ) {
        item {
            DetailHero(
                state = state,
                detail = detail,
                backFocus = backFocus,
                playFocus = playFocus,
                onBack = onBack,
                onPlay = guardedOnPlay,
                isTrailer = isTrailer,
                reserved = reserved,
                onReserveToggle = onReserveToggle,
                onFavorite = onFavorite,
                onExpandSynopsis = onExpandSynopsis,
                showBack = showBack,
                onOpenCreator = onOpenCreator,
                onOpenReview = onOpenReview,
                creatorChipFocus = creatorChipFocus,
                reviewChipFocus = reviewChipFocus,
                hasCreator = hasCreator,
            )
        }
        // 演职员放在选集之前：它是「这部剧是什么」，属于内容本身；
        // 选集是「看哪一集」，会随「展开全部」长到十几行——排在它后面的区块
        // 会被一下子推到几屏以外，用户以为那里没内容。
        if (detail.actors.isNotEmpty()) {
            item {
                ActorSection(
                    actors = detail.actors,
                    onActor = onActor,
                    sheetOpen = actorSheetOpen,
                )
            }
        }
        // 季切换条（同系列的其他季）独立于选集区渲染：预约榜进来的待上线剧虽然选集区被隐藏，
        // 但系列其他季仍要能看到、能切换/预约。只要多季就显示，不再受 isTrailer 影响。
        if (state.seasons.size > 1) {
            item {
                Column(Modifier.padding(horizontal = ui.gutter)) {
                    SeasonStrip(
                        seasons = state.seasons,
                        currentId = series.id,
                        foci = seasonFoci,
                        onSelect = onSeries,
                        onReserve = onReserve,
                        currentDownFocus = episodeToggleFocus.takeIf { episodes.size > 24 && !isTrailer },
                    )
                    Spacer(Modifier.height(d(18)))
                }
            }
        }
        // 待上线剧（1 集占位、取流拿不到地址）不渲染选集区：那"1集"点了只会黑屏，
        // 隐藏后页面更干净，预约入口统一交给主按钮与季签。
        if (episodes.isNotEmpty() && !isTrailer) {
            item {
                EpisodeSection(
                    episodes = episodes,
                    shown = shown,
                    expanded = episodesExpanded == 1,
                    resumeIndex = state.resumeIndex,
                    resumePosition = state.resumePosition,
                    episodeProgress = state.episodeProgress,
                    seasonLabel = currentSeason?.label,
                    seasonFoci = seasonFoci,
                    currentId = series.id,
                    toggleFocus = episodeToggleFocus,
                    onToggleExpand = { episodesExpanded = if (episodesExpanded == 1) 0 else 1 },
                    onPlay = guardedOnPlay,
                )
            }
        }
        if (detail.related.isNotEmpty()) {
            item {
                RelatedSection(related = detail.related, onSeries = onSeries)
            }
        }
    }
}

@Composable
private fun DetailHero(
    state: DetailState,
    detail: com.hongguotv.core.Detail,
    backFocus: FocusRequester,
    playFocus: FocusRequester,
    onBack: () -> Unit,
    onPlay: (Int, Long) -> Unit,
    /** 预告片 / 未上线剧（1 集占位、取流拿不到地址）：主按钮改成预约入口。 */
    isTrailer: Boolean,
    /** 当前剧是否已预约：决定主按钮显示「立即预约」还是「取消预约」。 */
    reserved: Boolean,
    /** 主按钮一次点击切换预约态。 */
    onReserveToggle: () -> Unit,
    onFavorite: () -> Unit,
    onExpandSynopsis: () -> Unit,
    showBack: Boolean = true,
    onOpenCreator: () -> Unit,
    onOpenReview: () -> Unit,
    creatorChipFocus: FocusRequester,
    reviewChipFocus: FocusRequester,
    hasCreator: Boolean,
) {
    val series = detail.series
    // 高度按屏高取一个下限，但不再写死：内容（标题 2 行 + 评分 + 简介 + 按钮）
    // 在矮屏上会比 58% 屏高更高，Box 又是底部对齐，多出来的部分会向上溢出——
    // 用户看到的「上方显示不全、按上也回不来」正是标题被裁到了画面外。
    // 改成 heightIn(下限) + 背景 matchParentSize，内容多高就撑多高，永不裁切。
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val heroMinHeight = minOf(d(520), (screenHeight * 0.58f).dp).coerceAtLeast(d(300))
    Box(Modifier.fillMaxWidth().heightIn(min = heroMinHeight)) {
        // matchParentSize 不参与 Box 尺寸测量：高度由文字内容决定，背景再铺满。
        SmartImage(series.cover, Modifier.matchParentSize(), fallbackTitle = series.title)
        // 左→右压暗保证文字可读，右边留出剧照细节。
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(
                    0f to Ink.Deep.copy(0.96f),
                    0.38f to Ink.Deep.copy(0.86f),
                    0.70f to Ink.Deep.copy(0.38f),
                    1f to Color.Transparent,
                ),
            ),
        )
        // 上下融入页面底色，避免标题区和内容区之间有硬边。
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Ink.Deep.copy(0.70f),
                    0.26f to Color.Transparent,
                    0.58f to Ink.Deep.copy(0.42f),
                    1f to Ink.Deep,
                ),
            ),
        )
        // 屏幕返回箭头按设置显隐。backFocus 同时是播放键/收藏键的「上」目标：
        // 隐藏时按钮不再 attach，upFocus 传 null 降级为系统几何搜索，避免指向悬空 requester。
        if (showBack) {
            RoundIconButton(
                Icons.Rounded.ArrowBackIosNew,
                onBack,
                size = d(44),
                iconSize = d(17),
                modifier = Modifier.padding(start = ui.gutter, top = d(24)),
                contentDescription = "返回",
                focusRequester = backFocus,
            )
        } else {
            Spacer(Modifier.height(d(44 + 24)))
        }
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = ui.gutter)
                .padding(bottom = d(22)),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                Modifier
                    .width(d(164))
                    .aspectRatio(2f / 3f)
                    .shadow(d(30f), RoundedCornerShape(d(16)), ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(RoundedCornerShape(d(16)))
                    .border(d(1.4f), Color(0x33FFFFFF), RoundedCornerShape(d(16))),
            ) {
                SmartImage(series.cover, Modifier.fillMaxSize(), fallbackTitle = series.title)
            }
            Spacer(Modifier.width(d(30)))
            Column(Modifier.weight(1f)) {
                Text(
                    series.title,
                    style = MaterialTheme.typography.displaySmall,
                    color = Paper.Pure,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(d(12)))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (detail.social.rating > 0) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(d(999)))
                                .background(Gold.Core.copy(alpha = 0.16f))
                                .padding(horizontal = d(11), vertical = d(5)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Star, null, tint = Gold.Bright, modifier = Modifier.size(d(14)))
                            Spacer(Modifier.width(d(5)))
                            Text(
                                String.format(java.util.Locale.CHINA, "%.1f", detail.social.rating),
                                style = MaterialTheme.typography.labelSmall,
                                color = Gold.Bright,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(d(10)))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(d(8))) {
                        series.tags.split(" ", "/", "·", ",").filter { it.isNotBlank() }.take(3).forEach { MetaChip(it) }
                        // 「全 N 集」原来的位置在这里。选集区标题已经写了「共 N 集」，
                        // 同一屏说两遍没有新增信息，只会把题材挤到第二行，所以整枚去掉。
                        if (detail.social.heatText.isNotBlank()) MetaChip(detail.social.heatText)
                    }
                }
                Spacer(Modifier.height(d(14)))
                Text(
                    series.description.ifBlank { "暂无简介" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper.Secondary,
                    maxLines = if (state.synopsisExpanded) 8 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                // 简介本来就一两行时不必给「展开」入口，避免多余的一行文字打断节奏。
                if (series.description.length > 56) {
                    Spacer(Modifier.height(d(6)))
                    Text(
                        if (state.synopsisExpanded) "收起简介" else "展开简介",
                        style = MaterialTheme.typography.labelSmall,
                        color = Rouge.Bright,
                        modifier = Modifier.clickable(onClick = onExpandSynopsis),
                    )
                }
                // 上次看到哪。已看完时不再画进度条、也不再写「· 00:00」：
                // 那是「看完最后一集退出」后最刺眼的一处残留（进度条空着，按钮还写「继续第 24 集」）。
                val lastEpisode = detail.episodes.lastIndex
                // 只有拿到选集列表才敢断定「整部剧看完了」。episodes 为空（详情还在加载 /
                // 列表接口没下发）时若按 true 处理，「看完第 3 集」会被写成「已看完」+「从头观看」。
                val seriesFinished = state.resumeCompleted && lastEpisode >= 0 && state.resumeIndex >= lastEpisode
                if (state.resumeProgress != null || state.resumeCompleted) {
                    Spacer(Modifier.height(d(14)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!state.resumeCompleted) {
                            ThinProgress(state.resumeProgress ?: 0f, Modifier.width(d(170)), height = d(3))
                            Spacer(Modifier.width(d(10)))
                        }
                        Text(
                            when {
                                seriesFinished -> com.hongguotv.core.ProgressText.finished(lastEpisode + 1)
                                state.resumeCompleted -> "上次看到第 ${state.resumeIndex + 1} 集 · ${com.hongguotv.core.ProgressText.FINISHED}"
                                else -> "上次看到第 ${state.resumeIndex + 1} 集 · ${com.hongguotv.core.ProgressText.clock(state.resumePosition)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Paper.Tertiary,
                        )
                    }
                }
                Spacer(Modifier.height(d(16)))
                Row(horizontalArrangement = Arrangement.spacedBy(d(12))) {
                    // 已看完的就别再说「继续第 N 集」：整季看完 → 从头重看；只看完某一集 →
                    // 直接进下一集开头（ResumePolicy 的同一套口径）。
                    val playIndex = when {
                        seriesFinished -> 0
                        // 这一集看完了就进下一集；选集列表未知时不夹取（夹到 0 会让
                        // 「看完第 3 集」变成「继续第 1 集」，等于从头看）。
                        state.resumeCompleted ->
                            (state.resumeIndex + 1).let { next -> if (lastEpisode >= 0) next.coerceAtMost(lastEpisode) else next }
                        else -> state.resumeIndex
                    }
                    val playPosition = if (state.resumeCompleted) 0L else state.resumePosition
                    TvButton(
                        // 待上线剧（那 1 集占位、取流拿不到地址）：主按钮改预约入口，一次点击切换。
                        // 正常可播剧保持原来的播放/续播行为。
                        text = when {
                            isTrailer -> if (reserved) "取消预约" else "立即预约"
                            seriesFinished -> "从头观看"
                            state.resumeCompleted -> "继续第 ${playIndex + 1} 集"
                            state.resumeProgress != null -> "继续第 ${state.resumeIndex + 1} 集"
                            else -> "播放第 1 集"
                        },
                        onClick = {
                            if (isTrailer) onReserveToggle()
                            else onPlay(playIndex, playPosition)
                        },
                        icon = when {
                            isTrailer -> if (reserved) Icons.Rounded.Check else Icons.Rounded.Add
                            else -> Icons.Rounded.PlayArrow
                        },
                        // 待上线剧预约按钮同样高亮：它是本页唯一的主动作，不再灰成"暂不可播"。
                        tone = ButtonTone.Primary,
                        focusRequester = playFocus,
                        upFocus = backFocus.takeIf { showBack },
                        heroEmphasis = true,
                    )
                    TvButton(
                        text = if (state.favorite) "已收藏" else "加入收藏",
                        onClick = onFavorite,
                        icon = if (state.favorite) Icons.Rounded.Check else Icons.Rounded.Add,
                        tone = ButtonTone.Ghost,
                        upFocus = backFocus.takeIf { showBack },
                    )
                    if (hasCreator) {
                        TvButton(
                            text = "出品方",
                            onClick = onOpenCreator,
                            tone = ButtonTone.Ghost,
                            focusRequester = creatorChipFocus,
                            upFocus = backFocus.takeIf { showBack },
                        )
                    }
                    TvButton(
                        text = "剧评",
                        onClick = onOpenReview,
                        tone = ButtonTone.Ghost,
                        focusRequester = reviewChipFocus,
                        upFocus = backFocus.takeIf { showBack },
                    )
                }
            }
        }
    }
}

/**
 * 演职员：圆形头像横滑，选中弹出档案弹窗（简介 + 全部作品）。
 *
 * 位置在 hero 与选集之间——它描述「这部剧是什么」，属于内容本身；
 * 而选集是「看哪一集」，且会随「展开全部」从 2 行涨到十几行，
 * 排在它后面的区块会被整体推到几屏以外，用户会以为那里没有内容。
 *
 * 可聚焦：这是唯一能「从剧看到人」的入口，不给焦点等于把入口藏起来。
 * 官方 celebrities 按主演排序，横向滑到底能看到全部（21 人的剧也能翻完）。
 */
@Composable
private fun ActorSection(actors: List<Actor>, onActor: (Actor) -> Unit, sheetOpen: Boolean) {
    // 每位演员一个 requester：弹窗关掉时要把焦点还给「刚才点的那张脸」。
    // 不还的话，Dialog 关闭后焦点会落到几何搜索的起点，用户得重新从选集摸回来。
    val foci = remember(actors) { actors.associate { it.id to FocusRequester() } }
    var lastOpened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sheetOpen) {
        if (sheetOpen) return@LaunchedEffect
        val id = lastOpened ?: return@LaunchedEffect
        lastOpened = null
        val target = foci[id] ?: return@LaunchedEffect
        repeat(10) {
            if (target.tryRequestFocus()) return@LaunchedEffect
            withFrameNanos { }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = ui.gutter)) {
            SectionTitle(
                title = "演职员",
                subtitle = "共 ${actors.size} 位 · 选中查看档案与作品",
            )
        }
        Spacer(Modifier.height(d(16)))
        LazyRow(
            contentPadding = PaddingValues(horizontal = ui.gutter),
            horizontalArrangement = Arrangement.spacedBy(d(14)),
        ) {
            items(actors) { actor ->
                ActorCard(
                    actor = actor,
                    onClick = {
                        lastOpened = actor.id
                        onActor(actor)
                    },
                    focusRequester = foci[actor.id],
                )
            }
        }
    }
}

@Composable
private fun ActorCard(
    actor: Actor,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // 焦点放大一点就够：电视上 1.05 已经能看出「选中了」，再大就会和相邻头像挤在一起。
    // 与海报卡同一条缓动：默认 spring 会过冲，连续按右键时整排头像看着在抖。
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(150), label = "actorFocus")
    Column(
        Modifier
            .width(d(100))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(16)))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = d(4)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SmartImage(
            url = actor.avatar,
            modifier = Modifier
                .size(d(84))
                .clip(CircleShape)
                .border(
                    d(if (focused) 2.2f else 1.4f),
                    if (focused) Rouge.Bright else Color(0x26FFFFFF),
                    CircleShape,
                ),
            fallbackTitle = actor.name.take(1),
        )
        Spacer(Modifier.height(d(10)))
        Text(
            actor.name,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) Paper.Pure else Paper.Secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (actor.role.isNotBlank()) {
            Spacer(Modifier.height(d(2)))
            Text(
                "饰 ${actor.role}",
                style = MaterialTheme.typography.labelSmall,
                color = Paper.Tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 选集：季切换条由 [SeasonStrip] 单独渲染，这里只负责分集网格。 */
@Composable
private fun EpisodeSection(
    episodes: List<String>,
    shown: Int,
    expanded: Boolean,
    resumeIndex: Int,
    resumePosition: Long,
    episodeProgress: Map<Int, Float>,
    seasonLabel: String?,
    currentId: String,
    seasonFoci: Map<String, FocusRequester>,
    /** 展开/收起按钮的落点：收起后末尾按钮会消失，焦点必须有人接。 */
    toggleFocus: FocusRequester,
    onToggleExpand: () -> Unit,
    onPlay: (Int, Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 展开标签存在时才建立焦点链；剧集 ≤24 时没有展开按钮，不能把 focus 指向悬空 requester。
    val hasToggle = episodes.size > 24
    // 网格第 0 格：展开标签 down 落到它、它 up 回到展开标签，形成顺路的焦点闭环。
    val firstCellFocus = remember { FocusRequester() }
    Column(Modifier.padding(horizontal = ui.gutter)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(
                title = "选集",
                subtitle = listOfNotNull(seasonLabel, "共 ${episodes.size} 集").joinToString(" · "),
            )
            // 「展开全部」做成标题内联小标签：平时灰字融入排版，聚焦才点亮；
            // 与副标题留出间距，避免聚焦红框贴住「共 N 集」。
            if (hasToggle) {
                Spacer(Modifier.width(d(18)))
                ExpandToggleInline(
                    expanded = expanded,
                    onClick = onToggleExpand,
                    focusRequester = toggleFocus,
                    downFocus = firstCellFocus,
                    upFocus = seasonFoci[currentId],
                )
            }
        }
        Spacer(Modifier.height(d(16)))
        Box(Modifier.fillMaxWidth()) {
            val gap = d(10)
            val columns = if (ui.compact) 8 else 12
            val rows = episodes.take(shown).chunked(columns)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                rows.forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEachIndexed { column, _ ->
                            val index = rowIndex * columns + column
                            EpisodeCell(
                                index = index,
                                current = index == resumeIndex,
                                progress = episodeProgress[index] ?: 0f,
                                modifier = Modifier.weight(1f),
                                focusRequester = if (index == 0 && hasToggle) firstCellFocus else null,
                                upFocus = if (index == 0 && hasToggle) toggleFocus else null,
                                onClick = {
                                    val start = if (index == resumeIndex) resumePosition else 0L
                                    onPlay(index, start)
                                },
                            )
                        }
                        // 最后一行不满时用等宽占位撑住，格子宽度与满行一致。
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        // 展开后几十集会把顶部那颗「收起」推出屏幕，末尾再给一个：
        // 不然用户收起前要先滚回选集开头，几十行的滚动在电视上很折磨。
        // 这颗按钮收起后会跟着消失，所以先把焦点交给顶部那颗，再切状态。
        // 注意：展开时 shown == episodes.size，不能用 episodes.size > shown 判断，否则恒假不显示。
        if (expanded && hasToggle) {
            Spacer(Modifier.height(d(14)))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TvButton(
                    text = "收起选集",
                    onClick = {
                        onToggleExpand()
                        scope.launch {
                            withFrameNanos { }
                            toggleFocus.requestFocus()
                        }
                    },
                    tone = ButtonTone.Quiet,
                )
            }
        }
    }
}

/** 季切换条：第一季 / 第二季 / … 当前季高亮，聚焦描边，点一下直接换季。 */
@Composable
private fun SeasonStrip(
    seasons: List<SeasonEntry>,
    currentId: String,
    foci: Map<String, FocusRequester>,
    onSelect: (Series) -> Unit,
    /** 待上线季点击：一次切换预约态（立即预约/取消预约）。 */
    onReserve: (SeasonEntry) -> Unit,
    /** 当前季签按「下」要落到的目标（展开标签）；多季且有展开按钮时才传。 */
    currentDownFocus: FocusRequester? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(d(10)),
    ) {
        seasons.forEach { entry ->
            val isCurrent = entry.series.id == currentId
            // 每个待上线季都按自己的预约态显示 立即预约/取消预约，点一下即切换。
            val subscribed = entry.subscribed
            val text = when {
                entry.reservable -> if (subscribed) "${entry.label} · 取消预约" else "${entry.label} · 立即预约"
                entry.upcoming -> "${entry.label} · 待上线"
                else -> entry.label
            }
            SeasonChip(
                entry = entry,
                text = text,
                current = isCurrent,
                focusRequester = foci[entry.series.id],
                downFocus = if (isCurrent) currentDownFocus else null,
                onClick = {
                    when {
                        entry.reservable -> onReserve(entry)
                        !isCurrent -> onSelect(entry.series)
                    }
                },
            )
        }
    }
}

@Composable
private fun SeasonChip(
    entry: SeasonEntry,
    text: String,
    current: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
    downFocus: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusDownTo(downFocus)
            .clip(RoundedCornerShape(d(999)))
            .background(
                when {
                    current -> Brush.horizontalGradient(listOf(Rouge.Bright, Rouge.Deep))
                    // 待上线季用暖色底 + 虚线感描边，和可播季一眼区分。
                    entry.upcoming -> SolidColor(if (focused) Color(0x4DFFB300) else Color(0x22FFB300))
                    focused -> SolidColor(Color(0x2EFFFFFF))
                    else -> SolidColor(Color(0x12FFFFFF))
                },
            )
            .border(
                d(1.4f),
                when {
                    focused -> Rouge.Bright
                    current -> Color.Transparent
                    entry.upcoming -> Color(0x80FFB300)
                    else -> Color(0x1FFFFFFF)
                },
                RoundedCornerShape(d(999)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(20), vertical = d(10)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (current) {
            Box(Modifier.size(d(6)).clip(CircleShape).background(Color.White))
            Spacer(Modifier.width(d(8)))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                current || focused -> Paper.Pure
                entry.upcoming -> Color(0xFFFFB300)
                else -> Paper.Secondary
            },
            fontWeight = if (current || entry.upcoming) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun RelatedSection(related: List<Series>, onSeries: (Series) -> Unit) {
    Column {
        Column(Modifier.padding(horizontal = ui.gutter)) {
            SectionTitle(title = "相关推荐", subtitle = "看这部的人也在追")
            Spacer(Modifier.height(d(16)))
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = ui.gutter),
            horizontalArrangement = Arrangement.spacedBy(d(16)),
        ) {
            items(related, key = { it.id }) { series ->
                PosterCard(
                    series = series,
                    onClick = { onSeries(series) },
                    genre = series.genreLabel(),
                    episodeTotal = series.episodes.size,
                )
            }
        }
    }
}

@Composable
internal fun SectionTitle(title: String, subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(d(4))
                .height(d(20))
                .background(Brush.verticalGradient(listOf(Rouge.Bright, Rouge.Deep)), RoundedCornerShape(d(2))),
        )
        Spacer(Modifier.width(d(10)))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Paper.Primary, fontWeight = FontWeight.SemiBold)
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.width(d(12)))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
        }
    }
}

/**
 * 「展开全部 / 收起」内联标签：作为标题副标题的一部分，而不是独立按钮。
 * 平时是灰色小字，融进「选集 · 共 N 集」这一行；聚焦时点亮成淡红底 + 红描边 + 白字，
 * 并带一个下拉箭头，让遥控器用户一眼看出这里能按、按了会展开。
 * 焦点链：当前季签 ↓ 本标签 ↓ 第 1 格；第 1 格 ↑ 回本标签（由调用方用 focusProperties 串起）。
 */
@Composable
private fun ExpandToggleInline(
    expanded: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    downFocus: FocusRequester,
    upFocus: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // 轻微放大即可：这是内联文字标签，放大过头会挤到旁边的副标题。
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(150), label = "expandToggle")
    Row(
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusUpTo(upFocus)
            .focusDownTo(downFocus)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(d(8)))
            .background(if (focused) Color(0x33F2415A) else Color.Transparent)
            .border(
                d(1.2f),
                if (focused) Rouge.Bright else Color.Transparent,
                RoundedCornerShape(d(8)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(9), vertical = d(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (expanded) "收起" else "展开全部",
            style = MaterialTheme.typography.labelSmall,
            color = if (focused) Paper.Pure else Paper.Secondary,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(Modifier.width(d(2)))
        Icon(
            imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = if (focused) Paper.Pure else Paper.Tertiary,
            modifier = Modifier.size(d(12)),
        )
    }
}

@Composable
private fun EpisodeCell(
    index: Int,
    current: Boolean,
    progress: Float = 0f,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    upFocus: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusUpTo(upFocus)
            .height(d(46))
            .clip(RoundedCornerShape(d(9)))
            .background(
                when {
                    focused -> Color(0x33F2415A)
                    current -> Color(0x1FF2415A)
                    else -> Color(0x0FFFFFFF)
                },
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    current -> Rouge.Core.copy(0.5f)
                    else -> Color(0x14FFFFFF)
                },
                RoundedCornerShape(d(9)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (index + 1).toString(),
            style = MaterialTheme.typography.labelLarge,
            color = if (focused || current) Paper.Pure else Paper.Secondary,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
        )
        // 观看进度：底部一条细线标出已看比例（与播放页选集抽屉一致）。
        // <3% 不画，避免刚点开就挂一个小点；完结(>=99%)画满。
        if (progress >= 0.03f) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = d(6), vertical = d(3))
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(d(2))
                    .clip(RoundedCornerShape(d(99)))
                    .background(if (focused || current) Gold.Bright else Rouge.Bright.copy(0.8f)),
            )
        }
    }
}

// 时长格式化已统一到 ProgressText.clock：详情页原来自己有一份 formatClock，
// 「12:34 / 75:30」这类边界两个实现各修各的，迟早漂移。
