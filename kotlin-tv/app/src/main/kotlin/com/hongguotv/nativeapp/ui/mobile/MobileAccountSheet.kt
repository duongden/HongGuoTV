// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LoginMode

@Composable
fun MobileAccountSheetContent(
    state: AppState,
    vm: AppViewModel,
    onOpenSeries: (Series) -> Unit,
) {
    val account = state.account
    PlaybackDiagnostics.event(
        "ACCOUNT_UI",
        "MobileAccountSheetContent 组合进入 signedIn=${account.signedIn} mode=${account.mode}",
    )
    LaunchedEffect(account.signedIn) {
        if (!account.signedIn && account.mode == LoginMode.QR && account.qrBitmap == null && !account.qrLoading) {
            PlaybackDiagnostics.event("ACCOUNT_UI", "触发 startQrLogin")
            vm.startQrLogin()
        }
    }
    if (account.signedIn) {
        SignedInContent(state, vm, onOpenSeries)
    } else {
        LoginContent(state, vm)
    }
}

@Composable
private fun SignedInContent(
    state: AppState,
    vm: AppViewModel,
    onOpenSeries: (Series) -> Unit,
) {
    val account = state.account
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(CircleShape).background(MobileColors.SoftAccent), contentAlignment = Alignment.Center) {
                if (account.avatar.isNotBlank()) {
                    MobileImage(account.avatar, Modifier.size(54.dp).clip(CircleShape), fallback = account.nickname)
                } else {
                    Icon(Icons.Rounded.CheckCircle, null, tint = MobileColors.Accent, modifier = Modifier.size(30.dp))
                }
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(account.nickname.ifBlank { "红果用户" }, style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Text("红果账号已登录", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CloudStat("云端收藏", account.cloudFavorites, Modifier.weight(1f))
            CloudStat("云端看过", account.cloudHistory, Modifier.weight(1f))
            CloudStat("云端预约", account.cloudReservationCount, Modifier.weight(1f))
        }
        if (account.cloudCacheFavorites.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("账号片单 · 最近收藏", style = MaterialTheme.typography.labelLarge, color = MobileColors.Muted)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(account.cloudCacheFavorites.take(12), key = { it.id }) { series ->
                    MobilePosterCard(
                        series = series,
                        onClick = { onOpenSeries(series) },
                        modifier = Modifier.width(96.dp),
                        titleLines = 1,
                        tailText = "",
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().mobileCard(18.dp).padding(vertical = 4.dp)) {
            MobileSwitchRow(
                title = "云同步本机片单",
                subtitle = "开启后本机与账号的收藏、观看进度双向合并",
                checked = account.syncEnabled,
                onCheckedChange = { vm.setSyncEnabled(it) },
            )
        }
        Spacer(Modifier.height(10.dp))
        val status = when {
            account.syncBusy -> "正在同步片单…"
            account.syncStatus.isNotBlank() -> account.syncStatus
            account.pendingUploads > 0 -> "有 ${account.pendingUploads} 条记录等待上传"
            else -> null
        }
        if (status != null) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            MobileGhostButton("立即同步", onClick = { vm.runSync() }, modifier = Modifier.weight(1f), icon = Icons.Rounded.Refresh)
            MobileGhostButton(
                "退出登录",
                onClick = { vm.signOut() },
                modifier = Modifier.weight(1f),
                contentColor = MobileColors.Danger,
            )
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun CloudStat(label: String, value: Int, modifier: Modifier = Modifier) {
    Column(
        modifier
            .mobileCard(16.dp)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value.toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MobileColors.Ink)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.5.sp, color = MobileColors.Muted)
    }
}

@Composable
private fun LoginContent(state: AppState, vm: AppViewModel) {
    val account = state.account
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("登录红果账号", style = MaterialTheme.typography.headlineSmall, color = MobileColors.Ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "跨设备同步数据",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MobileColors.Cream)
                .padding(4.dp),
        ) {
            listOf(LoginMode.QR to "扫码登录", LoginMode.PHONE to "手机号登录").forEach { (mode, label) ->
                val selected = account.mode == mode
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (selected) MobileColors.Card else Color.Transparent)
                        .clickable { vm.switchLoginMode(mode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) MobileColors.AccentText else MobileColors.Muted,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (account.mode == LoginMode.QR) {
            QrPanel(account.qrBitmap, account.qrLoading, account.qrHint) { vm.startQrLogin() }
        } else {
            PhonePanel(state, vm)
        }
        account.message?.takeIf { it.isNotBlank() && account.mode == LoginMode.QR }?.let { msg ->
            Spacer(Modifier.height(10.dp))
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun QrPanel(bitmapBytes: ByteArray?, loading: Boolean, hint: String, onRefresh: () -> Unit) {
    val bitmap = remember(bitmapBytes) {
        bitmapBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(212.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MobileColors.Canvas)
                .border(1.dp, MobileColors.Line, RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                bitmap != null -> Image(bitmap = bitmap, contentDescription = "登录二维码", modifier = Modifier.size(188.dp))
                loading -> CircularProgressIndicator(color = MobileColors.Accent, strokeWidth = 2.6.dp, modifier = Modifier.size(28.dp))
                else -> Text("二维码暂未就绪", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = MobileColors.InkSoft)
        Spacer(Modifier.height(12.dp))
        MobileGhostButton("刷新二维码", onRefresh, icon = Icons.Rounded.Refresh)
    }
}

@Composable
private fun PhonePanel(state: AppState, vm: AppViewModel) {
    val account = state.account
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetField(
                value = account.countryCode,
                onValueChange = { vm.setCountryCode(it) },
                hint = "+86",
                modifier = Modifier.width(76.dp),
                keyboardType = KeyboardType.Phone,
                enabled = !account.codeSent,
            )
            SheetField(
                value = account.phone,
                onValueChange = { vm.setLoginPhone(it) },
                hint = if (account.countryCode == "+86") "请输入手机号" else "请输入手机号",
                modifier = Modifier.weight(1f),
                keyboardType = KeyboardType.Phone,
                enabled = !account.codeSent,
            )
        }
        if (account.codeSent) {
            Text(
                "验证码已发送至 ${account.phoneMasked.ifBlank { account.phone }}",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetField(
                    value = account.code,
                    onValueChange = { vm.setLoginCode(it) },
                    hint = "输入验证码",
                    modifier = Modifier.weight(1f),
                    keyboardType = KeyboardType.NumberPassword,
                )
                Box(
                    Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (account.countdown > 0 || account.sending) MobileColors.Cream else MobileColors.SoftAccent)
                        .clickable(enabled = account.countdown == 0 && !account.sending) { vm.sendLoginCode() }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            account.sending -> "发送中…"
                            account.countdown > 0 -> "${account.countdown}s"
                            else -> "重新获取"
                        },
                        fontSize = 13.sp,
                        color = if (account.countdown > 0) MobileColors.Muted else MobileColors.AccentText,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        } else {
            MobileGhostButton(
                text = if (account.sending) "正在发送验证码…" else "获取验证码",
                onClick = { vm.sendLoginCode() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        account.phoneError?.let { error ->
            Text(error, style = MaterialTheme.typography.bodySmall, color = MobileColors.Danger, modifier = Modifier.padding(horizontal = 4.dp))
        }
        if (account.codeSent) {
            MobilePrimaryButton(
                text = if (account.verifying) "正在登录…" else "登录",
                onClick = { vm.verifyLoginCode() },
                enabled = !account.verifying && account.codeValid,
                icon = null,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "返回修改手机号",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { vm.resetLoginPhone() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun SheetField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) MobileColors.Cream else MobileColors.CanvasDeep)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MobileColors.Subtle)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(fontSize = 15.sp, color = MobileColors.Ink),
            cursorBrush = SolidColor(MobileColors.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
