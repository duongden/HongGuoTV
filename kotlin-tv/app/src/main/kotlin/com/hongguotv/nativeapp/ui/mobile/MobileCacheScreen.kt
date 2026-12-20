// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.DownloadItem
import com.hongguotv.nativeapp.ui.data.DownloadState
import com.hongguotv.nativeapp.ui.data.DownloadSummary
import com.hongguotv.nativeapp.ui.data.MergeProgress
import com.hongguotv.nativeapp.ui.data.MergedFile
import java.util.Locale
import kotlin.math.roundToInt

/** 单部剧的下载/合并分组视图模型；原分集删光后仍可由合并产物独立撑起条目。 */
private class DramaDownloads(
    val id: String,
    val title: String,
    val cover: String,
    val tasks: List<DownloadItem>,
    val mergedFiles: List<MergedFile>,
    rawEpisodeCount: Int,
) {
    val completedTasks = tasks.filter { it.state == DownloadState.COMPLETED }
    val originalCompletedCount = completedTasks.size
    val cachedIndexes: Set<Int> = buildSet {
        completedTasks.forEach { add(it.episodeIndex) }
        mergedFiles.forEach { addAll(it.episodeIndexes) }
    }
    val episodeCount = maxOf(
        rawEpisodeCount,
        tasks.maxOfOrNull { it.episodeCount } ?: 0,
        (cachedIndexes.maxOrNull() ?: -1) + 1,
    )
    val completedCount = cachedIndexes.size
    val completedBytes = completedTasks.sumOf { it.bytes } + mergedFiles.sumOf { it.sizeBytes }
    val activeCount = tasks.count { it.state == DownloadState.DOWNLOADING }
    val queuedCount = tasks.count { it.state == DownloadState.QUEUED }
    val pausedCount = tasks.count { it.state == DownloadState.PAUSED }
    val failedCount = tasks.count { it.state == DownloadState.FAILED }
    val totalSpeed = tasks.filter { it.state == DownloadState.DOWNLOADING }.sumOf { it.speedBytesPerSec }
    val latestCreatedAt = maxOf(
        tasks.maxOfOrNull { it.createdAt } ?: 0L,
        mergedFiles.maxOfOrNull { it.createdAt } ?: 0L,
    )
    val aggregateProgress: Float? = if (activeCount == 0 && queuedCount == 0) null else {
        val total = episodeCount.coerceAtLeast(1)
        val activeDone = tasks.sumOf {
            when (it.state) {
                DownloadState.COMPLETED -> 1.0
                DownloadState.DOWNLOADING -> it.progress.toDouble().coerceIn(0.0, 1.0)
                else -> 0.0
            }
        }
        val mergedCovered = cachedIndexes.size - completedTasks.size
        ((activeDone + mergedCovered) / total).toFloat().coerceIn(0f, 1f)
    }
    val status: String = buildString {
        val parts = mutableListOf<String>()
        if (activeCount > 0) parts += "下载中 $activeCount"
        if (queuedCount > 0) parts += "排队 $queuedCount"
        if (pausedCount > 0) parts += "已暂停 $pausedCount"
        if (failedCount > 0) parts += "失败 $failedCount"
        append(parts.joinToString(" · "))
        val speed = formatSpeed(totalSpeed)
        if (speed.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append(speed)
        }
    }
}

/** 缓存分区内容：嵌在「我的」页的缓存 tab 下使用。 */
@Composable
internal fun CacheTabContent(
    vm: AppViewModel,
    onPlay: (seriesId: String, videoId: String, episodeIndex: Int) -> Unit,
    onPlayMerged: (seriesId: String, merged: MergedFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val manager = vm.downloadManager
    val items by manager.items.collectAsState()
    val summary by manager.summary.collectAsState()
    val settings by manager.settings.collectAsState()
    val errorNotice by manager.errorNotice.collectAsState()
    val mergeStates by manager.mergeStates.collectAsState()
    val merges by manager.merges.collectAsState()

    val dramas = remember(items, merges) {
        val itemGroups = items.groupBy { it.seriesId }
        val mergeGroups = merges.groupBy { it.seriesId }
        (itemGroups.keys + mergeGroups.keys).map { id ->
            val tasks = itemGroups[id].orEmpty()
            val mfs = mergeGroups[id].orEmpty()
            val title = tasks.firstOrNull { it.seriesTitle.isNotBlank() }?.seriesTitle
                ?: mfs.firstOrNull { it.seriesTitle.isNotBlank() }?.seriesTitle
                ?: "未命名剧集"
            val cover = tasks.firstOrNull { it.cover.isNotBlank() }?.cover
                ?: mfs.firstOrNull { it.seriesCover.isNotBlank() }?.seriesCover
                ?: ""
            val count = maxOf(
                tasks.maxOfOrNull { it.episodeCount } ?: 0,
                mfs.maxOfOrNull { it.seriesEpisodeCount } ?: 0,
                (tasks.filter { it.state == DownloadState.COMPLETED }.map { it.episodeIndex } +
                    mfs.flatMap { it.episodeIndexes }).maxOrNull()?.plus(1) ?: 0,
            )
            DramaDownloads(id, title, cover, tasks.sortedBy { it.episodeIndex }, mfs, count)
        }.sortedWith(
            compareByDescending<DramaDownloads> { it.activeCount > 0 || it.queuedCount > 0 }
                .thenByDescending { it.latestCreatedAt },
        )
    }

    var selectedDramaId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedDrama = dramas.firstOrNull { it.id == selectedDramaId }
    var editing by rememberSaveable(selectedDramaId) { mutableStateOf(false) }
    var gridView by rememberSaveable { mutableStateOf(false) }
    var selectedSeriesIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var selectedTaskIds by rememberSaveable(selectedDramaId) { mutableStateOf<List<String>>(emptyList()) }
    // 合并产物用 path 作为稳定标识（同一剧内每个合并文件的 path 唯一）。
    var selectedMergedPaths by rememberSaveable(selectedDramaId) { mutableStateOf<List<String>>(emptyList()) }

    var deleteTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteMergedPath by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteSeriesId by rememberSaveable { mutableStateOf<String?>(null) }
    var batchDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    // 页内选集面板：缓存更多时用，dtype 为该剧构造的最小 Series + 总集数。
    var pickerDrama by remember { mutableStateOf<DramaDownloads?>(null) }

    BackHandlerSafe(enabled = editing || selectedDrama != null || pickerDrama != null) {
        when {
            pickerDrama != null -> pickerDrama = null
            editing -> {
                editing = false
                selectedSeriesIds = emptyList()
                selectedTaskIds = emptyList()
                selectedMergedPaths = emptyList()
            }
            else -> selectedDramaId = null
        }
    }

    Column(modifier.fillMaxSize()) {
        // 顶部工具行：标题 / 管理（与历史、收藏、预约分区的管理按钮同一位置、同一套样式；
        // 原来紧挨着的设置图标与右上角设置进的是同一个页面，已去掉）。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectedDrama != null) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable {
                            editing = false
                            selectedSeriesIds = emptyList()
                            selectedTaskIds = emptyList()
                            selectedMergedPaths = emptyList()
                            selectedDramaId = null
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.ArrowBackIosNew,
                        "返回缓存管理",
                        tint = MobileColors.Ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(2.dp))
            }
            Text(
                if (selectedDrama == null) "缓存管理" else "缓存详情",
                style = MaterialTheme.typography.titleMedium,
                color = MobileColors.Ink,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (dramas.isNotEmpty()) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (editing) MobileColors.Accent else MobileColors.Cream)
                        .clickable {
                            editing = !editing
                            if (!editing) {
                                selectedSeriesIds = emptyList()
                                selectedTaskIds = emptyList()
                                selectedMergedPaths = emptyList()
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (editing) "完成" else "管理",
                        color = if (editing) Color.White else MobileColors.AccentText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // 错误横幅。
        errorNotice?.let { msg ->
            BannerRow(msg, MobileColors.Danger) { manager.clearErrorNotice() }
        }

        // Wi-Fi 门控横幅。
        if (summary.waitingForWifi) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.SoftAccent)
                    .border(1.dp, MobileColors.Accent.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Wifi, null, tint = MobileColors.AccentText, modifier = Modifier.size(18.dp))
                Text("当前为移动网络，已按设置暂停下载", color = MobileColors.Ink, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { manager.allowCellularOnce() }) {
                    Text("流量继续", color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (dramas.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(MobileColors.Cream), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Download, null, tint = MobileColors.Muted, modifier = Modifier.size(30.dp))
                    }
                    Text("暂无离线缓存", color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "在剧集详情页点「缓存」即可离线观看",
                        color = MobileColors.Muted,
                        fontSize = 13.sp,
                    )
                }
            }
            return@Column
        }

        if (selectedDrama == null) {
            // 一级：全局传输控制条。
            if (summary.inProgressCount > 0 || summary.pausedCount > 0 || summary.failedCount > 0) {
                GlobalTransferBar(summary, manager)
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp),
            ) {
                items(dramas, key = { it.id }) { drama ->
                    DramaCard(
                        drama = drama,
                        editing = editing,
                        checked = drama.id in selectedSeriesIds,
                        mergeProgress = mergeStates[drama.id],
                        onClick = {
                            if (editing) {
                                selectedSeriesIds = if (drama.id in selectedSeriesIds) {
                                    selectedSeriesIds - drama.id
                                } else selectedSeriesIds + drama.id
                            } else {
                                selectedDramaId = drama.id
                            }
                        },
                    )
                }
                item { Spacer(Modifier.height(6.dp)) }
            }
            if (editing) {
                BatchFooter(
                    selectedCount = selectedSeriesIds.size,
                    allSelected = selectedSeriesIds.size == dramas.size,
                    unit = "部剧",
                    onToggleAll = {
                        selectedSeriesIds = if (selectedSeriesIds.size == dramas.size) emptyList() else dramas.map { it.id }
                    },
                    onDelete = { if (selectedSeriesIds.isNotEmpty()) batchDeleteConfirm = true },
                )
            } else {
                StorageFooter(summary, onClearAll = { confirmClearAll = true })
            }
        } else {
            // 二级：单剧详情。
            val inProgress = selectedDrama.tasks.filter { it.state != DownloadState.COMPLETED }
            val completed = selectedDrama.tasks.filter { it.state == DownloadState.COMPLETED }
            val firstPlayable = completed.firstOrNull()
            val mergedFiles = selectedDrama.mergedFiles
                .sortedWith(compareBy({ it.episodeIndexes.minOrNull() ?: Int.MAX_VALUE }, { it.createdAt }))
            val firstMerged = mergedFiles.firstOrNull()

            LazyColumn(
                // 非编辑态下方没有 BatchFooter，列表需自己避让主框架悬浮底栏：
                // navigationBarsPadding 避开系统导航栏，底部再叠加 LocalMobileBottomInset（随
                // 「导航栏高度」设置联动），否则最后一项被悬浮底栏盖住、显示不全。
                // 编辑态下方有 BatchFooter 已做同样避让，这里不再叠加以免双倍。
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (!editing) Modifier.navigationBarsPadding() else Modifier),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(
                    top = 4.dp,
                    bottom = 20.dp + if (!editing) LocalMobileBottomInset.current else 0.dp,
                ),
            ) {
                item(key = "hero") {
                    SeriesHeroCard(
                        drama = selectedDrama,
                        firstPlayable = firstPlayable,
                        firstMerged = firstMerged,
                        onPlay = { p -> p?.let { onPlay(selectedDrama.id, it.videoId, it.episodeIndex) } },
                        onPause = { manager.pauseSeries(selectedDrama.id) },
                        onResume = { manager.resumeSeries(selectedDrama.id) },
                        onRetryFailed = { manager.retryAllFailed(selectedDrama.id) },
                        onDeleteSeries = { deleteSeriesId = selectedDrama.id },
                        onDownloadMore = { pickerDrama = selectedDrama },
                        mergeProgress = mergeStates[selectedDrama.id],
                        mergedFiles = mergedFiles,
                        onMerge = { manager.mergeSeries(selectedDrama.id) },
                        onPlayMerged = { m -> onPlayMerged(selectedDrama.id, m) },
                        editing = editing,
                        selectedMergedPaths = selectedMergedPaths,
                        onToggleSelectMerged = { path ->
                            selectedMergedPaths = if (path in selectedMergedPaths) selectedMergedPaths - path else selectedMergedPaths + path
                        },
                        onDeleteMerged = { m -> deleteMergedPath = m.path },
                    )
                }
                if (inProgress.isNotEmpty()) {
                    item(key = "active_header") {
                        SectionHeader("缓存任务 (${inProgress.size})", formatSpeed(selectedDrama.totalSpeed))
                    }
                    items(inProgress, key = { "t_${it.id}" }) { task ->
                        ActiveTaskRow(
                            item = task,
                            editing = editing,
                            checked = task.id in selectedTaskIds,
                            onToggleSelect = {
                                selectedTaskIds = if (task.id in selectedTaskIds) selectedTaskIds - task.id else selectedTaskIds + task.id
                            },
                            onPause = { manager.pause(task.id) },
                            onResume = { manager.resume(task.id) },
                            onRetry = { manager.retry(task.id) },
                            onCancel = { manager.cancel(task.id) },
                            onDelete = { deleteTaskId = task.id },
                        )
                    }
                }
                if (completed.isNotEmpty()) {
                    item(key = "completed_header") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("已缓存剧集", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("${completed.size} 集 · ${manager.formatBytes(selectedDrama.completedBytes)}", color = MobileColors.Muted, fontSize = 12.sp)
                            }
                            Row(
                                Modifier.clip(CircleShape).background(MobileColors.Cream).padding(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ViewPill(Icons.AutoMirrored.Rounded.ViewList, !gridView) { gridView = false }
                                ViewPill(Icons.Rounded.GridView, gridView) { gridView = true }
                            }
                        }
                    }
                    if (gridView) {
                        val rows = completed.chunked(4)
                        items(rows, key = { "grid_${it.first().id}" }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { task ->
                                    GridTile(
                                        item = task,
                                        editing = editing,
                                        checked = task.id in selectedTaskIds,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (editing) {
                                                selectedTaskIds = if (task.id in selectedTaskIds) selectedTaskIds - task.id else selectedTaskIds + task.id
                                            } else {
                                                onPlay(selectedDrama.id, task.videoId, task.episodeIndex)
                                            }
                                        },
                                    )
                                }
                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        items(completed, key = { "c_${it.id}" }) { task ->
                            CompletedRow(
                                item = task,
                                editing = editing,
                                checked = task.id in selectedTaskIds,
                                onToggleSelect = {
                                    selectedTaskIds = if (task.id in selectedTaskIds) selectedTaskIds - task.id else selectedTaskIds + task.id
                                },
                                onPlay = { onPlay(selectedDrama.id, task.videoId, task.episodeIndex) },
                                onDelete = { deleteTaskId = task.id },
                            )
                        }
                    }
                }
            }
            if (editing) {
                // 可删项 = 原分集 + 合并产物；合并产物用 path 作标识。
                val allTaskIds = selectedDrama.tasks.map { it.id }
                val allMergedPaths = selectedDrama.mergedFiles.map { it.path }
                val allIds = allTaskIds + allMergedPaths
                val allSelectedIds = selectedTaskIds + selectedMergedPaths
                BatchFooter(
                    selectedCount = allSelectedIds.size,
                    allSelected = allIds.isNotEmpty() && allSelectedIds.size == allIds.size,
                    unit = "项",
                    onToggleAll = {
                        if (allSelectedIds.size == allIds.size) {
                            selectedTaskIds = emptyList()
                            selectedMergedPaths = emptyList()
                        } else {
                            selectedTaskIds = allTaskIds
                            selectedMergedPaths = allMergedPaths
                        }
                    },
                    onDelete = { if (allSelectedIds.isNotEmpty()) batchDeleteConfirm = true },
                )
            }
        }
    }

    // 单集删除确认。
    val pendingDelete = items.firstOrNull { it.id == deleteTaskId }
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTaskId = null },
            title = { Text(if (pendingDelete.state == DownloadState.COMPLETED) "删除缓存视频？" else "移除下载记录？") },
            text = { Text("《${pendingDelete.seriesTitle}》${pendingDelete.episodeLabel}") },
            confirmButton = {
                TextButton(onClick = { manager.remove(deleteTaskId!!); deleteTaskId = null }) { Text("删除", color = MobileColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTaskId = null }) { Text("取消") } },
        )
    }

    // 单个合并产物删除确认。
    val pendingDeleteMerged = merges.firstOrNull { it.path == deleteMergedPath }
    if (pendingDeleteMerged != null) {
        AlertDialog(
            onDismissRequest = { deleteMergedPath = null },
            title = { Text("删除合并文件？") },
            text = {
                Text(
                    "《${pendingDeleteMerged.seriesTitle}》" +
                        (if (pendingDeleteMerged.qualityLabel.isNotBlank()) " · ${pendingDeleteMerged.qualityLabel}" else "") +
                        " · 第${episodeSpanText(pendingDeleteMerged.episodeIndexes)}集\n" +
                        "将删除该合并产物及其本地文件，不可恢复。",
                )
            },
            confirmButton = {
                TextButton(onClick = { manager.removeMerged(pendingDeleteMerged); deleteMergedPath = null }) {
                    Text("删除", color = MobileColors.Danger)
                }
            },
            dismissButton = { TextButton(onClick = { deleteMergedPath = null }) { Text("取消") } },
        )
    }

    // 整剧删除确认。
    deleteSeriesId?.let { id ->
        val drama = dramas.firstOrNull { it.id == id }
        if (drama != null) {
            AlertDialog(
                onDismissRequest = { deleteSeriesId = null },
                title = { Text("删除整部剧缓存？") },
                text = { Text("将删除《${drama.title}》全部缓存原分集与已合并产物，不可恢复。") },
                confirmButton = {
                    TextButton(onClick = {
                        manager.removeSeries(id)
                        deleteSeriesId = null
                        selectedDramaId = null
                    }) { Text("全部删除", color = MobileColors.Danger) }
                },
                dismissButton = { TextButton(onClick = { deleteSeriesId = null }) { Text("取消") } },
            )
        }
    }

    // 批量删除确认。
    if (batchDeleteConfirm) {
        val seriesLevel = selectedDrama == null
        val count = if (seriesLevel) selectedSeriesIds.size else selectedTaskIds.size + selectedMergedPaths.size
        AlertDialog(
            onDismissRequest = { batchDeleteConfirm = false },
            title = { Text(if (seriesLevel) "批量删除缓存剧集？" else "批量删除所选缓存？") },
            text = { Text("将删除所选 $count ${if (seriesLevel) "部剧" else "项"}的缓存视频与下载记录（含合并产物）。") },
            confirmButton = {
                TextButton(onClick = {
                    if (seriesLevel) {
                        selectedSeriesIds.forEach { sid -> manager.removeSeries(sid) }
                        selectedSeriesIds = emptyList()
                    } else {
                        manager.deleteMany(selectedTaskIds)
                        manager.removeMergedMany(selectedMergedPaths)
                        selectedTaskIds = emptyList()
                        selectedMergedPaths = emptyList()
                    }
                    editing = false
                    batchDeleteConfirm = false
                }) { Text("确认删除", color = MobileColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { batchDeleteConfirm = false }) { Text("取消") } },
        )
    }

    // 清理全部已缓存。
    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("清理全部缓存？") },
            text = { Text("将删除本机全部已缓存视频与下载记录，不可恢复。收藏、历史与设置不受影响。") },
            confirmButton = {
                TextButton(onClick = { manager.removeCompleted(); confirmClearAll = false }) { Text("清理", color = MobileColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("取消") } },
        )
    }

    // 页内选集面板：勾选离散集号追加缓存。
    pickerDrama?.let { drama ->
        CacheEpisodePickerSheet(
            series = Series(id = drama.id, title = drama.title, cover = drama.cover),
            episodeCount = drama.episodeCount,
            alreadyCached = drama.cachedIndexes.map { it + 1 }.toSet(),
            onDismiss = { pickerDrama = null },
            onConfirm = { numbers ->
                pickerDrama = null
                vm.cacheEpisodesByNumbers(Series(id = drama.id, title = drama.title, cover = drama.cover), numbers)
            },
        )
    }
}

/**
 * 缓存页页内选集面板：按集号网格勾选要追加缓存的集，已缓存的集号置灰不可再选。
 * 与详情页范围缓存互补，这里支持离散勾选（参考端缓存页的「缓存更多」体验）。
 */
@Composable
private fun CacheEpisodePickerSheet(
    series: Series,
    episodeCount: Int,
    alreadyCached: Set<Int>,
    onDismiss: () -> Unit,
    onConfirm: (List<Int>) -> Unit,
) {
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val total = episodeCount.coerceAtLeast(0)
    // 「勾选接下来N集」：输入框默认 10（不留空、常驻可见），从已缓存的最大集号往后连续勾选 N 集。
    // 与「全选未缓存」一致：只勾选，由底部「缓存所选」按钮统一触发缓存。
    var customCountText by remember { mutableStateOf("10") }
    val dismissInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x9A000000))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
            ) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MobileColors.Card)
                .clickable(
                    interactionSource = sheetInteraction,
                    indication = null,
                ) {}
                .navigationBarsPadding()
                // 底部「取消 / 缓存所选」按钮要抬到主框架悬浮底栏之上：
                // navigationBarsPadding 只避开系统导航栏，悬浮底栏是应用自己画的，
                // 需再叠加 LocalMobileBottomInset（随「导航栏高度」设置联动）。
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 14.dp + LocalMobileBottomInset.current,
                ),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(MobileColors.Line))
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("缓存更多 · ${series.title}", color = MobileColors.Ink, fontSize = 17.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text("共 $total 集 · 已缓存 ${alreadyCached.size} 集", color = MobileColors.Muted, fontSize = 12.sp)
                }
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(MobileColors.Cream).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, "关闭", tint = MobileColors.InkSoft, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = (1..total).toSet() - alreadyCached }) { Text("全选未缓存") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selected = emptySet() }) { Text("清空") }
            }
            // 「勾选接下来N集」：输入框常驻、默认 10（不留空），点击可改 N；点按钮后从已缓存的
            // 最大集号往后连续勾选 N 集——与「全选未缓存」一致，只勾选，仍需点底部「缓存所选」按钮。
            // N 自动夹取到剩余可缓存集数：既支持自定义，又保证点击一定能勾选成功、不越界。
            val lastCached = alreadyCached.maxOrNull() ?: 0
            val start = lastCached + 1
            val remaining = if (start <= total) total - start + 1 else 0
            val typedN = customCountText.toIntOrNull()
            val effectiveN = typedN?.coerceAtLeast(1)?.coerceAtMost(remaining) ?: 0
            val canContinue = remaining > 0 && effectiveN > 0
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = customCountText,
                    onValueChange = { customCountText = it.filter(Char::isDigit).take(4) },
                    label = { Text("继续缓存集数", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canContinue) MobileColors.Accent else MobileColors.Subtle)
                        .clickable(enabled = canContinue) {
                            val end = start + effectiveN - 1
                            // 与「全选未缓存」一致：只勾选，不直接缓存；由底部按钮统一确认。
                            selected = (start..end).toSet() - alreadyCached
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (canContinue) "勾选 $effectiveN 集" else "勾选集数",
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(
                if (remaining <= 0) "已缓存全部 $total 集"
                else "将勾选第 $start ~ ${start + effectiveN - 1} 集，再点下方按钮缓存",
                color = MobileColors.Muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            // 至少容纳 5 行集数（每行 5 格 × 56dp + 4 道 10dp 间距 ≈ 320dp）。
            // 容器已放大，集数按 5 列铺满，别再缩成 4 列导致一格一格变大、可见集数变少。
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).heightIn(min = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
            ) {
                items((1..total).toList().chunked(5)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { ep ->
                            val done = ep in alreadyCached
                            val picked = ep in selected
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        when {
                                            done -> MobileColors.Cream
                                            picked -> MobileColors.Accent
                                            else -> MobileColors.CanvasDeep
                                        },
                                    )
                                    .border(
                                        1.dp,
                                        if (picked) MobileColors.Accent else MobileColors.Line,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable(enabled = !done) {
                                        selected = if (picked) selected - ep else selected + ep
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    ep.toString(),
                                    fontSize = 14.sp,
                                    fontWeight = if (picked || done) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        done -> MobileColors.Subtle
                                        picked -> Color.White
                                        else -> MobileColors.InkSoft
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text("取消", color = MobileColors.InkSoft, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (selected.isNotEmpty()) MobileColors.Accent else MobileColors.Subtle)
                        .clickable(enabled = selected.isNotEmpty()) { onConfirm(selected.sorted()) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (selected.isNotEmpty()) "缓存所选 ${selected.size} 集" else "请选择集数",
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun BackHandlerSafe(enabled: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
private fun BannerRow(message: String, color: Color, onClose: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = color, fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("关闭", fontSize = 12.sp) }
    }
}

@Composable
private fun GlobalTransferBar(summary: DownloadSummary, manager: com.hongguotv.nativeapp.ui.data.MobileDownloadManager) {
    val headline = when {
        summary.activeCount > 0 -> buildString {
            append("正在下载 ${summary.activeCount} 集")
            val speed = formatSpeed(summary.totalSpeedBytesPerSec)
            if (speed.isNotEmpty()) append(" · $speed")
            if (summary.queuedCount > 0) append(" · 排队 ${summary.queuedCount}")
        }
        summary.queuedCount > 0 -> "排队等待 ${summary.queuedCount} 集"
        summary.pausedCount > 0 -> "已暂停 ${summary.pausedCount} 集"
        else -> "有 ${summary.failedCount} 集下载失败"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.Download, null, tint = MobileColors.AccentText, modifier = Modifier.size(16.dp))
        Text(headline, color = MobileColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (summary.inProgressCount > 0) {
            TextButton(onClick = { manager.pauseAll() }) { Text("全部暂停", color = MobileColors.AccentText, fontSize = 12.sp) }
        } else if (summary.pausedCount > 0) {
            TextButton(onClick = { manager.resumeAll() }) { Text("全部继续", color = MobileColors.AccentText, fontSize = 12.sp) }
        }
        if (summary.failedCount > 0) {
            TextButton(onClick = { manager.retryAllFailed() }) { Text("重试失败", color = MobileColors.Danger, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun DramaCard(
    drama: DramaDownloads,
    editing: Boolean,
    checked: Boolean,
    mergeProgress: MergeProgress?,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(MobileColors.Card)
            .border(1.dp, if (editing && checked) MobileColors.Accent else MobileColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (editing) SelectionCircle(checked)
            Box(
                Modifier
                    .width(64.dp)
                    .aspectRatio(0.74f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MobileColors.CanvasDeep),
            ) {
                MobileImage(drama.cover, Modifier.fillMaxSize(), fallback = drama.title)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(drama.title, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sizeLabel = if (drama.completedBytes > 0L) " · ${formatBytes(drama.completedBytes)}" else ""
                Text("已下载 ${drama.completedCount}/${drama.episodeCount} 集$sizeLabel", color = MobileColors.Muted, fontSize = 12.sp)
                val ratio = drama.aggregateProgress ?: if (drama.episodeCount > 0) {
                    drama.completedCount.toFloat() / drama.episodeCount.toFloat()
                } else 0f
                LinearProgressIndicator(
                    progress = { ratio.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = if (drama.activeCount > 0) MobileColors.Accent else MobileColors.AccentText,
                    trackColor = MobileColors.Cream,
                )
                if (drama.status.isNotBlank()) {
                    Text(drama.status, color = if (drama.failedCount > 0) MobileColors.Danger else MobileColors.Muted,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                mergeProgress?.let { mp ->
                    Text(
                        "正在合并整部剧 ${(mp.progress * 100).roundToInt()}%",
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            if (!editing) Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SeriesHeroCard(
    drama: DramaDownloads,
    firstPlayable: DownloadItem?,
    firstMerged: MergedFile?,
    onPlay: (DownloadItem?) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetryFailed: () -> Unit,
    onDeleteSeries: () -> Unit,
    onDownloadMore: () -> Unit,
    mergeProgress: MergeProgress?,
    mergedFiles: List<MergedFile>,
    onMerge: () -> Unit,
    onPlayMerged: (MergedFile) -> Unit,
    editing: Boolean,
    selectedMergedPaths: List<String>,
    onToggleSelectMerged: (String) -> Unit,
    onDeleteMerged: (MergedFile) -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val completion = if (drama.episodeCount > 0) drama.completedCount.toFloat() / drama.episodeCount.toFloat() else 0f
    val primaryPlayIndex = firstPlayable?.episodeIndex ?: firstMerged?.episodeIndexes?.minOrNull()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(Brush.linearGradient(listOf(MobileColors.SoftAccent, MobileColors.Card, MobileColors.Card)))
            .border(1.dp, MobileColors.Line, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier
                    .width(72.dp)
                    .aspectRatio(0.74f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.CanvasDeep),
            ) {
                MobileImage(drama.cover, Modifier.fillMaxSize(), fallback = drama.title)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(drama.title, color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("已缓存 ${drama.completedCount}/${drama.episodeCount} 集", color = MobileColors.InkSoft, fontSize = 12.sp)
                LinearProgressIndicator(
                    progress = { (drama.aggregateProgress ?: completion).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = if (drama.activeCount > 0) MobileColors.Accent else MobileColors.AccentText,
                    trackColor = MobileColors.Line,
                )
                if (drama.status.isNotBlank()) {
                    Text(drama.status, color = MobileColors.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (primaryPlayIndex != null) {
                Row(
                    Modifier
                        .weight(1.1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MobileColors.Accent)
                        .clickable {
                            if (firstPlayable != null) onPlay(firstPlayable)
                            else firstMerged?.let(onPlayMerged)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("播放第 ${primaryPlayIndex + 1} 集", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Row(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.SoftAccent)
                    .clickable(onClick = onDownloadMore),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Add, null, tint = MobileColors.AccentText, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("缓存更多", color = MobileColors.AccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.Cream)
                    .clickable(onClick = onDeleteSeries),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.DeleteOutline, "删除整剧", tint = MobileColors.Danger, modifier = Modifier.size(18.dp))
            }
        }
        // 整部剧合并：进行中显示进度；已完成 >=2 集且空闲时给手动入口。
        if (mergeProgress != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { mergeProgress.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = MobileColors.Accent,
                    trackColor = MobileColors.Line,
                )
                Text(
                    "正在合并整部剧 ${(mergeProgress.progress * 100).roundToInt()}%" +
                        if (mergeProgress.label.isNotBlank()) " · ${mergeProgress.label}" else "",
                    color = MobileColors.AccentText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        } else if (drama.originalCompletedCount >= 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.SoftAccent)
                    .clickable(onClick = onMerge),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Download, null, tint = MobileColors.AccentText, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    "合并为整部剧（已缓存 ${drama.completedCount} 集）",
                    color = MobileColors.AccentText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        if (mergedFiles.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                mergedFiles.forEach { f ->
                    val coverage = episodeSpanText(f.episodeIndexes)
                    val detail = buildList {
                        if (f.qualityLabel.isNotBlank()) add(f.qualityLabel)
                        if (coverage.isNotBlank()) add("第${coverage}集")
                        add(formatBytes(f.sizeBytes))
                    }.joinToString(" · ")
                    val mergedChecked = f.path in selectedMergedPaths
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MobileColors.Cream)
                            .border(
                                1.dp,
                                if (editing && mergedChecked) MobileColors.Accent else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                if (editing) onToggleSelectMerged(f.path) else onPlayMerged(f)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (editing) {
                            SelectionCircle(mergedChecked)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, "播放合并文件", tint = MobileColors.AccentText, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            "已合并：$detail",
                            color = MobileColors.InkSoft,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!editing) {
                            CircleIconButton(Icons.Rounded.DeleteOutline, "删除合并文件") { onDeleteMerged(f) }
                            Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
        // 队列快捷控制。
        if (drama.activeCount > 0 || drama.queuedCount > 0 || drama.pausedCount > 0 || drama.failedCount > 0) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (drama.activeCount > 0 || drama.queuedCount > 0) {
                    QuickChip("暂停本剧", Icons.Rounded.Pause, onPause)
                } else if (drama.pausedCount > 0) {
                    QuickChip("继续本剧", Icons.Rounded.PlayArrow, onResume)
                }
                if (drama.failedCount > 0) {
                    QuickChip("重试失败(${drama.failedCount})", Icons.Rounded.Refresh, onRetryFailed)
                }
            }
        }
    }
}

@Composable
private fun QuickChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = MobileColors.AccentText, modifier = Modifier.size(13.dp))
        Text(label, color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SectionHeader(title: String, speed: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (speed.isNotBlank()) Text(speed, color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActiveTaskRow(
    item: DownloadItem,
    editing: Boolean,
    checked: Boolean,
    onToggleSelect: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val active = item.state == DownloadState.DOWNLOADING
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(MobileColors.Card)
            .border(1.dp, if (editing && checked) MobileColors.Accent else MobileColors.Line, shape)
            .clickable(enabled = editing, onClick = onToggleSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (editing) {
                SelectionCircle(checked)
            } else {
                Box(
                    Modifier
                        .height(38.dp)
                        .widthIn(min = 38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(MobileColors.SoftAccent)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${item.episodeIndex + 1}",
                        color = MobileColors.AccentText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("第 ${item.episodeIndex + 1} 集", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    val status = when (item.state) {
                        DownloadState.DOWNLOADING -> "${item.stage.ifBlank { "下载中" }} ${(item.progress * 100).roundToInt()}%"
                        DownloadState.QUEUED -> "排队中"
                        DownloadState.PAUSED -> "已暂停"
                        DownloadState.FAILED -> "下载失败"
                        DownloadState.CANCELLED -> "已取消"
                        DownloadState.COMPLETED -> "已完成"
                    }
                    Text(status, color = if (item.state == DownloadState.FAILED) MobileColors.Danger else MobileColors.AccentText,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                if (active) {
                    LinearProgressIndicator(
                        progress = { item.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = MobileColors.Accent,
                        trackColor = MobileColors.Cream,
                    )
                }
                val meta = buildList {
                    if (item.totalBytes > 0L) add("${formatBytes(item.bytes)} / ${formatBytes(item.totalBytes)}")
                    val speed = formatSpeed(item.speedBytesPerSec)
                    if (speed.isNotEmpty()) add(speed)
                }
                if (meta.isNotEmpty()) Text(meta.joinToString(" · "), color = MobileColors.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.error?.takeIf { it.isNotBlank() }?.let { Text(it, color = MobileColors.Danger, fontSize = 11.sp) }
            }
            if (!editing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (item.state) {
                        DownloadState.QUEUED, DownloadState.DOWNLOADING -> {
                            CircleIconButton(Icons.Rounded.Pause, "暂停", onPause)
                            CircleIconButton(Icons.Rounded.Close, "取消", onCancel)
                        }
                        DownloadState.PAUSED -> {
                            CircleIconButton(Icons.Rounded.PlayArrow, "继续", onResume)
                            CircleIconButton(Icons.Rounded.DeleteOutline, "移除", onDelete)
                        }
                        DownloadState.FAILED, DownloadState.CANCELLED -> {
                            CircleIconButton(Icons.Rounded.Refresh, "重试", onRetry)
                            CircleIconButton(Icons.Rounded.DeleteOutline, "移除", onDelete)
                        }
                        DownloadState.COMPLETED -> {}
                    }
                }
            }
        }
    }
}

@Composable
private fun CircleIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(MobileColors.SoftAccent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = MobileColors.AccentText, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun CompletedRow(
    item: DownloadItem,
    editing: Boolean,
    checked: Boolean,
    onToggleSelect: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = if (editing) onToggleSelect else onPlay)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (editing) {
            SelectionCircle(checked)
        } else {
            Box(
                Modifier
                    .height(38.dp)
                    .widthIn(min = 38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MobileColors.Cream)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    (item.episodeIndex + 1).toString(),
                    color = MobileColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("第 ${item.episodeIndex + 1} 集", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetaTag("MP4")
                if (item.bytes > 0L) Text(formatBytes(item.bytes), color = MobileColors.Muted, fontSize = 12.sp)
            }
        }
        if (!editing) {
            CircleIconButton(Icons.Rounded.DeleteOutline, "删除", onDelete)
            CircleIconButton(Icons.Rounded.PlayArrow, "播放", onPlay)
        }
    }
}

@Composable
private fun MetaTag(text: String) {
    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(MobileColors.Cream).padding(horizontal = 5.dp, vertical = 1.dp)) {
        Text(text, color = MobileColors.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun GridTile(
    item: DownloadItem,
    editing: Boolean,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val highlight = editing && checked
    Column(
        modifier
            .clip(shape)
            .background(if (highlight) MobileColors.SoftAccent else MobileColors.Card)
            .border(1.dp, if (highlight) MobileColors.Accent else MobileColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("第 ${item.episodeIndex + 1} 集", color = if (highlight) MobileColors.AccentText else MobileColors.Ink,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(if (item.bytes > 0L) formatBytes(item.bytes) else "MP4", color = MobileColors.Muted, fontSize = 10.sp, maxLines = 1)
        if (editing) SelectionCircle(checked)
    }
}

@Composable
private fun ViewPill(icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (selected) MobileColors.Card else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (selected) MobileColors.AccentText else MobileColors.Muted, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun SelectionCircle(checked: Boolean) {
    Box(
        Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (checked) MobileColors.Accent else Color.Transparent)
            .border(1.5.dp, if (checked) MobileColors.Accent else MobileColors.Muted.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun StorageFooter(summary: DownloadSummary, onClearAll: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            // 叠加悬浮底栏高度：我的页缓存 tab 下底栏悬在内容之上，汇总栏要抬到它上方。
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp + LocalMobileBottomInset.current)
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Storage, null, tint = MobileColors.Muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("已缓存 ${formatBytes(summary.completedBytes)} · ${summary.completedCount} 集", color = MobileColors.Muted, fontSize = 11.sp,
                modifier = Modifier.weight(1f))
            if (summary.completedCount > 0) {
                Text("清理全部", color = MobileColors.AccentText, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClearAll))
            }
        }
    }
}

@Composable
private fun BatchFooter(selectedCount: Int, allSelected: Boolean, unit: String, onToggleAll: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            // 叠加悬浮底栏高度：我的页缓存 tab 下底栏悬在内容之上，批量栏要抬到它上方。
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp + LocalMobileBottomInset.current)
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(onClick = onToggleAll) { Text(if (allSelected) "取消全选" else "全选", color = MobileColors.Ink, fontSize = 13.sp) }
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (selectedCount > 0) MobileColors.Danger else MobileColors.Cream)
                .clickable(enabled = selectedCount > 0, onClick = onDelete)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text("删除所选 ($selectedCount $unit)", color = if (selectedCount > 0) Color.White else MobileColors.Muted,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** 0 基集号压缩成「1-8,10-15」形式，供已合并产物展示范围。 */
private fun episodeSpanText(indexes: List<Int>): String {
    val sorted = indexes.distinct().sorted()
    if (sorted.isEmpty()) return ""
    val parts = ArrayList<String>()
    var start = sorted.first()
    var prev = start
    for (i in 1 until sorted.size) {
        val cur = sorted[i]
        if (cur == prev + 1) {
            prev = cur
        } else {
            parts += if (start == prev) "${start + 1}" else "${start + 1}-${prev + 1}"
            start = cur
            prev = cur
        }
    }
    parts += if (start == prev) "${start + 1}" else "${start + 1}-${prev + 1}"
    return parts.joinToString(",")
}

/** 复制管理器字节格式化，供 UI 局部使用，避免到处传 manager。 */
private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    val idx = minOf((Math.log(bytes.toDouble()) / Math.log(1024.0)).toInt(), units.lastIndex)
    val value = bytes / Math.pow(1024.0, idx.toDouble())
    return String.format(Locale.US, "%.1f %s", value, units[idx])
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    bytesPerSec > 0 -> "$bytesPerSec B/s"
    else -> ""
}
