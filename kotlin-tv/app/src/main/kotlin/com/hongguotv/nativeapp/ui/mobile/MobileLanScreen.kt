// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanModels
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.LanPrefs
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LanState
import com.hongguotv.nativeapp.ui.data.TrustedTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机端「连接电视」：
 *  - 未连接：只聚焦一件事——发现电视并配对（自动发现列表 / 6 位配对码 / 手动 IP 折叠）。
 *  - 已连接：自动切到「能做什么」——手机副屏播控（进度、选集、弹幕）+ 甩屏 / 一起看 / 同步 / 传文件。
 * 全程仅走局域网，不经过云端账号。
 */
@Composable
fun MobileLanScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
) {
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    // 进入页面即确保局域网通道已启动并校准连接态：即使前后台切换漏掉了 ON_START，
    // 或页面重建时持有旧快照，也能立刻对齐真实 TCP 会话，避免「已提示连上、页面仍显示未连接」。
    LaunchedEffect(Unit) {
        vm.lan.start()
        vm.lan.reconcile()
    }
    val scroll = rememberScrollState()
    var pinInput by remember { mutableStateOf("") }
    var ipInput by remember { mutableStateOf("") }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var localHint by remember { mutableStateOf("") }
    var manualExpanded by remember { mutableStateOf(false) }
    var switchExpanded by remember { mutableStateOf(false) }
    var danmakuInput by remember { mutableStateOf("") }
    var connectedBanner by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }

    val discovered = lanState.devices.filter { it.role == LanProtocol.Role.TV }
    // 已连接的电视即使暂时不在发现列表里也要显示，避免「明明连着却写还没有发现电视」。
    val connectedTv = lanState.connected?.takeIf { c ->
        c.role == LanProtocol.Role.TV && discovered.none { it.id == c.id }
    }
    val lanDevices = listOfNotNull(connectedTv) + discovered
    val cleanPin = pinInput.filter { it.isDigit() }.take(6).takeIf { it.length == 6 }
    val connectedId = lanState.connected?.id

    // 首次连上（或换连另一台电视）时给一个明确、短时的正反馈。
    LaunchedEffect(connectedId) {
        if (connectedId != null) {
            connectedBanner = true
            selectedDeviceId = null
            switchExpanded = false
            localHint = ""
            manualExpanded = false
            delay(3_600)
            connectedBanner = false
        }
    }

    fun isTrustedTv(device: LanProtocol.Device): Boolean =
        lanState.trustedDevices.any { t ->
            t.id == device.id || (t.address == device.address && t.port == device.tcpPort)
        }

    // 发现到电视后默认选中第一台：直接把「6 位配对码 + 配对连接」展开在一屏内，
    // 不需要用户先猜要点哪里才能输密码。
    LaunchedEffect(lanDevices.map { it.id }.joinToString("|"), connectedId) {
        if (lanState.connected == null && lanDevices.isNotEmpty() &&
            lanDevices.none { it.id == selectedDeviceId }
        ) {
            selectedDeviceId = lanDevices.first().id
        }
    }

    fun tryConnectManual() {
        val ip = ipInput.trim()
        if (ip.isEmpty()) {
            localHint = "请输入电视的局域网 IP，如 192.168.1.8"
            return
        }
        val host = ip.removePrefix("http://").removePrefix("https://").substringBefore(':')
        val trusted = lanState.trustedDevices.any { it.address == host }
        if (cleanPin == null && !trusted) {
            localHint = "请输入电视「互联」页显示的 6 位配对码"
            return
        }
        if (!vm.lan.connectManual(ip, cleanPin)) {
            localHint = "IP 格式不对，请输入局域网地址，如 192.168.1.8 或 192.168.1.8:9899"
            return
        }
        localHint = ""
    }

    fun tryConnectSelected(device: LanProtocol.Device) {
        if (cleanPin == null && !isTrustedTv(device)) {
            localHint = "请先输入电视「互联」页显示的 6 位配对码"
            return
        }
        localHint = ""
        vm.lan.connect(device, pin = cleanPin)
    }

    if (settingsOpen) {
        MobileLanSettingsScreen(vm = vm, onBack = { settingsOpen = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(
            title = "连接电视",
            onBack = onBack,
            trailing = {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { settingsOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Settings,
                        "连接电视设置",
                        tint = MobileColors.Ink,
                        modifier = Modifier.size(21.dp),
                    )
                }
            },
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LanHeroCard(
                state = lanState,
                tvCount = lanDevices.size,
                onScan = { vm.lan.restart() },
                onDisconnect = { vm.lan.disconnect() },
            )

            if (connectedBanner && lanState.connected != null) {
                LanSectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MobileColors.Accent,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "已连上 ${lanState.connected?.name}",
                                color = MobileColors.Ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "手机副屏、甩屏、一起看已就绪",
                                color = MobileColors.Muted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            val connected = lanState.connected
            if (connected == null) {
                // ---------------------------------------------------------- 连接前：发现与配对
                LanDiscoverCard(
                    devices = lanDevices,
                    selfAddress = lanState.selfAddress,
                    selectedDeviceId = selectedDeviceId,
                    pinInput = pinInput,
                    ipInput = ipInput,
                    manualExpanded = manualExpanded,
                    feedback = localHint.ifBlank { lanState.pairMessage },
                    trustedDevices = lanState.trustedDevices,
                    onSelect = {
                        selectedDeviceId = it
                        localHint = ""
                    },
                    onPinChange = { pinInput = it.filter { c -> c.isDigit() }.take(6) },
                    onConnect = { tryConnectSelected(it) },
                    onIpChange = { ipInput = it.take(64) },
                    onManualToggle = { manualExpanded = !manualExpanded },
                    onManualConnect = { tryConnectManual() },
                    onRescan = { vm.lan.restart() },
                )
                LanCapabilityCard()
            } else {
                // ---------------------------------------------------------- 已连接：能做什么
                if (lanState.homeResume != null) {
                    val pb = lanState.homeResume!!
                    LanSectionCard {
                        Text("电视正在播放", color = MobileColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("《${pb.title}》", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${pb.episodeLabel} · ${formatLanTime(pb.positionMs)}",
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        LanPrimaryButton(
                            label = "接过来在手机看",
                            icon = Icons.Rounded.PlayArrow,
                            onClick = { vm.lan.handoffFromRemote(pb) },
                        )
                    }
                }

                LanConnectedPanel(vm, lanState, danmakuInput, { danmakuInput = it })

                // 手机在连接页发起一起看时，同样要能看到等待态与取消入口（否则像没反应）。
                if (lanState.partyPendingApproval) {
                    LanSectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Group,
                                contentDescription = null,
                                tint = MobileColors.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("等待电视同意一起看…", color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text("同意后以电视为主端同步播放", color = MobileColors.Muted, fontSize = 11.5.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MobileColors.CanvasDeep)
                                    .border(1.dp, MobileColors.Line, RoundedCornerShape(50))
                                    .clickable { vm.lan.cancelWatchPartyInvite() }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("取消邀请", color = MobileColors.Ink, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                // 快捷操作：4 个真实动作，连上即用
                LanConnectedActions(
                    watchParty = lanState.watchParty,
                    partyPendingApproval = lanState.partyPendingApproval,
                    onHandoff = { vm.lan.handoff() },
                    onWatchParty = { vm.lan.toggleWatchParty() },
                    onSync = { vm.lan.syncNow() },
                    onPickFile = onPickFile,
                )

                if (lanState.syncStatus.isNotBlank() || lanState.transferStatus.isNotBlank()) {
                    LanSectionCard {
                        if (lanState.syncStatus.isNotBlank()) {
                            Text(lanState.syncStatus, color = MobileColors.Muted, fontSize = 12.sp)
                        }
                        if (lanState.transferStatus.isNotBlank()) {
                            if (lanState.syncStatus.isNotBlank()) Spacer(Modifier.height(4.dp))
                            Text(lanState.transferStatus, color = MobileColors.Gold, fontSize = 12.sp)
                        }
                    }
                }

                // 切换其他电视：默认收起，不打扰已连接时的主界面
                LanSwitchTvCard(
                    connected = connected,
                    devices = lanDevices,
                    expanded = switchExpanded,
                    onToggle = { switchExpanded = !switchExpanded },
                    onConnect = { tryConnectSelected(it) },
                    pinInput = pinInput,
                    onPinChange = { pinInput = it.filter { c -> c.isDigit() }.take(6) },
                    ipInput = ipInput,
                    onIpChange = { ipInput = it.take(64) },
                    onManualConnect = { tryConnectManual() },
                    feedback = localHint.ifBlank { lanState.pairMessage },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 顶部状态卡：未连接时雷达呼吸提示「正在发现」，已连接时金色高亮 + 断开。 */
@Composable
private fun LanHeroCard(
    state: LanState,
    tvCount: Int,
    onScan: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val connected = state.connected
    val pulse = rememberInfiniteTransition(label = "lanRadar")
    val radar by pulse.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "lanRadarScale",
    )
    val ringAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "lanRadarAlpha",
    )
    LanSectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                if (connected == null) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .scale(radar)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MobileColors.Accent.copy(alpha = ringAlpha)),
                    )
                }
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (connected != null) MobileColors.Gold else MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (connected != null) Icons.Rounded.CastConnected else Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = if (connected != null) MobileColors.AccentText else MobileColors.Accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    connected?.name ?: if (state.available) "正在发现附近的电视" else "局域网未开启",
                    color = MobileColors.Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        connected != null -> "已连接 · ${connected.address}"
                        state.available && tvCount > 0 -> "发现 $tvCount 台电视，在下方点「连接」"
                        state.available -> state.message
                        else -> "请连接同一 Wi-Fi 并在电视打开「互联」"
                    },
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
            if (connected != null) {
                LanOutlineButton("断开", onClick = onDisconnect)
            } else {
                LanSmallAction(Icons.Rounded.Refresh, "扫描", onClick = onScan)
            }
        }
        if (!state.available) {
            Spacer(Modifier.height(10.dp))
            Text(
                "请把手机与电视连到同一个 Wi-Fi，并在电视上打开「互联」。",
                color = MobileColors.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

/** 连接前主区：附近的电视（自动发现）+ 选中后的配对码 + 手动 IP 折叠 + 反馈条。 */
@Composable
private fun LanDiscoverCard(
    devices: List<LanProtocol.Device>,
    selfAddress: String,
    selectedDeviceId: String?,
    pinInput: String,
    ipInput: String,
    manualExpanded: Boolean,
    feedback: String,
    trustedDevices: List<TrustedTv>,
    onSelect: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onConnect: (LanProtocol.Device) -> Unit,
    onIpChange: (String) -> Unit,
    onManualToggle: () -> Unit,
    onManualConnect: () -> Unit,
    onRescan: () -> Unit,
) {
    val cleanPin = pinInput.filter { it.isDigit() }.take(6).takeIf { it.length == 6 }
    LanSectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Tv, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("附近的电视", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                "本机 ${selfAddress.ifBlank { "获取中…" }}",
                color = MobileColors.Subtle,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        if (devices.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.CanvasDeep)
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "还没有发现电视",
                    color = MobileColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "确认两端连同一个 Wi-Fi，电视已打开 App 并进入「互联」；也可以在下方输入电视 IP 和电视上显示的 6 位配对码。",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                LanSmallAction(Icons.Rounded.Refresh, "重新扫描", onClick = onRescan)
            }
        } else {
            devices.forEach { device ->
                val selected = selectedDeviceId == device.id
                val trusted = trustedDevices.any { t ->
                    t.id == device.id || (t.address == device.address && t.port == device.tcpPort)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) MobileColors.SoftAccent else MobileColors.CanvasDeep)
                        .border(
                            1.dp,
                            if (selected) MobileColors.AccentBorder else MobileColors.Line,
                            RoundedCornerShape(16.dp),
                        ),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(device.id) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) MobileColors.Accent else MobileColors.Card),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (selected) Color.White else MobileColors.Accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.name, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("${device.address}:${device.tcpPort}", color = MobileColors.Muted, fontSize = 11.5.sp)
                        }
                        Text(
                            if (selected) "已选中" else "点选",
                            color = if (selected) MobileColors.Accent else MobileColors.Muted,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = if (selected) MobileColors.Accent else MobileColors.Muted,
                            modifier = Modifier
                                .size(17.dp)
                                .rotate(if (selected) 90f else 0f),
                        )
                    }
                    // 选中电视后直接展开配对码区：不再放一个会让人误点空的「连接」按钮。
                    if (selected) {
                        Box(
                            Modifier
                                .padding(horizontal = 12.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MobileColors.Line),
                        )
                        LanPinPanel(
                            pin = pinInput,
                            cleanPin = cleanPin,
                            trusted = trusted,
                            connectLabel = when {
                                cleanPin != null -> if (trusted) "配对并连接" else "配对连接"
                                trusted -> "免码连接"
                                else -> "先输入配对码"
                            },
                            onPinChange = onPinChange,
                            onConnect = { onConnect(device) },
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(2.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onManualToggle)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (manualExpanded) "收起手动输入" else "找不到电视？手动输入电视 IP",
                color = MobileColors.Accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MobileColors.Accent,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(if (manualExpanded) 90f else 0f),
            )
        }
        if (manualExpanded) {
            Spacer(Modifier.height(8.dp))
            val manualHost = ipInput.trim().removePrefix("http://").removePrefix("https://").substringBefore(':')
            val manualTrusted = trustedDevices.any { it.address == manualHost }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(16.dp))
                    .padding(12.dp),
            ) {
                OutlinedTextField(
                    value = ipInput,
                    onValueChange = onIpChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
                    placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
                    singleLine = true,
                    // 用 Ascii 键盘：IP 需要小数点（以及可选的 :端口），Number 键盘常没有点号。
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    shape = RoundedCornerShape(14.dp),
                    colors = lanTextFieldColors(),
                )
                Spacer(Modifier.height(10.dp))
                LanPinPanel(
                    pin = pinInput,
                    cleanPin = cleanPin,
                    trusted = manualTrusted,
                    connectLabel = when {
                        cleanPin != null -> "配对并直连"
                        manualTrusted -> "免码直连"
                        else -> "先输入配对码"
                    },
                    onPinChange = onPinChange,
                    onConnect = onManualConnect,
                    compact = true,
                )
            }
        }

        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.SoftAccent)
                    .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(feedback, color = MobileColors.Accent, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}

/** 6 位配对码输入 + 主操作：清楚告诉用户「密码在电视上、输完再点连接」。 */
@Composable
private fun LanPinPanel(
    pin: String,
    cleanPin: String?,
    trusted: Boolean,
    connectLabel: String,
    onPinChange: (String) -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val ready = cleanPin != null || trusted
    Column(modifier.fillMaxWidth()) {
        if (!compact) {
            Text(
                "输入电视上显示的 6 位配对码",
                color = MobileColors.Ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = pin,
            onValueChange = { onPinChange(it.filter { c -> c.isDigit() }.take(6)) },
            modifier = Modifier.fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(
                textAlign = TextAlign.Center,
                fontSize = 22.sp,
                letterSpacing = 8.sp,
                fontWeight = FontWeight.Bold,
                color = MobileColors.Ink,
            ),
            placeholder = {
                Text(
                    "6 位配对码",
                    color = MobileColors.Subtle,
                    fontSize = 13.sp,
                    letterSpacing = 0.sp,
                    textAlign = TextAlign.Center,
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(14.dp),
            colors = lanTextFieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        LanConnectButton(
            label = connectLabel,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            filled = ready,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (trusted) "这台电视已配对过：配对码留空可直接连接"
            else "配对码在电视「互联」页「手机互动」，60 秒自动换新",
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
    }
}

/** 连接前的能力说明：不是按钮，只告诉用户连上后能做什么，避免点了没反应。 */
@Composable
private fun LanCapabilityCard() {
    LanSectionCard {
        Text("连上后可以", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        CapabilityRow(Icons.Rounded.CastConnected, "甩屏接力", "把手机上正在看的剧一键推到电视")
        CapabilityRow(Icons.Rounded.PlayArrow, "副屏播控", "手机选剧集、拖进度、当前集切上下一集")
        CapabilityRow(Icons.Rounded.Group, "一起看与同步", "进度同步、收藏与观看记录互通、互发弹幕")
    }
}

@Composable
private fun CapabilityRow(icon: ImageVector, title: String, detail: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MobileColors.CanvasDeep),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MobileColors.Muted, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = MobileColors.Muted, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
    }
}

/** 已连接后的 4 个快捷动作：全部真实可执行，连上即用。 */
@Composable
private fun LanConnectedActions(
    watchParty: Boolean,
    partyPendingApproval: Boolean,
    onHandoff: () -> Unit,
    onWatchParty: () -> Unit,
    onSync: () -> Unit,
    onPickFile: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile(Icons.Rounded.Cast, "甩屏接力", onClick = onHandoff, modifier = Modifier.weight(1f))
        ActionTile(
            Icons.Rounded.Group,
            when {
                partyPendingApproval -> "取消邀请"
                watchParty -> "退出一起看"
                else -> "一起看"
            },
            onClick = onWatchParty,
            active = watchParty || partyPendingApproval,
            modifier = Modifier.weight(1f),
        )
        ActionTile(Icons.Rounded.CloudSync, "同步资料", onClick = onSync, modifier = Modifier.weight(1f))
        ActionTile(Icons.Rounded.FolderOpen, "传文件", onClick = onPickFile, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) MobileColors.SoftAccent else MobileColors.Card)
            .border(0.6.dp, if (active) MobileColors.AccentBorder else MobileColors.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MobileColors.SoftAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            color = MobileColors.Ink,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 已连接后切换其他电视：默认收起，展开后是设备列表 + 手动 IP。 */
@Composable
private fun LanSwitchTvCard(
    connected: LanProtocol.Device,
    devices: List<LanProtocol.Device>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onConnect: (LanProtocol.Device) -> Unit,
    pinInput: String,
    onPinChange: (String) -> Unit,
    ipInput: String,
    onIpChange: (String) -> Unit,
    onManualConnect: () -> Unit,
    feedback: String,
) {
    LanSectionCard {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "收起其他电视" else "连接其他电视",
                color = MobileColors.Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MobileColors.Muted,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 90f else 0f),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            val others = devices.filter { it.id != connected.id }
            if (others.isEmpty()) {
                Text(
                    "还没有发现其他电视；可扫描或在下方输入电视 IP。",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                )
            } else {
                others.forEach { device ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Tv, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.name, color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("${device.address}:${device.tcpPort}", color = MobileColors.Muted, fontSize = 11.sp)
                        }
                        LanConnectButton("连接", compact = true, onClick = { onConnect(device) })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = onPinChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("配对码（首次连接）", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    colors = lanTextFieldColors(),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ipInput,
                    onValueChange = onIpChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
                    placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    shape = RoundedCornerShape(14.dp),
                    colors = lanTextFieldColors(),
                )
                Spacer(Modifier.width(8.dp))
                LanConnectButton("直连", onClick = onManualConnect)
            }
            if (feedback.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(feedback, color = MobileColors.Accent, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun LanConnectedPanel(
    vm: AppViewModel,
    state: LanState,
    danmakuInput: String,
    onDanmakuChange: (String) -> Unit,
) {
    val pb = state.remotePlayback
    LanSectionCard {
        Text("手机副屏 · 播控", color = MobileColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(6.dp))
        if (pb != null && pb.seriesId.isNotBlank()) {
            Text("《${pb.title}》", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "${pb.episodeLabel} / 共 ${pb.episodeCount} 集",
                color = MobileColors.Muted,
                fontSize = 12.sp,
            )
            if (pb.durationMs > 0L) {
                Spacer(Modifier.height(10.dp))
                // 方案 C：悬浮玻璃胶囊（时间 + 进度合一行，细描边内高光 + 双环游标），
                // 进度按电视心跳锚点逐帧线性外推，拖动跟手 seek 到电视对应秒数。
                LanGlassProgressCapsule(
                    positionMs = pb.positionMs,
                    durationMs = pb.durationMs,
                    playing = pb.playing,
                    onSeek = { target -> vm.lan.sendCommand(LanProtocol.Action.SEEK, positionMs = target) },
                )
            }
            // 音量调节：拖动即把电视端媒体音量调到对应百分比（0..100）。
            Spacer(Modifier.height(10.dp))
            LanVolumeRow(volume = pb.volume) { percent ->
                vm.lan.sendCommand(LanProtocol.Action.VOLUME, volume = percent)
            }
            // 一起看由电视端唯一控制剧/集：手机副屏隐藏选集/上下集入口，只保留播控与弹幕。
            if (state.watchParty) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "一起看由电视控制选集，可在电视上切集/切季",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                )
            }
            // 选集改为单独按钮：点开弹面板后再按区间选集，避免几百集把播控页拉得过长。
            if (pb.episodes.isNotEmpty() && !state.watchParty) {
                Spacer(Modifier.height(10.dp))
                var episodeSheetOpen by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
                        .clickable { episodeSheetOpen = true }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, tint = MobileColors.Accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("选集", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "共 ${pb.episodes.size} 集 · 当前第 ${pb.episodeIndex + 1} 集",
                        color = MobileColors.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Muted, modifier = Modifier.size(18.dp))
                }
                if (episodeSheetOpen) {
                    LanEpisodeSheet(
                        vm = vm,
                        seriesId = pb.seriesId,
                        episodes = pb.episodes,
                        currentIndex = pb.episodeIndex,
                        onPick = { idx ->
                            vm.lan.sendCommand(LanProtocol.Action.EPISODE, episodeIndex = idx)
                            episodeSheetOpen = false
                        },
                        onSeason = { targetSeriesId, idx ->
                            vm.lan.sendCommand(
                                LanProtocol.Action.SERIES,
                                episodeIndex = idx,
                                seriesId = targetSeriesId,
                            )
                            episodeSheetOpen = false
                        },
                        onDismiss = { episodeSheetOpen = false },
                    )
                }
            }
        } else {
            Text("电视端尚未开始播放", color = MobileColors.Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!state.watchParty) {
                LanIconButton(Icons.Rounded.SkipPrevious, "上一集") {
                    vm.lan.sendCommand(LanProtocol.Action.PREV)
                }
            }
            LanIconButton(if (pb?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "播放/暂停") {
                vm.lan.sendCommand(if (pb?.playing == true) LanProtocol.Action.PAUSE else LanProtocol.Action.PLAY)
            }
            if (!state.watchParty) {
                LanIconButton(Icons.Rounded.SkipNext, "下一集") {
                    vm.lan.sendCommand(LanProtocol.Action.NEXT)
                }
            }
        }
        // 一行搞定：[弹幕内容] × [自定义倍数 1..999] [发送键]
        // ×N 作为热度值，是否升格焦点弹幕由接收端全局焦点弹幕设置判定。不进设置页。
        Spacer(Modifier.height(10.dp))
        var repeatText by remember { mutableStateOf("1") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = danmakuInput,
                onValueChange = { onDanmakuChange(it.take(80)) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("发条弹幕到电视", fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = lanTextFieldColors(),
            )
            Spacer(Modifier.width(6.dp))
            Text("×", color = MobileColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(
                value = repeatText,
                onValueChange = { v ->
                    repeatText = v.filter { it.isDigit() }.take(3).ifEmpty { "1" }
                },
                modifier = Modifier.width(58.dp),
                placeholder = { Text("1", fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, textAlign = TextAlign.Center),
                shape = RoundedCornerShape(12.dp),
                colors = lanTextFieldColors(),
            )
            Spacer(Modifier.width(8.dp))
            LanIconButton(Icons.AutoMirrored.Rounded.Send, "发送弹幕") {
                val repeat = repeatText.toIntOrNull()?.let { LanModels.danmakuRepeat(it) } ?: 1
                vm.lan.sendDanmaku(
                    text = danmakuInput,
                    position = LanPrefs.danmakuPosition,
                    repeat = repeat,
                )
                onDanmakuChange("")
            }
        }
    }
}

/**
 * 方案 C · 悬浮玻璃胶囊进度条：
 * 时间与进度包进同一枚磨砂玻璃胶囊，1dp 细描边 + 顶部内高光 + 双环游标；
 * 进度以电视心跳（1.5s）为锚点逐帧线性外推，单调不回撤，缓冲/暂停立即冻结，
 * 不出现「前冲又回撤」；拖动时游标放大、时间高亮并节流下发 SEEK 到电视对应秒数。
 */
@Composable
private fun LanGlassProgressCapsule(
    positionMs: Long,
    durationMs: Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
) {
    val latest = rememberUpdatedState(Triple(positionMs, durationMs, playing))
    val shownMs = remember { mutableLongStateOf(positionMs) }
    var dragging by remember { mutableStateOf(false) }
    var dragRatio by remember { mutableFloatStateOf(0f) }
    val draggingNow = rememberUpdatedState(dragging)
    // 松手后先钉在用户拖到的位置，等电视心跳把新 pos 追上来再交还外推，
    // 避免「松手→弹回旧位置→下一拍心跳再猛跳到目标」的回跳。
    var settleTargetMs by remember { mutableLongStateOf(-1L) }
    var settleUntil by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var displayMs = -1L
        var lastDur = 0L
        var lastFrameNanos = System.nanoTime()
        while (true) {
            val now = System.nanoTime()
            val dt = ((now - lastFrameNanos) / 1_000_000L).coerceIn(0L, 100L)
            lastFrameNanos = now
            val (pos, dur, isPlaying) = latest.value
            if (dur <= 0L) {
                displayMs = -1L
                lastDur = 0L
                shownMs.value = 0L
            } else if (settleTargetMs >= 0L) {
                // 心跳已追到目标附近或接管超时，交还正常线性外推
                if (kotlin.math.abs(pos - settleTargetMs) < 2_000L ||
                    System.currentTimeMillis() > settleUntil
                ) {
                    settleTargetMs = -1L
                    displayMs = pos
                    lastDur = dur
                } else {
                    displayMs = settleTargetMs
                    shownMs.value = displayMs.coerceIn(0L, dur)
                    withFrameNanos { }
                    continue
                }
            }
            if (dur > 0L) {
                // 首次、切集（时长变化）或大幅跳变（seek / 跨端同步）才重新锚定真实位置
                if (lastDur != dur || displayMs < 0L || kotlin.math.abs(pos - displayMs) > 3_000L) {
                    displayMs = pos
                    lastDur = dur
                }
                // 心跳 1.5s 一拍，显示最多领先真实位置 1.6s；电视缓冲停住时自动冻结不空跑
                val ceiling = (pos + 1_600L).coerceAtMost(dur)
                displayMs = if (isPlaying && !draggingNow.value) (displayMs + dt).coerceAtMost(ceiling)
                else displayMs.coerceAtMost(ceiling)
                shownMs.value = displayMs.coerceIn(0L, dur)
            }
            withFrameNanos { }
        }
    }

    val ratio = if (dragging) dragRatio.coerceIn(0f, 1f)
    else if (durationMs > 0L) (shownMs.value.toFloat() / durationMs).coerceIn(0f, 1f)
    else 0f
    val displayTime = if (dragging) (ratio * durationMs).toLong() else shownMs.value
    val gold = MobileColors.Gold
    val accentBright = MobileColors.AccentBright
    val ink = MobileColors.Ink
    val muted = MobileColors.Muted
    val card = MobileColors.Card
    val line = MobileColors.Line

    Box(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(card.copy(alpha = 0.86f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(25.dp))
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 内高光：胶囊顶部一条极细柔光，玻璃质感
        Box(
            Modifier
                .fillMaxWidth(0.86f)
                .height(1.dp)
                .clip(RoundedCornerShape(1.dp))
                .align(Alignment.TopCenter)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
                    ),
                ),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatLanTime(displayTime),
                color = if (dragging) ink else ink.copy(alpha = 0.92f),
                fontSize = if (dragging) 12.sp else 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(" / ${formatLanTime(durationMs)}", color = muted, fontSize = 11.sp)
            Spacer(Modifier.width(12.dp))
            // 命中区与 Canvas 完全同宽同坐标：pointerInput 挂在进度条 Box 上，
            // 不再把外层胶囊的 16dp 左右 padding 算进去，拖动定位与游标视觉零偏移。
            Box(
                Modifier
                    .weight(1f)
                    .height(28.dp)
                    .pointerInput(durationMs) {
                        // 位置(target) 与发送时刻(now) 必须分开记录：曾混用一个变量，
                        // 导致 epoch 毫秒与视频毫秒相减恒大于阈值，节流失效、拖拽刷屏 SEEK。
                        var lastSentTarget = -1L
                        var lastSentAt = 0L
                        fun seekAt(x: Float, width: Int) {
                            val r = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            dragRatio = r
                            val target = (r * durationMs).toLong()
                            val now = System.currentTimeMillis()
                            if (kotlin.math.abs(target - lastSentTarget) > 800L && now - lastSentAt > 120L) {
                                lastSentTarget = target
                                lastSentAt = now
                                onSeek(target)
                            }
                        }
                        fun settle() {
                            dragging = false
                            // 松手钉住目标：先顶住不弹回，等心跳把新 pos 追上来再无缝交还外推。
                            val target = (dragRatio * durationMs).toLong()
                            if (target >= 0L) {
                                shownMs.value = target.coerceIn(0L, durationMs)
                                settleTargetMs = target
                                settleUntil = System.currentTimeMillis() + 4_000L
                                // 最后落点若与上次节流发送不同，补发一次，确保与电视最终对齐。
                                if (kotlin.math.abs(target - lastSentTarget) > 200L) onSeek(target)
                            }
                            lastSentTarget = -1L
                            lastSentAt = 0L
                        }
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragging = true
                                settleTargetMs = -1L
                                lastSentTarget = -1L
                                lastSentAt = 0L
                                seekAt(it.x, size.width)
                            },
                            onDragEnd = { settle() },
                            onDragCancel = { settle() },
                        ) { change, _ -> seekAt(change.position.x, size.width) }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cy = size.height / 2f
                    val barH = 4.dp.toPx()
                    drawRoundRect(
                        color = line.copy(alpha = 0.9f),
                        topLeft = Offset(0f, cy - barH / 2f),
                        size = Size(size.width, barH),
                        cornerRadius = CornerRadius(barH / 2f),
                    )
                    val filled = (size.width * ratio).coerceIn(0f, size.width)
                    if (filled > 0f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(gold, accentBright)),
                            topLeft = Offset(0f, cy - barH / 2f),
                            size = Size(filled, barH),
                            cornerRadius = CornerRadius(barH / 2f),
                        )
                    }
                    val cx = filled.coerceIn(0f, size.width)
                    val outerR = if (dragging) 8.5.dp.toPx() else 6.5.dp.toPx()
                    val innerR = if (dragging) 4.5.dp.toPx() else 3.dp.toPx()
                    // 双环游标：外环半透柔光 + 内环实心
                    drawCircle(color = Color.White.copy(alpha = 0.28f), radius = outerR, center = Offset(cx, cy))
                    drawCircle(color = Color.White, radius = innerR, center = Offset(cx, cy))
                }
            }
        }
    }
}

/** 音量滑块：电视端上报当前百分比，拖动时节流下发 VOLUME 指令（对齐 TV 端系统媒体音量）。 */
@Composable
private fun LanVolumeRow(
    volume: Int,
    onVolume: (Int) -> Unit,
) {
    // 电视上报值作为初始/外部同步值；本地刚操作过的 1.5s 内以本地为准，避免上报把滑块拉回。
    var local by remember { mutableIntStateOf(if (volume in 0..100) volume else 50) }
    var lastInteractAt by remember { mutableStateOf(0L) }
    LaunchedEffect(volume) {
        if (volume in 0..100 && System.currentTimeMillis() - lastInteractAt > 1_500L) local = volume
    }
    val ratio = local / 100f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (local == 0) Icons.AutoMirrored.Rounded.VolumeDown else Icons.AutoMirrored.Rounded.VolumeUp,
            null,
            tint = MobileColors.Muted,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.Line)
                .pointerInput(Unit) {
                    var lastSent = -1
                    var lastAt = 0L
                    fun applyAt(x: Float, width: Int) {
                        val target = ((x / width.coerceAtLeast(1)).coerceIn(0f, 1f) * 100).toInt()
                        val now = System.currentTimeMillis()
                        local = target
                        lastInteractAt = now
                        if (target != lastSent && now - lastAt > 120L) {
                            lastSent = target
                            lastAt = now
                            onVolume(target)
                        }
                    }
                    detectTapGestures(
                        onPress = { applyAt(it.x, size.width) },
                        onTap = { applyAt(it.x, size.width) },
                    )
                    detectHorizontalDragGestures(
                        onDragStart = { lastSent = -1; lastAt = 0L; applyAt(it.x, size.width) },
                        onDragEnd = { onVolume(local) },
                    ) { change, _ -> applyAt(change.position.x, size.width) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth(ratio)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MobileColors.Accent),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text("$local", color = MobileColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * 手机副屏选集弹窗：布局参考 TV 端播放页选集抽屉——
 * 顶部多季时先给选季签（点季签只换面板列表、点集才让电视真正切季），
 * 再是「共 N 集 · 当前第 X 集」与区间条 ◀ [起–止] ▶ 左右切段，
 * 下方 6 列网格只显示当前段，避免几百集一次铺满。
 */
@Composable
private fun LanEpisodeSheet(
    vm: AppViewModel,
    seriesId: String,
    episodes: List<String>,
    currentIndex: Int,
    onPick: (Int) -> Unit,
    onSeason: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var seasons by remember(seriesId) { mutableStateOf(emptyList<com.hongguotv.core.SeasonEntry>()) }
    var previewSeason by remember(seriesId) { mutableStateOf<com.hongguotv.core.SeasonEntry?>(null) }
    var previewEpisodes by remember(seriesId) { mutableStateOf(emptyList<String>()) }
    var previewLoading by remember(seriesId) { mutableStateOf(false) }
    val detailScope = rememberCoroutineScope()
    var previewToken by remember(seriesId) { mutableIntStateOf(0) }
    LaunchedEffect(seriesId) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { vm.repository.seasons(seriesId) }.getOrDefault(emptyList())
        }
        seasons = loaded
    }
    val shownEpisodes = if (previewSeason != null) previewEpisodes else episodes
    val columns = 6
    val segmentSize = columns * 5 // 每段 30 集，一屏内可 comfortable 浏览
    val segmentCount = (shownEpisodes.size + segmentSize - 1) / segmentSize
    var segment by remember { mutableIntStateOf(0) }
    LaunchedEffect(previewSeason, shownEpisodes.size) {
        segment = if (previewSeason == null) {
            (currentIndex.coerceAtLeast(0) / segmentSize).coerceIn(0, (segmentCount - 1).coerceAtLeast(0))
        } else 0
    }
    val start = segment * segmentSize
    val end = minOf(start + segmentSize, shownEpisodes.size)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 580.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MobileColors.Card)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("选集", color = MobileColors.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "共 ${shownEpisodes.size} 集 · 当前第 ${currentIndex + 1} 集 · 第 ${segment + 1}/$segmentCount 段",
                        color = MobileColors.Muted,
                        fontSize = 12.sp,
                    )
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MobileColors.CanvasDeep)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, null, tint = MobileColors.Muted, modifier = Modifier.size(18.dp))
                }
            }
            // 选季签：多季才显示。当前季高亮；点其它可播季只换面板列表，点集才切季播放。
            if (seasons.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    seasons.forEach { entry ->
                        val isPlayingSeason = entry.series.id == seriesId
                        val isPreview = previewSeason?.series?.id == entry.series.id
                        val active = if (previewSeason != null) isPreview else isPlayingSeason
                        val playable = !entry.upcoming
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        active -> MobileColors.Accent
                                        playable -> MobileColors.CanvasDeep
                                        else -> Color.Transparent
                                    },
                                )
                                .border(
                                    1.dp,
                                    if (active) MobileColors.Accent else MobileColors.Line,
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable(enabled = playable) {
                                    val token = ++previewToken
                                    if (isPlayingSeason) {
                                        previewSeason = null
                                        previewEpisodes = emptyList()
                                        previewLoading = false
                                    } else {
                                        previewSeason = entry
                                        previewLoading = true
                                        detailScope.launch {
                                            val detail = withContext(Dispatchers.IO) {
                                                runCatching { vm.repository.detail(entry.series.id) }.getOrNull()
                                            }
                                            // 迟到结果丢弃：用户可能已点别的季或关掉面板。
                                            if (previewToken == token) {
                                                previewLoading = false
                                                if (!detail?.episodes.isNullOrEmpty()) previewEpisodes = detail.episodes
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                if (entry.upcoming) "${entry.label} · 待上线" else entry.label,
                                color = when {
                                    active -> Color.White
                                    playable -> MobileColors.Ink
                                    else -> MobileColors.Subtle
                                },
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                if (previewSeason != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (previewLoading) "正在加载 ${previewSeason?.label}…" else "预览 ${previewSeason?.label} · 点下方集数即让电视切季播放",
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            // 区间条：◀ [起–止] ▶，左右切段，与 TV 端选集抽屉同款交互。
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.CanvasDeep)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (segment > 0) MobileColors.SoftAccent else Color.Transparent)
                        .clickable(enabled = segment > 0) { segment-- },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("◀", color = if (segment > 0) MobileColors.Accent else MobileColors.Subtle, fontSize = 13.sp)
                }
                Spacer(Modifier.weight(1f))
                Text("$start–$end", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (segment < segmentCount - 1) MobileColors.SoftAccent else Color.Transparent)
                        .clickable(enabled = segment < segmentCount - 1) { segment++ },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("▶", color = if (segment < segmentCount - 1) MobileColors.Accent else MobileColors.Subtle, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (start until end).step(columns).forEach { rowStart ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        (rowStart until minOf(rowStart + columns, end)).forEach { idx ->
                            val current = previewSeason == null && idx == currentIndex
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (current) MobileColors.Accent else MobileColors.CanvasDeep)
                                    .border(1.dp, if (current) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(10.dp))
                                    .clickable {
                                        val p = previewSeason
                                        if (p != null && p.series.id != seriesId) onSeason(p.series.id, idx)
                                        else onPick(idx)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${idx + 1}",
                                    color = if (current) Color.White else MobileColors.Ink,
                                    fontSize = 13.sp,
                                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                        repeat(columns - minOf(columns, end - rowStart)) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun LanSectionCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        content()
    }
}

@Composable
private fun LanPrimaryButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        // 实心 Accent 上必须用白字，否则浅色主题 AccentText 与背景几乎同色、看不清。
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LanOutlineButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MobileColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LanSmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

/** 高对比实心连接按钮：白字 + 图标，浅色/深色主题均清晰可见；未就绪时降为灰底但仍可点出提示。 */
@Composable
private fun LanConnectButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    filled: Boolean = true,
) {
    val fg = if (filled) Color.White else MobileColors.Muted
    Row(
        modifier
            .heightIn(min = if (compact) 40.dp else 50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (filled) MobileColors.Accent else MobileColors.CanvasDeep)
            .border(
                1.dp,
                if (filled) MobileColors.Accent else MobileColors.Line,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Cast, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LanIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MobileColors.SoftAccent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = MobileColors.Accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun lanTextFieldColors() = TextFieldDefaults.colors(
    focusedTextColor = MobileColors.Ink,
    unfocusedTextColor = MobileColors.Ink,
    focusedContainerColor = MobileColors.CanvasDeep,
    unfocusedContainerColor = MobileColors.CanvasDeep,
    focusedIndicatorColor = MobileColors.Accent,
    unfocusedIndicatorColor = Color.Transparent,
    focusedLabelColor = MobileColors.Accent,
    unfocusedLabelColor = MobileColors.Muted,
    cursorColor = MobileColors.Accent,
)

private fun formatLanTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val m = total / 60L
    val s = total % 60L
    return "%02d:%02d".format(m, s)
}
