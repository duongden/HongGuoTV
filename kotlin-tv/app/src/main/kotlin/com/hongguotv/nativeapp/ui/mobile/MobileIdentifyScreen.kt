// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.badgeEpisodeCount
import com.hongguotv.nativeapp.ui.data.IdentifyState
import kotlinx.coroutines.delay

/**
 * 手机端「识别」页：对应 TV 投播扫码后的网页表单，应用内直接粘贴分享文案并识别。
 *
 * 布局参考扫码投播页：标题 + 说明 + 多行输入框 + 「识别」按钮 + 底部说明；
 * 识别成功后由 [IdentifyState.open] 触发打开详情，多候选时在页内列出供用户选择。
 */
@Composable
fun MobileIdentifyScreen(
    state: IdentifyState,
    onBack: () -> Unit,
    onSubmit: (String) -> Unit,
    onPick: (Series) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onConsumeOpen: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val inputFocus = remember { FocusRequester() }
    var input by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }

    // 与 TV 投播结果消费一致：打开请求只处理一次，随后清空避免重组重复进详情。
    LaunchedEffect(state.open) {
        val open = state.open ?: return@LaunchedEffect
        onConsumeOpen()
        onOpenSeries(open.series)
    }
    // 进入页面自动聚焦输入框，减少一次点击；键盘弹出不影响滚动查看。
    LaunchedEffect(Unit) {
        delay(180)
        runCatching { inputFocus.requestFocus() }
    }

    fun readClipboard(): String {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = manager.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return runCatching { clip.getItemAt(0).coerceToText(context)?.toString().orEmpty() }.getOrDefault("")
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(title = "识别", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .mobileCard(24.dp)
                    .padding(horizontal = 18.dp, vertical = 20.dp),
            ) {
                Text(
                    "HONGGUO TV · 分享识别",
                    color = MobileColors.Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.2.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "识别分享内容",
                    color = MobileColors.Ink,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "把红果短剧或抖音的分享文案整段粘贴进来，自动识别剧名与集数。",
                    color = MobileColors.Muted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(18.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "分享文案 / 链接",
                        color = MobileColors.Ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "粘贴",
                        color = MobileColors.Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val text = readClipboard()
                                if (text.isNotBlank()) input = text.take(10000)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))

                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 188.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MobileColors.Cream)
                        .border(
                            1.dp,
                            if (focused) MobileColors.Accent.copy(alpha = 0.7f) else MobileColors.Line,
                            RoundedCornerShape(16.dp),
                        ),
                ) {
                    if (input.isEmpty()) {
                        Text(
                            "长按输入框选择「粘贴」，支持整段分享文案……",
                            color = MobileColors.Subtle,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it.take(10000) },
                        textStyle = TextStyle(
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                            color = MobileColors.Ink,
                        ),
                        cursorBrush = SolidColor(MobileColors.Accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 188.dp)
                            .focusRequester(inputFocus)
                            .onFocusChanged { focused = it.isFocused }
                            .padding(14.dp),
                    )
                }

                if (state.message.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        state.message,
                        color = when {
                            state.error -> MobileColors.Danger
                            state.busy -> MobileColors.Muted
                            else -> MobileColors.AccentText
                        },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 20.sp,
                    )
                    state.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            detail,
                            color = if (state.error) MobileColors.Danger else MobileColors.Muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                MobilePrimaryButton(
                    text = if (state.busy) "正在识别…" else "识别",
                    onClick = {
                        focusManager.clearFocus()
                        onSubmit(input)
                    },
                    enabled = input.isNotBlank() && !state.busy,
                    icon = Icons.Rounded.DocumentScanner,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "识别成功后自动打开匹配的剧集；匹配到多部时由你选择，避免误播。",
                    color = MobileColors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }

            // 多候选：与 TV 投播一致，不按近似标题直接开播，交回用户确认。
            if (state.candidates.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .mobileCard(20.dp)
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        "找到 ${state.candidates.size} 部可能匹配的剧集",
                        color = MobileColors.Ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    state.candidates.forEach { series ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(series) }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MobileImage(
                                url = series.cover,
                                modifier = Modifier
                                    .width(48.dp)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                                fallback = series.title,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    series.title,
                                    color = MobileColors.Ink,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = buildString {
                                    val count = series.badgeEpisodeCount()
                                    if (count > 0) append("$count 集")
                                    if (series.tags.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(series.tags)
                                    }
                                }
                                if (meta.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        meta,
                                        color = MobileColors.Muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                Icons.Rounded.ChevronRight,
                                null,
                                tint = MobileColors.Muted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
