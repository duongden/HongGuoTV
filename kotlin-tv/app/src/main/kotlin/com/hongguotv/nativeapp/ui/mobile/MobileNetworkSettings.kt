// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.DnsProvider
import com.hongguotv.core.DnsSettings
import com.hongguotv.core.JsConcurrency
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.nativeapp.ui.data.ApiProbe
import com.hongguotv.nativeapp.ui.data.ApiProbeStatus
import com.hongguotv.nativeapp.ui.data.ApiStatusState
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.ScriptUpdateState
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot
import com.hongguotv.nativeapp.ui.data.label
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 网络与下载：DNS、任务并发、脚本版本，以及离线缓存的下载设置。 */
@Composable
internal fun NetworkSettingsPage(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    var picker by remember { mutableStateOf<String?>(null) }
    var customDns by remember { mutableStateOf(false) }

    val provider = DnsProvider.of(snapshot.dnsProvider)
    val concurrency = JsConcurrency.of(snapshot.jsConcurrency)
    val downloadSettings by vm.downloadManager.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Android 9 及以下写公共「下载」目录需要运行时存储权限；Android 10+ 走 MediaStore 免权限。
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            vm.downloadManager.setDirectory(true)
        } else {
            vm.toast("未授予存储权限，继续使用应用私有目录")
        }
    }
    val chooseDownloadDirectory: () -> Unit = {
        val legacyGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (legacyGranted) {
            vm.downloadManager.setDirectory(true)
        } else {
            runCatching { storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
                .onFailure { vm.toast("无法申请存储权限，继续使用应用私有目录") }
        }
    }

    Box(Modifier.fillMaxSize()) {
        SettingsPageScaffold(title = "网络与下载", onBack = onBack) {
            SettingsGroup("DNS") {
                NetworkSettingRow(
                    title = "DNS 服务商",
                    subtitle = "首页、搜索、播放地址的域名解析；切换后立即生效",
                    value = provider.label,
                    onClick = { picker = "dns" },
                )
                if (provider == DnsProvider.CUSTOM) {
                    RowDivider()
                    NetworkSettingRow(
                        title = "自定义 DNS 服务器",
                        subtitle = "填 IPv4 地址，多个用逗号分隔",
                        value = snapshot.dnsCustom.ifBlank { "未设置" },
                        onClick = { customDns = true },
                    )
                }
                RowDivider()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text("当前 DNS", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        DnsSettings.describe(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MobileColors.InkSoft,
                    )
                }
            }

            SettingsGroup("性能") {
                NetworkSettingRow(
                    title = "任务并发",
                    subtitle = "路数越多越快，但内存开销越大、稳定性越低；切换后立即生效",
                    value = concurrency.label,
                    onClick = { picker = "concurrency" },
                )
            }

            SettingsGroup("下载") {
                MobileSwitchRow(
                    title = "仅 Wi-Fi 下载",
                    subtitle = "使用移动网络时自动暂停缓存任务，避免消耗流量",
                    checked = downloadSettings.wifiOnly,
                    onCheckedChange = { vm.downloadManager.setWifiOnly(it) },
                )
                RowDivider()
                NetworkSettingRow(
                    title = "同时下载任务数",
                    subtitle = "同时进行的缓存任务路数",
                    value = "${downloadSettings.maxConcurrent} 集",
                    onClick = { picker = "dl_concurrent" },
                )
                RowDivider()
                NetworkSettingRow(
                    title = "默认下载画质",
                    subtitle = "选集缓存时默认采用的清晰度",
                    value = PlaybackQuality.label(downloadSettings.defaultQuality),
                    onClick = { picker = "dl_quality" },
                )
                RowDivider()
                NetworkSettingRow(
                    title = "保存目录",
                    subtitle = "缓存视频保存到 Download/红果TV/，系统文件管理器可直接查看",
                    value = if (downloadSettings.directoryExternal) "Download/红果TV" else "应用私有目录",
                    onClick = { picker = "dl_dir" },
                )
                RowDivider()
                MobileSwitchRow(
                    title = "缓存完自动合并为整部剧",
                    subtitle = "整部剧全部集缓存完成后自动拼成一个 MP4；画质不同的集自动分段，单集差异保留原分集",
                    checked = downloadSettings.autoMerge,
                    onCheckedChange = { vm.downloadManager.setAutoMerge(it) },
                )
                RowDivider()
                NetworkSettingRow(
                    title = "合并完成后",
                    subtitle = "只删除已成功合并的原分集；画质不同未参与合并的集不会动",
                    value = if (downloadSettings.mergeDeleteSource) "删除原文件" else "保留原文件",
                    onClick = { picker = "merge_source" },
                )
            }

        }

        MobileSheet(
            visible = picker == "dns",
            onDismiss = { picker = null },
        ) {
            MobileSheetTitle("DNS 服务商", "切换后立即生效，自定义可手填服务器地址")
            Spacer(Modifier.height(6.dp))
            DnsProvider.entries.forEach { item ->
                MobileOptionRow(
                    label = item.label,
                    subtitle = item.hint,
                    selected = provider == item,
                    onClick = {
                        picker = null
                        vm.setDnsProvider(item.key)
                        // 选到「自定义」时直接接着让用户填服务器，少一次往返。
                        if (item == DnsProvider.CUSTOM) customDns = true
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        MobileSheet(
            visible = picker == "concurrency",
            onDismiss = { picker = null },
        ) {
            MobileSheetTitle("任务并发", "路数越多越快，但内存开销越大、稳定性越低")
            Spacer(Modifier.height(6.dp))
            JsConcurrency.entries.forEach { item ->
                MobileOptionRow(
                    label = item.label,
                    subtitle = item.hint,
                    selected = concurrency == item,
                    onClick = {
                        picker = null
                        vm.setJsConcurrency(item.key)
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        // 下载设置：并发数 / 画质 / 目录 / 格式。
        MobileSheet(visible = picker == "dl_concurrent", onDismiss = { picker = null }) {
            MobileSheetTitle("同时下载任务数", "路数越多越快，内存与带宽开销也越大")
            Spacer(Modifier.height(6.dp))
            listOf(1, 2, 3).forEach { count ->
                MobileOptionRow(
                    label = "$count 集${if (count == 2) "（推荐）" else ""}",
                    selected = downloadSettings.maxConcurrent == count,
                    onClick = { picker = null; vm.downloadManager.setMaxConcurrent(count) },
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        MobileSheet(visible = picker == "dl_quality", onDismiss = { picker = null }) {
            MobileSheetTitle("默认下载画质", "选集缓存时默认采用的清晰度")
            Spacer(Modifier.height(6.dp))
            PlaybackQuality.options.forEach { q ->
                MobileOptionRow(
                    label = PlaybackQuality.label(q),
                    selected = downloadSettings.defaultQuality == q,
                    onClick = { picker = null; vm.downloadManager.setDefaultQuality(q) },
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        MobileSheet(visible = picker == "dl_dir", onDismiss = { picker = null }) {
            MobileSheetTitle("保存目录", "默认在 Download/红果TV/ 下按剧名新建文件夹")
            Spacer(Modifier.height(6.dp))
            MobileOptionRow(
                label = "下载目录（推荐）",
                subtitle = "保存到 Download/红果TV/，系统文件管理器可见；卸载应用后文件仍保留",
                selected = downloadSettings.directoryExternal,
                onClick = { picker = null; chooseDownloadDirectory() },
            )
            MobileOptionRow(
                label = "应用私有目录",
                subtitle = "无需存储权限，卸载应用后自动清理；文件管理器不可见",
                selected = !downloadSettings.directoryExternal,
                onClick = { picker = null; vm.downloadManager.setDirectory(false) },
            )
            Spacer(Modifier.height(14.dp))
        }

        MobileSheet(visible = picker == "merge_source", onDismiss = { picker = null }) {
            MobileSheetTitle("合并完成后", "所有缓存集都会生成标准命名的合并产物，单集也会生成；仅合并失败的集保留原文件")
            Spacer(Modifier.height(6.dp))
            MobileOptionRow(
                label = "保留原文件（推荐）",
                subtitle = "合并产物与分集都保留，占用空间更多；可随时在缓存页再次合并更新",
                selected = !downloadSettings.mergeDeleteSource,
                onClick = { picker = null; vm.downloadManager.setMergeDeleteSource(false) },
            )
            MobileOptionRow(
                label = "删除原文件",
                subtitle = "合并成功后删除已并入产物的原分集（含单集产物对应原文件）并释放空间；合并失败的集保留",
                selected = downloadSettings.mergeDeleteSource,
                onClick = { picker = null; vm.downloadManager.setMergeDeleteSource(true) },
            )
            Spacer(Modifier.height(14.dp))
        }
    }

    if (customDns) {
        DnsCustomDialog(
            current = snapshot.dnsCustom,
            onSave = { vm.setDnsCustom(it) },
            onDismiss = { customDns = false },
        )
    }
}

@Composable
private fun NetworkSettingRow(
    title: String,
    subtitle: String? = null,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MobileColors.Ink)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MobileColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp),
        )
        if (onClick != null) {
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                null,
                tint = MobileColors.Subtle,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 接口状态 + 接口版本区块，含各自的详情弹窗与刷新逻辑。
 * 原先在「网络」页内，按需求迁移到「关于与更新」页的检查更新下方；
 * 抽成自包含组件是为了让两个页面都能复用而不用改动弹窗等 private 实现的可见性。
 */
@Composable
internal fun ApiStatusSection(vm: AppViewModel) {
    val apiStatus by vm.apiStatus.collectAsStateWithLifecycle()
    val scriptUpdate by vm.scriptUpdate.collectAsStateWithLifecycle()
    var showApiStatus by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // 冷启动那次检测被系统打断或尚未跑过时，进入本页补一次。
        if (!apiStatus.running && apiStatus.okCount == 0 && apiStatus.failedCount == 0) {
            vm.refreshApiStatus()
        }
    }

    SettingsGroup("接口") {
        NetworkSettingRow(
            title = "接口状态",
            subtitle = "首页、搜索、播放与剧场四项接口的连通性",
            value = apiStatus.summary,
            onClick = { showApiStatus = true },
        )
        RowDivider()
        NetworkSettingRow(
            title = "接口版本",
            subtitle = scriptVersionLabel(scriptUpdate),
            value = scriptUpdate.manualHint ?: "检测",
            onClick = { vm.checkScriptUpdateManually() },
        )
    }

    if (showApiStatus) {
        MobileApiStatusDialog(
            state = apiStatus,
            onRefresh = { key -> vm.refreshApiStatus(key) },
            onDismiss = { showApiStatus = false },
        )
    }
}

/** 自定义 DNS：常用地址一键填入，也支持键盘手输；留空回退系统解析。 */
@Composable
private fun DnsCustomDialog(
    current: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(current) }
    val ime = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun closeKeyboard() {
        focusManager.clearFocus()
        ime?.hide()
    }

    Dialog(
        onDismissRequest = {
            closeKeyboard()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(20.dp),
            ) {
                Text("自定义 DNS", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(6.dp))
                Text(
                    "填写 IPv4 服务器地址，多个用逗号分隔；留空则回退系统解析。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            "例如 119.29.29.29",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MobileColors.Subtle,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MobileColors.Ink, fontSize = 15.sp),
                        cursorBrush = SolidColor(MobileColors.Accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { closeKeyboard() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("常用地址", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                Spacer(Modifier.height(7.dp))
                listOf(
                    listOf("119.29.29.29", "223.5.5.5"),
                    listOf("114.114.114.114", "8.8.8.8"),
                ).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { ip ->
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(MobileColors.Cream)
                                    .border(1.dp, MobileColors.Line, CircleShape)
                                    .clickable {
                                        draft = if (draft.isBlank()) ip else "${draft.trim().trimEnd(',', '，')}, $ip"
                                    }
                                    .padding(horizontal = 13.dp, vertical = 7.dp),
                            ) {
                                Text(ip, style = MaterialTheme.typography.bodySmall, color = MobileColors.InkSoft)
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(23.dp))
                            .border(1.dp, MobileColors.Line, RoundedCornerShape(23.dp))
                            .clickable {
                                closeKeyboard()
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MobileColors.Ink)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(23.dp))
                            .background(MobileColors.Accent)
                            .clickable {
                                closeKeyboard()
                                onSave(draft)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("保存", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}

/** 接口状态详情：四项接口逐项展示状态、耗时与最近检测时间，可单项重测或全部重测。 */
@Composable
private fun MobileApiStatusDialog(
    state: ApiStatusState,
    onRefresh: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("接口状态", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "首页、搜索、播放与剧场四项接口的最近一次检测",
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Muted,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val badgeColor = apiProbeColor(state.overall)
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            state.summary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    state.probes.forEach { probe ->
                        MobileProbeRow(
                            probe = probe,
                            onClick = { if (!state.running) onRefresh(probe.key) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (!state.running) MobileColors.Accent else MobileColors.Cream)
                            .clickable(enabled = !state.running) { onRefresh(null) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (state.running) "检测中…" else "重新检测全部",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!state.running) Color.White else MobileColors.Muted,
                        )
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .border(1.dp, MobileColors.Line, RoundedCornerShape(22.dp))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("关闭", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MobileColors.Ink)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "检测只读取公开接口，不影响本地记录",
                    fontSize = 11.sp,
                    color = MobileColors.Muted,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

@Composable
private fun MobileProbeRow(
    probe: ApiProbe,
    onClick: () -> Unit,
) {
    val color = apiProbeColor(probe.status)
    val time = remember(probe.updatedAt) {
        if (probe.updatedAt <= 0L) "尚未检测"
        else SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(probe.updatedAt))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MobileColors.Cream)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    probe.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MobileColors.Ink,
                )
                Spacer(Modifier.width(6.dp))
                Text(probe.status.label(), fontSize = 11.sp, color = color, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                probe.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (probe.elapsedMs > 0) {
                Text("${probe.elapsedMs} ms", fontSize = 11.sp, color = MobileColors.InkSoft)
            }
            Spacer(Modifier.height(2.dp))
            Text(time, fontSize = 11.sp, color = MobileColors.Subtle)
        }
    }
}

@Composable
private fun apiProbeColor(status: ApiProbeStatus): Color = when (status) {
    ApiProbeStatus.OK -> settingsToneColors(SettingsTone.GREEN).second
    ApiProbeStatus.FAILED -> MobileColors.Danger
    ApiProbeStatus.CHECKING -> settingsToneColors(SettingsTone.AMBER).second
    ApiProbeStatus.UNKNOWN -> MobileColors.Subtle
}

/** 「v1.0.3 · 2026-11-29 20:00 · b0eb02f0」这种一眼能看出跑的是哪一版。 */
private fun scriptVersionLabel(state: ScriptUpdateState): String {
    val version = state.version.ifBlank { "未知版本" }
    val builtAt = state.builtAt.takeIf { it.isNotBlank() }
        ?.let { it.removeSuffix(" +08:00").take(16) }
        ?.let { " · $it" }.orEmpty()
    val digest = state.digest.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    return "$version$builtAt$digest"
}
