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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.CloudFavoriteFolder
import com.hongguotv.core.CloudFavoriteItem
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppViewModel
import kotlinx.coroutines.launch

/**
 * 官方收藏夹管理面板（distribution/bookshelf_folder 系列接口）：
 * 收藏夹列表 → 进入夹内条目，支持新建/重命名/删除收藏夹，条目移至其他夹、从夹中移除。
 */
@Composable
internal fun MobileFavoriteFoldersSheet(
    vm: AppViewModel,
    onDismiss: () -> Unit,
    onDetail: (Series) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var folders by remember { mutableStateOf<List<CloudFavoriteFolder>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }

    var currentFolder by remember { mutableStateOf<CloudFavoriteFolder?>(null) }
    var detailItems by remember { mutableStateOf<List<CloudFavoriteItem>>(emptyList()) }
    var detailHasMore by remember { mutableStateOf(false) }
    var detailNextOffset by remember { mutableIntStateOf(0) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailLoadingMore by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var detailReloadToken by remember { mutableIntStateOf(0) }

    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<CloudFavoriteFolder?>(null) }
    var deleteTarget by remember { mutableStateOf<CloudFavoriteFolder?>(null) }
    var moveTarget by remember { mutableStateOf<CloudFavoriteItem?>(null) }
    var removeTarget by remember { mutableStateOf<CloudFavoriteItem?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(reloadToken) {
        loading = true
        error = null
        val result = runCatching { vm.favoriteFolders() }.getOrNull()
        if (result != null) {
            folders = result
        } else {
            error = "收藏夹加载失败，请稍后重试"
        }
        loading = false
    }

    LaunchedEffect(currentFolder?.id, detailReloadToken) {
        val folder = currentFolder ?: return@LaunchedEffect
        detailLoading = true
        detailError = null
        val page = runCatching { vm.favoriteFolderItems(folder.id, 0, 20) }.getOrNull()
        if (page != null) {
            detailItems = page.items
            detailHasMore = page.hasMore && page.items.isNotEmpty()
            detailNextOffset = page.nextOffset
        } else {
            detailItems = emptyList()
            detailHasMore = false
            detailError = "收藏夹内容加载失败，请稍后重试"
        }
        detailLoading = false
    }

    fun loadMoreDetail() {
        val folder = currentFolder ?: return
        if (detailLoading || detailLoadingMore || !detailHasMore) return
        val offset = detailNextOffset
        detailLoadingMore = true
        scope.launch {
            val page = runCatching { vm.favoriteFolderItems(folder.id, offset, 20) }.getOrNull()
            if (page != null) {
                val seen = detailItems.mapTo(HashSet()) { it.itemId }
                detailItems = detailItems + page.items.filter { seen.add(it.itemId) }
                detailHasMore = page.hasMore && page.items.isNotEmpty()
                detailNextOffset = page.nextOffset
            } else {
                detailHasMore = false
            }
            detailLoadingMore = false
        }
    }

    BackHandler {
        if (currentFolder != null) currentFolder = null else onDismiss()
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
                    .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (currentFolder != null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Cream)
                            .clickable { currentFolder = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回收藏夹列表", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        currentFolder?.name?.ifBlank { "收藏夹" } ?: "收藏夹",
                        color = MobileColors.Ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = if (currentFolder == null) {
                        if (folders.isNotEmpty()) "共 ${folders.size} 个收藏夹" else ""
                    } else {
                        if (detailItems.isNotEmpty()) "共 ${detailItems.size} 部" else ""
                    }
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, color = MobileColors.Muted, fontSize = 11.sp)
                    }
                }
                if (currentFolder == null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MobileColors.SoftAccent)
                            .clickable { showCreate = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Add, "新建收藏夹", tint = MobileColors.Accent, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable {
                            if (currentFolder == null) reloadToken++ else detailReloadToken++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Refresh, "刷新", tint = MobileColors.InkSoft, modifier = Modifier.size(17.dp))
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
                    Icon(Icons.Rounded.Close, "关闭", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (currentFolder == null) {
                    FolderListView(
                        folders = folders,
                        loading = loading,
                        error = error,
                        onReload = { reloadToken++ },
                        onOpen = { currentFolder = it },
                        onRename = { renameTarget = it },
                        onDelete = { deleteTarget = it },
                    )
                } else {
                    FolderDetailView(
                        items = detailItems,
                        loading = detailLoading,
                        loadingMore = detailLoadingMore,
                        error = detailError,
                        hasMore = detailHasMore,
                        onReload = { detailReloadToken++ },
                        onLoadMore = { loadMoreDetail() },
                        onOpenDetail = { item ->
                            onDismiss()
                            onDetail(item.series)
                        },
                        onMove = { moveTarget = it },
                        onRemove = { removeTarget = it },
                    )
                }
            }
        }
    }

    // 新建收藏夹
    if (showCreate) {
        FolderNameDialog(
            title = "新建收藏夹",
            initial = "",
            confirmText = "创建",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                showCreate = false
                if (busy) return@FolderNameDialog
                busy = true
                scope.launch {
                    val ok = runCatching { vm.createFavoriteFolder(name) }.getOrDefault(false)
                    busy = false
                    vm.toast(if (ok) "收藏夹「$name」已创建" else "新建收藏夹失败，请稍后重试")
                    if (ok) reloadToken++
                }
            },
        )
    }

    // 重命名收藏夹
    renameTarget?.let { target ->
        FolderNameDialog(
            title = "重命名收藏夹",
            initial = target.name,
            confirmText = "保存",
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                if (busy) return@FolderNameDialog
                busy = true
                scope.launch {
                    val ok = runCatching { vm.renameFavoriteFolder(target.id, name) }.getOrDefault(false)
                    busy = false
                    vm.toast(if (ok) "已重命名为「$name」" else "重命名失败，请稍后重试")
                    if (ok) {
                        folders = folders.map { if (it.id == target.id) it.copy(name = name) else it }
                        if (currentFolder?.id == target.id) currentFolder = currentFolder?.copy(name = name)
                    }
                }
            },
        )
    }

    // 删除收藏夹
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除收藏夹") },
            text = {
                Text(
                    "确定删除「${target.name}」吗？夹内 ${target.itemCount} 部剧的收藏记录会一并解除，操作不可撤销。",
                    color = MobileColors.InkSoft,
                    fontSize = 13.5.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    if (busy) return@TextButton
                    busy = true
                    scope.launch {
                        val ok = runCatching { vm.deleteFavoriteFolders(listOf(target.id)) }.getOrDefault(false)
                        busy = false
                        vm.toast(if (ok) "已删除收藏夹「${target.name}」" else "删除失败，请稍后重试")
                        if (ok) reloadToken++
                    }
                }) { Text("删除", color = MobileColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    // 移动条目到其他收藏夹
    val moving = moveTarget
    if (moving != null) {
        val targets = folders.filter { it.id != currentFolder?.id }
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text("移动到收藏夹") },
            text = {
                if (targets.isEmpty()) {
                    Text("还没有其他收藏夹，请先返回列表新建一个。", color = MobileColors.Muted, fontSize = 13.sp)
                } else {
                    LazyColumn(Modifier.height((targets.size.coerceAtMost(4) * 52).dp)) {
                        items(targets, key = { it.id }) { folder ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !busy) {
                                        val sourceId = currentFolder?.id.orEmpty()
                                        moveTarget = null
                                        busy = true
                                        scope.launch {
                                            val ok = runCatching {
                                                vm.moveFavoriteToFolder(moving.itemId, sourceId, folder.id)
                                            }.getOrDefault(false)
                                            busy = false
                                            vm.toast(if (ok) "已移动到「${folder.name}」" else "移动失败，请稍后重试")
                                            if (ok) {
                                                detailItems = detailItems.filter { it.itemId != moving.itemId }
                                                detailReloadToken++
                                                reloadToken++
                                            }
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    folder.name,
                                    color = MobileColors.Ink,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("${folder.itemCount} 部", color = MobileColors.Subtle, fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveTarget = null }) { Text("取消") } },
        )
    }

    // 从当前收藏夹移除条目
    removeTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("移出收藏夹") },
            text = {
                Text(
                    "将《${item.series.title}》从当前收藏夹移除？",
                    color = MobileColors.InkSoft,
                    fontSize = 13.5.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val folderId = currentFolder?.id.orEmpty()
                    removeTarget = null
                    if (busy || folderId.isBlank()) return@TextButton
                    busy = true
                    scope.launch {
                        val ok = runCatching {
                            vm.removeFavoriteFromFolder(item.itemId, listOf(folderId))
                        }.getOrDefault(false)
                        busy = false
                        vm.toast(if (ok) "已移出收藏夹" else "移出失败，请稍后重试")
                        if (ok) {
                            detailItems = detailItems.filter { it.itemId != item.itemId }
                            reloadToken++
                        }
                    }
                }) { Text("移出", color = MobileColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun FolderListView(
    folders: List<CloudFavoriteFolder>,
    loading: Boolean,
    error: String?,
    onReload: () -> Unit,
    onOpen: (CloudFavoriteFolder) -> Unit,
    onRename: (CloudFavoriteFolder) -> Unit,
    onDelete: (CloudFavoriteFolder) -> Unit,
) {
    when {
        loading && folders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.2.dp, color = MobileColors.Accent)
                Spacer(Modifier.height(10.dp))
                Text("正在加载收藏夹…", color = MobileColors.Muted, fontSize = 12.5.sp)
            }
        }

        error != null && folders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                Text("收藏夹加载失败", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(error, color = MobileColors.Muted, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(onClick = onReload)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Text("重新加载", color = MobileColors.Ink, fontSize = 13.sp)
                }
            }
        }

        folders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                Text("还没有收藏夹", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("点右上角「+」新建收藏夹，把收藏的剧分门别类整理", color = MobileColors.Muted, fontSize = 12.sp)
            }
        }

        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(folders, key = { it.id }) { folder ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MobileColors.Cream)
                        .clickable { onOpen(folder) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MobileImage(
                        url = folder.cover,
                        modifier = Modifier
                            .size(width = 54.dp, height = 72.dp)
                            .clip(RoundedCornerShape(10.dp)),
                        fallback = folder.name,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            folder.name,
                            color = MobileColors.Ink,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("${folder.itemCount} 部剧", color = MobileColors.Muted, fontSize = 11.5.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "重命名",
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onRename(folder) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                        Text(
                            "删除",
                            color = MobileColors.Danger,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onDelete(folder) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderDetailView(
    items: List<CloudFavoriteItem>,
    loading: Boolean,
    loadingMore: Boolean,
    error: String?,
    hasMore: Boolean,
    onReload: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (CloudFavoriteItem) -> Unit,
    onMove: (CloudFavoriteItem) -> Unit,
    onRemove: (CloudFavoriteItem) -> Unit,
) {
    when {
        loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.2.dp, color = MobileColors.Accent)
                Spacer(Modifier.height(10.dp))
                Text("正在加载收藏夹内容…", color = MobileColors.Muted, fontSize = 12.5.sp)
            }
        }

        error != null && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                Text("内容加载失败", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(error, color = MobileColors.Muted, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .clickable(onClick = onReload)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Text("重新加载", color = MobileColors.Ink, fontSize = 13.sp)
                }
            }
        }

        items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                Text("收藏夹是空的", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("在剧集详情页把剧集加入这个收藏夹后会显示在这里", color = MobileColors.Muted, fontSize = 12.sp)
            }
        }

        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(items, key = { it.itemId.ifBlank { it.series.id } }) { item ->
                Box {
                    MobilePosterCard(
                        series = item.series,
                        onClick = { onOpenDetail(item) },
                        modifier = Modifier.fillMaxWidth(),
                        tailText = item.series.badgeEpisodeCount().takeIf { it > 0 }?.let { "$it 集" },
                        titleLines = 1,
                    )
                    Row(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        MiniActionChip("移动") { onMove(item) }
                        MiniActionChip("移出") { onRemove(item) }
                    }
                }
            }
            if (hasMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LaunchedEffect(items.size) { onLoadMore() }
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (loadingMore) "正在加载更多…" else "上滑加载更多",
                            color = MobileColors.Muted,
                            fontSize = 11.5.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniActionChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x99000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(label, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun FolderNameDialog(
    title: String,
    initial: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    val trimmed = value.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(MobileColors.Cream)
                    .border(1.dp, MobileColors.Line, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { value = it.take(20) },
                    singleLine = true,
                    textStyle = TextStyle(color = MobileColors.Ink, fontSize = 14.sp),
                    cursorBrush = SolidColor(MobileColors.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            Text("收藏夹名称（最多 20 字）", color = MobileColors.Subtle, fontSize = 13.5.sp)
                        }
                        inner()
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty(),
                onClick = { onConfirm(trimmed) },
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
