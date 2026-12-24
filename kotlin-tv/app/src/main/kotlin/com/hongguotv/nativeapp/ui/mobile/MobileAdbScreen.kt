// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ArrowDropUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.nativeapp.AdbLink
import kotlinx.coroutines.launch

/**
 * 手机端「连接任意安卓电视」：正式 ADB 直连通道。
 *
 * 未连接时填电视局域网 IP（默认 5555，Android 11+ 无线调试可选配对），
 * 连接后提供遥控与安装/启动能力；未装红果TV 时也能用，装好后回连接电视页配对解锁完整互动。
 */
@Composable
fun MobileAdbScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val status by AdbLink.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val remembered = remember(context) { AdbLink.lastTarget(context) }

    var host by remember { mutableStateOf(status.host.ifBlank { remembered.first }) }
    var port by remember {
        mutableStateOf(
            status.port.takeIf { it > 0 }?.toString()
                ?: remembered.second.takeIf { it > 0 }?.toString()
                ?: "5555",
        )
    }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var pairExpanded by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var scannedHosts by remember { mutableStateOf<List<String>>(emptyList()) }
    var scanMessage by remember { mutableStateOf("") }

    // 电视上完成本地安装后可一键刷新；确认弹窗避免误装覆盖。
    var installConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(status.host) {
        if (status.host.isNotBlank() && host.isBlank()) host = status.host
    }

    fun startScan() {
        if (scanning) return
        scanning = true
        scanMessage = ""
        scannedHosts = emptyList()
        scope.launch {
            val found = AdbLink.scanHosts(context)
            scannedHosts = found
            scanning = false
            when {
                found.size == 1 -> {
                    host = found.first()
                    port = "5555"
                    localError = ""
                }
                found.isEmpty() -> scanMessage =
                    "未发现开启无线调试的电视，请检查电视 ADB 开关与端口（Android 11+ 无线调试端口随机，可手动填写）" +
                        AdbLink.lastScanSummary.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(title = "连接任意安卓电视", onBack = onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            AdbHero(
                connected = status.connected,
                model = status.deviceModel,
                androidVersion = status.androidVersion,
                busy = status.busy,
                transferring = status.transferring,
                installing = status.installing,
            )
            Spacer(Modifier.height(14.dp))

            if (!status.connected) {
                AdbConnectCard(
                    host = host,
                    onHostChange = { host = it; localError = ""; scanMessage = "" },
                    port = port,
                    onPortChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                    pairExpanded = pairExpanded,
                    onPairToggle = { pairExpanded = !pairExpanded },
                    pairPort = pairPort,
                    onPairPortChange = { pairPort = it.filter { c -> c.isDigit() }.take(5) },
                    pairCode = pairCode,
                    onPairCodeChange = { pairCode = it.filter { c -> c.isDigit() }.take(6) },
                    busy = status.busy,
                    scanning = scanning,
                    scannedHosts = scannedHosts,
                    scanMessage = scanMessage,
                    onScan = { startScan() },
                    onPickHost = {
                        host = it
                        port = "5555"
                        localError = ""
                        AdbLink.rememberTarget(context, it, 5555)
                    },
                    onConnect = {
                        val p = port.toIntOrNull() ?: 5555
                        if (host.isBlank()) {
                            localError = "请输入电视的局域网 IP，如 192.168.1.3"
                            return@AdbConnectCard
                        }
                        localError = ""
                        AdbLink.rememberTarget(context, host, p)
                        scope.launch {
                            AdbLink.connect(
                                context = context,
                                host = host,
                                port = p,
                                pairPort = pairPort.toIntOrNull() ?: 0,
                                pairCode = pairCode,
                            )
                        }
                    },
                )
                Spacer(Modifier.height(12.dp))
                AdbGuideCard()
            } else {
                AdbRemoteCard(
                    enabled = !status.busy,
                    onKey = { code -> scope.launch { AdbLink.sendKey(code) } },
                )
                Spacer(Modifier.height(12.dp))
                AdbInstallCard(
                    status = status,
                    onInstall = { installConfirm = true },
                    onLaunch = { scope.launch { AdbLink.launchApp() } },
                    onRefresh = { scope.launch { AdbLink.refresh() } },
                    onDisconnect = { scope.launch { AdbLink.disconnect() } },
                )
                Spacer(Modifier.height(12.dp))
                AdbNextStepCard(installed = status.appInstalled)
            }

            val notice = localError.ifBlank { status.message }
            if (notice.isNotBlank() && !status.transferring && !status.installing) {
                Spacer(Modifier.height(12.dp))
                val isError = localError.isNotBlank() || listOf("失败", "拦截", "拒绝", "超时", "找不到", "中断", "未授权", "授权未")
                    .any { status.message.contains(it) }
                AdbNotice(text = notice, isError = isError)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (installConfirm) {
        AlertDialog(
            onDismissRequest = { installConfirm = false },
            title = { Text("推送并安装到电视", color = MobileColors.Ink, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "会把当前红果TV 安装包推送到电视 /sdcard/Download/红果TV/，再尝试通过 ADB 安装。部分电视（TCL/雷鸟等）会拦截 ADB 安装，届时可在电视上从该目录本地安装。",
                    color = MobileColors.Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    installConfirm = false
                    scope.launch {
                        AdbLink.installApp(context)
                    }
                }) { Text("开始", color = MobileColors.AccentText, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { installConfirm = false }) { Text("取消", color = MobileColors.Muted) }
            },
            containerColor = MobileColors.Card,
        )
    }
}

/** 顶部状态 Hero：连接态用呼吸点 + 柔光电视图标，未连接态给出清晰定位。 */
@Composable
private fun AdbHero(
    connected: Boolean,
    model: String,
    androidVersion: String,
    busy: Boolean,
    transferring: Boolean,
    installing: Boolean,
) {
    val pulse = rememberInfiniteTransition(label = "adbPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.4f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "adbDotAlpha",
    )
    val halo by pulse.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "adbHalo",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        MobileColors.SoftAccent,
                        MobileColors.Card,
                    ),
                ),
            )
            .border(1.dp, MobileColors.Line, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(52.dp)
                        .graphicsLayer { scaleX = if (connected) halo else 0.92f; scaleY = if (connected) halo else 0.92f }
                        .clip(CircleShape)
                        .background(MobileColors.Accent.copy(alpha = if (connected) 0.16f else 0.08f)),
                )
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Accent.copy(alpha = if (connected) 0.9f else 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Tv, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (busy) MobileColors.Gold
                                else if (connected) MobileColors.Accent.copy(alpha = dotAlpha)
                                else MobileColors.Muted,
                            ),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        when {
                            transferring -> "正在传输安装包"
                            installing -> "正在安装"
                            busy -> "正在连接"
                            connected -> "ADB 已连接"
                            else -> "任意安卓电视 · ADB"
                        },
                        color = if (connected) MobileColors.AccentText else MobileColors.Muted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (connected) model.ifBlank { "Android TV" } else "未安装红果TV 也能遥控与安装",
                    color = MobileColors.Ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        connected && androidVersion.isNotBlank() -> "Android $androidVersion · 遥控与安装已就绪"
                        connected -> "遥控与安装已就绪"
                        else -> "开启电视无线调试后直连 5555 端口"
                    },
                    color = MobileColors.Muted,
                    fontSize = 11.5.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdbConnectCard(
    host: String,
    onHostChange: (String) -> Unit,
    port: String,
    onPortChange: (String) -> Unit,
    pairExpanded: Boolean,
    onPairToggle: () -> Unit,
    pairPort: String,
    onPairPortChange: (String) -> Unit,
    pairCode: String,
    onPairCodeChange: (String) -> Unit,
    busy: Boolean,
    scanning: Boolean,
    scannedHosts: List<String>,
    scanMessage: String,
    onScan: () -> Unit,
    onPickHost: (String) -> Unit,
    onConnect: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
    ) {
        Text("电视连接信息", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("在电视「设置 → 开发者选项 → 无线调试」中查看 IP 与端口", color = MobileColors.Muted, fontSize = 11.5.sp)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = host,
                onValueChange = onHostChange,
                modifier = Modifier.weight(1f),
                label = { Text("电视 IP", fontSize = 12.sp) },
                placeholder = { Text("192.168.1.3", fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                shape = RoundedCornerShape(14.dp),
                colors = adbTextFieldColors(),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = port,
                onValueChange = onPortChange,
                modifier = Modifier.width(84.dp),
                label = { Text("端口", fontSize = 12.sp) },
                placeholder = { Text("5555", fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, textAlign = TextAlign.Center),
                shape = RoundedCornerShape(14.dp),
                colors = adbTextFieldColors(),
            )
        }
        Spacer(Modifier.height(10.dp))
        // 扫描入口：居中轻描边次按钮，与下方主按钮形成清晰层级，不抢主操作的视觉重心。
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.CanvasDeep)
                .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                .clickable(enabled = !scanning, onClick = onScan)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                    color = MobileColors.Accent,
                )
            } else {
                Icon(Icons.Rounded.Search, null, tint = MobileColors.InkSoft, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(7.dp))
            Text(
                if (scanning) "正在扫描局域网…" else "自动扫描 IP",
                color = MobileColors.InkSoft,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        AnimatedVisibility(
            visible = scannedHosts.isNotEmpty(),
            enter = expandVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
            exit = shrinkVertically(animationSpec = tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("局域网设备", color = MobileColors.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text("${scannedHosts.size} 台", color = MobileColors.Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    scannedHosts.forEach { ip ->
                        val picked = host == ip
                        Row(
                            Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (picked) MobileColors.Accent.copy(alpha = 0.16f) else MobileColors.Canvas)
                                .border(1.dp, if (picked) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(50))
                                .clickable { onPickHost(ip) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Tv,
                                null,
                                tint = if (picked) MobileColors.Accent else MobileColors.Muted,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                ip,
                                color = if (picked) MobileColors.AccentText else MobileColors.Ink,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        if (scanMessage.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(scanMessage, color = MobileColors.Muted, fontSize = 11.5.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onPairToggle)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (pairExpanded) "收起无线调试配对" else "Android 11+ 无线调试配对（可选）",
                color = MobileColors.AccentText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                null,
                tint = MobileColors.Accent,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = if (pairExpanded) 90f else 0f },
            )
        }
        AnimatedVisibility(
            visible = pairExpanded,
            enter = expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
            exit = shrinkVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeOut(tween(150)),
        ) {
            Column {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pairPort,
                        onValueChange = onPairPortChange,
                        modifier = Modifier.weight(1f),
                        label = { Text("配对端口", fontSize = 12.sp) },
                        placeholder = { Text("如 37412", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        colors = adbTextFieldColors(),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = pairCode,
                        onValueChange = onPairCodeChange,
                        modifier = Modifier.width(110.dp),
                        label = { Text("配对码", fontSize = 12.sp) },
                        placeholder = { Text("6 位", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        colors = adbTextFieldColors(),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        AdbActionButton(
            label = if (busy) "连接中…" else "连接电视",
            icon = Icons.Rounded.Tv,
            enabled = !busy,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 电视端开启 ADB 的简明路径，避免用户卡在「找不到开关」。 */
@Composable
private fun AdbGuideCard() {
    val steps = listOf(
        "电视「设置 → 关于」连续点版本号 7 次，开启开发者选项",
        "进入「开发者选项 → 无线调试 / ADB 调试」，打开并记下 IP 与端口",
        "手机与电视连同一 Wi-Fi，点上方连接即可遥控与推送安装包",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text("怎么开启电视 ADB", color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { i, step ->
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${i + 1}", color = MobileColors.AccentText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text(step, color = MobileColors.Muted, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
            }
            if (i < steps.lastIndex) Spacer(Modifier.height(7.dp))
        }
    }
}

/** 连接后遥控盘：紧凑十字方向键 + 居中 OK，下方两行等宽功能键（返回/主页、音量减/音量加）。 */
@Composable
private fun AdbRemoteCard(enabled: Boolean, onKey: (Int) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Tv, null, tint = MobileColors.Accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("电视遥控", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("无需安装红果TV", color = MobileColors.Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(16.dp))
        // 淡色十字底托把五个方向键连成一个整体，按键紧凑对称，不再松垮散开。
        Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .width(56.dp)
                    .height(180.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MobileColors.SoftAccent),
            )
            Box(
                Modifier
                    .width(180.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MobileColors.SoftAccent),
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.size(56.dp))
                    AdbKeyButton(Icons.Rounded.ArrowDropUp, "上", enabled, KeyEvent.KEYCODE_DPAD_UP, onKey, iconRotation = 0f)
                    Spacer(Modifier.size(56.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AdbKeyButton(Icons.Rounded.ArrowDropUp, "左", enabled, KeyEvent.KEYCODE_DPAD_LEFT, onKey, iconRotation = -90f)
                    AdbKeyButton(Icons.Rounded.Check, "确定", enabled, KeyEvent.KEYCODE_DPAD_CENTER, onKey, accent = true)
                    AdbKeyButton(Icons.Rounded.ArrowDropUp, "右", enabled, KeyEvent.KEYCODE_DPAD_RIGHT, onKey, iconRotation = 90f)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.size(56.dp))
                    AdbKeyButton(Icons.Rounded.ArrowDropUp, "下", enabled, KeyEvent.KEYCODE_DPAD_DOWN, onKey, iconRotation = 180f)
                    Spacer(Modifier.size(56.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdbKeyButton(Icons.Rounded.ArrowBackIosNew, "返回", enabled, KeyEvent.KEYCODE_BACK, onKey, modifier = Modifier.weight(1f), compact = true)
            AdbKeyButton(Icons.Rounded.Home, "主页", enabled, KeyEvent.KEYCODE_HOME, onKey, modifier = Modifier.weight(1f), compact = true)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdbKeyButton(Icons.AutoMirrored.Rounded.VolumeDown, "音量减", enabled, KeyEvent.KEYCODE_VOLUME_DOWN, onKey, modifier = Modifier.weight(1f), compact = true)
            AdbKeyButton(Icons.AutoMirrored.Rounded.VolumeUp, "音量加", enabled, KeyEvent.KEYCODE_VOLUME_UP, onKey, modifier = Modifier.weight(1f), compact = true)
        }
    }
}

@Composable
private fun AdbKeyButton(
    icon: ImageVector,
    desc: String,
    enabled: Boolean,
    keyCode: Int,
    onKey: (Int) -> Unit,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    iconRotation: Float = 0f,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.91f else 1f, tween(120, easing = FastOutSlowInEasing), label = "adbKeyPress")
    val shape = if (compact) RoundedCornerShape(14.dp) else CircleShape
    Box(
        modifier
            .then(if (compact) Modifier else Modifier.size(56.dp))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(if (accent) MobileColors.Accent else if (compact) MobileColors.CanvasDeep else MobileColors.Card)
            .border(1.dp, if (accent) MobileColors.Accent else MobileColors.Line, shape)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null) { onKey(keyCode) },
        contentAlignment = Alignment.Center,
    ) {
        if (compact) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(icon, desc, tint = MobileColors.InkSoft, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(desc, color = MobileColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        } else if (accent) {
            Text("OK", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        } else {
            Icon(
                icon, desc,
                tint = MobileColors.Ink,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer { rotationZ = iconRotation },
            )
        }
    }
}

/** 安装与启动：区分「已安装 / 可安装 / 厂商拦截本地安装」三种状态。 */
@Composable
private fun AdbInstallCard(
    status: AdbLink.Status,
    onInstall: () -> Unit,
    onLaunch: () -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = status.transferPercent.coerceAtLeast(0) / 100f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "adbTransferProgress",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Download, null, tint = MobileColors.Accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("安装与启动", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (status.appInstalled) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(MobileColors.SoftAccent)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text("已安装", color = MobileColors.AccentText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                status.appInstalled -> "电视已安装红果TV，可启动后回「连接电视」配对解锁视频流转与数据同步。"
                status.installBlocked -> "电视系统拦截了 ADB 安装，APK 已推送到电视本地目录，在电视上打开即可安装。"
                else -> "把当前安装包推送到电视 /sdcard/Download/红果TV/ 并尝试安装。"
            },
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
        if (status.transferring || status.installing) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                // 进度条走到 100% 即淡入「正在安装」，两个子阶段保持同高，切换不跳动。
                Crossfade(
                    targetState = status.installing,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "adbInstallPhase",
                ) { installing ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (installing) "正在安装" else "传输安装包",
                                color = MobileColors.Ink,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.weight(1f))
                            if (installing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = MobileColors.Accent,
                                )
                            } else if (status.transferPercent >= 0) {
                                Text(
                                    "${status.transferPercent}%",
                                    color = MobileColors.AccentText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(MobileColors.Line),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(if (installing) 1f else progress)
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(MobileColors.Accent),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (installing) {
                                "正在电视上安装，完成后可启动并配对，请稍候…"
                            } else if (status.totalBytes > 0L) {
                                buildString {
                                    append(formatAdbMb(status.transferredBytes))
                                    append(" / ").append(formatAdbMb(status.totalBytes))
                                    if (status.speedText.isNotBlank()) append(" · ").append(status.speedText)
                                }
                            } else {
                                "正在准备安装包…"
                            },
                            color = MobileColors.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
        if (status.installBlocked && status.apkPathOnTv.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.SoftAccent)
                    .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    "本地安装路径：${status.apkPathOnTv}\n在电视「文件管理 / 应用市场本地安装」中打开，装完点下方刷新。",
                    color = MobileColors.AccentText,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status.appInstalled) {
                AdbActionButton(
                    label = "启动红果TV", icon = Icons.Rounded.PlayArrow,
                    enabled = !status.busy, onClick = onLaunch, modifier = Modifier.weight(1f),
                )
            } else {
                AdbActionButton(
                    label = if (status.busy) "处理中…" else "推送并安装",
                    icon = Icons.Rounded.Download,
                    enabled = !status.busy, onClick = onInstall, modifier = Modifier.weight(1f),
                )
            }
            AdbSecondaryButton(
                label = "刷新状态", icon = Icons.Rounded.Refresh,
                enabled = !status.busy, onClick = onRefresh,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !status.busy, onClick = onDisconnect)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text("断开 ADB 连接", color = MobileColors.Muted, fontSize = 12.5.sp)
        }
    }
}

@Composable
private fun AdbNextStepCard(installed: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Text(
            if (installed) "下一步 · 配对解锁完整互动" else "ADB 能做什么",
            color = MobileColors.Ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            if (installed) {
                "回「连接电视」页输入电视「互联」里的 6 位配对码，即可使用视频流转、手机播控、数据同步与传送文件。"
            } else {
                "未装红果TV 时可通过 ADB 遥控电视、推送安装包；安装并配对后，解锁视频流转、播控、数据同步与文件传送。"
            },
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
    }
}

@Composable
private fun AdbNotice(text: String, isError: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isError) MobileColors.Card else MobileColors.SoftAccent)
            .border(1.dp, if (isError) MobileColors.Line else MobileColors.AccentBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(if (isError) MobileColors.Danger else MobileColors.Accent),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text,
            color = if (isError) MobileColors.Ink else MobileColors.AccentText,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AdbActionButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.97f else 1f, tween(130, easing = FastOutSlowInEasing), label = "adbBtnPress")
    Row(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) MobileColors.Accent else MobileColors.Line)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AdbSecondaryButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MobileColors.InkSoft, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = MobileColors.InkSoft, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun adbTextFieldColors() = androidx.compose.material3.TextFieldDefaults.colors(
    focusedTextColor = MobileColors.Ink,
    unfocusedTextColor = MobileColors.Ink,
    focusedContainerColor = MobileColors.CanvasDeep,
    unfocusedContainerColor = MobileColors.CanvasDeep,
    focusedIndicatorColor = MobileColors.Accent,
    // 未聚焦也保持可见描边，与项目其它输入框一致，用户一眼能看出这是可输入区域。
    unfocusedIndicatorColor = MobileColors.Muted.copy(alpha = 0.55f),
    focusedLabelColor = MobileColors.Accent,
    unfocusedLabelColor = MobileColors.Muted,
    cursorColor = MobileColors.Accent,
)

private fun formatAdbMb(bytes: Long): String =
    "%.1f MB".format(bytes / (1024.0 * 1024.0))
