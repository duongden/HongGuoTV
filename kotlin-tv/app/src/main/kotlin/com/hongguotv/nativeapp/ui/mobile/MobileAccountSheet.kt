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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.SyncMode
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LoginMode

@Composable
fun MobileAccountSheetContent(
    state: AppState,
    vm: AppViewModel,
    onOpenLibrary: (LibrarySection) -> Unit,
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
        SignedInContent(state, vm, onOpenLibrary)
    } else {
        LoginContent(state, vm)
    }
}

@Composable
private fun SignedInContent(
    state: AppState,
    vm: AppViewModel,
    onOpenLibrary: (LibrarySection) -> Unit,
) {
    val account = state.account
    val library = state.library
    // 账号面板展示的是「账号云端的只读视图」：同步关闭时允许读取云端缓存刷新账号页数据；
    // 这不影响本机库（同步关闭时「我的」页仍只读本机库，不展示账号预约）。
    LaunchedEffect(account.signedIn, account.syncEnabled) {
        if (account.signedIn && !account.syncEnabled) {
            vm.refreshCloudCache()
            vm.loadCloudReservations(force = true)
        }
    }
    // 与 TV 端一致：云同步是数据隔离总开关。开启时数字读本机库（同步结果），
    // 关闭时读云端缓存计数；关闭时三个账号数据入口置灰、点击只弹门控提示不跳转。
    val useLocalData = account.syncEnabled
    val dataGated = !account.syncEnabled
    // 首次开启前弹三选一；首次成功后 VM 内部降级为 MERGE，之后恒为双向同步。
    var showSyncConfirm by remember { mutableStateOf(false) }
    var selectedSyncMode by remember { mutableStateOf(SyncMode.MERGE) }
    // 未开云同步点历史/收藏/预约，弹这个提示而不是跳转。
    var showSyncGateTip by remember { mutableStateOf(false) }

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
        // 三个账号数据入口：云端历史 / 云端收藏 / 云端预约，做成可点击。
        // 开启同步后点进去跳「我的」页对应分区；未开则置灰 + 弹门控提示（同 TV 端）。
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CloudStat(
                label = "云端历史",
                value = if (useLocalData) library.history.size else account.cloudHistory,
                modifier = Modifier.weight(1f),
                enabled = !dataGated,
            ) { if (dataGated) showSyncGateTip = true else onOpenLibrary(LibrarySection.HISTORY) }
            CloudStat(
                label = "云端收藏",
                value = if (useLocalData) library.favorites.size else account.cloudFavorites,
                modifier = Modifier.weight(1f),
                enabled = !dataGated,
            ) { if (dataGated) showSyncGateTip = true else onOpenLibrary(LibrarySection.FAVORITES) }
            CloudStat(
                label = "云端预约",
                value = if (useLocalData) library.reservations.size else account.cloudReservationCount,
                modifier = Modifier.weight(1f),
                enabled = !dataGated,
            ) { if (dataGated) showSyncGateTip = true else onOpenLibrary(LibrarySection.RESERVATIONS) }
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().mobileCard(18.dp).padding(vertical = 4.dp)) {
            MobileSwitchRow(
                title = "云同步本机片单",
                subtitle = when {
                    account.syncBusy -> "正在同步…"
                    account.syncEnabled -> "收藏与进度自动跟随账号"
                    else -> "已关闭 · 本机与账号隔离"
                },
                checked = account.syncEnabled,
                onCheckedChange = { enabled ->
                    if (account.syncBusy) return@MobileSwitchRow
                    if (enabled) {
                        // 开启走首次三选一确认；关闭直接落 OFF。
                        selectedSyncMode = SyncMode.MERGE
                        showSyncConfirm = true
                    } else {
                        vm.setSyncEnabled(false, SyncMode.OFF)
                    }
                },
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
            // 与 TV 端 IdentityCard 同口径：云同步关闭时 runSync 走 OFF 模式（merge 空操作），
            // 点了等于没反应。这里关闭时置灰并弹门控提示，同步中显示「同步中…」并防重复点击。
            val syncReady = account.syncEnabled && !account.syncBusy
            val syncLabel = when {
                !account.syncEnabled -> "先开启云同步"
                account.syncBusy -> "同步中…"
                else -> "立即同步"
            }
            MobileGhostButton(
                syncLabel,
                onClick = {
                    when {
                        !account.syncEnabled -> showSyncGateTip = true
                        account.syncBusy -> Unit
                        else -> vm.runSync()
                    }
                },
                modifier = Modifier.weight(1f).alpha(if (syncReady) 1f else 0.5f),
                icon = Icons.Rounded.Refresh,
                contentColor = if (syncReady) MobileColors.Ink else MobileColors.Muted,
                spinning = account.syncBusy,
            )
            MobileGhostButton(
                "退出登录",
                onClick = { vm.signOut() },
                modifier = Modifier.weight(1f),
                contentColor = MobileColors.Danger,
            )
        }
        Spacer(Modifier.height(18.dp))
    }

    // 首次开启云同步：三选一确认（合并 / 云端覆盖 / 本地覆盖），确认后交给 VM 落模式并 runSync。
    if (showSyncConfirm) {
        val localCount = library.favorites.size + library.history.size
        val cloudCount = account.cloudFavorites + account.cloudHistory
        AlertDialog(
            onDismissRequest = { showSyncConfirm = false },
            title = { Text("开启云同步") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "本机 $localCount 条记录 · 账号 $cloudCount 条 · 只决定首次同步，之后自动双向同步",
                        style = MaterialTheme.typography.bodySmall,
                        color = MobileColors.Muted,
                    )
                    SyncModeChoice(
                        title = "合并云端数据",
                        desc = "两边取并集，冲突按最新时间取新；之后自动双向同步",
                        selected = selectedSyncMode == SyncMode.MERGE,
                    ) { selectedSyncMode = SyncMode.MERGE }
                    SyncModeChoice(
                        title = "云端覆盖到本地",
                        desc = "首次用账号内容替换本机收藏与历史，本机独有记录会丢弃",
                        selected = selectedSyncMode == SyncMode.CLOUD_WINS,
                    ) { selectedSyncMode = SyncMode.CLOUD_WINS }
                    SyncModeChoice(
                        title = "本地覆盖到云端",
                        desc = "首次把本机收藏与历史上传到账号，账号多出的记录会移除",
                        selected = selectedSyncMode == SyncMode.LOCAL_WINS,
                    ) { selectedSyncMode = SyncMode.LOCAL_WINS }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSyncConfirm = false
                    vm.setSyncEnabled(true, selectedSyncMode)
                }) { Text("确认开启") }
            },
            dismissButton = { TextButton(onClick = { showSyncConfirm = false }) { Text("取消") } },
        )
    }

    // 数据隔离门控提示：未开云同步点历史/收藏/预约时说明为什么不能进、怎么开。
    if (showSyncGateTip) {
        AlertDialog(
            onDismissRequest = { showSyncGateTip = false },
            title = { Text("需要先开启云同步") },
            text = {
                Text(
                    "云同步关闭时，本机追剧与账号数据完全隔开，历史 / 收藏 / 预约暂不可用。\n请先打开下方「云同步本机片单」开关，即可查看和管理账号数据。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MobileColors.InkSoft,
                )
            },
            confirmButton = { TextButton(onClick = { showSyncGateTip = false }) { Text("知道了") } },
        )
    }
}

/** 统计卡做成可点击入口：enabled=false 时置灰（云同步关闭），但点击仍会回调以弹门控提示。 */
@Composable
private fun CloudStat(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .mobileCard(16.dp)
            .clickable { onClick() }
            .alpha(if (enabled) 1f else 0.45f)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value.toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MobileColors.Ink)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.5.sp, color = MobileColors.Muted)
    }
}

/** 同步方式单选项：整行可点，右侧圆点表示选中，选中态用主题强调色。 */
@Composable
private fun SyncModeChoice(
    title: String,
    desc: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MobileColors.Cream)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (selected) MobileColors.Accent else MobileColors.Line),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(MobileColors.Card))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MobileColors.Ink)
            Spacer(Modifier.height(2.dp))
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
        }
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
