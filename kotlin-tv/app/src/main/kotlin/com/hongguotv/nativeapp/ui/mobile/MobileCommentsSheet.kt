// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.OfficialComment
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.ui.data.AppViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_COMMENT_LENGTH = 200

/** 暗场首页打开评论弹框所需的目标信息。 */
data class MobileCommentTarget(
    val series: Series,
    val episodeId: String,
    val total: Int,
    /** 当前集号（1 起），用于弹窗标题的「第 N 集」标签；0 表示未知则不显示。 */
    val episodeNumber: Int = 0,
    val onTotalChanged: (Int) -> Unit = {},
    /**
     * 实时读取当前集（视频ID, 集号）。第二层播放页传入读取 session 的 lambda，
     * 评论弹窗打开期间若切集（自动连播/手动），Sheet 会观察此值自动刷新标题与列表。
     * 第一层 feed 不传（评论绑定打开时的那一部，feed 切剧需要重新点开评论）。
     */
    val watchCurrentEpisode: (() -> Pair<String, Int>)? = null,
)

/** 数量简写：1.2万 / 3.4亿，列表与行动作列共用。 */
internal fun formatCompactCount(count: Int): String = when {
    count >= 100_000_000 -> {
        val tenths = (count + 5_000_000) / 10_000_000
        if (tenths % 10 == 0) "${tenths / 10}亿" else "${tenths / 10}.${tenths % 10}亿"
    }
    count >= 10_000 -> {
        val tenths = (count + 500) / 1_000
        if (tenths % 10 == 0) "${tenths / 10}万" else "${tenths / 10}.${tenths % 10}万"
    }
    else -> count.toString()
}

/**
 * 本集评论底部弹框：列表分页、下拉刷新式重载、登录后发表。
 * 挂在 MobileApp 根层，保证盖住底部导航栏；拉起账号面板时账号面板又盖在它上面。
 */
@Composable
internal fun MobileCommentsSheet(
    vm: AppViewModel,
    series: Series,
    episodeId: String,
    episodeNumber: Int,
    initialTotal: Int,
    signedIn: Boolean,
    onRequestLogin: () -> Unit,
    onTotalChanged: (Int) -> Unit,
    onDismiss: () -> Unit,
    watchCurrentEpisode: (() -> Pair<String, Int>)? = null,
) {
    PlaybackDiagnostics.event(
        "COMMENT_UI",
        "MobileCommentsSheet 组合进入 series=${series.id} ep=$episodeId total=$initialTotal",
    )
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // 当前正在看的集（视频ID + 集号）。第二层切集时由 watchCurrentEpisode 驱动更新，
    // 触发下面以 epKey 为 key 的首屏加载 effect 重新拉本集评论 + 标题跟着变。
    var epId by remember(series.id, episodeId) { mutableStateOf(episodeId) }
    var epNo by remember(series.id, episodeNumber) { mutableIntStateOf(episodeNumber) }
    var vid by remember(series.id, episodeId) { mutableStateOf(episodeId) }
    var items by remember(series.id, episodeId) { mutableStateOf<List<OfficialComment>>(emptyList()) }
    var total by remember(series.id, episodeId) { mutableIntStateOf(initialTotal.coerceAtLeast(0)) }
    var cursor by remember(series.id, episodeId) { mutableStateOf("") }
    var hasMore by remember(series.id, episodeId) { mutableStateOf(false) }
    var loading by remember(series.id, episodeId) { mutableStateOf(true) }
    var loadingMore by remember(series.id, episodeId) { mutableStateOf(false) }
    var error by remember(series.id, episodeId) { mutableStateOf<String?>(null) }
    var reloadToken by remember(series.id, episodeId) { mutableIntStateOf(0) }
    var draft by rememberSaveable(series.id, episodeId) { mutableStateOf("") }
    var sending by remember(series.id, episodeId) { mutableStateOf(false) }
    var notice by remember(series.id, episodeId) { mutableStateOf<String?>(null) }

    // 第二层：评论弹窗开着时切集（自动连播/手动），实时同步当前集并原地刷新。
    // 用 rememberUpdatedState 持有 lambda，避免 lambda 实例变化重启观察。
    val watchEpisode by rememberUpdatedState(watchCurrentEpisode)
    LaunchedEffect(series.id) {
        val watch = watchEpisode ?: return@LaunchedEffect
        snapshotFlow { watch() }
            .distinctUntilChanged()
            .collect { (newId, newNo) ->
                if (newId.isNotBlank() && (newId != epId || newNo != epNo)) {
                    CrashReporter.log(
                        "COMMENT",
                        "切集自动刷新 series=${series.id} 旧=$epId/$epNo 新=$newId/$newNo",
                    )
                    epId = newId
                    epNo = newNo
                    vid = newId
                    runCatching { listState.scrollToItem(0) }
                }
            }
    }

    LaunchedEffect(series.id, epId, reloadToken) {
        loading = true
        error = null
        loadingMore = false
        var targetVid = epId
        if (targetVid.isBlank()) {
            targetVid = runCatching { vm.playbackDetail(series)?.episodes?.firstOrNull().orEmpty() }
                .getOrDefault("")
        }
        vid = targetVid
        if (targetVid.isBlank()) {
            loading = false
            error = "暂时无法读取本集评论"
            CrashReporter.log("COMMENT", "vid为空 series=${series.id} episodeId=$episodeId 无法加载评论")
            return@LaunchedEffect
        }
        val result = runCatching { vm.officialCommentsPage(series.id, targetVid, "") }
        result.onSuccess { page ->
            items = page.items
            cursor = page.nextCursor
            hasMore = page.hasMore && page.items.isNotEmpty()
            total = if (page.total > 0) page.total else page.items.size
            onTotalChanged(total)
            loading = false
            CrashReporter.log(
                "COMMENT",
                "首页加载成功 series=${series.id} vid=$targetVid count=${page.items.size} total=$total",
            )
        }.onFailure {
            error = "评论加载失败，请稍后重试"
            loading = false
            CrashReporter.log(
                "COMMENT",
                "首页加载失败 series=${series.id} vid=$targetVid err=${it.javaClass.simpleName}:${it.message}",
            )
        }
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore || vid.isBlank() || cursor.isBlank()) return
        val requestCursor = cursor
        loadingMore = true
        scope.launch {
            val result = runCatching { vm.officialCommentsPage(series.id, vid, requestCursor) }
            result.onSuccess { page ->
                val seen = items.mapTo(HashSet()) { it.id }
                items = items + page.items.filter { seen.add(it.id) }
                cursor = page.nextCursor
                hasMore = page.hasMore && page.items.isNotEmpty()
                if (page.total > 0) {
                    total = page.total
                    onTotalChanged(total)
                }
            }
            loadingMore = false
        }
    }

    // 触底自动续页
    LaunchedEffect(listState, items.size, hasMore, loadingMore, loading) {
        if (loading || !hasMore) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (items.isNotEmpty() && last >= items.size - 3) loadMore()
            }
    }

    val trimmed = draft.trim()
    val length = trimmed.codePointCount(0, trimmed.length)
    val canSend = signedIn && !sending && length in 1..MAX_COMMENT_LENGTH

    fun send() {
        if (sending) return
        if (!signedIn) {
            onRequestLogin()
            return
        }
        if (trimmed.isEmpty()) return
        if (length > MAX_COMMENT_LENGTH) {
            notice = "评论最多 $MAX_COMMENT_LENGTH 字"
            return
        }
        if (vid.isBlank()) {
            notice = "评论还在加载中，请稍后再试"
            return
        }
        val submitted = draft
        val text = trimmed
        sending = true
        notice = null
        scope.launch {
            val result = runCatching { vm.publishOfficialComment(series.id, vid, text) }
            result.onSuccess { id ->
                if (draft == submitted) draft = ""
                // 重新拉首屏，让发表的内容立刻出现在列表里；拉取失败则本地补一条。
                val page = runCatching { vm.officialCommentsPage(series.id, vid, "") }.getOrNull()
                if (page != null && page.items.isNotEmpty()) {
                    items = page.items
                    cursor = page.nextCursor
                    hasMore = page.hasMore && page.items.isNotEmpty()
                    total = if (page.total > 0) page.total else page.items.size
                } else {
                    val local = OfficialComment(
                        id = id.ifBlank { "local-${System.currentTimeMillis()}" },
                        text = text,
                        author = "我",
                        createdAt = System.currentTimeMillis() / 1000L,
                        own = true,
                    )
                    items = listOf(local) + items
                    total += 1
                }
                onTotalChanged(total)
                notice = "评论已发表"
                runCatching { listState.animateScrollToItem(0) }
            }.onFailure {
                notice = "发表失败，请稍后重试"
            }
            sending = false
        }
    }

    BackHandler(enabled = !sending) { onDismiss() }

    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .background(Color(0xA6000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                onDismiss()
            },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.74f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {}
                .navigationBarsPadding(),
        ) {
            // 顶部拖动条
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 9.dp),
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
                    .padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "本集评论",
                            color = MobileColors.Ink,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (epNo > 0) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(MobileColors.SoftAccent)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    "第 $epNo 集",
                                    color = MobileColors.AccentText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    if (total > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "共 $total 条",
                            color = MobileColors.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(enabled = !loading) { reloadToken++ },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        "刷新评论",
                        tint = if (loading) MobileColors.Subtle else MobileColors.InkSoft,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(enabled = !sending, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        "关闭评论",
                        tint = MobileColors.InkSoft,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    loading && items.isEmpty() -> Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(
                            Modifier.size(22.dp),
                            strokeWidth = 2.2.dp,
                            color = MobileColors.Accent,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("正在加载评论…", color = MobileColors.Muted, fontSize = 12.5.sp)
                    }

                    error != null && items.isEmpty() -> Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("评论加载失败", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(error.orEmpty(), color = MobileColors.Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(14.dp))
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .border(1.dp, MobileColors.Line, CircleShape)
                                .clickable { reloadToken++ }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            Text("重新加载", color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    items.isEmpty() -> Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("还没有评论", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (signedIn) "来发表第一条评论吧" else "登录账号后来说两句吧",
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                        )
                    }

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 10.dp),
                    ) {
                        items(items, key = { it.id }) { comment ->
                            CommentRow(comment)
                        }
                        if (loadingMore) {
                            item {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("正在加载更多…", color = MobileColors.Muted, fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 底部评论输入区
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.7.dp)
                    .background(MobileColors.Line),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (notice != null) {
                    Text(
                        notice.orEmpty(),
                        color = if (notice == "评论已发表") MobileColors.AccentText else MobileColors.Muted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val shape = RoundedCornerShape(21.dp)
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(shape)
                            .background(MobileColors.Cream)
                            .border(1.dp, MobileColors.Line, shape)
                            .clickable(enabled = !signedIn) { onRequestLogin() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (signedIn) {
                            BasicTextField(
                                value = draft,
                                onValueChange = {
                                    draft = it.take(MAX_COMMENT_LENGTH + 40)
                                    notice = null
                                },
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    color = MobileColors.Ink,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                ),
                                cursorBrush = SolidColor(MobileColors.Accent),
                                maxLines = 3,
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (draft.isEmpty()) {
                                        Text("写下本集评论…", color = MobileColors.Subtle, fontSize = 13.5.sp)
                                    }
                                    inner()
                                },
                            )
                            if (draft.isNotEmpty()) {
                                Text(
                                    "$length/$MAX_COMMENT_LENGTH",
                                    color = if (length > MAX_COMMENT_LENGTH) MobileColors.Danger else MobileColors.Subtle,
                                    fontSize = 10.5.sp,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        } else {
                            Text("登录后可发表评论", color = MobileColors.Subtle, fontSize = 13.5.sp)
                        }
                    }
                    val sendBg = if (canSend) MobileColors.Accent else MobileColors.Cream
                    val sendFg = if (canSend) Color.White else MobileColors.Muted
                    Box(
                        Modifier
                            .height(42.dp)
                            .clip(CircleShape)
                            .background(sendBg)
                            .border(
                                1.dp,
                                if (canSend) Color.Transparent else MobileColors.Line,
                                CircleShape,
                            )
                            .clickable(enabled = !sending) {
                                if (!signedIn) onRequestLogin() else send()
                            }
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (sending) {
                            CircularProgressIndicator(
                                Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = sendFg,
                            )
                        } else {
                            Text(
                                if (signedIn) "发送" else "登录",
                                color = sendFg,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: OfficialComment) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MobileImage(
            url = comment.avatar,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape),
            fallback = comment.author,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    comment.author.ifBlank { "红果用户" },
                    color = MobileColors.InkSoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (comment.own) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text("我", color = MobileColors.AccentText, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val whenText = remember(comment.createdAt) { formatCommentTime(comment.createdAt) }
                if (whenText.isNotBlank()) {
                    Text(whenText, color = MobileColors.Subtle, fontSize = 10.5.sp)
                }
            }
            Text(
                comment.text,
                color = MobileColors.Ink,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            if (comment.likes > 0) {
                Spacer(Modifier.height(1.dp))
                Text(
                    "${formatCompactCount(comment.likes)} 赞",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

private fun formatCommentTime(createdAt: Long): String {
    if (createdAt <= 0L) return ""
    val millis = if (createdAt < 1_000_000_000_000L) createdAt * 1000L else createdAt
    val delta = System.currentTimeMillis() - millis
    val day = 86_400_000L
    return when {
        delta in 0 until 60_000L -> "刚刚"
        delta < 3_600_000L -> "${delta / 60_000L} 分钟前"
        delta < day -> "${delta / 3_600_000L} 小时前"
        delta < 30 * day -> "${delta / day} 天前"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(millis))
    }
}
