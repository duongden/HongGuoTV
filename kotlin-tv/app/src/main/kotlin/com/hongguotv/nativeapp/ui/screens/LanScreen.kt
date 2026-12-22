// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.ui.components.RoundIconButton
import com.hongguotv.nativeapp.ui.components.ScreenTopBar
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui

/**
 * 电视端「局域网互动」：显示 6 位配对码 + 已连接手机 + 投播/同步/一起看状态。
 * 手机扫码或直接发现电视，输入配对码即可连上；全程只走局域网，不经云端。
 */
@Composable
fun LanScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val lan by vm.lan.state.collectAsStateWithLifecycle()
    val entryFocus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            title = "局域网互动",
            subtitle = "LAN LINK · 手机直连",
            onBack = onBack,
            actions = {
                RoundIconButton(
                    Icons.Rounded.Refresh,
                    onClick = { vm.lan.refreshPin() },
                    size = d(44),
                    iconSize = d(19),
                    contentDescription = "重新生成配对码",
                    focusRequester = entryFocus,
                )
            },
        )
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = ui.gutter),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.widthIn(max = d(1080)).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LanCopy(lan, Modifier.weight(1f).padding(end = d(40)), vm)
                LanPinTicket(lan, Modifier.width(d(360)))
            }
        }
        LanStepStrip(lan, Modifier.padding(horizontal = ui.gutter, vertical = d(12)))
    }
}

@Composable
private fun LanCopy(
    lan: com.hongguotv.nativeapp.ui.data.LanState,
    modifier: Modifier = Modifier,
    vm: AppViewModel,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(d(28)).height(d(1.5f)).background(Brush.horizontalGradient(listOf(Gold.Core, Color.Transparent))))
            Spacer(Modifier.width(d(10)))
            Text(
                "同一 Wi-Fi · 不经云端",
                style = MaterialTheme.typography.labelSmall,
                color = Gold.Core,
                letterSpacing = 2.sp,
            )
        }
        Spacer(Modifier.height(d(18)))
        Text("手机与电视", style = MaterialTheme.typography.displaySmall, color = Paper.Pure, fontWeight = FontWeight.Bold)
        Text("随时互动", style = MaterialTheme.typography.displaySmall, color = Paper.Pure, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(d(16)))
        Text(
            "手机在「我的 → 连接电视」里输入下方配对码，即可一键甩屏、\n手机选集播控、一起看发弹幕、双向同步资料与离线互传。",
            style = MaterialTheme.typography.bodyLarge,
            color = Paper.Secondary,
            lineHeight = 28.sp,
        )
        Spacer(Modifier.height(d(26)))
        // 状态块
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanBreathingDot(if (lan.connected != null) Gold.Core else Rouge.Bright, active = lan.available)
            Spacer(Modifier.width(d(12)))
            Column {
                Text(
                    lan.message,
                    style = MaterialTheme.typography.titleMedium,
                    color = Paper.Primary,
                )
                Spacer(Modifier.height(d(3)))
                Text(
                    lan.pairMessage.ifBlank { "本机局域网地址：${lan.selfAddress.ifBlank { "获取中…" }}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = Paper.Tertiary,
                )
            }
        }
        Spacer(Modifier.height(d(20)))
        // 已连接设备
        if (lan.connected != null) {
            val peer = lan.connected!!
            Row(
                Modifier
                    .clip(RoundedCornerShape(d(16)))
                    .background(Color(0x0DFFFFFF))
                    .border(d(1f), Gold.Core.copy(alpha = 0.4f), RoundedCornerShape(d(16)))
                    .padding(horizontal = d(18), vertical = d(14)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CastConnected, null, tint = Gold.Core, modifier = Modifier.size(d(24)))
                Spacer(Modifier.width(d(12)))
                Column(Modifier.weight(1f)) {
                    Text("已连接 · ${peer.name}", style = MaterialTheme.typography.titleSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
                    Text(
                        "一起看：${if (lan.watchParty) "进行中" else "未开启"}  ·  同步：${lan.syncStatus.ifBlank { "已就绪" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Paper.Tertiary,
                    )
                }
            }
            Spacer(Modifier.height(d(16)))
            Row(horizontalArrangement = Arrangement.spacedBy(d(12))) {
                LanActionButton("立即同步资料", Icons.Rounded.CloudSync, onClick = { vm.lan.syncNow() })
                LanActionButton("重新生成配对码", Icons.Rounded.Refresh, onClick = { vm.lan.refreshPin() })
            }
        }
    }
}

@Composable
private fun LanPinTicket(
    lan: com.hongguotv.nativeapp.ui.data.LanState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(d(24)))
            .background(Brush.verticalGradient(listOf(Color(0xFFF6F1E7), Color(0xFFEDE4D4))))
            .border(d(1f), Gold.Core.copy(alpha = 0.55f), RoundedCornerShape(d(24)))
            .padding(horizontal = d(28), vertical = d(26)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "HONGGUO TV · 配对码",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF0B0D12).copy(alpha = 0.6f),
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.4.sp,
        )
        Spacer(Modifier.height(d(20)))
        val pin = lan.pin
        if (pin.length == 6) {
            Row(horizontalArrangement = Arrangement.spacedBy(d(8))) {
                pin.forEach { ch ->
                    Box(
                        Modifier
                            .size(d(44), d(60))
                            .clip(RoundedCornerShape(d(10)))
                            .background(Color.White)
                            .border(d(1f), Gold.Core.copy(alpha = 0.4f), RoundedCornerShape(d(10))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ch.toString(), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, color = Color(0xFF0B0D12), fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Text(
                if (lan.available) "正在生成…" else "通道未开启",
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF0B0D12).copy(alpha = 0.45f),
            )
        }
        Spacer(Modifier.height(d(18)))
        Text(
            "在手机「我的 → 连接电视」输入",
            style = MaterialTheme.typography.titleSmall,
            color = Color(0xFF0B0D12).copy(alpha = 0.82f),
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(d(4)))
        Text(
            "配对码 3 分钟后自动失效，可随时刷新",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF0B0D12).copy(alpha = 0.48f),
        )
    }
}

@Composable
private fun LanActionButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(d(14)))
            .background(if (focused) Color(0x24FFFFFF) else Color(0x0BFFFFFF))
            .border(d(1.2f), if (focused) Gold.Core else Ink.LineSoft, RoundedCornerShape(d(14)))
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(20), vertical = d(12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Gold.Core else Paper.Secondary, modifier = Modifier.size(d(18)))
        Spacer(Modifier.width(d(10)))
        Text(label, style = MaterialTheme.typography.titleSmall, color = Paper.Pure, maxLines = 1)
    }
}

@Composable
private fun LanBreathingDot(color: Color, active: Boolean) {
    val transition = rememberInfiniteTransition(label = "lan-dot")
    val alpha by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "lan-dot-alpha",
    )
    Box(Modifier.size(d(9)).clip(CircleShape).background(color.copy(alpha = if (active) alpha else 0.45f)))
}

private data class LanStep(val title: String, val hint: String)
private val lanSteps = listOf(
    LanStep("连同一 Wi-Fi", "手机电视同一局域网"),
    LanStep("打开连接电视", "手机「我的 → 连接电视」"),
    LanStep("输入配对码", "电视端 6 位数字"),
    LanStep("互动开始", "甩屏 / 一起看 / 同步"),
)

@Composable
private fun LanStepStrip(lan: com.hongguotv.nativeapp.ui.data.LanState, modifier: Modifier = Modifier) {
    val active = when {
        lan.connected != null -> 3
        lan.pin.length == 6 -> 2
        lan.available -> 1
        else -> 0
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(18)))
            .background(Color(0x0FFFFFFF))
            .border(d(1f), Ink.LineSoft, RoundedCornerShape(d(18)))
            .padding(horizontal = d(22), vertical = d(14)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lanSteps.forEachIndexed { index, step ->
            val current = index == active
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "0${index + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (current) Gold.Core else Paper.Tertiary,
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.width(d(10)))
                Column {
                    Text(step.title, style = MaterialTheme.typography.titleSmall, color = if (current) Paper.Pure else Paper.Secondary, maxLines = 1)
                    Spacer(Modifier.height(d(2)))
                    Text(step.hint, style = MaterialTheme.typography.labelSmall, color = Paper.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (index < lanSteps.lastIndex) {
                Box(Modifier.width(d(1)).height(d(28)).background(if (index < active) Gold.Core.copy(alpha = 0.5f) else Ink.LineSoft))
            }
        }
    }
}
