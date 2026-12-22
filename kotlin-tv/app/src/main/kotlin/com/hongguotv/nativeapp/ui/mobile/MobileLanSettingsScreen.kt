// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.nativeapp.LanPrefs
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.TrustedTv
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 手机端「连接电视设置」：三个自动化开关 + 设备信任列表。
 *
 * 从「连接电视」顶栏右侧齿轮进入，设置即时生效并持久化（[LanPrefs]），仅作用于局域网互动。
 */
@Composable
fun MobileLanSettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas),
    ) {
        MobileTopBar(title = "连接电视设置", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LanToggleRow(
                title = "自动连接电视",
                desc = "回到同一 Wi-Fi 自动重连上次电视，免输配对码",
                checked = LanPrefs.autoConnect,
                onCheckedChange = { LanPrefs.setAutoConnect(context, it) },
            )
            LanToggleRow(
                title = "自动同步数据",
                desc = "连接后自动同步收藏、历史、预约与观看进度",
                checked = LanPrefs.autoSync,
                onCheckedChange = { LanPrefs.setAutoSync(context, it) },
            )
            LanToggleRow(
                title = "自动甩屏接力",
                desc = "手机看剧时把当前进度自动接力到电视继续播",
                checked = LanPrefs.autoHandoff,
                onCheckedChange = { LanPrefs.setAutoHandoff(context, it) },
            )
            LanDanmakuPositionRow(
                selected = LanPrefs.danmakuPosition,
                onSelect = { LanPrefs.setDanmakuPosition(context, it) },
            )

            Spacer(Modifier.height(8.dp))
            Text(
                "设备信任列表",
                color = MobileColors.Ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                "已连接过并信任的电视，免输配对码；删除后需重新配对",
                color = MobileColors.Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            val trusted = lanState.trustedDevices
            if (trusted.isEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MobileColors.Card)
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("暂无信任的电视 · 配对连接后会出现在这里", color = MobileColors.Subtle, fontSize = 13.sp)
                }
            } else {
                trusted.forEach { tv ->
                    LanTrustedDeviceRow(
                        device = tv,
                        connected = lanState.connected?.id == tv.id,
                        onDelete = { vm.lan.removeTrustedTv(tv.id) },
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                "设置即时生效 · 仅局域网，不经云端",
                color = MobileColors.Subtle,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** 跨端弹幕落点区域：四档均为「所选区域内随机选行」，不是固定单行，避免与官方弹幕抢轨道。 */
@Composable
private fun LanDanmakuPositionRow(
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val options = listOf("随机", "屏幕上部", "屏幕中部", "屏幕下部")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text("弹幕位置", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "发到电视的弹幕在对应区域内随机落点 · 字号与颜色跟随播放页设置",
            color = MobileColors.Muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.CanvasDeep)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEachIndexed { index, label ->
                val active = selected == index
                Box(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) MobileColors.Accent else Color.Transparent)
                        .clickable { onSelect(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (active) Color.White else MobileColors.Muted,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LanTrustedDeviceRow(
    device: TrustedTv,
    connected: Boolean,
    onDelete: () -> Unit,
) {
    val timeText = if (device.lastConnectedAt > 0L) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(device.lastConnectedAt))
    } else ""
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(MobileColors.SoftAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Tv, null, tint = MobileColors.Accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(device.name, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (connected) {
                    Spacer(Modifier.width(6.dp))
                    Text("已连接", color = MobileColors.AccentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                listOf(device.address.takeIf { it.isNotBlank() }, timeText.takeIf { it.isNotBlank() })
                    .filterNotNull().joinToString(" · "),
                color = MobileColors.Subtle,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, MobileColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .clickable(onClick = onDelete)
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.DeleteOutline, null, tint = MobileColors.Danger, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("删除", color = MobileColors.Danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun LanToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Card)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(desc, color = MobileColors.Muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(12.dp))
        LanSlideSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 中间一个圆球左右滑动的开关：轨道色随开关过渡，球以弹簧位移动画滑到对应侧。 */
@Composable
private fun LanSlideSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val trackW = 48.dp
    val trackH = 28.dp
    val thumb = 22.dp
    val travelPx = with(androidx.compose.ui.platform.LocalDensity.current) { (trackW - thumb - 3.dp).toPx() }
    val offset by animateFloatAsState(
        targetValue = if (checked) travelPx else 0f,
        animationSpec = tween(durationMillis = 220, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "lan-switch-thumb",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) MobileColors.Accent else MobileColors.Line,
        animationSpec = tween(220),
        label = "lan-switch-track",
    )
    Box(
        Modifier
            .size(trackW, trackH)
            .clip(CircleShape)
            .background(trackColor)
            .clickable { onCheckedChange(!checked) }
            .padding(1.5.dp),
    ) {
        Box(
            Modifier
                .size(thumb)
                .clip(CircleShape)
                .background(Color.White)
                .offset { androidx.compose.ui.unit.IntOffset(offset.toInt(), 0) },
        )
    }
}
