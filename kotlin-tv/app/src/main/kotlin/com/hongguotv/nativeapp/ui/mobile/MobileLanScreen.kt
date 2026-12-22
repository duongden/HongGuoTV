// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LanState
import java.io.File

/**
 * 手机端「连接电视」：局域网发现 → 配对 → 甩屏接力 / 手机副屏播控 / 一起看 / 跨端弹幕 / 资料同步 / 离线互传。
 * 全程仅走局域网，不经过云端账号；无可用 Wi-Fi 或电视未打开时给出明确指引。
 */
@Composable
fun MobileLanScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
) {
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var ipInput by remember { mutableStateOf("") }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var localHint by remember { mutableStateOf("") }
    var danmakuInput by remember { mutableStateOf("") }
    val lanDevices = lanState.devices.filter { it.role == LanProtocol.Role.TV }
    val cleanPin = pinInput.filter { it.isDigit() }.take(6).takeIf { it.length == 6 }

    fun tryConnectManual() {
        val ip = ipInput.trim()
        if (ip.isEmpty()) {
            localHint = "请输入电视的局域网 IP，如 192.168.1.8"
            return
        }
        if (!vm.lan.connectManual(ip, cleanPin)) {
            localHint = "IP 格式不对，请输入局域网地址，如 192.168.1.8 或 192.168.1.8:9899"
            return
        }
        localHint = ""
    }

    fun tryConnectWithPin() {
        if (cleanPin == null) {
            localHint = "请输入电视上显示的 6 位配对码"
            return
        }
        if (ipInput.isNotBlank()) {
            tryConnectManual()
            return
        }
        val target = lanDevices.firstOrNull { it.id == selectedDeviceId }
            ?: lanDevices.takeIf { it.size == 1 }?.firstOrNull()
        if (target == null) {
            localHint = "请先点选一台电视，或在上方输入电视 IP"
            return
        }
        localHint = ""
        vm.lan.connect(target, pin = cleanPin)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(title = "连接电视", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 状态卡
            LanSectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (lanState.connected != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = if (lanState.connected != null) MobileColors.Gold else MobileColors.Accent,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            lanState.connected?.name ?: "未连接电视",
                            color = MobileColors.Ink,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            lanState.message,
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                }
                if (!lanState.available) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "请把手机与电视连到同一个 Wi-Fi，并在电视上打开「投播 / 局域网互动」。",
                        color = MobileColors.Muted,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                    )
                }
            }

            // 回家续播：电视正在播放，一键接过来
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

            // 已连接：副屏播控 + 互动
            if (lanState.connected != null) {
                LanConnectedPanel(vm, lanState, danmakuInput, { danmakuInput = it })
            }

            // 发现到的电视
            LanSectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("附近的电视", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    LanSmallAction(Icons.Rounded.Refresh, "重新扫描") { vm.lan.restart() }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "同一 Wi-Fi 下自动发现；电视需打开 App 并保持在前台。本机地址：${lanState.selfAddress.ifBlank { "获取中…" }}",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (lanDevices.isEmpty()) {
                    Text(
                        "还没有发现电视… 请确认两端连的是同一个 Wi-Fi，电视已打开 App 且未关掉本地网络；也可在下方直接输入电视 IP 连接。",
                        color = MobileColors.Muted,
                        fontSize = 12.5.sp,
                    )
                } else {
                    lanDevices.forEach { device ->
                        val isCurrent = lanState.connected?.id == device.id
                        val isSelected = selectedDeviceId == device.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isCurrent || isSelected) MobileColors.SoftAccent else MobileColors.CanvasDeep)
                                .border(1.dp, if (isCurrent || isSelected) MobileColors.AccentBorder else MobileColors.Line, RoundedCornerShape(14.dp))
                                .clickable(enabled = !isCurrent) {
                                    selectedDeviceId = device.id
                                    localHint = ""
                                    vm.lan.connect(device, pin = cleanPin)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (isCurrent || isSelected) MobileColors.Accent else MobileColors.Ink,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(device.name, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (isCurrent) "已连接" else "${device.address}:${device.tcpPort}",
                                    color = MobileColors.Muted,
                                    fontSize = 11.5.sp,
                                )
                            }
                            if (!isCurrent) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MobileColors.Muted)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("手动连接", color = MobileColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = ipInput,
                        onValueChange = { ipInput = it.take(64) },
                        modifier = Modifier.weight(1f),
                        label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
                        placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
                        singleLine = true,
                        // 用 Ascii 键盘：IP 需要小数点（以及可选的 :端口），Number 键盘常没有点号。
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        shape = RoundedCornerShape(14.dp),
                        colors = lanTextFieldColors(),
                    )
                    Spacer(Modifier.width(8.dp))
                    LanConnectButton("直连") { tryConnectManual() }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter { c -> c.isDigit() }.take(6) },
                        modifier = Modifier.weight(1f),
                        label = { Text("电视上的 6 位配对码", fontSize = 12.sp) },
                        placeholder = { Text("首次连接需要", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        colors = lanTextFieldColors(),
                    )
                    Spacer(Modifier.width(8.dp))
                    LanConnectButton("连接") { tryConnectWithPin() }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "首次连接请在电视上查看 6 位配对码，填好后点「连接」；已配对过的电视可免码直连，下次自动记住。",
                    color = MobileColors.Subtle,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
                if (localHint.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(localHint, color = MobileColors.Gold, fontSize = 12.sp)
                }
                if (lanState.pairMessage.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(lanState.pairMessage, color = MobileColors.Accent, fontSize = 12.sp)
                }
            }

            // 资料与文件
            LanSectionCard {
                Text("资料与文件", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LanSmallAction(Icons.Rounded.CloudSync, "双向同步资料") { vm.lan.syncNow() }
                    LanSmallAction(Icons.Rounded.FolderOpen, "传文件到电视") { onPickFile() }
                }
                if (lanState.syncStatus.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(lanState.syncStatus, color = MobileColors.Muted, fontSize = 12.sp)
                }
                if (lanState.transferStatus.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(lanState.transferStatus, color = MobileColors.Gold, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "同步收藏、观看历史与观看时长；传文件可把手机缓存的剧或备份直接送到电视。仅在本局域网内传输。",
                    color = MobileColors.Subtle,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(24.dp))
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
        Text("手机副屏 · 一起看", color = MobileColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(6.dp))
        if (pb != null && pb.seriesId.isNotBlank()) {
            Text("《${pb.title}》", color = MobileColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "${pb.episodeLabel} / 共 ${pb.episodeCount} 集 · ${formatLanTime(pb.positionMs)} / ${formatLanTime(pb.durationMs)}",
                color = MobileColors.Muted,
                fontSize = 12.sp,
            )
            if (pb.durationMs > 0L) {
                Spacer(Modifier.height(8.dp))
                // 可拖拽进度：指尖按住即定位到电视对应秒数（对齐手机端「跟手」体验）。
                val shownRatio = (pb.positionMs.toFloat() / pb.durationMs.toFloat()).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Line)
                        .pointerInput(pb.durationMs) {
                            // 位置(target) 与发送时刻(now) 必须分开记录：曾混用一个变量，
                            // 导致 epoch 毫秒与视频毫秒相减恒大于阈值，节流失效、拖拽刷屏 SEEK。
                            var lastSentTarget = -1L
                            var lastSentAt = 0L
                            fun seekAt(x: Float, width: Int) {
                                val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val target = (ratio * pb.durationMs).toLong()
                                val now = System.currentTimeMillis()
                                if (kotlin.math.abs(target - lastSentTarget) > 800L && now - lastSentAt > 120L) {
                                    lastSentTarget = target
                                    lastSentAt = now
                                    vm.lan.sendCommand(LanProtocol.Action.SEEK, positionMs = target)
                                }
                            }
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    lastSentTarget = -1L
                                    lastSentAt = 0L
                                    seekAt(it.x, size.width)
                                },
                                onDragEnd = {
                                    lastSentTarget = -1L
                                    lastSentAt = 0L
                                },
                            ) { change, _ -> seekAt(change.position.x, size.width) }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(shownRatio)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MobileColors.Accent),
                    )
                }
                Text(
                    "${formatLanTime((shownRatio * pb.durationMs).toLong())} / ${formatLanTime(pb.durationMs)}",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                )
            }
            // 选集网格：点哪一集电视就切哪一集。
            if (pb.episodes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("选集 · 共 ${pb.episodes.size} 集", color = MobileColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val columns = 6
                pb.episodes.mapIndexed { index, ep -> index to ep }.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { (idx, _) ->
                            val current = idx == pb.episodeIndex
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (current) MobileColors.Accent else MobileColors.CanvasDeep)
                                    .border(1.dp, if (current) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(9.dp))
                                    .clickable { vm.lan.sendCommand(LanProtocol.Action.EPISODE, episodeIndex = idx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${idx + 1}",
                                    color = if (current) MobileColors.AccentText else MobileColors.Ink,
                                    fontSize = 12.sp,
                                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(8.dp))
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
            LanIconButton(Icons.Rounded.SkipPrevious, "上一集") {
                vm.lan.sendCommand(LanProtocol.Action.PREV)
            }
            LanIconButton(if (pb?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "播放/暂停") {
                vm.lan.sendCommand(if (pb?.playing == true) LanProtocol.Action.PAUSE else LanProtocol.Action.PLAY)
            }
            LanIconButton(Icons.Rounded.SkipNext, "下一集") {
                vm.lan.sendCommand(LanProtocol.Action.NEXT)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LanPrimaryButton("把本剧甩给电视", Icons.Rounded.Cast, { vm.lan.handoff() }, Modifier.weight(1f))
            LanOutlineButton(
                if (state.watchParty) "退出一起看" else "一起看",
                { vm.lan.toggleWatchParty() },
                Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        // 选集抽屉入口：用左右集微调 + 跨端弹幕
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButtonSmall(Icons.Rounded.SkipPrevious, "上一集") { vm.lan.sendCommand(LanProtocol.Action.PREV) }
            Text("选集", color = MobileColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButtonSmall(Icons.Rounded.SkipNext, "下一集") { vm.lan.sendCommand(LanProtocol.Action.NEXT) }
        }
        Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.width(8.dp))
            LanIconButton(Icons.AutoMirrored.Rounded.Send, "发送弹幕") {
                vm.lan.sendDanmaku(danmakuInput)
                onDanmakuChange("")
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
        Icon(icon, contentDescription = null, tint = MobileColors.AccentText, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = MobileColors.AccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LanOutlineButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MobileColors.AccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MobileColors.Accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LanConnectButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MobileColors.AccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
private fun IconButtonSmall(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MobileColors.CanvasDeep)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = MobileColors.Muted, modifier = Modifier.size(17.dp))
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
