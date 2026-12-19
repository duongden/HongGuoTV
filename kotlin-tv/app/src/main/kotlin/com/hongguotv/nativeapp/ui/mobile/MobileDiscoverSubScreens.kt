// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.ActorRankBoard
import com.hongguotv.core.ActorRankEntry
import com.hongguotv.core.CalendarItem
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankKind
import com.hongguotv.core.Series
import com.hongguotv.core.UpcomingItem
import com.hongguotv.nativeapp.ui.components.OfficialBadge
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

// ── 共用：头部 / 撕页徽章 / 日期解析 ────────────────────────────────────────

private data class TodayStamp(val monthLabel: String, val dayLabel: String, val weekdayLabel: String)

private fun currentTodayStamp(): TodayStamp {
    val cal = Calendar.getInstance()
    val month = cal.get(Calendar.MONTH) + 1
    val day = cal.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
    val weekday = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "周日"
        Calendar.MONDAY -> "周一"
        Calendar.TUESDAY -> "周二"
        Calendar.WEDNESDAY -> "周三"
        Calendar.THURSDAY -> "周四"
        Calendar.FRIDAY -> "周五"
        else -> "周六"
    }
    return TodayStamp("${month}月", day, weekday)
}

private val MonthDayCnRegex = Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?")
private val MonthDaySepRegex = Regex("(?:\\d{4}[-/.])?(\\d{1,2})[-/.](\\d{1,2})")
private val MonthOnlyRegex = Regex("(\\d{1,2})\\s*月")

/** 把「12月18日上线 / 明日上线 / 预计12月」拆成撕页日历的两行小字。 */
private fun parseTearOff(text: String): Pair<String, String> {
    val trimmed = text.trim()
    if (trimmed.contains("明天") || trimmed.contains("明日")) return "即将" to "明日"
    if (trimmed.contains("今天") || trimmed.contains("今日")) return "即将" to "今日"
    if (trimmed.contains("后天")) return "即将" to "后天"
    MonthDayCnRegex.find(trimmed)?.let { m ->
        return "${m.groupValues[1].toIntOrNull() ?: m.groupValues[1]}月" to m.groupValues[2].padStart(2, '0')
    }
    MonthDaySepRegex.find(trimmed)?.let { m ->
        val month = m.groupValues[1].toIntOrNull()
        val day = m.groupValues[2].toIntOrNull()
        if (month != null && month in 1..12 && day != null && day in 1..31) {
            return "${month}月" to day.toString().padStart(2, '0')
        }
    }
    MonthOnlyRegex.find(trimmed)?.let { m ->
        return "${m.groupValues[1].toIntOrNull() ?: m.groupValues[1]}月" to "待定"
    }
    return "排期" to "待定"
}

/** 子页面头部：渐变底 + 返回 + 居中内容 + 可选刷新 + 底部附加行（分段页签 / 榜单切换）。 */
@Composable
private fun SubPageHeroHeader(
    onBack: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    refreshEnabled: Boolean = true,
    refreshing: Boolean = false,
    center: @Composable () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(MobileColors.SoftAccent, MobileColors.Canvas)))
            .statusBarsPadding()
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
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
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { center() }
            if (onRefresh != null) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = refreshEnabled, onClick = onRefresh),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Card.copy(alpha = 0.9f))
                            .border(1.dp, MobileColors.Line, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        val spin by rememberInfiniteTransition(label = "sub-refresh-spin").animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
                            label = "sub-refresh-rotation",
                        )
                        Icon(
                            Icons.Rounded.Refresh,
                            "刷新",
                            tint = if (refreshing) MobileColors.Accent else if (refreshEnabled) MobileColors.Ink else MobileColors.Subtle,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { rotationZ = if (refreshing) spin else 0f },
                        )
                    }
                }
            } else {
                Spacer(Modifier.size(40.dp))
            }
        }
        bottom()
    }
}

/** 撕页日历小徽章：上方月份条、下方日期，高亮时用强调色。 */
@Composable
private fun CalendarTearBadge(
    topLabel: String,
    bottomLabel: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    width: Dp = 46.dp,
) {
    Column(
        modifier
            .width(width)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, if (highlighted) MobileColors.AccentBorder else MobileColors.Line, RoundedCornerShape(12.dp))
            .background(MobileColors.Card),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(if (highlighted) MobileColors.Accent else MobileColors.Cream)
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                topLabel,
                color = if (highlighted) Color.White else MobileColors.Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                bottomLabel,
                color = if (highlighted) MobileColors.AccentText else MobileColors.Ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
        }
    }
}

/** Hero 底部的大分段页签（胶囊轨道 + 滑块）。 */
@Composable
private fun HeroTabTrack(labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(CircleShape)
            .background(MobileColors.Cream)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(if (selected) MobileColors.Ink else Color.Transparent)
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (selected) MobileColors.Card else MobileColors.InkSoft,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

// ── 上新日历 ─────────────────────────────────────────────────────────────────

private enum class CalendarMainTab(val label: String) {
    CALENDAR("上新日历"),
    UPCOMING("即将上线"),
}

@Composable
fun MobileCalendarScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
    onOpenAccount: () -> Unit,
) {
    var tab by remember { mutableStateOf(CalendarMainTab.CALENDAR) }
    var upcomingSubTab by remember { mutableIntStateOf(0) }
    val calendar = state.calendar
    val upcoming = state.upcoming
    val stamp = remember { currentTodayStamp() }

    LaunchedEffect(tab) {
        when (tab) {
            CalendarMainTab.CALENDAR -> {
                if (calendar.days.isEmpty() && calendar.items.isEmpty() && !calendar.loading) vm.loadCalendar()
            }
            CalendarMainTab.UPCOMING -> {
                if (upcoming.rows.isEmpty() && upcoming.items.isEmpty() && !upcoming.loading) {
                    vm.loadUpcomingPanel()
                    vm.loadUpcoming()
                }
            }
        }
    }

    val refreshing = when {
        tab == CalendarMainTab.UPCOMING -> if (upcomingSubTab == 0) upcoming.loading else state.account.busy
        else -> calendar.loading
    }
    // 切主标签 / 子标签且旧内容还在时，头部扫一道光带（对齐 TV 端 LoadingSweep）。
    // 首屏空态由各自的 MobileLoading 负责，这里只在「旧列表顶着、新数据没回来」的窗口出现。
    val switching = when {
        tab == CalendarMainTab.UPCOMING && upcomingSubTab == 0 ->
            upcoming.loading && (upcoming.rows.isNotEmpty() || upcoming.items.isNotEmpty())
        tab == CalendarMainTab.UPCOMING ->
            state.account.busy && state.account.cloudCacheReservations.isNotEmpty()
        else -> calendar.loading && (calendar.days.isNotEmpty() || calendar.items.isNotEmpty())
    }
    val onRefresh: () -> Unit = {
        vm.toast("正在刷新…")
        when (tab) {
            CalendarMainTab.CALENDAR -> vm.loadCalendar(calendar.selectedDate, force = true)
            CalendarMainTab.UPCOMING -> when {
                upcomingSubTab == 0 -> vm.loadUpcoming(reset = true)
                state.account.signedIn -> vm.loadCloudReservations(force = true)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas),
    ) {
        SubPageHeroHeader(
            onBack = onBack,
            onRefresh = onRefresh,
            refreshEnabled = !refreshing,
            refreshing = refreshing,
            center = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    CalendarTearBadge(
                        topLabel = stamp.monthLabel,
                        bottomLabel = stamp.dayLabel,
                        highlighted = true,
                        width = 36.dp,
                    )
                    Column {
                        Text("新剧上新日历", color = MobileColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.Black)
                        Text("${stamp.weekdayLabel}上新 · 热剧排期抢先看", color = MobileColors.Muted, fontSize = 11.sp)
                    }
                }
            },
        ) {
            HeroTabTrack(
                labels = CalendarMainTab.entries.map { it.label },
                selectedIndex = tab.ordinal,
                onSelect = { tab = CalendarMainTab.entries[it] },
            )
            if (switching) {
                Spacer(Modifier.height(9.dp))
                MobileLoadingSweep(label = "calendar-sweep")
            }
        }

        when (tab) {
            CalendarMainTab.CALENDAR -> CalendarTabContent(
                state = state,
                vm = vm,
                isToday = calendar.selectedDate == todayCalendarStamp(),
                onDetail = onDetail,
                onPlay = onPlay,
                modifier = Modifier.weight(1f),
            )
            CalendarMainTab.UPCOMING -> UpcomingTabContent(
                state = state,
                vm = vm,
                selectedSubTab = upcomingSubTab,
                onSelectSubTab = { upcomingSubTab = it },
                onDetail = onDetail,
                onOpenAccount = onOpenAccount,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

internal fun todayCalendarStamp(): String {
    val cal = Calendar.getInstance()
    val y = cal.get(Calendar.YEAR)
    val m = (cal.get(Calendar.MONTH) + 1).toString().padStart(2, '0')
    val d = cal.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
    return "$y$m$d"
}

// ── TV 式滑轨日期条（手机端）─────────────────────────────────────────────
// 换日不再「替换文字 + 换底色」，而是整条日期带子横向滑一格、选中日居中：
// 方向/速度/途经的格子都看得见。落定三件：选中格弹一下、底部金线展开、呼吸光晕。

/** 视窗一次露出 5 格（对齐 TV 端 WINDOW_DAYS），选中格永远居中（第 3 格）。 */
private const val MOBILE_DATE_WINDOW_DAYS = 5
private const val MOBILE_DATE_CELL_W = 58f
private const val MOBILE_DATE_GAP = 8f
private const val MOBILE_DATE_STEP = MOBILE_DATE_CELL_W + MOBILE_DATE_GAP
/** 固定视窗宽度：5 格宽 + 4 个间隙。基准固定，选中格恒居中，与天数/容器宽无关。 */
private const val MOBILE_DATE_WINDOW_W =
    MOBILE_DATE_CELL_W * MOBILE_DATE_WINDOW_DAYS + MOBILE_DATE_GAP * (MOBILE_DATE_WINDOW_DAYS - 1)
/** 日期胶囊高度：容纳「月日 + 星期」两行。 */
private const val MOBILE_DATE_CELL_H = 54f
private val MOBILE_WEEK_NAMES = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

@Composable
private fun MobileDateScroller(
    days: List<com.hongguotv.core.CalendarDay>,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
) {
    // 官方 date_list（yyyyMMdd）排序去重；未到达时用今天居中的 3 天占位。
    val allDates = remember(days) {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val official = days.mapNotNull { day ->
            runCatching { LocalDate.parse(day.date, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
        }.distinct().sorted()
        if (official.isNotEmpty()) {
            // 首次进入要高亮当天：官方 date_list 若不含今天（如今天无新剧上线），
            // vmIndex 会返回 -1、高亮退化成中间格。补进今天并排序，保证选中日期命中当天。
            if (official.any { it == today }) official else (official + today).sorted()
        } else {
            (-1..1).map { today.plusDays(it.toLong()) }
        }
    }
    val vmIndex = remember(selectedDate, allDates) {
        allDates.indexOfFirst { it.format(DateTimeFormatter.BASIC_ISO_DATE) == selectedDate }
    }
    // 本地即时索引：点击后带子立刻滑、高亮立刻挪，不等 VM 回写 + 重组。
    val localIndex = remember(allDates) {
        mutableIntStateOf(if (vmIndex >= 0) vmIndex else allDates.size / 2)
    }
    LaunchedEffect(selectedDate) {
        if (vmIndex >= 0 && vmIndex != localIndex.intValue) localIndex.intValue = vmIndex
    }
    val centerIndex = localIndex.intValue

    val dragScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = with(density) { MOBILE_DATE_STEP.dp.toPx() }
    val cellPx = with(density) { MOBILE_DATE_CELL_W.dp.toPx() }
    // 对齐 TV 端 DateScroller：视窗宽度固定为 5 格，带子在固定视窗里走，
    // offsetOf 以「视窗左缘 = 0、窗宽一半」为基准——与总天数、带子实宽无关，
    // 选中格永远落在视窗正中（第 3 格）。之前用带子实宽 + 魔法偏移，天数一变或铺满就跑偏。
    val windowPx = with(density) { MOBILE_DATE_WINDOW_W.dp.toPx() }

    fun offsetOf(index: Int): Float = windowPx / 2f - (index * stepPx + cellPx / 2f)

    // 位移唯一驱动源；初值直接算在正确位置，避免首帧归位闪动。
    val offset = remember(allDates, stepPx, windowPx) {
        Animatable(offsetOf(if (vmIndex >= 0) vmIndex else allDates.size / 2))
    }
    var settleTick by remember { mutableIntStateOf(0) }
    // 连按打断上一次动画：Animatable 从当前值续走，不排队、不卡半路。
    LaunchedEffect(centerIndex) {
        offset.animateTo(offsetOf(centerIndex), spring(dampingRatio = 0.86f, stiffness = 620f))
        settleTick++
    }

    // 外层整行居中放置固定宽度视窗（对齐 TV 端：视窗宽度固定、选中格永远居中）。
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // 视窗：宽度固定 5 格、超出裁掉，带子"在窗子里走"。手势判定同样以固定视窗为基准。
        Box(
            Modifier
                .width(MOBILE_DATE_WINDOW_W.dp)
                .height(68.dp)
                .clipToBounds()
                // 手动左右滑动：红果日历的日期栏可以用手指直接拖动换日。
                // 拖拽中实时平移带子（offset.snapTo），松手按当前位移吸附到最近一格并选中。
                // 不改 centerIndex 时上面的 spring 动画不会触发，两者不冲突。
                .pointerInput(allDates, stepPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            // offsetOf(i) = 半窗宽 - (i*step + 半格宽)，反解 i = (半窗宽 - offset - 半格宽)/step。
                            val raw = (windowPx / 2f - offset.value - cellPx / 2f) / stepPx
                            val target = raw.coerceIn(0f, (allDates.size - 1).toFloat())
                            val idx = kotlin.math.round(target).toInt().coerceIn(0, allDates.lastIndex)
                            if (idx != localIndex.intValue) {
                                localIndex.intValue = idx
                                val stamp = allDates[idx].format(DateTimeFormatter.BASIC_ISO_DATE)
                                if (stamp != selectedDate) onSelectDate(stamp)
                                // centerIndex 变化会触发上面的 spring 动画把带子吸到新格。
                            } else {
                                // 滑动不足半格、没换日：手动把带子弹回选中格，否则停在偏移位置不对齐。
                                dragScope.launch {
                                    offset.animateTo(offsetOf(localIndex.intValue), spring(dampingRatio = 0.86f, stiffness = 620f))
                                }
                            }
                        },
                        onDragCancel = {
                            settleTick++
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val next = (offset.value + dragAmount).coerceIn(
                            offsetOf(allDates.lastIndex),
                            offsetOf(0),
                        )
                        dragScope.launch { offset.snapTo(next) }
                    }
                },
        ) {
            Row(
                Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = offset.value },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                allDates.forEachIndexed { index, date ->
                    if (index > 0) Spacer(Modifier.width(MOBILE_DATE_GAP.dp))
                    val stamp = date.format(DateTimeFormatter.BASIC_ISO_DATE)
                    MobileDateCell(
                        date = date,
                        selected = index == centerIndex,
                        settleTick = settleTick,
                        onClick = {
                            localIndex.intValue = index
                            if (stamp != selectedDate) onSelectDate(stamp)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MobileDateCell(
    date: LocalDate,
    selected: Boolean,
    settleTick: Int,
    onClick: () -> Unit,
) {
    val monthDay = "%02d-%02d".format(date.monthValue, date.dayOfMonth)
    val week = date.dayOfWeek.value.let { MOBILE_WEEK_NAMES.getOrNull(it % 7).orEmpty() }

    // 落定脉冲 1.0→1.10→1.0，回落带轻微过冲的「咔哒」手感。
    val pulse = remember { Animatable(1f) }
    // 底部金线从中心向两侧展开，给「选中」一个落款。
    val stamp = remember { Animatable(0f) }
    LaunchedEffect(settleTick, selected) {
        if (!selected) {
            pulse.animateTo(1f, tween(140))
            stamp.animateTo(0f, tween(120))
            return@LaunchedEffect
        }
        pulse.snapTo(1f)
        pulse.animateTo(1.10f, tween(110, easing = FastOutLinearInEasing))
        pulse.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 480f))
        stamp.snapTo(0f)
        stamp.animateTo(1f, tween(190, easing = FastOutSlowInEasing))
    }
    // 选中格呼吸光晕：0.25~0.7 往复。
    val infinite = rememberInfiniteTransition(label = "mobile-date-glow")
    val glowAlpha by infinite.animateFloat(
        initialValue = 0.25f, targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "mobile-date-glow-alpha",
    )
    val bg by animateColorAsState(
        if (selected) MobileColors.Accent else MobileColors.Cream, tween(200), label = "mobile-date-bg",
    )
    val border by animateColorAsState(
        if (selected) MobileColors.AccentBorder else Color.Transparent, tween(200), label = "mobile-date-border",
    )

    Box(
        Modifier
            .width(MOBILE_DATE_CELL_W.dp)
            .height(MOBILE_DATE_CELL_H.dp)
            .graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
            .shadow(
                elevation = if (selected) 12.dp else 0.dp,
                shape = RoundedCornerShape(14.dp),
                clip = false,
                ambientColor = MobileColors.Accent.copy(alpha = if (selected) glowAlpha else 0f),
                spotColor = MobileColors.Accent.copy(alpha = if (selected) glowAlpha else 0f),
            )
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // 54dp 胶囊内要稳稳放下「月日 + 星期」两行：收紧上下 padding 与行高，
        // 否则默认行高叠加 10dp padding 会把第二行星期挤到圆角外被裁掉。
        Column(
            Modifier.padding(vertical = 3.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                monthDay,
                fontSize = 14.sp,
                lineHeight = 16.sp,
                color = if (selected) Color.White else MobileColors.Ink,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                week,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                color = if (selected) Color.White.copy(alpha = 0.9f) else MobileColors.Muted,
                maxLines = 1,
            )
        }
        // 底部金线：左右内缩避开圆角，从中心向两侧展开。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp)
                .fillMaxWidth()
                .height(2.dp)
                .graphicsLayer { scaleX = stamp.value; alpha = stamp.value }
                .background(Color.White, RoundedCornerShape(1.dp)),
        )
    }
}

@Composable
internal fun CalendarTabContent(
    state: AppState,
    vm: AppViewModel,
    isToday: Boolean,
    onDetail: (Series) -> Unit,
    onPlay: (Series) -> Unit,
    modifier: Modifier = Modifier,
) {
    val calendar = state.calendar
    val gridState = rememberLazyGridState()

    // 日历固定按「全部」展示：不再提供剧种下拉（官方那批数据真人/漫剧筛选没接全），
    // 全部位置让给日期条，直接展示接口返回的全部条目。
    val filteredItems = calendar.items

    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, calendar.hasMore, calendar.loadingMore, calendar.loading, calendar.items.size) {
        if (nearEnd && calendar.hasMore && !calendar.loadingMore && !calendar.loading && calendar.items.isNotEmpty()) {
            vm.loadMoreCalendar()
        }
    }

    Column(modifier.fillMaxWidth()) {
        // 日期条：手机端也用 TV 式「整条滑轨平移 + 选中居中」的动效，
        // 换日不再换文字/只换底色，而是整条带子滑一格，落定弹一下 + 金线展开 + 呼吸光晕。
        // 「已更新 N 部」计数已去掉，省下的空间全部留给日期条。
        // 剧种下拉已移除，日期条独占整行；保留日期胶囊高度以便下方显示星期。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                MobileDateScroller(
                    days = calendar.days,
                    selectedDate = calendar.selectedDate,
                    onSelectDate = { vm.loadCalendar(it) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))

        when {
            calendar.loading && calendar.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                MobileLoading("正在读取上新日历…")
            }
            calendar.error != null && calendar.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                MobileError(calendar.error, onRetry = { vm.loadCalendar(calendar.selectedDate, force = true) })
            }
            filteredItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                MobileEmpty(
                    "当天暂无上新",
                    "可以切换其他日期，或点击右上角刷新。",
                    icon = Icons.Rounded.CalendarMonth,
                )
            }
            else -> {
                val lead = filteredItems.first()
                val rest = filteredItems.drop(1)
                val reservedIds = remember(state.library.reservations, state.account.cloudCacheReservations) {
                    (state.library.reservations + state.account.cloudCacheReservations).map { it.series.id }.toSet()
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = gridState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = "calendar_lead", span = { GridItemSpan(maxLineSpan) }) {
                        CalendarLeadCard(
                            item = lead,
                            badge = if (isToday) "今日首推" else "本期首推",
                            reserved = lead.subscribed || lead.series.id in reservedIds,
                            onOpen = { onDetail(lead.series) },
                            onPlay = { onPlay(lead.series) },
                            onReserve = if (lead.reservationId.isNotBlank() || lead.subscribed || lead.series.id in reservedIds) {
                                { vm.toggleReserveWithId(lead.series, lead.reservationId) }
                            } else null,
                        )
                    }
                    if (rest.isNotEmpty()) {
                        item(key = "calendar_more_heading", span = { GridItemSpan(maxLineSpan) }) {
                            CalendarSectionHeading("更多上新剧集", "按上新时间")
                        }
                    }
                    itemsIndexed(rest, key = { _, item -> item.series.id }) { index, item ->
                        CalendarPosterTile(
                            item = item,
                            isNew = isToday && index < 3,
                            reserved = item.subscribed || item.series.id in reservedIds,
                            onReserve = if (item.reservationId.isNotBlank() || item.subscribed || item.series.id in reservedIds) {
                                { vm.toggleReserveWithId(item.series, item.reservationId) }
                            } else null,
                            onClick = { onDetail(item.series) },
                        )
                    }
                    item(key = "calendar_footer", span = { GridItemSpan(maxLineSpan) }) {
                        CalendarFooter(loadingMore = calendar.loadingMore, hasMore = calendar.hasMore)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarSectionHeading(title: String, tail: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.width(3.5.dp).height(14.dp).clip(CircleShape).background(MobileColors.Accent))
        Text(title, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(tail, color = MobileColors.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun CalendarLeadCard(
    item: CalendarItem,
    badge: String,
    reserved: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onReserve: (() -> Unit)?,
) {
    val episodes = item.series.badgeEpisodeCount()
    val summary = item.series.description.ifBlank { item.note }.trim()
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .clickable(onClick = onOpen)
            .padding(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(86.dp)
                    .aspectRatio(0.72f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.CanvasDeep),
            ) {
                MobileImage(item.series.cover, Modifier.fillMaxSize(), fallback = item.series.title)
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MobileColors.Accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(badge, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (episodes > 0) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text("全 $episodes 集", color = MobileColors.AccentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(
                    item.series.title,
                    color = MobileColors.Ink,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (summary.isNotBlank()) {
                    Text(
                        summary,
                        color = MobileColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!item.online && reserved) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, null, tint = MobileColors.AccentText, modifier = Modifier.size(11.dp))
                        Text("已预约", color = MobileColors.AccentText, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    Modifier
                        .padding(top = 2.dp)
                        .height(32.dp)
                        .clip(CircleShape)
                        .background(
                            if (!item.online && reserved) MobileColors.SoftAccent else MobileColors.Accent,
                        )
                        .border(
                            1.dp,
                            if (!item.online && reserved) MobileColors.AccentBorder else Color.Transparent,
                            CircleShape,
                        )
                        .clickable {
                            when {
                                item.online -> onPlay()
                                onReserve != null -> onReserve()
                                else -> onOpen()
                            }
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.online) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Text("立即看", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text(
                            if (reserved) "取消预约" else "预约",
                            color = if (reserved) MobileColors.AccentText else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarPosterTile(
    item: CalendarItem,
    isNew: Boolean,
    reserved: Boolean,
    onReserve: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val episodes = item.series.badgeEpisodeCount()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.CanvasDeep),
        ) {
            MobileImage(item.series.cover, Modifier.fillMaxSize(), fallback = item.series.title)
            // 右上角官方运营角标（爆剧/新剧/红果首发），与 TopStart 的 NEW 标并存不冲突。
            item.series.badgeInfo.takeIf { it.isUsable }?.let { official ->
                Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) {
                    OfficialBadge(official)
                }
            }
            if (isNew && item.online) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MobileColors.Accent)
                        .padding(horizontal = 5.dp, vertical = 1.5.dp),
                ) {
                    Text("NEW", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black)
                }
            }
            if (!item.online && reserved) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MobileColors.Accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("已预约", color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!item.online) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .padding(top = 18.dp, bottom = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (onReserve != null) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (reserved) MobileColors.SoftAccent else MobileColors.Accent)
                                .border(
                                    1.dp,
                                    if (reserved) MobileColors.AccentBorder else Color.Transparent,
                                    CircleShape,
                                )
                                .clickable(onClick = onReserve)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                if (reserved) "取消预约" else "预约",
                                color = if (reserved) MobileColors.AccentText else Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        Text("待上线", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Text(
            item.series.title,
            color = MobileColors.Ink,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            when {
                episodes > 0 && item.online -> "全 $episodes 集"
                episodes > 0 -> "全 $episodes 集 · 待上线"
                item.online -> "已上线"
                else -> item.note.ifBlank { "待上线" }
            },
            color = MobileColors.Muted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CalendarFooter(loadingMore: Boolean, hasMore: Boolean) {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        when {
            loadingMore -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Text("正在加载更多…", color = MobileColors.Muted, fontSize = 12.sp)
            }
            hasMore -> Text("上拉加载更多", color = MobileColors.Subtle, fontSize = 12.sp)
            else -> Text("已显示全部新剧", color = MobileColors.Subtle, fontSize = 12.sp)
        }
    }
}

// ── 上新日历 · 即将上线 ──────────────────────────────────────────────────────

@Composable
private fun UpcomingTabContent(
    state: AppState,
    vm: AppViewModel,
    selectedSubTab: Int,
    onSelectSubTab: (Int) -> Unit,
    onDetail: (Series) -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val upcoming = state.upcoming
    val signedIn = state.account.signedIn
    val useLocalData = state.account.syncEnabled
    // 与「我的」页同口径：同步开读本机库，同步关读云端缓存；固定读缓存会在开同步后空白。
    val myReservations = if (useLocalData) state.library.reservations else state.account.cloudCacheReservations
    val reservedIds = remember(state.library.reservations, state.account.cloudCacheReservations) {
        (state.library.reservations + state.account.cloudCacheReservations).map { it.series.id }.toSet()
    }

    LaunchedEffect(selectedSubTab, signedIn, useLocalData) {
        if (selectedSubTab == 1 && signedIn && myReservations.isEmpty()) vm.loadCloudReservations()
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UpcomingSubTabChip("官方预约榜", selected = selectedSubTab == 0, onClick = { onSelectSubTab(0) })
            UpcomingSubTabChip(
                if (signedIn && myReservations.isNotEmpty()) "我的预约 (${myReservations.size})" else "我的预约",
                selected = selectedSubTab == 1,
                onClick = { onSelectSubTab(1) },
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))

        if (selectedSubTab == 0) {
            UpcomingOfficialList(
                state = state,
                vm = vm,
                reservedIds = reservedIds,
                onDetail = onDetail,
                modifier = Modifier.weight(1f),
            )
        } else {
            UpcomingMineList(
                state = state,
                vm = vm,
                onDetail = onDetail,
                onOpenAccount = onOpenAccount,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun UpcomingSubTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) MobileColors.SoftAccent else MobileColors.Cream)
            .border(1.dp, if (selected) MobileColors.AccentBorder else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            color = if (selected) MobileColors.AccentText else MobileColors.Muted,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun UpcomingOfficialList(
    state: AppState,
    vm: AppViewModel,
    reservedIds: Set<String>,
    onDetail: (Series) -> Unit,
    modifier: Modifier = Modifier,
) {
    val upcoming = state.upcoming
    val listState = rememberLazyListState()

    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, upcoming.hasMore, upcoming.loadingMore, upcoming.loading, upcoming.items.size) {
        if (nearEnd && upcoming.hasMore && !upcoming.loadingMore && !upcoming.loading && upcoming.items.isNotEmpty()) {
            vm.loadMoreUpcoming()
        }
    }

    when {
        upcoming.loading && upcoming.items.isEmpty() -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            MobileLoading("正在读取待播剧集…")
        }
        upcoming.error != null && upcoming.items.isEmpty() -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            MobileError(upcoming.error, onRetry = { vm.loadUpcoming(reset = true) })
        }
        upcoming.items.isEmpty() -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            MobileEmpty("暂无即将上线的新剧", "过几天再来看看", icon = Icons.Rounded.CalendarMonth)
        }
        else -> LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(count = upcoming.items.size, key = { index -> "upcoming_${upcoming.items[index].show.series.id}" }) { index ->
                val item = upcoming.items[index]
                val show = item.show
                UpcomingTimelineRow(
                    item = item,
                    showConnector = index < upcoming.items.lastIndex,
                    reserved = show.subscribed || show.series.id in reservedIds,
                    onOpen = { onDetail(show.series) },
                    onToggleReserve = {
                        if (show.reservationId.isNotBlank() || show.subscribed || show.series.id in reservedIds) {
                            vm.toggleReserveWithId(show.series, show.reservationId)
                        }
                    },
                )
            }
            item(key = "upcoming_footer") {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    when {
                        upcoming.loadingMore -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Text("正在加载更多…", color = MobileColors.Muted, fontSize = 12.sp)
                        }
                        upcoming.hasMore -> Text("上拉加载更多", color = MobileColors.Subtle, fontSize = 12.sp)
                        else -> Text("已显示全部待播剧集", color = MobileColors.Subtle, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun UpcomingTimelineRow(
    item: UpcomingItem,
    showConnector: Boolean,
    reserved: Boolean,
    onOpen: () -> Unit,
    onToggleReserve: () -> Unit,
) {
    val show = item.show
    val publishText = item.expectedRelease
        .ifBlank { item.subInfo }
        .ifBlank { show.note }
        .ifBlank { "待公布上线时间" }
    val (topStamp, bottomStamp) = parseTearOff(publishText)
    val highlighted = bottomStamp == "今日" || bottomStamp == "明日"
    val episodes = show.series.badgeEpisodeCount()
    val dateLine = listOf(item.expectedRelease, item.subInfo)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" · ")
    val metaLine = listOf(show.note, item.category, item.anticipation)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" · ")

    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CalendarTearBadge(topStamp, bottomStamp, highlighted)
            if (showConnector) {
                Box(
                    Modifier
                        .width(1.5.dp)
                        .weight(1f)
                        .padding(top = 6.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Line),
                )
            }
        }
        Column(
            Modifier
                .weight(1f)
                .mobileCard(16.dp)
                .clickable(onClick = onOpen)
                .padding(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(62.dp)
                        .aspectRatio(0.72f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MobileColors.CanvasDeep),
                ) {
                    MobileImage(show.series.cover, Modifier.fillMaxSize(), fallback = show.series.title)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        show.series.title,
                        color = MobileColors.Ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (dateLine.isNotBlank()) {
                        Text(
                            dateLine,
                            color = MobileColors.AccentText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (metaLine.isNotBlank()) {
                        Text(
                            metaLine,
                            color = MobileColors.Muted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (episodes > 0) {
                            Text("全 $episodes 集", color = MobileColors.Muted, fontSize = 11.sp)
                        }
                        if (reserved) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(MobileColors.SoftAccent)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("已预约", color = MobileColors.AccentText, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            ReserveChip("取消预约", active = true, onClick = onToggleReserve)
                        } else if (show.reservationId.isNotBlank()) {
                            ReserveChip("预约", active = false, onClick = onToggleReserve)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReserveChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(if (active) MobileColors.SoftAccent else MobileColors.Accent)
            .border(1.dp, if (active) MobileColors.AccentBorder else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (active) MobileColors.AccentText else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun UpcomingMineList(
    state: AppState,
    vm: AppViewModel,
    onDetail: (Series) -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val signedIn = state.account.signedIn
    if (!signedIn) {
        Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Rounded.CalendarMonth, null, tint = MobileColors.Subtle, modifier = Modifier.size(36.dp))
            Text("登录后查看预约上线排期", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "连接红果账号后，将自动同步你在官方预约的待上线新剧及预计上线日期。",
                color = MobileColors.Muted,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
            MobilePrimaryButton("登录红果账号", onClick = onOpenAccount, icon = null)
        }
        return
    }
    val reservations = state.account.cloudCacheReservations
    if (reservations.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            MobileEmpty(
                "暂无预约中的新剧",
                "在剧集详情页的相关待上线作品中预约后，这里会按上线时间自动排期展示。",
                icon = Icons.Rounded.CalendarMonth,
            )
        }
        return
    }
    val online = reservations.filter { it.online }
    val waitlist = reservations.filter { !it.online }
    val grouped = remember(waitlist) { waitlist.groupBy { it.publishText.ifBlank { "待公布上线时间" } } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (online.isNotEmpty()) {
            item(key = "mine_heading_online") {
                MineSectionHeading("已上线 · 可立即观看", online.size, Color(0xFF3BB273))
            }
            items(count = online.size, key = { index -> "mine_online_${online[index].series.id}" }) { index ->
                val entry = online[index]
                MineReservationRow(
                    entry = entry,
                    onOpen = { onDetail(entry.series) },
                    onCancel = { vm.cancelReservationEntry(entry) },
                )
            }
        }
        grouped.forEach { (heading, entries) ->
            item(key = "mine_heading_${heading}") {
                MineSectionHeading(heading, entries.size, MobileColors.Accent)
            }
            items(count = entries.size, key = { index -> "mine_wait_${heading}_${entries[index].series.id}" }) { index ->
                val entry = entries[index]
                MineReservationRow(
                    entry = entry,
                    onOpen = { onDetail(entry.series) },
                    onCancel = { vm.cancelReservationEntry(entry) },
                )
            }
        }
    }
}

@Composable
private fun MineSectionHeading(title: String, count: Int, dotColor: Color) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Text(title, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .clip(CircleShape)
                .background(MobileColors.Cream)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text("$count 部", color = MobileColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun MineReservationRow(
    entry: CloudReservation,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
) {
    val episodes = entry.series.badgeEpisodeCount()
    val publishText = entry.publishText.ifBlank { if (entry.online) "已上线" else "待公布上线时间" }
    val (topStamp, bottomStamp) = parseTearOff(publishText)

    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!entry.online) {
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                CalendarTearBadge(topStamp, bottomStamp, highlighted = bottomStamp == "今日" || bottomStamp == "明日")
            }
        }
        Row(
            Modifier
                .weight(1f)
                .mobileCard(16.dp)
                .clickable(onClick = onOpen)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(if (entry.online) 56.dp else 52.dp)
                    .aspectRatio(0.72f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MobileColors.CanvasDeep),
            ) {
                MobileImage(entry.series.cover, Modifier.fillMaxSize(), fallback = entry.series.title)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.series.title,
                    color = MobileColors.Ink,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!entry.online && entry.publishText.isNotBlank()) {
                    Text(
                        entry.publishText,
                        color = MobileColors.AccentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (episodes > 0) {
                    Text("全 $episodes 集", color = MobileColors.Muted, fontSize = 11.sp)
                }
                if (entry.online) {
                    ReserveChip("去观看", active = false, onClick = onOpen)
                } else {
                    ReserveChip("取消预约", active = true, onClick = onCancel)
                }
            }
        }
    }
}

// ── 热门榜单 ─────────────────────────────────────────────────────────────────

@Composable
fun MobileRankScreen(
    state: AppState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onDetail: (Series) -> Unit,
) {
    var showActors by remember { mutableStateOf(false) }
    val ranking = state.ranking
    val actorRank = state.actorRank
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (ranking.items.isEmpty() && !ranking.loading) vm.loadRanking(kind = RankKind.RECOMMEND)
    }
    LaunchedEffect(showActors) {
        if (showActors) vm.loadActorRank(actorRank.board)
    }
    DisposableEffect(Unit) {
        onDispose { vm.closeActorRank() }
    }
    // 切榜 / 切内容 / 切演员子榜后回到列表顶部。
    LaunchedEffect(ranking.kind, ranking.board, showActors, actorRank.board) {
        runCatching { listState.scrollToItem(0) }
    }

    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= info.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, showActors, ranking.items.size, ranking.hasMore, ranking.loadingMore, actorRank.items.size, actorRank.hasMore, actorRank.loadingMore) {
        if (!nearEnd) return@LaunchedEffect
        if (showActors) {
            if (actorRank.hasMore && !actorRank.loadingMore && !actorRank.loading && actorRank.items.isNotEmpty()) {
                vm.loadMoreActorRank()
            }
        } else if (ranking.hasMore && !ranking.loadingMore && !ranking.loading && ranking.items.isNotEmpty()) {
            vm.loadMoreRanking()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas),
    ) {
        SubPageHeroHeader(
            onBack = onBack,
            center = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("红果热播榜单", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Black)
                    Text("每日实时更新 · 发现当下最火", color = MobileColors.Muted, fontSize = 10.5.sp)
                }
            },
        ) {
            // 第一行 = 剧种（主控）：综合 / 系列剧 / 漫剧 / 真人剧 / AI剧，末尾「演员」= 演员榜。
            // 对齐参考图：上排剧种、下排榜类型，去掉参考端的「分类」下拉。
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RankBoard.entries.forEach { board ->
                    HeroPill(
                        label = board.label,
                        selected = !showActors && ranking.board == board,
                    ) {
                        showActors = false
                        if (ranking.board != board) vm.loadRanking(board = board)
                    }
                }
                Box(
                    Modifier
                        .padding(horizontal = 2.dp)
                        .width(1.dp)
                        .height(18.dp)
                        .background(MobileColors.AccentBorder.copy(alpha = 0.55f)),
                )
                HeroPill(label = "演员", selected = showActors) { showActors = true }
            }
        }

        // 第二行 = 榜类型（次级）：只显示当前剧种下真实存在的榜。
        // 系列剧只有推荐/新季 2 个；漫剧没有臻果/追更/必看/收藏 → 点漫剧时只剩 5 个；数据驱动。
        if (showActors) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActorRankBoard.entries.forEach { board ->
                    SubtlePill(label = board.label, selected = actorRank.board == board) {
                        if (actorRank.board != board) vm.loadActorRank(board)
                    }
                }
                Text(actorRank.board.tagline, color = MobileColors.Subtle, fontSize = 11.sp, maxLines = 1)
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RankKind.entries.filter { it.supports(ranking.board) }.forEach { kind ->
                    SubtlePill(label = kind.label, selected = ranking.kind == kind) {
                        if (ranking.kind != kind) vm.loadRanking(kind = kind)
                    }
                }
            }
        }
        // 切榜 / 切榜种且旧榜单还在时扫一道光带（对齐 TV 端 LoadingSweep）。
        val switching = if (showActors) {
            actorRank.loading && actorRank.items.isNotEmpty()
        } else {
            ranking.loading && ranking.items.isNotEmpty()
        }
        if (switching) {
            MobileLoadingSweep(
                label = "rank-sweep",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
            )
        }

        if (showActors) {
            ActorRankList(
                state = state,
                vm = vm,
                listState = listState,
                modifier = Modifier.weight(1f),
            )
        } else {
            DramaRankList(
                state = state,
                vm = vm,
                listState = listState,
                onDetail = onDetail,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HeroPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (selected) MobileColors.Ink else MobileColors.Card.copy(alpha = 0.88f))
            .border(1.dp, if (selected) Color.Transparent else MobileColors.Line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) MobileColors.Card else MobileColors.InkSoft,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SubtlePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) MobileColors.SoftAccent else MobileColors.Cream)
            .border(1.dp, if (selected) MobileColors.AccentBorder else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            color = if (selected) MobileColors.AccentText else MobileColors.Muted,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private fun rankMedalColor(rank: Int): Color = when (rank) {
    1 -> Color(0xFFE0A13A)
    2 -> Color(0xFF8E9BA8)
    3 -> Color(0xFFB87345)
    else -> Color(0xFF8A8078)
}

@Composable
private fun DramaRankList(
    state: AppState,
    vm: AppViewModel,
    listState: LazyListState,
    onDetail: (Series) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ranking = state.ranking
    val heatOf: (Series) -> String = { series ->
        ranking.heat[series.id]?.takeIf { it.isNotBlank() } ?: series.heat
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            ranking.loading && ranking.items.isEmpty() -> item { MobileLoading("正在读取榜单…") }
            ranking.error != null && ranking.items.isEmpty() -> item {
                MobileError(ranking.error, onRetry = { vm.loadRanking(board = ranking.board, kind = ranking.kind) })
            }
            ranking.items.isEmpty() -> item { MobileEmpty("榜单暂时为空", "换个榜单或稍后再试") }
            else -> {
                val top = ranking.items.take(3)
                val rest = ranking.items.drop(3)
                item(key = "rank_podium") {
                    DramaPodium(
                        topThree = top,
                        heatOf = heatOf,
                        onOpen = onDetail,
                    )
                }
                if (rest.isNotEmpty()) {
                    item(key = "rank_rest_heading") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(Modifier.width(3.5.dp).height(14.dp).clip(CircleShape).background(MobileColors.Accent))
                            Text(
                                "榜单 4 - ${ranking.items.size}",
                                color = MobileColors.Ink,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(ranking.kind.tagline, color = MobileColors.Subtle, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    items(count = rest.size, key = { index -> rest[index].id }) { index ->
                        val series = rest[index]
                        RankSeriesRow(
                            rank = index + 4,
                            series = series,
                            heat = heatOf(series),
                            onClick = { onDetail(series) },
                        )
                    }
                }
                item(key = "rank_footer") {
                    RankingFooter(loadingMore = ranking.loadingMore, hasMore = ranking.hasMore)
                }
            }
        }
    }
}

@Composable
private fun DramaPodium(
    topThree: List<Series>,
    heatOf: (Series) -> String,
    onOpen: (Series) -> Unit,
) {
    if (topThree.isEmpty()) return
    val podium = buildList {
        if (topThree.size >= 2) add(topThree[1] to 2)
        add(topThree[0] to 1)
        if (topThree.size >= 3) add(topThree[2] to 3)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        podium.forEach { (series, rank) ->
            val isFirst = rank == 1
            val medal = rankMedalColor(rank)
            val episodes = series.badgeEpisodeCount()
            Column(
                Modifier
                    .weight(if (isFirst) 1.14f else 1f)
                    .padding(bottom = if (isFirst) 6.dp else 0.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpen(series) },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.72f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.CanvasDeep),
                ) {
                    MobileImage(series.cover, Modifier.fillMaxSize(), fallback = series.title)
                    // 右上角官方运营角标（爆剧/新剧/红果首发），与左上角 TOP N 名次标并存。
                    series.badgeInfo.takeIf { it.isUsable }?.let { official ->
                        Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) {
                            OfficialBadge(official)
                        }
                    }
                    if (isFirst) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .border(2.dp, medal, RoundedCornerShape(14.dp)),
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))),
                    )
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(medal)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("TOP $rank", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black)
                    }
                    val heat = heatOf(series)
                    if (heat.isNotBlank()) {
                        Text(
                            heat,
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 7.dp, vertical = 5.dp),
                        )
                    }
                }
                Text(
                    series.title,
                    color = MobileColors.Ink,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (episodes > 0) "全 $episodes 集" else "查看剧集",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
        }
        if (podium.size < 3) {
            repeat(3 - podium.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun RankSeriesRow(
    rank: Int,
    series: Series,
    heat: String,
    onClick: () -> Unit,
) {
    val episodes = series.badgeEpisodeCount()
    Row(
        Modifier
            .fillMaxWidth()
            .mobileCard(16.dp)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            rank.toString(),
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            color = if (rank in 1..3) rankMedalColor(rank) else MobileColors.Muted,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.width(26.dp),
        )
        Box(
            Modifier
                .width(66.dp)
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.CanvasDeep),
        ) {
            MobileImage(series.cover, Modifier.fillMaxSize(), fallback = series.title)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                series.title,
                color = MobileColors.Ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (heat.isNotBlank()) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            Icons.Rounded.LocalFireDepartment,
                            null,
                            tint = MobileColors.AccentText,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            heat,
                            color = MobileColors.AccentText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                if (episodes > 0) {
                    Text("全 $episodes 集", color = MobileColors.Muted, fontSize = 11.sp, maxLines = 1)
                }
            }
            if (series.description.isNotBlank()) {
                Text(
                    series.description,
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RankingFooter(loadingMore: Boolean, hasMore: Boolean) {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        when {
            loadingMore -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Text("正在加载更多…", color = MobileColors.Muted, fontSize = 12.sp)
            }
            hasMore -> Text("上拉加载更多", color = MobileColors.Subtle, fontSize = 12.sp)
            else -> Text("— 已经到底了 —", color = MobileColors.Subtle, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ActorRankList(
    state: AppState,
    vm: AppViewModel,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val actorRank = state.actorRank
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            actorRank.loading && actorRank.items.isEmpty() -> item { MobileLoading("正在读取演员榜…") }
            actorRank.error != null && actorRank.items.isEmpty() -> item {
                MobileError(actorRank.error, onRetry = { vm.loadActorRank(actorRank.board) })
            }
            actorRank.items.isEmpty() -> item { MobileEmpty("暂无演员榜数据", "请稍后再来看看", icon = Icons.Rounded.CalendarMonth) }
            else -> {
                val top = actorRank.items.take(3)
                val rest = actorRank.items.drop(3)
                item(key = "actor_podium") {
                    ActorPodium(top) { vm.openActor(it.actor) }
                }
                if (rest.isNotEmpty()) {
                    item(key = "actor_rest_heading") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(Modifier.width(3.5.dp).height(14.dp).clip(CircleShape).background(MobileColors.Accent))
                            Text(
                                "演员榜 4 - ${actorRank.items.size}",
                                color = MobileColors.Ink,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text("点击查看演员作品", color = MobileColors.Subtle, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    items(
                        count = rest.size,
                        key = { index ->
                            val entry = rest[index]
                            "actor_${entry.actor.id.ifBlank { entry.actor.name }}_$index"
                        },
                    ) { index ->
                        val entry = rest[index]
                        ActorRankRow(entry) { vm.openActor(entry.actor) }
                    }
                }
                item(key = "actor_footer") {
                    RankingFooter(loadingMore = actorRank.loadingMore, hasMore = actorRank.hasMore)
                }
            }
        }
    }
}

@Composable
private fun ActorPodium(topThree: List<ActorRankEntry>, onOpen: (ActorRankEntry) -> Unit) {
    if (topThree.isEmpty()) return
    val podium = buildList {
        if (topThree.size >= 2) add(topThree[1] to 2)
        add(topThree[0] to 1)
        if (topThree.size >= 3) add(topThree[2] to 3)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        podium.forEach { (entry, rank) ->
            val isFirst = rank == 1
            val medal = rankMedalColor(rank)
            Column(
                Modifier
                    .weight(if (isFirst) 1.12f else 1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, if (isFirst) MobileColors.AccentBorder else MobileColors.Line, RoundedCornerShape(16.dp))
                    .clickable { onOpen(entry) }
                    .padding(horizontal = 8.dp, vertical = if (isFirst) 14.dp else 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(medal)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("TOP $rank", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black)
                }
                Box(
                    Modifier
                        .size(if (isFirst) 56.dp else 46.dp)
                        .clip(CircleShape)
                        .background(MobileColors.CanvasDeep)
                        .then(if (isFirst) Modifier.border(2.dp, medal, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    MobileImage(entry.actor.avatar, Modifier.fillMaxSize(), fallback = entry.actor.name)
                }
                Text(
                    entry.actor.name,
                    color = MobileColors.Ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (entry.popularity.isNotBlank()) {
                    Text(
                        entry.popularity,
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (podium.size < 3) {
            repeat(3 - podium.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ActorRankRow(entry: ActorRankEntry, onClick: () -> Unit) {
    val rankColor = if (entry.rank in 1..3) rankMedalColor(entry.rank) else MobileColors.Muted
    Row(
        Modifier
            .fillMaxWidth()
            .mobileCard(16.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (entry.rank > 0) entry.rank.toString() else "–",
            color = rankColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.width(24.dp),
        )
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(MobileColors.CanvasDeep),
        ) {
            MobileImage(entry.actor.avatar, Modifier.fillMaxSize(), fallback = entry.actor.name)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                entry.actor.name,
                color = MobileColors.Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.popularity.isNotBlank()) {
                Text(
                    entry.popularity,
                    color = MobileColors.AccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val details = entry.details.filter { it.isNotBlank() }.joinToString(" · ")
            if (details.isNotBlank()) {
                Text(
                    details,
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
