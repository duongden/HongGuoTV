// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 软件说明弹窗：免责声明与使用须知。内容与 TV 端 SoftwareInfoDialog 保持一致，
 * 版式改为手机端卡片 + 可滚动列表 + 底部整宽关闭按钮。
 */
@Composable
internal fun MobileSoftwareInfoDialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 440.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(MobileColors.SoftAccent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Code,
                            null,
                            tint = MobileColors.Accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("软件说明", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                        Text(
                            "关于本软件与使用时请留意的事项",
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Muted,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(SOFTWARE_INFO_ITEMS.size) { index ->
                        val (title, body) = SOFTWARE_INFO_ITEMS[index]
                        SoftwareInfoCard(index + 1, title, body)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "本应用以 GPL-3.0-only 发布 · 详见仓库 LICENSE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Subtle,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(12.dp))
                MobileDialogCloseButton(onDismiss)
            }
        }
    }
}

private val SOFTWARE_INFO_ITEMS: List<Pair<String, String>> = listOf(
    "非官方声明" to "本软件为红果短剧的第三方非官方客户端，与平台官方无任何关联、授权或背书。",
    "用途与版权" to "仅供个人学习与技术研究使用。影视内容版权归原权利方所有，本软件不托管、不复制、不分发任何内容，仅通过公开接口获取信息。",
    "账号风险" to "登录官方账号可能触发平台风控，导致账号异常或受限，请谨慎使用，建议使用非主力账号。",
    "本机数据" to "收藏、观看历史与设置默认仅保存在本机，卸载即清除；云同步为可选功能，开启后才与账号云端合并。",
    "接口与稳定性" to "功能依赖第三方公开接口，接口变更或服务调整可能导致部分功能失效，不保证长期可用。",
    "责任声明" to "本软件按「现状」提供，不提供任何明示或默示担保；因使用本软件产生的任何后果由使用者自行承担。",
)

@Composable
private fun SoftwareInfoCard(number: Int, title: String, body: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Cream)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MobileColors.SoftAccent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MobileColors.AccentText,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MobileColors.Ink)
            Spacer(Modifier.height(3.dp))
            Text(body, fontSize = 12.sp, color = MobileColors.InkSoft, lineHeight = 18.sp)
        }
    }
}

/**
 * 组件列表弹窗：三大核心组件横排 + 全部依赖清单。数据与 TV 端 ComponentLicenseDialog 同源。
 */
@Composable
internal fun MobileComponentsDialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 440.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(MobileColors.SoftAccent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            null,
                            tint = MobileColors.Accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("组件列表", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                        Text(
                            "支撑本应用运行的开源组件与许可",
                            style = MaterialTheme.typography.bodySmall,
                            color = MobileColors.Muted,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CORE_COMPONENTS.forEach { component ->
                        CoreComponentCard(component, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "全部依赖",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MobileColors.Muted,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream)
                        .padding(vertical = 4.dp),
                ) {
                    items(ALL_COMPONENTS.size) { index ->
                        if (index > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .height(1.dp)
                                    .background(MobileColors.Line),
                            )
                        }
                        DependencyRow(ALL_COMPONENTS[index])
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "本应用以 GPL-3.0-only 发布 · 第三方组件各遵其许可",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Subtle,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(12.dp))
                MobileDialogCloseButton(onDismiss)
            }
        }
    }
}

private data class CoreComponent(
    val name: String,
    val role: String,
    val icon: ImageVector,
    val tint: Color,
)

private data class Dependency(
    val name: String,
    val version: String,
    val license: String,
)

private val CORE_COMPONENTS = listOf(
    CoreComponent("Jetpack Compose", "界面", Icons.Rounded.AutoAwesome, Color(0xFFE0912F)),
    CoreComponent("Media3 ExoPlayer", "播放", Icons.Rounded.PlayCircle, Color(0xFFE2533C)),
    CoreComponent("QuickJS", "脚本引擎", Icons.Rounded.Code, Color(0xFF3F7BE0)),
)

private val ALL_COMPONENTS = listOf(
    Dependency("Jetpack Compose", "BOM 2025.06.01", "Apache-2.0"),
    Dependency("Media3 ExoPlayer (+HLS)", "1.11.1", "Apache-2.0"),
    Dependency("QuickJS (quickjs-kt)", "1.0.18", "MIT"),
    Dependency("OkHttp", "4.12.0", "Apache-2.0"),
    Dependency("Coil", "2.7.0", "Apache-2.0"),
    Dependency("ZXing", "3.5.3", "Apache-2.0"),
    Dependency("Kotlin / Coroutines", "2.4.21 / 1.11.0", "Apache-2.0"),
    Dependency("Bouncy Castle", "1.79", "Bouncy Castle License"),
    Dependency("jsoup", "1.23.2", "MIT"),
    Dependency("AndroidX Core / RecyclerView", "1.16.0 / 1.3.2", "Apache-2.0"),
)

@Composable
private fun CoreComponentCard(component: CoreComponent, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(component.tint.copy(alpha = 0.10f))
            .border(1.dp, component.tint.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(component.tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(component.icon, null, tint = component.tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            component.name,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MobileColors.Ink,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(component.role, fontSize = 10.sp, color = component.tint)
    }
}

@Composable
private fun DependencyRow(component: Dependency) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(MobileColors.Accent.copy(alpha = 0.7f)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(component.name, fontSize = 13.sp, color = MobileColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(component.version, fontSize = 11.sp, color = MobileColors.Muted)
        }
        Spacer(Modifier.width(8.dp))
        Text(component.license, fontSize = 11.sp, color = MobileColors.Muted)
    }
}

@Composable
private fun MobileDialogCloseButton(onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MobileColors.SoftAccent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "关闭",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MobileColors.AccentText,
        )
    }
}
