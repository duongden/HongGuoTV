// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.ContentType
import com.hongguotv.core.ProgressText
import com.hongguotv.core.Series
import com.hongguotv.core.WatchState
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

/**
 * 手机端「我的」：把观看历史、收藏与预约整合到同一页。
 *
 * - 顶栏右侧：日间/夜间模式切换 + 设置入口（设置详情仍在设置页）。
 * - 三个主分区：历史（全部/未看完/已看完）、收藏、预约（全部/已上线/未上线）。
 */
@Composable
fun MobileMineScreen(
    state: AppState,
    vm: AppViewModel,
    section: LibrarySection,
    onSectionChange: (LibrarySection) -> Unit,
    dark: Boolean,
    onToggleDark: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onDiscover: () -> Unit,
    onOpenSettingsFromCache: () -> Unit,
    onPlayCache: (seriesId: String, videoId: String, episodeIndex: Int) -> Unit,
) {
    val account = state.account
    val library = state.library
    // 与 TV 端 AccountScreen 同一口径：同步开→读本机库（runSync 的同步结果）；
    // 同步关（数据隔离，默认）→读账号云端缓存。此前手机端三栏硬编码读本机库，
    // 隔离模式下本机库不从云端取数，导致登录后收藏/历史/预约看不到账号真实数据、
    // 也不随云端变化。按开关切换后，隔离模式展示的就是账号云端缓存，进页刷新即可实时变动。
    val useLocalData = account.syncEnabled
    val mirrorHistory = if (useLocalData) library.history else account.cloudCacheHistory
    val rawFavorites = if (useLocalData) library.favorites else account.cloudCacheFavorites
    // 与 TV 端 LibraryScreen 收藏分类读本机库 library.favorites 对齐：本机库收藏时带正确 contentType。
    // 手机端隔离态改读云端缓存后，云端收藏接口常不下发可识别剧种编码，脚本解析一律 fallback 成
    // SHORT（真人剧），于是「真人剧/漫剧/AI剧」分类里漫剧、AI 剧全落到真人剧、另两类空。
    // 用本机库同 id 剧的正确剧种校正云端缓存；本机库没有该剧时保留云端原值，不误伤、渐进生效。
    // 同步开启时 rawFavorites 就是本机库，校正等于自身、无变化。
    val localFavoriteTypes = remember(library.favorites) {
        library.favorites.associateBy({ it.id }, { it.contentType })
    }
    val mirrorFavorites = remember(rawFavorites, localFavoriteTypes) {
        rawFavorites.map { fav ->
            localFavoriteTypes[fav.id]?.let { fav.copy(contentType = it) } ?: fav
        }
    }
    val rawReservations = if (useLocalData) library.reservations else account.cloudCacheReservations
    // 官方 subscribe 接口偶发把已上线剧仍标未上线；用详情二次校验的结果覆盖 online 分类。
    // TV 端不读此表，行为不变。校正结果到位后列表渐进刷新，先按云端原样显示。
    val reservationOnlineFix by vm.reservationOnlineFix.collectAsStateWithLifecycle()
    val mirrorReservations = remember(rawReservations, reservationOnlineFix) {
        rawReservations.map { r ->
            reservationOnlineFix[r.series.id]?.let { fixedOnline ->
                if (fixedOnline != r.online) r.copy(online = fixedOnline) else r
            } ?: r
        }
    }
    val downloadSummary by vm.downloadManager.summary.collectAsStateWithLifecycle()
    var historyFilter by remember { mutableIntStateOf(0) }
    var reserveFilter by remember { mutableIntStateOf(0) }
    var favoriteFilter by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    // 管理模式：普通态不显示任何删除/取消角标，点「管理」才进入并显示。
    // 切换分区后自动退出，避免留在上一分区的管理态误触。
    var manageMode by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (account.signedIn) {
            // 与 TV 端账号页一致：同步开时 syncIfStale 补拉本机库；同步关（隔离）时
            // syncIfStale 会直接返回，必须改为刷新账号云端缓存，否则收藏/历史缓存
            // 只在登录那一刻拉一次，之后在别处的云端变动回到此页永远看不到。
            vm.syncIfStale()
            if (!account.syncEnabled) vm.refreshCloudCache()
            // force=true：进页无条件重拉预约，保证他端预约/上线状态实时反映到这里。
            vm.loadCloudReservations(force = true)
        }
        vm.refreshLibraryState()
    }
    // 云同步关闭（隔离模式，默认）时账号页读云端缓存；对其中「标未上线」的剧做后台
    // 详情二次校验，修正官方 is_online 滞后。只在此分区可见时触发，且 VM 内按 id 缓存、
    // 每会话每部最多查一次，不会因反复切 tab 重复请求。
    LaunchedEffect(section, rawReservations) {
        if (!useLocalData && account.signedIn && rawReservations.isNotEmpty()) {
            vm.verifyReservationOnline(rawReservations)
        }
    }
    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // 顶栏：标题 + 日间/夜间切换 + 设置图标
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "我的",
                    style = MaterialTheme.typography.titleLarge,
                    color = MobileColors.Ink,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                // 管理模式开关：普通态隐藏所有删除/取消角标，进入后才显示。
                Text(
                    text = if (manageMode) "完成" else "管理",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (manageMode) MobileColors.AccentText else MobileColors.Muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { manageMode = !manageMode }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
                Spacer(Modifier.width(4.dp))
                TopIconButton(
                    icon = if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    description = if (dark) "切换到日间模式" else "切换到夜间模式",
                    onClick = onToggleDark,
                )
                Spacer(Modifier.width(6.dp))
                TopIconButton(
                    icon = Icons.Rounded.Settings,
                    description = "设置",
                    onClick = onOpenSettings,
                )
            }

            // 账号卡片
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .mobileCard(22.dp)
                    .clickable(onClick = onOpenAccount)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (account.signedIn && account.avatar.isNotBlank()) {
                        MobileImage(account.avatar, Modifier.fillMaxSize().clip(CircleShape), fallback = account.nickname)
                    } else {
                        Icon(Icons.Rounded.Person, null, tint = MobileColors.Accent, modifier = Modifier.size(28.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (account.signedIn) account.nickname.ifBlank { "红果用户" } else "登录红果账号",
                        style = MaterialTheme.typography.titleMedium,
                        color = MobileColors.Ink,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    val subtitle = if (account.signedIn) {
                        buildString {
                            val favCount = if (useLocalData) library.favorites.size else account.cloudFavorites
                            val histCount = if (useLocalData) library.history.size else account.cloudHistory
                            val reserveCount = if (useLocalData) {
                                library.reservations.distinctBy { it.series.id }.size
                            } else account.cloudReservationCount
                            append("云端收藏 $favCount · 看过 $histCount")
                            if (reserveCount > 0) append(" · 预约 $reserveCount")
                        }
                    } else {
                        "登录后收藏、历史与预约可跨设备同步"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 2)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(22.dp))
            }

            Spacer(Modifier.height(12.dp))
            MineSectionTabs(
                current = section,
                historyCount = mirrorHistory.size,
                favoriteCount = mirrorFavorites.size,
                reserveCount = mirrorReservations.distinctBy { it.series.id }.size,
                cacheCount = downloadSummary.inProgressCount,
                onSelect = { next ->
                    PlaybackDiagnostics.event("MINE_UI", "section tab click: ${section.name} -> ${next.name}")
                    manageMode = false
                    onSectionChange(next)
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(10.dp))

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (section) {
                    LibrarySection.HISTORY -> {
                        Column(Modifier.fillMaxSize()) {
                            val entries = when (historyFilter) {
                                1 -> mirrorHistory.filter { !WatchState.isSeriesFinished(it) }
                                2 -> mirrorHistory.filter { WatchState.isSeriesFinished(it) }
                                else -> mirrorHistory
                            }
                            MineSubTabs(
                                titles = listOf("全部", "未看完", "已看完"),
                                selected = historyFilter,
                                onSelect = { historyFilter = it },
                                trailing = if (useLocalData && mirrorHistory.isNotEmpty()) {
                                    {
                                        Text(
                                            "清空",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MobileColors.Muted,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { confirmClear = true }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                    }
                                } else null,
                            )
                            HistoryGrid(
                                items = entries,
                                totalCount = mirrorHistory.size,
                                onResume = { onResume(it.series) },
                                onRemove = if (manageMode && useLocalData) { { vm.removeHistory(it.series.id) } } else null,
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    }

                    LibrarySection.FAVORITES -> {
                        Column(Modifier.fillMaxSize()) {
                            val favEntries = when (favoriteFilter) {
                                1 -> mirrorFavorites.filter { it.contentType == ContentType.SHORT }
                                2 -> mirrorFavorites.filter { it.contentType == ContentType.COMIC }
                                3 -> mirrorFavorites.filter { it.contentType == ContentType.AI }
                                else -> mirrorFavorites
                            }
                            MineSubTabs(
                                titles = listOf("全部", "真人剧", "漫剧", "AI剧"),
                                selected = favoriteFilter,
                                onSelect = { favoriteFilter = it },
                            )
                                FavoritesGrid(
                                items = favEntries,
                                onDetail = onDetail,
                                onRemove = if (manageMode && useLocalData) { { series ->
                                    val added = vm.toggleFavorite(series)
                                    if (added) vm.toast("已取消收藏《${series.title}》")
                                } } else null,
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    }

                    LibrarySection.RESERVATIONS -> {
                        Column(Modifier.fillMaxSize()) {
                            val reservations = remember(mirrorReservations) {
                                mirrorReservations.distinctBy { it.series.id }
                            }
                            val entries = when (reserveFilter) {
                                1 -> reservations.filter { it.online }
                                2 -> reservations.filter { !it.online }
                                else -> reservations
                            }
                            MineSubTabs(
                                titles = listOf("全部", "已上线", "未上线"),
                                selected = reserveFilter,
                                onSelect = { reserveFilter = it },
                                trailing = if (reservations.isNotEmpty()) {
                                    {
                                        Text(
                                            "刷新",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MobileColors.AccentText,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { vm.loadCloudReservations(force = true) }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                    }
                                } else null,
                            )
                            ReservationGrid(
                                items = entries,
                                onDetail = onDetail,
                                onCancel = if (manageMode) { { vm.toggleReserveWithId(it.series, it.reservationId) } } else null,
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    }

                    LibrarySection.LATER -> Unit
                    LibrarySection.CACHE -> CacheTabContent(
                        vm = vm,
                        onOpenSettings = onOpenSettingsFromCache,
                        onPlay = onPlayCache,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        MobileSheet(visible = confirmClear, onDismiss = { confirmClear = false }) {
            MobileSheetTitle("清空观看历史", "将清空本机保存的全部观看记录与续播进度，收藏不受影响。")
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MobileGhostButton("取消", { confirmClear = false }, modifier = Modifier.weight(1f))
                MobilePrimaryButton(
                    "确认清空",
                    onClick = {
                        vm.clearHistory()
                        confirmClear = false
                    },
                    icon = null,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 顶栏圆形图标按钮。 */
@Composable
private fun TopIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MobileColors.Cream)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = MobileColors.InkSoft, modifier = Modifier.size(21.dp))
    }
}

/** 三个主分区：历史 / 收藏 / 预约。 */
@Composable
private fun MineSectionTabs(
    current: LibrarySection,
    historyCount: Int,
    favoriteCount: Int,
    reserveCount: Int,
    cacheCount: Int,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        Triple(LibrarySection.HISTORY, "历史", historyCount),
        Triple(LibrarySection.FAVORITES, "收藏", favoriteCount),
        Triple(LibrarySection.RESERVATIONS, "预约", reserveCount),
        Triple(LibrarySection.CACHE, "缓存", cacheCount),
    )
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MobileColors.Cream)
            .padding(4.dp),
    ) {
        tabs.forEach { (tab, label, count) ->
            val selected = tab == current
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MobileColors.Card else Color.Transparent)
                    .clickable { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) MobileColors.AccentText else MobileColors.Muted,
                    )
                    if (count > 0) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            count.toString(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selected) MobileColors.AccentText else MobileColors.Subtle,
                        )
                    }
                }
            }
        }
    }
}

/** 分区内的二级子标签（全部 / 未看完 / 已看完 等）。 */
@Composable
private fun MineSubTabs(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) MobileColors.SoftAccent else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MobileColors.AccentText else MobileColors.Muted,
                )
            }
            if (index != titles.lastIndex) Spacer(Modifier.width(4.dp))
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun HistoryGrid(
    items: List<BackupProgress>,
    totalCount: Int,
    onResume: (BackupProgress) -> Unit,
    onRemove: ((BackupProgress) -> Unit)?,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有观看记录",
            subtitle = "看过的剧会出现在这里，随时接着上次的进度继续",
            icon = Icons.Rounded.History,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "共 ${items.size} 部 · 按最近观看排序",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.series.id }) { entry ->
            // 已播完不再显示进度条；未播完才把续播进度画在海报底部。
            val finished = WatchState.isSeriesFinished(entry)
            val progress = if (!finished && entry.duration > 0) {
                (entry.position.toFloat() / entry.duration).coerceIn(0f, 1f)
            } else null
            val episode = (entry.episodeIndex + 1).coerceAtLeast(1)
            val total = entry.episodeCount
            val tail = if (finished) {
                ProgressText.FINISHED
            } else if (total > 0) {
                "看到第 $episode / $total 集"
            } else "看到第 $episode 集"
            Box {
                MobilePosterCard(
                    series = entry.series,
                    onClick = { onResume(entry) },
                    modifier = Modifier.fillMaxWidth(),
                    progress = progress,
                    tailText = tail,
                    titleLines = 1,
                )
                if (onRemove != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000))
                            .clickable { onRemove(entry) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, "移除记录", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoritesGrid(
    items: List<Series>,
    onDetail: (Series) -> Unit,
    onRemove: ((Series) -> Unit)?,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "还没有收藏",
            subtitle = "在剧集详情页点亮收藏，喜欢的剧都会出现在这里",
            icon = Icons.Rounded.Star,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "共 ${items.size} 部",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.id }) { series ->
            Box {
                MobilePosterCard(
                    series = series,
                    onClick = { onDetail(series) },
                    modifier = Modifier.fillMaxWidth(),
                    tailText = series.badgeEpisodeCount().takeIf { it > 0 }?.let { "$it 集" },
                    titleLines = 1,
                )
                if (onRemove != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000))
                            .clickable { onRemove(series) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Star, "取消收藏", tint = MobileColors.Gold, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReservationGrid(
    items: List<CloudReservation>,
    onDetail: (Series) -> Unit,
    onCancel: ((CloudReservation) -> Unit)?,
    onDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "暂无预约",
            subtitle = "在剧集详情页预约待上线的新剧，上线进度会在这里显示",
            icon = Icons.Rounded.History,
            actionText = "去剧场看看",
            onAction = onDiscover,
            modifier = modifier,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "共 ${items.size} 部 · 来自账号预约",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        items(items, key = { it.series.id }) { entry ->
            val episodes = entry.series.badgeEpisodeCount()
            val status = if (entry.online) {
                buildString {
                    append("已上线")
                    if (episodes > 0) append(" · 全 $episodes 集")
                }
            } else {
                entry.publishText.ifBlank { "待公布上线时间" }
            }
            Box {
                MobilePosterCard(
                    series = entry.series,
                    onClick = { onDetail(entry.series) },
                    modifier = Modifier.fillMaxWidth(),
                    cornerLabel = status,
                    titleLines = 1,
                )
                if (onCancel != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000))
                            .clickable { onCancel(entry) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, "取消预约", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}
