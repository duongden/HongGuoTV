// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.InsertChart
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tv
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
import com.hongguotv.core.ProgressText
import com.hongguotv.core.Series
import com.hongguotv.core.WatchState
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.DownloadState
import com.hongguotv.nativeapp.ui.data.MergedFile
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

/**
 * 缓存角标按「剧」去重计数：只把有实际缓存意义的状态算进来。
 *
 * FAILED / CANCELLED 不代表有效缓存（失败没有内容、取消已放弃），
 * 若计入会把失败/取消的任务对应的剧误算成已缓存。合并产物本身就是有效缓存，全部计入。
 */
internal fun cachedSeriesIdSet(
    downloadItems: List<Pair<String, DownloadState>>,
    mergedSeriesIds: List<String>,
): Set<String> {
    val countable = downloadItems
        .filter { (_, state) -> state != DownloadState.FAILED && state != DownloadState.CANCELLED }
        .map { (seriesId, _) -> seriesId }
    return (countable + mergedSeriesIds).toSet()
}

/**
 * 手机端「我的」：历史 / 收藏 / 预约 / 缓存 四个分区统一支持批量管理。
 *
 * - 每个分区头部都有筛选与「管理」入口；进入管理后条目点击改为勾选，
 *   底部浮出「全选 / 批量操作」栏，一次处理多条，不再逐个点小叉。
 * - 收藏卡左上角直接标出剧种（真人剧 / 漫剧 / AI剧），筛选也按同一口径归类。
 * - 预约卡常驻「取消预约」按钮（非管理态也可直接取消），取消后界面立即更新。
 */
@Composable
fun MobileMineScreen(
    state: AppState,
    vm: AppViewModel,
    section: LibrarySection,
    onSectionChange: (LibrarySection) -> Unit,
    dark: Boolean,
    onToggleDark: () -> Unit,
    onOpenIdentify: () -> Unit,
    /** 「连接电视」：局域网直连甩屏/一起看/同步。 */
    onOpenLan: () -> Unit,
    onOpenWatchStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onDiscover: () -> Unit,
    onPlayCache: (seriesId: String, videoId: String, episodeIndex: Int) -> Unit,
    onPlayMergedCache: (seriesId: String, merged: MergedFile) -> Unit,
) {
    val account = state.account
    val library = state.library
    // 本机「我的」页始终只读本机库：播放进度、收藏、预约都写在本机库。
    // 云同步开关只决定是否与账号云端双向同步；关闭时不会把云端数据写入或覆盖本机。
    val mirrorHistory = library.history
    val mirrorFavorites = library.favorites
    // 预约只有账号侧能力，本机不保存预约：云同步关闭（隔离态）时「我的」页不展示任何
    // 账号预约（含云端缓存），避免把账号数据残留成本机数据，也避免误点取消改到账号预约。
    val rawReservations = if (account.syncEnabled) library.reservations else emptyList()
    val mirrorReservations = rawReservations
    // 缓存 tab 的角标按「剧」计数：原分集与合并产物都按 seriesId 去重，一部剧只算一次；
    // 失败 / 取消的下载任务不算有效缓存，不能计入。
    val downloadItems by vm.downloadManager.items.collectAsStateWithLifecycle()
    val downloadMerges by vm.downloadManager.merges.collectAsStateWithLifecycle()
    val cachedSeriesCount = remember(downloadItems, downloadMerges) {
        cachedSeriesIdSet(
            downloadItems.map { it.seriesId to it.state },
            downloadMerges.map { it.seriesId },
        ).size
    }
    val historyFilter by vm.mineHistoryFilter.collectAsStateWithLifecycle()
    val reserveFilter by vm.mineReserveFilter.collectAsStateWithLifecycle()
    val manageMode by vm.mineManageMode.collectAsStateWithLifecycle()
    // 多选集合：随分区/管理模式重置，切换筛选时也清空，避免选中不可见项。
    var selectedIds by remember(section, manageMode) { mutableStateOf(emptySet<String>()) }
    var messagesOpen by remember { mutableStateOf(false) }
    var unreadTotal by remember { mutableIntStateOf(0) }
    var foldersOpen by remember { mutableStateOf(false) }

    LaunchedEffect(account.signedIn, account.syncEnabled) {
        if (account.signedIn) {
            // 只有同步开启时才从「我的」页触发同步/预约拉取；关闭态本页纯读本机库，
            // 不发起任何账号数据请求，也不把云端缓存灌进本机页面。
            if (account.syncEnabled) {
                vm.syncIfStale()
                vm.loadCloudReservations(force = true)
            }
            runCatching { vm.messageUnread().total }.getOrNull()?.let { unreadTotal = it }
        }
        vm.refreshLibraryState()
    }

    val toggleManage = { next: Boolean ->
        selectedIds = emptySet()
        vm.setMineManageMode(next)
    }
    val switchSection = { next: LibrarySection ->
        PlaybackDiagnostics.event("MINE_UI", "section tab click: ${section.name} -> ${next.name}")
        vm.setMineManageMode(false)
        selectedIds = emptySet()
        onSectionChange(next)
    }

    Box(Modifier.fillMaxSize().background(MobileColors.Canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // 顶栏：标题 + 消息/主题/设置
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左上角「识别」入口：做成带底色/描边/箭头的胶囊按钮，一眼可点击；
                // 图标用文档扫描，对应识别分享文案/链接，不再复用投屏图标。
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MobileColors.SoftAccent)
                        .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(50))
                        .clickable(onClick = onOpenIdentify)
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.DocumentScanner,
                        contentDescription = "识别",
                        tint = MobileColors.Accent,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        "识别",
                        style = MaterialTheme.typography.labelLarge,
                        color = MobileColors.AccentText,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MobileColors.Accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                // 连接电视：局域网直连入口，与识别胶囊并列，电视图标一眼可辨。
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MobileColors.SoftAccent)
                        .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(50))
                        .clickable(onClick = onOpenLan)
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.Tv,
                        contentDescription = "连接电视",
                        tint = MobileColors.Accent,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        "连电视",
                        style = MaterialTheme.typography.labelLarge,
                        color = MobileColors.AccentText,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.weight(1f))
                // 观看统计：仿 iOS 屏幕使用时间，实心 InsertChart 图标，与后三枚同风格。
                TopIconButton(
                    icon = Icons.Rounded.InsertChart,
                    description = "观看统计",
                    onClick = onOpenWatchStats,
                )
                Spacer(Modifier.width(6.dp))
                Box {
                    TopIconButton(
                        icon = Icons.Rounded.Notifications,
                        description = "消息中心",
                        onClick = {
                            if (account.signedIn) {
                                messagesOpen = true
                            } else {
                                vm.toast("登录后可查看消息中心")
                            }
                        },
                    )
                    if (account.signedIn && unreadTotal > 0) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .clip(CircleShape)
                                .background(MobileColors.Danger)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                if (unreadTotal > 99) "99+" else unreadTotal.toString(),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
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

            // 账号卡片（紧凑一屏内完成：头像 + 昵称 + 统计一行）
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .mobileCard(20.dp)
                    .clickable(onClick = onOpenAccount)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (account.signedIn && account.avatar.isNotBlank()) {
                        MobileImage(account.avatar, Modifier.fillMaxSize().clip(CircleShape), fallback = account.nickname)
                    } else {
                        Icon(Icons.Rounded.Person, null, tint = MobileColors.Accent, modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (account.signedIn) account.nickname.ifBlank { "红果用户" } else "登录红果账号",
                        style = MaterialTheme.typography.titleMedium,
                        color = MobileColors.Ink,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    val subtitle = if (account.signedIn) {
                        val favCount = library.favorites.size
                        val histCount = library.history.size
                        val reserveCount = mirrorReservations.distinctBy { it.series.id }.size
                        "看过 $histCount · 收藏 $favCount · 预约 $reserveCount"
                    } else {
                        "登录后收藏、历史与预约可跨设备同步"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, maxLines = 1)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(22.dp))
            }

            Spacer(Modifier.height(10.dp))
            MineSectionTabs(
                current = section,
                historyCount = mirrorHistory.size,
                favoriteCount = mirrorFavorites.size,
                reserveCount = mirrorReservations.distinctBy { it.series.id }.size,
                cacheCount = cachedSeriesCount,
                onSelect = switchSection,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(8.dp))

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (section) {
                    LibrarySection.HISTORY -> {
                        val entries = when (historyFilter) {
                            1 -> mirrorHistory.filter { !WatchState.isSeriesFinished(it) }
                            2 -> mirrorHistory.filter { WatchState.isSeriesFinished(it) }
                            else -> mirrorHistory
                        }
                        val ids = entries.map { it.series.id }
                        Column(Modifier.fillMaxSize()) {
                            MineSubTabs(
                                titles = listOf("全部", "未看完", "已看完"),
                                selected = historyFilter,
                                onSelect = { vm.setMineHistoryFilter(it); selectedIds = emptySet() },
                                trailing = {
                                    MineManageButton(manageMode) { toggleManage(!manageMode) }
                                },
                            )
                            HistoryGrid(
                                items = entries,
                                onResume = { onResume(it.series) },
                                manageMode = manageMode,
                                selectedIds = selectedIds,
                                onToggleSelect = { id ->
                                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            if (manageMode && entries.isNotEmpty()) {
                                MineBatchBar(
                                    total = ids.size,
                                    selectedCount = selectedIds.size,
                                    allSelected = selectedIds.size == ids.size,
                                    actionLabel = "移除记录",
                                    onToggleAll = {
                                        selectedIds = if (selectedIds.size == ids.size) emptySet() else ids.toSet()
                                    },
                                    onConfirm = {
                                        vm.removeHistoryMany(selectedIds)
                                        selectedIds = emptySet()
                                    },
                                )
                            }
                        }
                    }

                    LibrarySection.FAVORITES -> {
                        val favEntries = mirrorFavorites
                        val ids = favEntries.map { it.id }
                        Column(Modifier.fillMaxSize()) {
                            // 不再按剧种分类：收藏夹入口放在原「全部」的位置，右侧保留管理按钮。
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MobileColors.SoftAccent)
                                        .clickable {
                                            if (account.signedIn) {
                                                foldersOpen = true
                                            } else {
                                                vm.toast("登录后可使用收藏夹")
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "收藏夹",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MobileColors.AccentText,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                MineManageButton(manageMode) { toggleManage(!manageMode) }
                            }
                            Spacer(Modifier.height(6.dp))
                            FavoritesGrid(
                                items = favEntries,
                                onDetail = onDetail,
                                manageMode = manageMode,
                                selectedIds = selectedIds,
                                onToggleSelect = { id ->
                                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onDiscover = onDiscover,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            if (manageMode && favEntries.isNotEmpty()) {
                                MineBatchBar(
                                    total = ids.size,
                                    selectedCount = selectedIds.size,
                                    allSelected = selectedIds.size == ids.size,
                                    actionLabel = "取消收藏",
                                    onToggleAll = {
                                        selectedIds = if (selectedIds.size == ids.size) emptySet() else ids.toSet()
                                    },
                                    onConfirm = {
                                        vm.removeFavoritesMany(selectedIds)
                                        selectedIds = emptySet()
                                    },
                                )
                            }
                        }
                    }

                    LibrarySection.RESERVATIONS -> {
                        val reservations = remember(mirrorReservations) {
                            mirrorReservations.distinctBy { it.series.id }
                        }
                        val entries = when (reserveFilter) {
                            1 -> reservations.filter { it.online }
                            2 -> reservations.filter { !it.online }
                            else -> reservations
                        }
                        val ids = entries.map { it.series.id }
                        Column(Modifier.fillMaxSize()) {
                            MineSubTabs(
                                titles = listOf("全部", "已上线", "未上线"),
                                selected = reserveFilter,
                                onSelect = { vm.setMineReserveFilter(it); selectedIds = emptySet() },
                                trailing = {
                                    if (account.syncEnabled) {
                                        MineManageButton(manageMode) { toggleManage(!manageMode) }
                                    }
                                },
                            )
                            val onlineTotal = account.reservationOnlineTotal
                            val offlineTotal = account.reservationOfflineTotal
                            // 云端总数是账号侧数据，只在同步开启（本机库即同步结果）时展示。
                            if (account.syncEnabled && (onlineTotal != null || offlineTotal != null)) {
                                Text(
                                    "官方云端总数：已上线 ${onlineTotal ?: 0} · 未上线 ${offlineTotal ?: 0}",
                                    color = MobileColors.Subtle,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(start = 18.dp, top = 1.dp, bottom = 3.dp),
                                )
                            }
                            ReservationGrid(
                                items = entries,
                                onDetail = onDetail,
                                manageMode = manageMode,
                                selectedIds = selectedIds,
                                onToggleSelect = { id ->
                                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onDiscover = onDiscover,
                                syncEnabled = account.syncEnabled,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            if (manageMode && entries.isNotEmpty()) {
                                MineBatchBar(
                                    total = ids.size,
                                    selectedCount = selectedIds.size,
                                    allSelected = selectedIds.size == ids.size,
                                    actionLabel = "取消预约",
                                    onToggleAll = {
                                        selectedIds = if (selectedIds.size == ids.size) emptySet() else ids.toSet()
                                    },
                                    onConfirm = {
                                        val targets = entries.filter { it.series.id in selectedIds }
                                        vm.cancelReservations(targets)
                                        selectedIds = emptySet()
                                    },
                                )
                            }
                        }
                    }

                    LibrarySection.LATER -> Unit
                    LibrarySection.CACHE -> CacheTabContent(
                        vm = vm,
                        onPlay = onPlayCache,
                        onPlayMerged = onPlayMergedCache,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (messagesOpen) {
            MobileMessagesSheet(vm = vm, onDismiss = { messagesOpen = false })
        }
        if (foldersOpen) {
            MobileFavoriteFoldersSheet(
                vm = vm,
                onDismiss = { foldersOpen = false },
                onDetail = onDetail,
            )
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

/** 四个主分区：历史 / 收藏 / 预约 / 缓存。 */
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
                    .height(42.dp)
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
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (count > 999) "999+" else count.toString(),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selected) MobileColors.AccentText else MobileColors.Subtle,
                        )
                    }
                }
            }
        }
    }
}

/** 分区内的二级子标签 + 右侧操作。 */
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
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) MobileColors.SoftAccent else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MobileColors.AccentText else MobileColors.Muted,
                )
            }
            if (index != titles.lastIndex) Spacer(Modifier.width(2.dp))
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
    Spacer(Modifier.height(6.dp))
}

/** 分区右侧的「管理 / 完成」胶囊按钮。 */
@Composable
private fun MineManageButton(active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) MobileColors.Accent else MobileColors.Cream)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (active) "完成" else "管理",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Color.White else MobileColors.AccentText,
        )
    }
}

/** 管理模式的底部批量操作栏：全选 + 批量执行。 */
@Composable
private fun MineBatchBar(
    total: Int,
    selectedCount: Int,
    allSelected: Boolean,
    actionLabel: String,
    onToggleAll: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp + LocalMobileBottomInset.current)
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (allSelected) "取消全选" else "全选 ($total)",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MobileColors.InkSoft,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleAll)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (selectedCount > 0) MobileColors.Accent else MobileColors.Subtle)
                .clickable(enabled = selectedCount > 0, onClick = onConfirm)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (selectedCount > 0) "$actionLabel ($selectedCount)" else actionLabel,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** 管理模式的右上角勾选标记。 */
@Composable
private fun SelectMarker(selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (selected) MobileColors.Accent else Color(0x99000000))
            .border(1.2.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(Icons.Rounded.Check, "已选中", tint = Color.White, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun HistoryGrid(
    items: List<BackupProgress>,
    onResume: (BackupProgress) -> Unit,
    manageMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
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
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 128.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
            val id = entry.series.id
            val selected = id in selectedIds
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
                    onClick = { if (manageMode) onToggleSelect(id) else onResume(entry) },
                    modifier = Modifier.fillMaxWidth(),
                    progress = progress,
                    tailText = tail,
                    titleLines = 1,
                    compact = true,
                )
                if (manageMode) {
                    SelectMarker(selected, Modifier.align(Alignment.TopEnd).padding(4.5.dp))
                }
            }
        }
    }
}

@Composable
private fun FavoritesGrid(
    items: List<Series>,
    onDetail: (Series) -> Unit,
    manageMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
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
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 128.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
            val selected = series.id in selectedIds
            Box {
                MobilePosterCard(
                    series = series,
                    onClick = { if (manageMode) onToggleSelect(series.id) else onDetail(series) },
                    modifier = Modifier.fillMaxWidth(),
                    tailText = series.badgeEpisodeCount().takeIf { it > 0 }?.let { "$it 集" },
                    titleLines = 1,
                    compact = true,
                )
                if (manageMode) {
                    SelectMarker(selected, Modifier.align(Alignment.TopEnd).padding(4.5.dp))
                }
            }
        }
    }
}

@Composable
private fun ReservationGrid(
    items: List<CloudReservation>,
    onDetail: (Series) -> Unit,
    manageMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onDiscover: () -> Unit,
    syncEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) {
        MobileEmpty(
            title = "暂无预约",
            subtitle = if (syncEnabled) {
                "在剧集详情页预约待上线的新剧，上线进度会在这里显示"
            } else {
                "云同步已关闭，预约属于账号数据，本机不保存预约；开启云同步后可查看"
            },
            icon = Icons.Rounded.History,
            actionText = if (syncEnabled) "去剧场看看" else null,
            onAction = if (syncEnabled) onDiscover else null,
            modifier = modifier,
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 128.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
            val id = entry.series.id
            val selected = id in selectedIds
            val episodes = entry.series.badgeEpisodeCount()
            val status = if (entry.online) {
                if (episodes > 0) "全 $episodes 集" else null
            } else {
                entry.publishText.ifBlank { "待公布上线时间" }
            }
            BoxWithConstraints {
                // 状态牌按海报卡实测宽度自适应，与卡内自有角标同一口径。
                val spec = badgeSpecFor(maxWidth)
                MobilePosterCard(
                    series = entry.series,
                    onClick = { if (manageMode) onToggleSelect(id) else onDetail(entry.series) },
                    modifier = Modifier.fillMaxWidth(),
                    cornerLabel = status,
                    titleLines = 1,
                    compact = true,
                )
                // 左上角状态牌：未上线「已预约」、已上线「已上线」，两种状态位置和尺寸一致。
                ReservationStateTag(
                    entry.online,
                    Modifier.align(Alignment.TopStart).padding(spec.inset),
                    spec = spec,
                )
                if (manageMode) {
                    SelectMarker(selected, Modifier.align(Alignment.TopEnd).padding(4.5.dp))
                }
                // 非管理模式不在海报上放取消按钮：取消预约统一走详情页或「管理」批量栏。
            }
        }
    }
}
