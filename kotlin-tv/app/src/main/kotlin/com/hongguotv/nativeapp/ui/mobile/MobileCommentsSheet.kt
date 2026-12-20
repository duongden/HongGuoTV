// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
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
import androidx.compose.ui.draw.rotate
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

/**
 * 回复树节点。官方 reply/list 把多层回复平铺在一个列表里，仅靠 replyToReplyId 表达层级；
 * 这里还原成树，逐层递归渲染，避免楼中楼中楼中楼全部挤在同一层显得乱。
 */
internal data class ReplyNode(
    val comment: OfficialComment,
    val depth: Int,
    val children: List<ReplyNode> = emptyList(),
)

/** 缩进封顶：再深也只缩进这么多层，防止多层回复把正文挤成窄条。 */
private const val MAX_REPLY_INDENT_DEPTH = 3

/**
 * 把扁平回复列表还原成树。
 * - replyToReplyId 为空、或指向的父回复不在本列表（分页/脏数据）→ 顶层；
 * - 检测到环（A→B→A）时用 visited 打断，避免递归栈溢出；
 * - 同层保持接口返回顺序（时间序）。
 */
internal fun buildReplyTree(replies: List<OfficialComment>): List<ReplyNode> {
    if (replies.isEmpty()) return emptyList()
    val byId = replies.associateBy { it.id }
    val childrenMap = HashMap<String, MutableList<OfficialComment>>()
    val roots = ArrayList<OfficialComment>()
    for (r in replies) {
        val parentId = r.replyToReplyId
        val parent = if (parentId.isBlank()) null else byId[parentId]
        if (parent == null || parent.id == r.id) {
            roots += r
        } else {
            childrenMap.getOrPut(parent.id) { ArrayList() } += r
        }
    }
    // 纯环（A→B→A）没有任何 root，roots 会为空，导致整组回复全不显示。
    // 用可达性找出未被任何 root 覆盖的节点（即困在环里的），各取一个作为代表提升为 root；
    // 环的打断交给下面 build 的 visiting/filter，保证环链仍能完整显示且不会无限递归。
    val reachable = HashSet<String>()
    fun markReachable(node: OfficialComment) {
        if (!reachable.add(node.id)) return
        childrenMap[node.id].orEmpty().forEach { markReachable(it) }
    }
    roots.forEach { markReachable(it) }
    for (r in replies) {
        if (r.id !in reachable) {
            roots += r
            markReachable(r)
        }
    }
    fun build(node: OfficialComment, depth: Int, visiting: Set<String>): ReplyNode {
        if (node.id in visiting) return ReplyNode(node, depth) // 环：不再展开子节点
        val nextVisiting = visiting + node.id
        val kids = childrenMap[node.id].orEmpty()
            .filter { it.id !in nextVisiting }
            .map { build(it, depth + 1, nextVisiting) }
        return ReplyNode(node, depth, kids)
    }
    return roots.map { build(it, 0, emptySet()) }
}

/**
 * 把「本地刚发出、已知父子关系」的回复合并进云端回读列表。
 *
 * 背景：官方 reply/list 回读新回复时可能暂时（甚至一直）不带 reply_to_reply_id，
 * 且刚发的回复在审核/延迟期间可能不出现在列表里。若直接用云端列表覆盖本地状态，
 * 会出现「回复了当场不显示」和「折叠重开后楼中楼掉成平级」两个现象。
 *
 * 合并规则：
 * - 云端已有同 id 的回复：只在它 replyToReplyId 为空、而本地记录了非空目标时补全，
 *   其余字段一律用云端权威值，不覆盖官方正文/点赞/时间。
 * - 云端还没有的本地回复（审核延迟）：保留在本地列表里，避免当场消失。
 * - 保持云端顺序：补全项就地更新，新增项插到最前（新回复时间最新）。
 */
internal fun mergeLocalReplies(
    cloud: List<OfficialComment>,
    local: Map<String, OfficialComment>,
): List<OfficialComment> {
    if (local.isEmpty()) return cloud
    val result = cloud.toMutableList()
    for (i in result.indices) {
        val c = result[i]
        val mine = local[c.id] ?: continue
        if (c.replyToReplyId.isBlank() && mine.replyToReplyId.isNotBlank()) {
            result[i] = c.copy(replyToReplyId = mine.replyToReplyId)
        }
    }
    val cloudIds = result.mapTo(HashSet()) { it.id }
    val missing = local.values.filter { it.id !in cloudIds }
    if (missing.isNotEmpty()) {
        result.addAll(0, missing)
    }
    return result
}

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
 * 点赞状态翻转后的新条目（纯函数，便于单测）。
 * 取消点赞时 likes 下限 0；liked 取反。云端回读未变时靠这个做乐观反馈。
 */
internal fun toggleCommentLike(comment: OfficialComment): OfficialComment = comment.copy(
    liked = !comment.liked,
    likes = (comment.likes + if (comment.liked) -1 else 1).coerceAtLeast(0),
)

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
    // 手动刷新中：驱动图标旋转 + 顶部进度条，成功后给「已刷新」提示并回顶部。
    // 与 loading 分开，因为列表已有内容时刷新不显示整屏转圈，否则用户会觉得按钮点了没反应。
    var refreshing by remember(series.id, episodeId) { mutableStateOf(false) }
    var draft by rememberSaveable(series.id, episodeId) { mutableStateOf("") }
    var sending by remember(series.id, episodeId) { mutableStateOf(false) }
    var notice by remember(series.id, episodeId) { mutableStateOf<String?>(null) }
    var deletingId by remember(series.id, episodeId) { mutableStateOf<String?>(null) }
    // 回复：当前要回复的评论（非空时底部输入框切为回复模式）。
    var replyTarget by remember(series.id, episodeId) { mutableStateOf<OfficialComment?>(null) }
    // 楼中楼中楼：回复的目标是某条回复时，记录其 id（reply_to_reply_id）；回复主评论时为空。
    var replyToId by remember(series.id, episodeId) { mutableStateOf("") }
    // 展开回复的那条评论（单开）及其回复分页状态。
    var expandedId by remember(series.id, episodeId) { mutableStateOf<String?>(null) }
    var replies by remember(series.id, episodeId) { mutableStateOf<List<OfficialComment>>(emptyList()) }
    var repliesCursor by remember(series.id, episodeId) { mutableStateOf("") }
    var repliesHasMore by remember(series.id, episodeId) { mutableStateOf(false) }
    var repliesLoading by remember(series.id, episodeId) { mutableStateOf(false) }
    var deletingReplyId by remember(series.id, episodeId) { mutableStateOf<String?>(null) }
    // 本会话内刚发出的回复（主评论 id -> (回复 id -> 完整本地条目，含发送时已知的 replyToReplyId)）。
    // 官方 reply/list 回读新回复可能丢 reply_to_reply_id，或审核延迟期间还没返回，
    // 用它补全/兜底，防止楼中楼掉成平级、以及回复了当场不显示。按主评论隔离，避免展开别的评论时串台。
    val localReplies = remember(series.id, episodeId) {
        mutableMapOf<String, MutableMap<String, OfficialComment>>()
    }
    // 正在提交点赞的评论 id 集合：防止连点导致 likes 反复 ±1、状态错乱。
    // 用 State 包裹，提交期间 enabled 会实时变为 false，视觉上也能防连点。
    var likingIds by remember(series.id, episodeId) { mutableStateOf(setOf<String>()) }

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
        // 进入时 refreshing=true 说明这次是手动点刷新触发的（首次进入为 false），
        // 用它区分「首次加载」与「手动刷新」，避免首次进入也弹「已刷新」。
        val wasManualRefresh = refreshing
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
            refreshing = false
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
            // 手动刷新：即便数据没变也回顶部 + 明确提示，避免用户以为按钮没反应。
            if (wasManualRefresh) {
                runCatching { listState.scrollToItem(0) }
                notice = "已刷新"
            }
            refreshing = false
            CrashReporter.log(
                "COMMENT",
                "首页加载成功 series=${series.id} vid=$targetVid count=${page.items.size} total=$total manual=$wasManualRefresh",
            )
        }.onFailure {
            error = "评论加载失败，请稍后重试"
            loading = false
            refreshing = false
            if (wasManualRefresh) notice = "刷新失败，请稍后重试"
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

    suspend fun fetchReplies(commentId: String, append: Boolean) {
        if (repliesLoading) return
        repliesLoading = true
        val reqCursor = if (append) repliesCursor else ""
        val page = runCatching { vm.officialRepliesPage(series.id, vid, commentId, reqCursor) }.getOrNull()
        if (page != null) {
            if (append) {
                val seen = replies.mapTo(HashSet()) { it.id }
                replies = replies + page.items.filter { seen.add(it.id) }
            } else {
                // 首屏（含折叠重开）：用本地记录补全云端回读，防止楼中楼掉成平级，
                // 并保住审核延迟期间云端还没返回的本地新回复。
                replies = mergeLocalReplies(page.items, localReplies[commentId].orEmpty())
            }
            repliesCursor = page.nextCursor
            repliesHasMore = page.hasMore && page.items.isNotEmpty()
        }
        repliesLoading = false
    }

    fun toggleReplies(comment: OfficialComment) {
        if (expandedId == comment.id) {
            expandedId = null
            replies = emptyList()
            repliesCursor = ""
            repliesHasMore = false
            return
        }
        expandedId = comment.id
        replies = emptyList()
        repliesCursor = ""
        repliesHasMore = false
        scope.launch { fetchReplies(comment.id, append = false) }
    }

    fun deleteOwnReply(commentId: String, reply: OfficialComment) {
        if (deletingReplyId != null || reply.id.isBlank()) return
        deletingReplyId = reply.id
        notice = null
        scope.launch {
            val ok = runCatching { vm.deleteOfficialComment(reply.id, "reply") }.getOrDefault(false)
            if (ok) {
                replies = replies.filterNot { it.id == reply.id }
                // 同步移除本地记录，防止下次重拉时被当作「审核延迟缺失项」重新加回。
                localReplies[commentId]?.remove(reply.id)
                items = items.map {
                    if (it.id == commentId) it.copy(replies = (it.replies - 1).coerceAtLeast(0)) else it
                }
                notice = "回复已删除"
            } else {
                notice = "删除失败，请稍后重试"
            }
            deletingReplyId = null
        }
    }

    /**
     * 点赞 / 取消点赞。乐观翻转 items/replies/localReplies 三处的目标条目，
     * 提交失败则整体回滚到原条目，未登录则拉起登录面板。
     */
    fun toggleLike(comment: OfficialComment) {
        if (comment.id.isBlank() || comment.id in likingIds) return
        if (!signedIn) {
            onRequestLogin()
            return
        }
        likingIds = likingIds + comment.id
        val updated = toggleCommentLike(comment)
        items = items.map { if (it.id == comment.id) updated else it }
        replies = replies.map { if (it.id == comment.id) updated else it }
        localReplies.forEach { (_, m) ->
            if (m.containsKey(comment.id)) m[comment.id] = updated
        }
        scope.launch {
            val ok = runCatching { vm.setOfficialCommentLiked(comment.id, updated.liked) }.getOrDefault(false)
            if (!ok) {
                items = items.map { if (it.id == comment.id) comment else it }
                replies = replies.map { if (it.id == comment.id) comment else it }
                localReplies.forEach { (_, m) ->
                    if (m.containsKey(comment.id)) m[comment.id] = comment
                }
                notice = "点赞失败，请稍后重试"
            }
            likingIds = likingIds - comment.id
        }
    }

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
        val target = replyTarget
        sending = true
        notice = null
        scope.launch {
            val result = runCatching {
                if (target != null) vm.replyOfficialComment(series.id, vid, target.id, text, replyToId)
                else vm.publishOfficialComment(series.id, vid, text)
            }
            result.onSuccess { id ->
                if (draft == submitted) draft = ""
                if (target != null) {
                    // 回复：退出回复模式，展开该评论的回复并把本地一条立刻补进去，再后台对齐云端。
                    val sentReplyToId = replyToId
                    replyTarget = null
                    replyToId = ""
                    items = items.map {
                        if (it.id == target.id) it.copy(replies = it.replies + 1) else it
                    }
                    if (expandedId != target.id) {
                        expandedId = target.id
                        replies = emptyList()
                        repliesCursor = ""
                        repliesHasMore = false
                    }
                    val local = OfficialComment(
                        id = id.ifBlank { "local-reply-${System.currentTimeMillis()}" },
                        text = text,
                        author = "我",
                        createdAt = System.currentTimeMillis() / 1000L,
                        own = true,
                        replyToReplyId = sentReplyToId,
                    )
                    // 登记到本地记录：折叠重开/重拉云端时用它补全父子关系、兜底审核延迟的新回复。
                    localReplies.getOrPut(target.id) { mutableMapOf() }[local.id] = local
                    if (replies.none { it.id == local.id }) replies = listOf(local) + replies
                    notice = "回复已发布"
                    val page = runCatching { vm.officialRepliesPage(series.id, vid, target.id, "") }.getOrNull()
                    if (page != null && page.items.isNotEmpty()) {
                        // 不再无条件覆盖：合并本地记录，防止新回复被抹掉或楼中楼掉成平级。
                        replies = mergeLocalReplies(page.items, localReplies[target.id].orEmpty())
                        repliesCursor = page.nextCursor
                        repliesHasMore = page.hasMore && page.items.isNotEmpty()
                    }
                } else {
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
                }
            }.onFailure {
                notice = if (target != null) "回复失败，请稍后重试" else "发表失败，请稍后重试"
            }
            sending = false
        }
    }

    fun deleteOwnComment(comment: OfficialComment) {
        if (deletingId != null || comment.id.isBlank()) return
        deletingId = comment.id
        notice = null
        scope.launch {
            val ok = runCatching { vm.deleteOfficialComment(comment.id, "comment") }.getOrDefault(false)
            if (ok) {
                items = items.filterNot { it.id == comment.id }
                total = (total - 1).coerceAtLeast(items.size)
                onTotalChanged(total)
                notice = "评论已删除"
            } else {
                notice = "删除失败，请稍后重试"
            }
            deletingId = null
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
                val refreshRotation by animateFloatAsState(
                    targetValue = if (refreshing) 360f else 0f,
                    animationSpec = if (refreshing) infiniteRepeatable(tween(900)) else tween(0),
                    label = "commentRefreshRotation",
                )
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(enabled = !loading) {
                            refreshing = true
                            reloadToken++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        "刷新评论",
                        tint = if (refreshing) MobileColors.AccentText else MobileColors.InkSoft,
                        modifier = Modifier.size(17.dp).rotate(refreshRotation),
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
                                .clickable {
                                    refreshing = true
                                    reloadToken++
                                }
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
                            CommentRow(
                                comment = comment,
                                deleting = deletingId == comment.id,
                                onDelete = if (comment.own && comment.id.isNotBlank()) {
                                    { deleteOwnComment(comment) }
                                } else null,
                                expanded = expandedId == comment.id,
                                replies = if (expandedId == comment.id) replies else emptyList(),
                                repliesLoading = expandedId == comment.id && repliesLoading,
                                repliesHasMore = expandedId == comment.id && repliesHasMore,
                                deletingReplyId = deletingReplyId,
                                onReply = {
                                    if (signedIn) {
                                        replyTarget = comment
                                        replyToId = ""   // 直接回复主评论
                                        notice = null
                                    } else {
                                        onRequestLogin()
                                    }
                                },
                                onToggleReplies = { toggleReplies(comment) },
                                onLoadMoreReplies = {
                                    if (!repliesLoading) scope.launch { fetchReplies(comment.id, append = true) }
                                },
                                onDeleteReply = { reply -> deleteOwnReply(comment.id, reply) },
                                onReplyToReply = { reply ->
                                    if (signedIn) {
                                        replyTarget = comment
                                        replyToId = reply.id   // 回复这条回复（楼中楼中楼）
                                        notice = null
                                    } else {
                                        onRequestLogin()
                                    }
                                },
                                replyAuthorOf = { rid -> replies.firstOrNull { it.id == rid }?.author.orEmpty() },
                                activeReplyToId = replyToId,
                                onLike = { toggleLike(comment) },
                                liking = comment.id in likingIds,
                                onLikeReply = { reply -> toggleLike(reply) },
                                likingReplyIds = likingIds,
                            )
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
                    val succeeded = notice.orEmpty().let {
                        it.contains("已发表") || it.contains("已发布") || it.contains("已删除") || it.contains("已刷新")
                    }
                    Text(
                        notice.orEmpty(),
                        color = if (succeeded) MobileColors.AccentText else MobileColors.Muted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                replyTarget?.let { target ->
                    // 楼中楼回复时显示被回复的那条回复作者；直接回复主评论则用主评论作者。
                    val mentionName = if (replyToId.isNotBlank()) {
                        replies.firstOrNull { it.id == replyToId }?.author.orEmpty().ifBlank { "红果用户" }
                    } else {
                        target.author.ifBlank { "红果用户" }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "回复 @$mentionName",
                            color = MobileColors.Muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "取消回复",
                            color = MobileColors.AccentText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { replyTarget = null; replyToId = "" }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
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
                                        val mention = if (replyToId.isNotBlank()) {
                                            replies.firstOrNull { it.id == replyToId }?.author.orEmpty().ifBlank { "红果用户" }
                                        } else {
                                            replyTarget?.author.orEmpty().ifBlank { "红果用户" }
                                        }
                                        Text(
                                            if (replyTarget != null) "回复 @$mention…" else "写下本集评论…",
                                            color = MobileColors.Subtle,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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

/**
 * 点赞图标按钮：未点赞空心、已点赞实心主题色，点击有 ripple 与明确点击区域。
 * [onClick] 为空时仅作静态展示（兼容只读场景）；[compact] 用于楼中楼回复的更小尺寸。
 */
@Composable
private fun LikeButton(
    likes: Int,
    liked: Boolean,
    compact: Boolean,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
) {
    val color = if (liked) MobileColors.AccentText else MobileColors.Muted
    val iconSize = if (compact) 13.dp else 15.dp
    val fontSize = if (compact) 10.sp else 11.sp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 3.dp, vertical = 3.dp),
    ) {
        Icon(
            imageVector = if (liked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
            contentDescription = if (liked) "取消点赞" else "点赞",
            tint = color,
            modifier = Modifier.size(iconSize),
        )
        if (likes > 0) {
            Text(formatCompactCount(likes), color = color, fontSize = fontSize, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun CommentRow(
    comment: OfficialComment,
    deleting: Boolean = false,
    onDelete: (() -> Unit)? = null,
    expanded: Boolean = false,
    replies: List<OfficialComment> = emptyList(),
    repliesLoading: Boolean = false,
    repliesHasMore: Boolean = false,
    deletingReplyId: String? = null,
    onReply: (() -> Unit)? = null,
    onToggleReplies: (() -> Unit)? = null,
    onLoadMoreReplies: (() -> Unit)? = null,
    onDeleteReply: ((OfficialComment) -> Unit)? = null,
    onReplyToReply: ((OfficialComment) -> Unit)? = null,
    /** 回复列表里每条回复的作者名，用于「回复 @xxx」提示；key=replyId。 */
    replyAuthorOf: (String) -> String = { "" },
    /** 当前正在回复的回复 id，用于高亮目标行。 */
    activeReplyToId: String = "",
    /** 主评论点赞；liking 表示正在提交，用于临时锁定防连点。 */
    onLike: (() -> Unit)? = null,
    liking: Boolean = false,
    /** 楼中楼回复点赞；likingReplyIds 为正在提交的回复 id 集合。 */
    onLikeReply: ((OfficialComment) -> Unit)? = null,
    likingReplyIds: Set<String> = emptySet(),
) {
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
            // 操作行：点赞（图标按钮）+ 回复 + 展开回复。三者都带明确点击区域与语义色。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                LikeButton(
                    likes = comment.likes,
                    liked = comment.liked,
                    compact = false,
                    enabled = !liking,
                    onClick = onLike,
                )
                if (onReply != null) {
                    Text(
                        "回复",
                        color = MobileColors.InkSoft,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onReply)
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
                if (onToggleReplies != null && (comment.replies > 0 || expanded)) {
                    Text(
                        if (expanded) "收起回复" else "${formatCompactCount(comment.replies)} 条回复",
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleReplies)
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
            // 展开的回复列表（单开，只显示当前评论的回复）。
            if (expanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MobileColors.Cream)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (repliesLoading && replies.isEmpty()) {
                        Text("正在加载回复…", color = MobileColors.Muted, fontSize = 11.5.sp)
                    }
                    if (!repliesLoading && replies.isEmpty()) {
                        Text("还没有回复，来说一句吧", color = MobileColors.Muted, fontSize = 11.5.sp)
                    }
                    // 还原成树后递归渲染：逐层缩进，层级一目了然。
                    val replyTree = remember(replies) { buildReplyTree(replies) }
                    replyTree.forEach { node ->
                        ReplyNodeRow(
                            node = node,
                            replyAuthorOf = replyAuthorOf,
                            deletingReplyId = deletingReplyId,
                            onDeleteReply = onDeleteReply,
                            onReplyToReply = onReplyToReply,
                            activeReplyToId = activeReplyToId,
                            onLikeReply = onLikeReply,
                            likingReplyIds = likingReplyIds,
                        )
                    }
                    if (repliesHasMore && !repliesLoading && onLoadMoreReplies != null) {
                        Text(
                            "加载更多回复",
                            color = MobileColors.AccentText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onLoadMoreReplies)
                                .padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
        if (onDelete != null) {
            Box(
                Modifier
                    .align(Alignment.CenterVertically)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !deleting, onClick = onDelete)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Text(
                    if (deleting) "删除中" else "删除",
                    color = if (deleting) MobileColors.Subtle else MobileColors.Danger,
                    fontSize = 11.5.sp,
                )
            }
        }
    }
}

/**
 * 递归渲染一个回复节点：左侧按层级缩进 + 细竖线，正文行 + 子回复。
 * 层级缩进封顶，超过后靠「回复 @xxx」引用文字继续表达关系，避免正文被挤窄。
 */
@Composable
private fun ReplyNodeRow(
    node: ReplyNode,
    replyAuthorOf: (String) -> String,
    deletingReplyId: String?,
    onDeleteReply: ((OfficialComment) -> Unit)?,
    onReplyToReply: ((OfficialComment) -> Unit)?,
    activeReplyToId: String,
    onLikeReply: ((OfficialComment) -> Unit)? = null,
    likingReplyIds: Set<String> = emptySet(),
) {
    val indent = (node.depth.coerceAtMost(MAX_REPLY_INDENT_DEPTH) * 12).dp
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.width(indent))
        if (node.depth > 0 && node.depth <= MAX_REPLY_INDENT_DEPTH) {
            // 层级连线：让多层回复的从属关系一眼可见。
            Box(
                Modifier
                    .width(1.5.dp)
                    .heightIn(min = 28.dp)
                    .background(MobileColors.Line)
            )
            Spacer(Modifier.width(7.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .padding(top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReplyRow(
                reply = node.comment,
                replyToAuthor = node.comment.replyToReplyId.let { rid ->
                    if (rid.isBlank()) "" else replyAuthorOf(rid).ifBlank { "上一条回复" }
                },
                deleting = deletingReplyId == node.comment.id,
                highlighted = activeReplyToId.isNotBlank() && activeReplyToId == node.comment.id,
                onDelete = if (node.comment.own && node.comment.id.isNotBlank() && onDeleteReply != null) {
                    { onDeleteReply.invoke(node.comment) }
                } else null,
                onReply = if (onReplyToReply != null) {
                    { onReplyToReply.invoke(node.comment) }
                } else null,
                onLike = if (onLikeReply != null) {
                    { onLikeReply.invoke(node.comment) }
                } else null,
                liking = node.comment.id in likingReplyIds,
            )
            node.children.forEach { child ->
                ReplyNodeRow(
                    node = child,
                    replyAuthorOf = replyAuthorOf,
                    deletingReplyId = deletingReplyId,
                    onDeleteReply = onDeleteReply,
                    onReplyToReply = onReplyToReply,
                    activeReplyToId = activeReplyToId,
                    onLikeReply = onLikeReply,
                    likingReplyIds = likingReplyIds,
                )
            }
        }
    }
}

@Composable
private fun ReplyRow(
    reply: OfficialComment,
    replyToAuthor: String = "",
    deleting: Boolean = false,
    highlighted: Boolean = false,
    onDelete: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    onLike: (() -> Unit)? = null,
    liking: Boolean = false,
) {
    val bg = if (highlighted) MobileColors.SoftAccent else Color.Transparent
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    reply.author.ifBlank { "红果用户" },
                    color = MobileColors.InkSoft,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (reply.own) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .padding(horizontal = 4.dp, vertical = 0.5.dp),
                    ) {
                        Text("我", color = MobileColors.AccentText, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val whenText = remember(reply.createdAt) { formatCommentTime(reply.createdAt) }
                if (whenText.isNotBlank()) {
                    Text(whenText, color = MobileColors.Subtle, fontSize = 10.sp)
                }
            }
            // 「回复 @xxx」单独一行，紧跟被回复者标注，层级关系明确。
            if (replyToAuthor.isNotBlank()) {
                Text(
                    "回复 @$replyToAuthor",
                    color = MobileColors.Muted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                reply.text,
                color = MobileColors.Ink,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            if (onLike != null || onReply != null || onDelete != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    LikeButton(
                        likes = reply.likes,
                        liked = reply.liked,
                        compact = true,
                        enabled = !liking,
                        onClick = onLike,
                    )
                    if (onReply != null) {
                        Text(
                            "回复",
                            color = MobileColors.AccentText,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onReply)
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                        )
                    }
                    if (onDelete != null) {
                        Text(
                            if (deleting) "删除中" else "删除",
                            color = if (deleting) MobileColors.Subtle else MobileColors.Danger,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !deleting, onClick = onDelete)
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                        )
                    }
                }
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
