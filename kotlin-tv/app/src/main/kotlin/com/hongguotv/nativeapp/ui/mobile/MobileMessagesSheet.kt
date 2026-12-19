// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.CloudMessage
import com.hongguotv.core.CloudMessageCounts
import com.hongguotv.nativeapp.ui.data.AppViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MESSAGE_GROUPS = listOf(
    10 to "全部",
    2 to "评论",
    3 to "赞",
    1 to "@我",
)

/** 消息中心底部弹窗：未读分组 + 消息列表分页。 */
@Composable
internal fun MobileMessagesSheet(
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var group by remember { mutableIntStateOf(10) }
    var items by remember { mutableStateOf<List<CloudMessage>>(emptyList()) }
    var counts by remember { mutableStateOf(CloudMessageCounts()) }
    var cursor by remember { mutableStateOf("") }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(group, reloadToken) {
        loading = true
        error = null
        val unread = runCatching { vm.messageUnread() }.getOrNull()
        if (unread != null) counts = unread
        val page = runCatching { vm.messages(group, "") }.getOrNull()
        if (page != null) {
            items = page.items
            cursor = page.nextCursor
            hasMore = page.hasMore && page.items.isNotEmpty()
        } else {
            items = emptyList()
            hasMore = false
            error = "消息加载失败，请稍后重试"
        }
        loading = false
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore || cursor.isBlank()) return
        val nextCursor = cursor
        loadingMore = true
        scope.launch {
            val page = runCatching { vm.messages(group, nextCursor) }.getOrNull()
            if (page != null) {
                val seen = items.mapTo(HashSet()) { it.id }
                items = items + page.items.filter { seen.add(it.id) }
                cursor = page.nextCursor
                hasMore = page.hasMore && page.items.isNotEmpty()
            } else {
                hasMore = false
            }
            loadingMore = false
        }
    }

    BackHandler { onDismiss() }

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
                .fillMaxHeight(0.8f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {}
                .navigationBarsPadding(),
        ) {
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
                    Text("消息中心", color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (counts.total > 0) {
                        Text("未读 ${counts.total}", color = MobileColors.Muted, fontSize = 11.sp)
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
                    Icon(Icons.Rounded.Refresh, "刷新消息", tint = if (loading) MobileColors.Subtle else MobileColors.InkSoft, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, "关闭消息", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MESSAGE_GROUPS.forEach { (id, label) ->
                    val active = group == id
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) MobileColors.SoftAccent else MobileColors.Cream)
                            .clickable { group = id }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (active) MobileColors.AccentText else MobileColors.Muted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    loading && items.isEmpty() -> Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.2.dp, color = MobileColors.Accent)
                        Spacer(Modifier.height(10.dp))
                        Text("正在加载消息…", color = MobileColors.Muted, fontSize = 12.5.sp)
                    }

                    error != null && items.isEmpty() -> Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("消息加载失败", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(error.orEmpty(), color = MobileColors.Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(MobileColors.Cream)
                                .clickable { reloadToken++ }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            Text("重新加载", color = MobileColors.Ink, fontSize = 13.sp)
                        }
                    }

                    items.isEmpty() -> Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("暂无消息", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text("评论、点赞与粉丝互动会出现在这里", color = MobileColors.Muted, fontSize = 12.sp)
                    }

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 10.dp),
                    ) {
                        items(items, key = { it.id }) { message -> MessageRow(message) }
                        if (hasMore) {
                            item {
                                LaunchedEffect(items.size) { loadMore() }
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (loadingMore) "正在加载更多…" else "上滑加载更多", color = MobileColors.Muted, fontSize = 11.5.sp)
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
private fun MessageRow(message: CloudMessage) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MobileImage(
            url = message.senderAvatar,
            modifier = Modifier.size(34.dp).clip(CircleShape),
            fallback = message.senderName,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message.senderName.ifBlank { "红果用户" },
                    color = MobileColors.InkSoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val whenText = remember(message.createdAt) { formatMessageTime(message.createdAt) }
                if (whenText.isNotBlank()) {
                    Text(whenText, color = MobileColors.Subtle, fontSize = 10.5.sp)
                }
            }
            if (message.content.isNotBlank()) {
                Text(message.content, color = MobileColors.Ink, fontSize = 13.5.sp, lineHeight = 19.sp)
            }
            if (message.quote.isNotBlank()) {
                Text("「${message.quote}」", color = MobileColors.Muted, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun formatMessageTime(createdAt: Long): String {
    if (createdAt <= 0L) return ""
    val millis = if (createdAt < 1_000_000_000_000L) createdAt * 1000L else createdAt
    val delta = System.currentTimeMillis() - millis
    val day = 86_400_000L
    return when {
        delta in 0 until 60_000L -> "刚刚"
        delta < 3_600_000L -> "${delta / 60_000L} 分钟前"
        delta < day -> "${delta / 3_600_000L} 小时前"
        delta < 30 * day -> "${delta / day} 天前"
        else -> SimpleDateFormat("MM-dd", Locale.CHINA).format(Date(millis))
    }
}
