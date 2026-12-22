// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.ContentType
import com.hongguotv.core.Series
import com.hongguotv.core.WatchState
import com.hongguotv.nativeapp.WatchProgress
import com.hongguotv.nativeapp.WatchTimeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * 手机端「观看统计」页：仿 iOS 屏幕使用时间。
 *
 * 结构（对齐 iOS 系统设置 → 屏幕使用时间）：
 *  - 顶部：每天 / 每周 / 每月 分段控件（下划线式）；
 *  - 主卡：周期时长大数字 + 环比 → 堆叠柱状图（按剧种分色 + 5 档刻度虚线横贯柱子）→
 *    剧种图例（一排并列：色点 + 剧种名 + 时长，长文本动态缩字号）→ 分隔线 → 总观看时长；
 *  - 统计详情卡：剧种筛选（全部/真人剧/漫剧/AI剧）+ 每部剧（封面 + 剧名 + 时长 + 箭头）。
 *
 *  柱状图按模式切换（对齐 iOS）：
 *  - 每天：24 小时分布，一根柱一小时，X 轴 0:00/6:00/12:00/18:00/24:00 均匀铺开，
 *    可水平滑动看近 7 天，非今天时右上「显示今天」；Y 轴固定 0/15/30/45/60 分钟；
 *  - 每周：本周 7 天，一根柱一天（周一~周日），Y 轴按峰值在 4/8/12/16/24 小时档位自适应；
 *  - 每月：近 6 个月，一根柱一月，Y 轴按峰值在 80/160/360/480/720 小时档位自适应。
 *
 * 数据全部来自 [WatchTimeStore]（按天+剧+剧种+小时累计的真实观看秒数），与观看历史解耦。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MobileWatchStatsScreen(
    store: WatchTimeStore,
    historyProvider: () -> List<WatchProgress>,
    onBack: () -> Unit,
    onOpenSeries: (Series) -> Unit,
) {
    val zone = remember { ZoneId.of("Asia/Shanghai") }
    val today = remember { LocalDate.now(zone) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0=日 1=周 2=月
    var detailFilter by remember { mutableIntStateOf(0) } // 0=全部 1=真人剧 2=漫剧 3=AI剧
    var filterMenuExpanded by remember { mutableStateOf(false) } // 详情筛选下拉菜单
    // ── 导出面板 ──────────────────────────────────────────────────────
    var exportDialog by remember { mutableStateOf(false) }
    // 导出模式：0=汇总（一部剧一行） 1=流水（每次播放一条，监控式）
    var exportMode by remember { mutableIntStateOf(0) }
    // 时间预设：0=今日 1=近7日 2=近30日 3=自定义
    var exportPreset by remember { mutableIntStateOf(2) } // 默认近 30 日
    var exportFrom by remember { mutableStateOf(today.minusDays(29)) } // 默认近 30 天
    var exportTo by remember { mutableStateOf(today) }
    var exportLimit by remember { mutableStateOf("200") }
    var exportBusy by remember { mutableStateOf(false) }
    var datePickerTarget by remember { mutableStateOf(0) } // 0=无 1=起始 2=结束
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd") }
    // 导出列顺序（序号固定第1列；后面按此顺序输出，null=未选中不导出）
    // 默认：剧名 / 剧种 / 题材 / 看至集数 / 观看时长，其余 4 框显示未选中的列（灰显）
    var exportOrder by remember {
        mutableStateOf(listOf<String?>(
            "title", "type", "tags", "progress", "duration", null, null, null, null,
        ))
    }
    // 排序：列标识（见 EXPORT_COLUMNS），默认按剧名（在默认导出列内）；asc=false 降序。
    // 排序选项动态跟随当前导出的列，避免出现「按一个没导出的列排序」的矛盾。
    var exportSort by remember { mutableStateOf("title") }
    var exportAsc by remember { mutableStateOf(false) }
    // 每天模式查看的日期偏移：0=今天，-1=昨天 … 最多 -6（近 7 天）。切到周/月时归零。
    var dayOffset by remember { mutableIntStateOf(0) }
    var accumulatedDrag by remember { mutableFloatStateOf(0f) }
    val selectedDay = today.plusDays(dayOffset.toLong())
    val snapshot by remember(mode, today, dayOffset) {
        derivedStateOf { buildSnapshot(store, mode, selectedDay, today, zone) }
    }
    // 详情列表按剧种筛选（全部/真人剧/漫剧/AI剧）。
    val filteredEntries = remember(snapshot.entries, detailFilter) {
        when (detailFilter) {
            1 -> snapshot.entries.filter { it.type.ifBlank { "short" } == "short" }
            2 -> snapshot.entries.filter { it.type == "comic" }
            3 -> snapshot.entries.filter { it.type == "ai" }
            else -> snapshot.entries
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        MobileTopBar(
            title = "观看统计",
            onBack = onBack,
            trailing = {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { exportDialog = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.FileDownload,
                        "导出观看记录",
                        tint = MobileColors.Ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        )

        SegmentTabs(
            labels = listOf("每天", "每周", "每月"),
            selected = mode,
            onSelect = {
                mode = it
                dayOffset = 0
                accumulatedDrag = 0f
            },
        )

        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            // ── 主卡 ────────────────────────────────────────────────────
            Column(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(22.dp)
                    .padding(horizontal = 18.dp, vertical = 20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(snapshot.headlineLabel, style = MaterialTheme.typography.bodyMedium, color = MobileColors.Muted)
                    Spacer(Modifier.weight(1f))
                    // 每天模式：查看的不是今天时，右上方显示「显示今天」按钮（对齐 iOS）。
                    if (mode == 0 && dayOffset != 0) {
                        Text(
                            "显示今天",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MobileColors.AccentText,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(MobileColors.Line.copy(alpha = 0.35f))
                                .clickable { dayOffset = 0 }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                Text(
                    formatDuration(snapshot.headlineSeconds),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MobileColors.Ink,
                    letterSpacing = (-1).sp,
                )
                val delta = snapshot.deltaSeconds
                Text(
                    text = when {
                        delta > 0 -> "比上一${snapshot.periodUnit}多 ${formatDuration(delta)}"
                        delta < 0 -> "比上一${snapshot.periodUnit}少 ${formatDuration(-delta)}"
                        else -> "与上一${snapshot.periodUnit}持平"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (delta > 0) MobileColors.Danger else MobileColors.Muted,
                )

                Spacer(Modifier.height(20.dp))

                // 每天模式：水平滑动切换查看日期（右滑看更早、左滑看更新），范围近 7 天。
                val chartModifier = if (mode == 0) {
                    Modifier.pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                dayOffset = when {
                                    accumulatedDrag > 48f -> (dayOffset - 1).coerceAtLeast(-6)
                                    accumulatedDrag < -48f -> (dayOffset + 1).coerceAtMost(0)
                                    else -> dayOffset
                                }
                                accumulatedDrag = 0f
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                accumulatedDrag += dragAmount
                            },
                        )
                    }
                } else Modifier
                Box(chartModifier.fillMaxWidth()) {
                    StackedBarChart(
                        bars = snapshot.bars,
                        maxSeconds = snapshot.chartMax,
                        xLabels = snapshot.xLabels,
                        yLabels = snapshot.yLabels,
                        dense = snapshot.denseBars,
                    )
                }

                Spacer(Modifier.height(18.dp))

                val legend = snapshot.legend
                if (legend.isNotEmpty()) {
                    // 一排并列；字号随最长时长文本动态收缩，避免「999小时59分59秒」挤爆。
                    val longest = legend.maxOfOrNull { formatDuration(it.seconds).length } ?: 0
                    val legendSp = when {
                        longest >= 11 -> 9.sp
                        longest >= 9 -> 10.sp
                        longest >= 7 -> 11.sp
                        else -> 13.sp
                    }
                    Row(Modifier.fillMaxWidth()) {
                        legend.forEach { item -> LegendCell(item, legendSp, Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(14.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))
                    Spacer(Modifier.height(14.dp))
                }

                Text("总观看时长", style = MaterialTheme.typography.bodyMedium, color = MobileColors.Muted)
                Spacer(Modifier.height(4.dp))
                Text(
                    formatDuration(snapshot.totalSeconds),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MobileColors.Ink,
                )
            }

            Spacer(Modifier.height(16.dp))

            // ── 统计详情 ────────────────────────────────────────────────
            Column(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(22.dp)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("统计详情", style = MaterialTheme.typography.titleMedium, color = MobileColors.Ink)
                    Spacer(Modifier.weight(1f))
                    // 右侧单个筛选按钮：点击弹出菜单选 全部/真人剧/漫剧/AI剧。
                    val filterLabels = listOf("全部", "真人剧", "漫剧", "AI剧")
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(MobileColors.Line.copy(alpha = 0.35f))
                                .clickable { filterMenuExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(filterLabels[detailFilter], fontSize = 12.sp, color = MobileColors.AccentText)
                            Spacer(Modifier.width(3.dp))
                            Icon(
                                Icons.Rounded.ArrowDropDown, null,
                                tint = MobileColors.AccentText, modifier = Modifier.size(16.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = filterMenuExpanded,
                            onDismissRequest = { filterMenuExpanded = false },
                        ) {
                            filterLabels.forEachIndexed { idx, label ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            label,
                                            color = if (idx == detailFilter) MobileColors.AccentText else MobileColors.Ink,
                                            fontWeight = if (idx == detailFilter) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        detailFilter = idx
                                        filterMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                // 展示上限：只显示观看时长最长的固定条数，不做"展开全部"，避免列表过长。
                val DETAIL_LIMIT = 200
                val visibleEntries = filteredEntries.take(DETAIL_LIMIT)
                if (filteredEntries.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                        Text("还没有观看记录，去看几部剧吧", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                    }
                } else {
                    visibleEntries.forEachIndexed { idx, entry ->
                        SeriesTimeRow(
                            entry = entry,
                            index = idx + 1,
                            onClick = {
                                runCatching {
                                    onOpenSeries(
                                        Series(
                                            id = entry.seriesId,
                                            title = entry.title,
                                            cover = entry.cover,
                                            contentType = ContentType.fromStored(entry.type),
                                        )
                                    )
                                }
                            },
                        )
                        Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))
                    }
                    if (filteredEntries.size > DETAIL_LIMIT) {
                        Text(
                            "共 ${filteredEntries.size} 部，仅展示前 $DETAIL_LIMIT 部",
                            fontSize = 12.sp,
                            color = MobileColors.Muted,
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        // ── 导出配置面板 ────────────────────────────────────────────────
        if (exportDialog) {
            ExportDialog(
                from = exportFrom,
                to = exportTo,
                mode = exportMode,
                onMode = { exportMode = it },
                preset = exportPreset,
                today = today,
                limitText = exportLimit,
                busy = exportBusy,
                dateFormatter = dateFormatter,
                onPreset = { p ->
                    exportPreset = p
                    when (p) {
                        0 -> { exportFrom = today; exportTo = today }               // 今日
                        1 -> { exportFrom = today.minusDays(6); exportTo = today }  // 近7日
                        2 -> { exportFrom = today.minusDays(29); exportTo = today } // 近30日
                        else -> Unit // 自定义：保留当前日期，等待用户点日期行
                    }
                },
                onPickDate = { datePickerTarget = it },
                onLimitChange = { exportLimit = it },
                order = exportOrder,
                onPick = { slot, column ->
                    val removedKey = if (column == null) exportOrder.getOrNull(slot) else null
                    exportOrder = exportOrder.toMutableList().apply {
                        if (column == null) {
                            // 清空此框：导出时跳过该列
                            this[slot] = null
                        } else {
                            val from = indexOf(column)
                            if (from >= 0 && from != slot) {
                                // 该列已在别的框：两框对调，原来那框接住本框的值（可能是 null 空框）
                                this[from] = this[slot]
                            }
                            this[slot] = column
                        }
                    }
                    // 排序联动：若被清掉的正是当前排序列，自动回退到第一个仍导出的列
                    if (removedKey != null && removedKey == exportSort) {
                        exportSort = exportOrder.filterNotNull().firstOrNull() ?: "duration"
                    }
                },
                sort = exportSort, asc = exportAsc,
                onSort = { exportSort = it }, onAsc = { exportAsc = it },
                onDismiss = { if (!exportBusy) exportDialog = false },
                onExport = exportClick@ {
                    // 汇总模式无任何选中列时拒绝导出（流水模式不依赖列选择，不受限）
                    if (exportMode == 0 && exportOrder.filterNotNull().isEmpty()) {
                        Toast.makeText(context, "请至少选择一列再导出", Toast.LENGTH_SHORT).show()
                        return@exportClick
                    }
                    val limit = exportLimit.toIntOrNull()?.coerceIn(1, 10000) ?: 200
                    exportBusy = true
                    // 历史快照在点击时取一次（内存操作），按 seriesId 建索引供导出富化。
                    val history = historyProvider().associateBy { it.series.id }
                    val mode = exportMode
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            if (mode == 1) {
                                exportWatchTimeFlowCsv(context, store, exportFrom, exportTo)
                            } else {
                                exportWatchTimeCsv(context, store, exportFrom, exportTo, limit, exportOrder, exportSort, exportAsc, history)
                            }
                        }
                        exportBusy = false
                        exportDialog = false
                        result.fold(
                            onSuccess = { Toast.makeText(context, "已导出到 Download/红果TV/", Toast.LENGTH_SHORT).show() },
                            onFailure = { Toast.makeText(context, "导出失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show() },
                        )
                    }
                },
            )
        }
    }

    // ── 日期选择器 ──────────────────────────────────────────────────────
    if (datePickerTarget != 0) {
        val initial = (if (datePickerTarget == 1) exportFrom else exportTo)
            .atStartOfDay(zone).toInstant().toEpochMilli()
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { datePickerTarget = 0 },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                        exportPreset = 3 // 手动改日期后切到「自定义」
                        if (datePickerTarget == 1) {
                            exportFrom = picked
                            if (exportTo.isBefore(picked)) exportTo = picked
                        } else {
                            exportTo = picked
                            if (exportFrom.isAfter(picked)) exportFrom = picked
                        }
                    }
                    datePickerTarget = 0
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { datePickerTarget = 0 }) { Text("取消") }
            },
        ) {
            DatePicker(state = dateState)
        }
    }
}

/** 可导出列：标识 → 中文表头。序号固定第1列，不在此列。 */
private val EXPORT_COLUMNS = listOf(
    "title" to "剧名",
    "type" to "剧种",
    "duration" to "观看时长",
    "watchSpan" to "观看时间",
    "status" to "状态",
    "progress" to "看至集数",
    "tags" to "题材",
    "peakHour" to "最常时段",
    "avgDuration" to "日均时长",
)
private fun exportColumnLabel(key: String?): String =
    EXPORT_COLUMNS.firstOrNull { it.first == key }?.second ?: "空"

/** 导出配置面板：时间区间 + 剧数量 + 列顺序 + 排序，存到 Download。 */
@Composable
private fun ExportDialog(
    from: LocalDate,
    to: LocalDate,
    mode: Int,
    onMode: (Int) -> Unit,
    preset: Int,
    today: LocalDate,
    limitText: String,
    busy: Boolean,
    dateFormatter: DateTimeFormatter,
    order: List<String?>,
    onPick: (Int, String?) -> Unit,
    sort: String,
    asc: Boolean,
    onSort: (String) -> Unit,
    onAsc: (Boolean) -> Unit,
    onPreset: (Int) -> Unit,
    onPickDate: (Int) -> Unit,
    onLimitChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
) {
    var expandedSlot by remember { mutableIntStateOf(-1) } // 当前展开的框序号，-1=无
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MobileColors.Card,
        title = null,
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 标题区：图标徽章 + 标题 + 副标题
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MobileColors.SoftAccent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.FileDownload,
                            contentDescription = null,
                            tint = MobileColors.AccentText,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("导出观看记录", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MobileColors.Ink)
                        Text("生成 CSV，可用 Excel / WPS 打开", fontSize = 12.sp, color = MobileColors.Muted)
                    }
                }

                // 导出模式：汇总（一部剧一行）/ 流水（每次播放一条，监控式）
                ExportSectionLabel("导出模式")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportChip("汇总", mode == 0, !busy) { onMode(0) }
                    ExportChip("流水", mode == 1, !busy) { onMode(1) }
                }
                Text(
                    if (mode == 1) "流水：按时间顺序，每次播放记一条（开始~结束、剧名、时长）"
                    else "汇总：一部剧一行，累计时长与统计明细",
                    fontSize = 11.sp, color = MobileColors.Muted,
                )

                // 时间区间：预设快捷 + 自定义日期
                ExportSectionLabel("时间区间")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportChip("今日", preset == 0, !busy) { onPreset(0) }
                    ExportChip("近7日", preset == 1, !busy) { onPreset(1) }
                    ExportChip("近30日", preset == 2, !busy) { onPreset(2) }
                    ExportChip("自定义", preset == 3, !busy) { onPreset(3) }
                }
                ExportDateRow("开始", from.format(dateFormatter), !busy) { onPickDate(1) }
                ExportDateRow("结束", to.format(dateFormatter), !busy) { onPickDate(2) }

                // 数量（流水模式用不上，隐藏）
                if (mode == 0) {
                    ExportSectionLabel("导出数量")
                    OutlinedTextField(
                        value = limitText,
                        onValueChange = onLimitChange,
                        label = { Text("剧数量（1~10000）") },
                        singleLine = true,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // ── 以下仅汇总模式：列顺序 + 排序方式 ──────────────────────
                if (mode == 0) {
                // 列顺序：序号固定第1列，后面每个框点开选一列；选已被占用的列=对调
                ExportSectionLabel("列顺序 · 序号固定在第 1 列")
                // 未占用的列：空框借用它们显示（灰显=未选中），只是展示，不参与导出
                val unselectedColumns = EXPORT_COLUMNS.map { it.first }.filter { it !in order }
                var unselectedCursor = 0
                order.withIndex().chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (slot, key) ->
                            Box(Modifier.weight(1f)) {
                                val filled = key != null
                                // 空框显示一个未选中的列名（灰显），不再是"空"
                                val displayLabel = if (filled) exportColumnLabel(key)
                                    else unselectedColumns.getOrNull(unselectedCursor++)?.let { exportColumnLabel(it) } ?: "空"
                                val boxShape = RoundedCornerShape(10.dp)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(boxShape)
                                        .background(
                                            if (filled) MobileColors.SoftAccent
                                            else MobileColors.Line.copy(alpha = 0.16f)
                                        )
                                        .then(
                                            if (filled) Modifier.border(1.dp, MobileColors.AccentBorder, boxShape)
                                            else Modifier
                                        )
                                        .clickable(enabled = !busy) { expandedSlot = slot }
                                        .padding(horizontal = 6.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Box(
                                        Modifier
                                            .size(18.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (filled) MobileColors.Accent
                                                else MobileColors.Line.copy(alpha = 0.5f)
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${slot + 2}",
                                            modifier = Modifier.fillMaxWidth(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            color = if (filled) MobileColors.Canvas else MobileColors.InkSoft,
                                        )
                                    }
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        displayLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (filled) MobileColors.Ink else MobileColors.Muted,
                                        maxLines = 1,
                                    )
                                }
                                DropdownMenu(
                                    expanded = expandedSlot == slot,
                                    onDismissRequest = { expandedSlot = -1 },
                                ) {
                                    EXPORT_COLUMNS.forEach { (k, label) ->
                                        val occupant = order.indexOf(k)
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (occupant >= 0 && occupant != slot) "$label（与第${occupant + 2}列对调）"
                                                    else label,
                                                    fontSize = 13.sp,
                                                    color = MobileColors.Ink,
                                                )
                                            },
                                            enabled = occupant != slot,
                                            onClick = {
                                                onPick(slot, k)
                                                expandedSlot = -1
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("清空此列（不导出）", fontSize = 13.sp, color = MobileColors.Muted) },
                                        enabled = key != null,
                                        onClick = {
                                            onPick(slot, null)
                                            expandedSlot = -1
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 排序方式：只列出当前导出的列，与列顺序联动
                ExportSectionLabel("排序方式 · 按已导出的列")
                val sortableKeys = order.filterNotNull()
                if (sortableKeys.isEmpty()) {
                    Text("请先选择至少一列", fontSize = 12.sp, color = MobileColors.Muted)
                } else {
                    sortableKeys.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { key ->
                                ExportChip(exportColumnLabel(key), sort == key, !busy) { onSort(key) }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportChip("降序", !asc, !busy) { onAsc(false) }
                    ExportChip("升序", asc, !busy) { onAsc(true) }
                }
                } // if (mode == 0) 结束
            }
        },
        confirmButton = {
            // 汇总模式必须至少保留一列：全清空时导出只有序号的空壳表，禁止导出
            val noColumn = mode == 0 && order.filterNotNull().isEmpty()
            TextButton(enabled = !busy && !noColumn, onClick = onExport) {
                Text(
                    when {
                        busy -> "导出中…"
                        noColumn -> "请至少选一列"
                        else -> "导出"
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消", color = MobileColors.Muted) }
        },
    )
}

/** 面板分区标题：左侧强调色短竖条 + 文字。 */
@Composable
private fun ExportSectionLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 3.dp, height = 13.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MobileColors.Accent),
        )
        Spacer(Modifier.width(7.dp))
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MobileColors.Muted)
    }
}

/** 面板日期行：左侧标签 + 日期值 + 右侧下拉箭头，点按弹出日历。 */
@Composable
private fun ExportDateRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MobileColors.Line.copy(alpha = 0.16f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = MobileColors.Muted, modifier = Modifier.width(36.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MobileColors.AccentText)
        Spacer(Modifier.weight(1f))
        Icon(
            Icons.Rounded.ArrowDropDown,
            contentDescription = null,
            tint = MobileColors.Muted,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 面板用的轻量可选 Chip：选中填充强调色、反色文字。 */
@Composable
private fun ExportChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MobileColors.Accent else MobileColors.Line.copy(alpha = 0.16f)
    val fg = if (selected) MobileColors.Canvas else MobileColors.InkSoft
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (enabled) fg else fg.copy(alpha = 0.5f),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/** 分段控件：选中项下方一条强调色下划线。 */
@Composable
private fun SegmentTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        labels.forEachIndexed { idx, label ->
            val active = idx == selected
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(idx) }
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (active) MobileColors.Ink else MobileColors.Muted,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .width(40.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(if (active) MobileColors.Accent else Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun LegendCell(item: LegendItem, durationSp: androidx.compose.ui.unit.TextUnit, modifier: Modifier) {
    // 一排三列，色点 + 剧种名（小字）一行，时长独占一行；时长字号由调用方按最长文本动态给定。
    Column(modifier.padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(item.color))
            Spacer(Modifier.width(5.dp))
            Text(item.label, fontSize = 11.sp, color = item.color, maxLines = 1)
        }
        Spacer(Modifier.height(2.dp))
        Text(
            formatDuration(item.seconds),
            fontSize = durationSp,
            fontWeight = FontWeight.SemiBold,
            color = MobileColors.Ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun SeriesTimeRow(entry: WatchTimeStore.SeriesTime, index: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            index.toString(),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MobileColors.Subtle,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(32.dp),
        )
        if (entry.cover.isNotBlank()) {
            MobileImage(
                entry.cover,
                Modifier.size(width = 44.dp, height = 44.dp).clip(RoundedCornerShape(10.dp)),
                fallback = entry.title,
            )
        } else {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(MobileColors.SoftAccent),
                contentAlignment = Alignment.Center,
            ) {
                Text(entry.title.take(1), color = MobileColors.AccentText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.title.ifBlank { "未知短剧" },
                style = MaterialTheme.typography.bodyMedium,
                color = MobileColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "${typeLabel(entry.type)} · ${formatDuration(entry.seconds)}",
                style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(18.dp))
    }
}

/**
 * 堆叠柱状图：每根柱按剧种从下到上堆叠（真人/漫剧/AI）。
 *  - 5 条刻度虚线（顶 / 1/4 / 1/2 / 3/4 / 底）横贯整个绘图区，**叠在柱子之上**，
 *    所以柱子内部同样能看到虚线分段，更直观；
 *  - [yLabels] 是固定的 5 档刻度文本（从大到小），紧贴柱子右侧、左对齐；
 *  - [xLabels] 独立成行、均匀铺开（SpaceBetween），不再挤在窄柱下方，避免显示不全；
 *  - [dense]=true 时柱子很细（24 小时），间距收窄。
 */
@Composable
private fun StackedBarChart(
    bars: List<Bar>,
    maxSeconds: Long,
    xLabels: List<String>,
    yLabels: List<String>,
    dense: Boolean,
) {
    if (bars.isEmpty()) return
    val chartH = 168.dp
    val axisW = 52.dp
    val topPad = 6.dp
    val bottomPad = 22.dp
    val plotH = chartH - bottomPad
    val barGap = if (dense) 2.dp else 6.dp

    // 5 档刻度：从 max 到 0，等分 4 段
    val ticks = listOf(1f, 0.75f, 0.5f, 0.25f, 0f)
    val dashColor = MobileColors.Line.copy(alpha = 0.55f)

    Row(Modifier.fillMaxWidth().height(chartH)) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            // ── 柱子层（先画，在下）─────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(plotH - topPad)
                    .align(Alignment.TopCenter)
                    .padding(top = topPad),
                horizontalArrangement = Arrangement.spacedBy(barGap),
                verticalAlignment = Alignment.Bottom,
            ) {
                bars.forEach { bar ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Box(
                            Modifier.fillMaxWidth().weight(1f)
                                .clip(RoundedCornerShape(if (dense) 2.dp else 5.dp))
                                .background(MobileColors.Cream),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().fillMaxHeight()
                                    .clip(RoundedCornerShape(if (dense) 2.dp else 5.dp)),
                                verticalArrangement = Arrangement.Bottom,
                            ) {
                                TYPE_ORDER.forEach { t ->
                                    val sec = bar.byType[t] ?: 0L
                                    if (sec > 0 && maxSeconds > 0) {
                                        val frac = (sec.toFloat() / maxSeconds.toFloat()).coerceIn(0f, 1f)
                                        Box(Modifier.fillMaxWidth().fillMaxHeight(frac).background(typeColor(t)))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // ── 虚线层（后画，在上）：贯穿整块绘图区，柱子内部可见 ──────
            Column(
                Modifier.fillMaxWidth().height(plotH).padding(top = topPad),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                ticks.forEach {
                    Box(
                        Modifier.fillMaxWidth().height(1.dp).drawBehind {
                            drawLine(
                                color = dashColor,
                                start = androidx.compose.ui.geometry.Offset(0f, size.height / 2),
                                end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                            )
                        },
                    )
                }
            }
            // ── X 轴时间标签：独立成行、均匀铺开，避免显示不全 ─────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(bottomPad)
                    .align(Alignment.BottomCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                xLabels.forEach { label ->
                    Text(label, fontSize = 10.sp, color = MobileColors.Muted, maxLines = 1)
                }
            }
        }
        // ── 右侧 Y 轴刻度：固定 5 档文本，紧贴柱子、左对齐 ─────────────
        Column(
            Modifier.width(axisW).height(plotH).padding(top = topPad, start = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.Start,
        ) {
            yLabels.forEach { label ->
                Text(label, fontSize = 10.sp, color = MobileColors.Muted, maxLines = 1)
            }
        }
    }
}

// ── 聚合与格式化 ─────────────────────────────────────────────────────────────

private val TYPE_ORDER = listOf("short", "comic", "ai")

private fun typeLabel(stored: String) = when (stored) {
    "comic" -> "漫剧"
    "ai" -> "AI剧"
    else -> "真人剧"
}

private fun typeColor(stored: String): Color = when (stored) {
    "comic" -> Color(0xFFBF5AF2) // 紫
    "ai" -> Color(0xFFFF9F0A)    // 橙
    else -> Color(0xFF0A84FF)    // 蓝（真人剧）
}

private data class Snapshot(
    val headlineLabel: String,
    val headlineSeconds: Long,
    val periodUnit: String,
    val deltaSeconds: Long,
    val totalSeconds: Long,
    val bars: List<Bar>,
    val chartMax: Long,
    val xLabels: List<String>,
    val yLabels: List<String>,
    val denseBars: Boolean,
    val legend: List<LegendItem>,
    val entries: List<WatchTimeStore.SeriesTime>,
)

private data class Bar(val byType: Map<String, Long>, val isCurrent: Boolean)
private data class LegendItem(val label: String, val seconds: Long, val color: Color)

private fun buildSnapshot(
    store: WatchTimeStore,
    mode: Int,
    day: LocalDate,
    today: LocalDate,
    zone: ZoneId,
): Snapshot {
    // 固定刻度：每天 4 段（0/15/30/45/1小时），每周 4 段（0/6/12/18/24小时），
    // 每月 4 段（0/180/360/540/720小时）——Y 轴标签固定、不再随数据浮动。
    val (start, end, prevStart, prevEnd, unit) = when (mode) {
        0 -> Quad(day, day, day.minusDays(1), day.minusDays(1), "天")
        1 -> {
            val ws = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            Quad(ws, today, ws.minusWeeks(1), ws.minusWeeks(1).plusDays(6), "周")
        }
        else -> {
            val ms = today.withDayOfMonth(1)
            Quad(ms, today, ms.minusMonths(1), ms.minusMonths(1).with(TemporalAdjusters.lastDayOfMonth()), "月")
        }
    }

    val total = store.rangeTotal(start, end)
    val prevTotal = store.rangeTotal(prevStart, prevEnd)
    val delta = total - prevTotal

    val bars: List<Bar>
    val xLabels: List<String>
    val yLabels: List<String>
    val dense: Boolean
    val chartMax: Long
    val headlineLabel: String
    val headlineSeconds: Long

    when (mode) {
        0 -> {
            // 每天：24 小时柱状图。大数字 = 当日总时长（iOS「今天」口径）。
            val hourMap = store.dayHourTypeTotals(day)
            bars = (0..23).map { h -> Bar(hourMap[h] ?: emptyMap(), isCurrent = false) }
            // X 轴时间：0:00 / 6:00 / 12:00 / 18:00 / 24:00（图表内均匀铺开）。
            xLabels = listOf("0:00", "6:00", "12:00", "18:00", "24:00")
            yLabels = listOf("1小时", "45分钟", "30分钟", "15分钟", "0分钟")
            dense = true
            chartMax = 3600L // 每小时物理上限 60 分钟
            headlineLabel = dateHeading(day, today)
            headlineSeconds = total
        }
        1 -> {
            // 每周：本周 7 天，一根柱一天。大数字 = 本周日均。
            val ws = start
            bars = (0..6).map { i ->
                val d = ws.plusDays(i.toLong())
                Bar(store.dayTypeTotals(d), isCurrent = d == today)
            }
            xLabels = (0..6).map { weekdayLabel(ws.plusDays(it.toLong()).dayOfWeek) }
            val peak = bars.maxOfOrNull { it.byType.values.sum() } ?: 0L
            val (axisMax, axisLabels) = dynamicScale(peak, listOf(4L, 8L, 12L, 16L, 24L))
            yLabels = axisLabels
            chartMax = axisMax
            dense = false
            headlineLabel = "本周日均"
            headlineSeconds = total / 7
        }
        else -> {
            // 每月：近 6 个月。大数字 = 本月日均。
            val ms = start
            bars = (5 downTo 0).map { i ->
                val s = ms.minusMonths(i.toLong()).withDayOfMonth(1)
                val e = s.with(TemporalAdjusters.lastDayOfMonth())
                Bar(store.rangeTypeTotals(s, minOf(e, today)), isCurrent = i == 0)
            }
            xLabels = (0..5).map { idx ->
                val s = ms.minusMonths((5 - idx).toLong()).withDayOfMonth(1)
                "${s.monthValue}月"
            }
            val peak = bars.maxOfOrNull { it.byType.values.sum() } ?: 0L
            val (axisMax, axisLabels) = dynamicScale(peak, listOf(80L, 160L, 360L, 480L, 720L))
            yLabels = axisLabels
            chartMax = axisMax
            dense = false
            headlineLabel = "本月日均"
            headlineSeconds = total / today.dayOfMonth.coerceAtLeast(1)
        }
    }

    val legend = store.rangeTypeTotals(start, end)
        .map { (t, sec) -> LegendItem(typeLabel(t), sec, typeColor(t)) }
        .sortedByDescending { it.seconds }

    return Snapshot(
        headlineLabel, headlineSeconds, unit, delta, total,
        bars, chartMax, xLabels, yLabels, dense, legend, store.rangeEntries(start, end),
    )
}

/** 每天模式头部日期：今天显示「今天」，否则显示「M月d日 星期X」。 */
private fun dateHeading(day: LocalDate, today: LocalDate): String =
    if (day == today) "今天" else "${day.monthValue}月${day.dayOfMonth}日 星期${weekdayLabel(day.dayOfWeek)}"

private data class Quad(val start: LocalDate, val end: LocalDate, val prevStart: LocalDate, val prevEnd: LocalDate, val unit: String)

/**
 * 动态档位：从候选满格里挑第一个能容纳峰值（留 15% 余量）的档，柱子接近满格、刻度真实。
 * 每周候选 4/8/12/16/24 小时，每月候选 80/160/360/480/720 小时。
 * 返回 Pair(满格秒数, 5 档 Y 轴标签 从大到小)。
 */
private fun dynamicScale(peak: Long, hourCandidates: List<Long>): Pair<Long, List<String>> {
    val target = peak * 115 / 100 // 留 15% 余量，避免峰值刚好顶格
    val maxHours = hourCandidates.firstOrNull { it * 3600L >= target } ?: hourCandidates.last()
    val max = maxHours * 3600L
    val labels = listOf(
        "${maxHours}小时",
        "${maxHours * 3 / 4}小时",
        "${maxHours / 2}小时",
        "${maxHours / 4}小时",
        "0小时",
    )
    return max to labels
}

private fun weekdayLabel(d: DayOfWeek) = when (d) {
    DayOfWeek.MONDAY -> "一"; DayOfWeek.TUESDAY -> "二"; DayOfWeek.WEDNESDAY -> "三"
    DayOfWeek.THURSDAY -> "四"; DayOfWeek.FRIDAY -> "五"; DayOfWeek.SATURDAY -> "六"
    DayOfWeek.SUNDAY -> "日"
}

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0) return "0分钟"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 -> if (m > 0) "${h}小时${m}分钟" else "${h}小时"
        m > 0 -> "${m}分钟"
        else -> "${seconds}秒"
    }
}

// ── 观看记录导出 ────────────────────────────────────────────────────────

private const val EXPORT_FOLDER = "红果TV"
private val exportFileStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
private val exportZone: ZoneId = ZoneId.of("Asia/Shanghai")

/** 把指定时间区间内的观看明细导出为 CSV，写入公共 Download/红果TV/ 目录。返回保存位置文本。 */
private fun exportWatchTimeCsv(
    context: Context,
    store: WatchTimeStore,
    from: LocalDate,
    to: LocalDate,
    dramaLimit: Int,
    order: List<String?>,
    sort: String,
    asc: Boolean,
    history: Map<String, WatchProgress>,
): Result<String> = runCatching {
    // 主排序键来自当前选中的列；次键统一用时长+剧名，避免并列时顺序抖动。
    val ordered = store.rangeEntries(from, to).let { list ->
        fun statusRank(id: String): Int {
            val p = history[id] ?: return -1
            return if (WatchState.isSeriesFinished(p)) 2 else 1
        }
        fun progressValue(id: String): Float {
            val p = history[id] ?: return -1f
            val total = if (p.episodeCount > 0) p.episodeCount else p.series.episodes.size
            return if (total > 0) (p.episodeIndex + 1).toFloat() / total else -1f
        }
        fun peakHourOf(r: WatchTimeStore.SeriesTime): Int =
            r.hours.filter { it.value > 0L }.maxByOrNull { it.value }?.key ?: -1
        val primary: Comparator<WatchTimeStore.SeriesTime> = when (sort) {
            "title" -> compareBy<WatchTimeStore.SeriesTime> { it.title }
            "type" -> compareBy<WatchTimeStore.SeriesTime> { typeLabelOf(it.type) }
            "watchSpan" -> compareBy<WatchTimeStore.SeriesTime> { it.lastAt }
            "status" -> compareBy<WatchTimeStore.SeriesTime> { statusRank(it.seriesId) }
            "progress" -> compareBy<WatchTimeStore.SeriesTime> { progressValue(it.seriesId) }
            "tags" -> compareBy<WatchTimeStore.SeriesTime> { history[it.seriesId]?.series?.tags ?: "" }
            "peakHour" -> compareBy<WatchTimeStore.SeriesTime> { peakHourOf(it) }
            "avgDuration" -> compareBy<WatchTimeStore.SeriesTime> {
                if (it.days > 0) it.seconds / it.days else it.seconds
            }
            else -> compareBy<WatchTimeStore.SeriesTime> { it.seconds } // duration
        }.thenBy { it.seconds }.thenBy { it.title }
        if (asc) list.sortedWith(primary) else list.sortedWith(primary.reversed())
    }
    val rows = ordered.take(dramaLimit.coerceAtLeast(1))

    // 动态表头与行：序号固定第1列，其余按 order 顺序输出，空框跳过；时长用进位格式，不输出裸秒数。
    val activeOrder = order.filterNotNull()
    val stampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    fun stampOf(ms: Long): String =
        if (ms <= 0L) "" else LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), exportZone).format(stampFmt)
    fun cellFor(key: String, r: WatchTimeStore.SeriesTime): String = when (key) {
        "title" -> csvCell(r.title.ifBlank { "未知短剧" })
        "type" -> csvCell(typeLabelOf(r.type))
        "duration" -> csvCell(formatDuration(r.seconds))
        "watchSpan" -> {
            val f = stampOf(r.firstAt)
            val l = stampOf(r.lastAt)
            csvCell(when {
                f.isNotBlank() && l.isNotBlank() && f != l -> "$f ~ $l"
                l.isNotBlank() -> l
                f.isNotBlank() -> f
                else -> ""
            })
        }
        "status" -> {
            val p = history[r.seriesId]
            csvCell(when {
                p == null -> "未知"
                WatchState.isSeriesFinished(p) -> "已看完"
                else -> "未看完"
            })
        }
        "progress" -> {
            val p = history[r.seriesId]
            val total = p?.let { if (it.episodeCount > 0) it.episodeCount else it.series.episodes.size } ?: 0
            val cur = p?.let { (it.episodeIndex + 1).coerceAtLeast(0) } ?: 0
            csvCell(when {
                p == null -> ""
                total > 0 -> "$cur/$total"
                else -> "第${cur}集"
            })
        }
        "tags" -> csvCell(history[r.seriesId]?.series?.tags?.ifBlank { "" } ?: "")
        "peakHour" -> {
            val h = r.hours.filter { it.value > 0L }.maxByOrNull { it.value }?.key
            csvCell(if (h == null) "" else "%02d:00-%02d:00".format(h, (h + 1) % 24))
        }
        "avgDuration" -> csvCell(formatDuration(if (r.days > 0) r.seconds / r.days else r.seconds))
        else -> ""
    }
    // 汇总统计（基于实际导出的 rows）
    var totalSeconds = 0L
    var totalEpisodes = 0L
    var finishedCount = 0
    var unfinishedCount = 0
    rows.forEach { r ->
        totalSeconds += r.seconds
        val p = history[r.seriesId]
        if (p != null) {
            totalEpisodes += (p.episodeIndex + 1).coerceAtLeast(0).toLong()
            if (WatchState.isSeriesFinished(p)) finishedCount++ else unfinishedCount++
        }
    }

    val header = buildList {
        add("序号")
        activeOrder.forEach { add(exportColumnLabel(it)) }
    }
    val sb = StringBuilder()
    sb.append('\uFEFF') // UTF-8 BOM，Excel 双击打开中文不乱码
    sb.append("红果TV 观看记录导出\n")
    sb.append("统计区间,").append(csvCell("$from ~ $to")).append('\n')
    sb.append("导出时间,").append(csvCell(LocalDateTime.now(exportZone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))).append('\n')
    sb.append("观看总时长,").append(csvCell(formatDuration(totalSeconds))).append('\n')
    sb.append("观看剧数量,").append(rows.size).append('\n')
    sb.append("观看总集数(各剧看至集数合计),").append(totalEpisodes).append('\n')
    sb.append("已看完,").append(finishedCount).append("部\n")
    sb.append("未看完,").append(unfinishedCount).append("部\n").append('\n')
    sb.append(header.joinToString(",")).append('\n')
    rows.forEachIndexed { idx, r ->
        val fields = buildList {
            add((idx + 1).toString())
            activeOrder.forEach { add(cellFor(it, r)) }
        }
        sb.append(fields.joinToString(",")).append('\n')
    }
    val fileName = "观看记录_${from}_${to}_${LocalDateTime.now(exportZone).format(exportFileStamp)}.csv"
    writeCsvToDownload(context, fileName, sb.toString())
}

/**
 * 流水模式导出：按时间顺序，每次「开始播放→结算」记一条，形如监控/银行流水。
 * 固定列：序号、日期、开始时间、结束时间、剧名、剧种、观看时长。数据来自 [WatchTimeStore.rangeSessions]。
 */
private fun exportWatchTimeFlowCsv(
    context: Context,
    store: WatchTimeStore,
    from: LocalDate,
    to: LocalDate,
): Result<String> = runCatching {
    val sessions = store.rangeSessions(from, to) // 已按开始时间正序（旧→新）
    val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    fun stampOf(ms: Long): String =
        if (ms <= 0L) "" else LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), exportZone).format(timeFmt)
    val totalSeconds = sessions.sumOf { it.seconds }

    val sb = StringBuilder()
    sb.append('\uFEFF')
    sb.append("红果TV 观看流水导出\n")
    sb.append("统计区间,").append(csvCell("$from ~ $to")).append('\n')
    sb.append("导出时间,").append(csvCell(LocalDateTime.now(exportZone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))).append('\n')
    sb.append("观看段数,").append(sessions.size).append('\n')
    sb.append("观看总时长,").append(csvCell(formatDuration(totalSeconds))).append('\n').append('\n')
    sb.append("序号,日期,开始时间,结束时间,剧名,剧种,观看时长\n")
    sessions.forEachIndexed { idx, s ->
        val startMs = stampOf(s.startAt)
        val date = if (startMs.length >= 10) startMs.substring(0, 10) else ""
        val fields = listOf(
            (idx + 1).toString(),
            csvCell(date),
            csvCell(startMs),
            csvCell(stampOf(s.endAt)),
            csvCell(s.title.ifBlank { "未知短剧" }),
            csvCell(typeLabelOf(s.type)),
            csvCell(formatDuration(s.seconds)),
        )
        sb.append(fields.joinToString(",")).append('\n')
    }
    val fileName = "观看流水_${from}_${to}_${LocalDateTime.now(exportZone).format(exportFileStamp)}.csv"
    writeCsvToDownload(context, fileName, sb.toString())
}

/** 剧种 storedValue → 中文标签（导出/展示共用）。 */
private fun typeLabelOf(stored: String): String = when (stored) {
    ContentType.COMIC.storedValue -> "漫剧"
    ContentType.AI.storedValue -> "AI剧"
    else -> "真人剧"
}

/** CSV 字段转义：含逗号/引号/换行时用双引号包裹，内部引号翻倍。 */
private fun csvCell(raw: String): String {
    val needQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
    val escaped = raw.replace("\"", "\"\"")
    return if (needQuote) "\"$escaped\"" else escaped
}

/** 写入公共 Download/红果TV/：API 29+ 用 MediaStore 免权限，低版本用公共目录文件。 */
private fun writeCsvToDownload(context: Context, fileName: String, csv: String): String {
    val bytes = csv.toByteArray(Charsets.UTF_8)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val relative = "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_FOLDER"
        runCatching {
            context.contentResolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf("$relative/", fileName),
            )
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法在下载目录创建文件")
        try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IOException("无法写入下载目录")
            context.contentResolver.update(
                uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null,
            )
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
        }
        return uri.toString()
    }
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val dir = File(base, EXPORT_FOLDER).also { it.mkdirs() }
    val file = File(dir, fileName)
    file.outputStream().use { it.write(bytes) }
    return file.absolutePath
}
