// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.core.VideoFrameMode
import com.hongguotv.nativeapp.GestureZone
import com.hongguotv.nativeapp.LandscapeHorizontalGesture
import com.hongguotv.nativeapp.LandscapeVerticalGesture
import com.hongguotv.nativeapp.PlayerGestureSettings
import com.hongguotv.nativeapp.TapGestureAction
import com.hongguotv.nativeapp.BuildConfig
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.SettingsSnapshot
import com.hongguotv.nativeapp.ui.data.UpdatePhase
import com.hongguotv.nativeapp.ui.data.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ── 播放设置 ────────────────────────────────────────────────────────────────

@Composable
internal fun PlaybackSettingsPage(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val qualityOptions = PlaybackQuality.options
    val qualityIndex = qualityOptions.indexOf(PlaybackQuality.normalize(snapshot.quality)).coerceAtLeast(0)
    val currentQuality = qualityOptions.getOrElse(qualityIndex) { PlaybackQuality.AUTO_HIGH }
    val frameModes = VideoFrameMode.entries
    val frameIndex = frameModes.indexOfFirst { it.name == snapshot.frameMode }.coerceAtLeast(0)
    // 拖动倍速滑块时实时更新卡片右上角数值，松手保存后交还快照值。
    var liveSpeed by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(snapshot.speed) { liveSpeed = null }
    val shownSpeed = liveSpeed ?: snapshot.speed
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    SettingsPageScaffold(title = "播放设置", onBack = onBack) {
        SettingsGroup("播放行为") {
            MobileSwitchRow(
                title = "自动连播下一集",
                subtitle = "本集结束后自动切集，也可上下滑动切换",
                checked = snapshot.autoNext,
                onCheckedChange = { vm.setAutoNext(it) },
            )
            RowDivider()
            MobileSwitchRow(
                title = "连播下一季",
                subtitle = "本季播完且有下一季时自动续播",
                checked = snapshot.autoSeason,
                onCheckedChange = { vm.setAutoSeason(it) },
            )
            RowDivider()
            MobileSwitchRow(
                title = "无感连播",
                subtitle = "预加载下一集首帧，切集更顺滑（占用更多解码资源）",
                checked = snapshot.seamlessPlayback,
                onCheckedChange = { vm.setSeamlessPlayback(it) },
            )
        }

        SettingsGroup("沉浸与后台") {
            MobileSwitchRow(
                title = "返回桌面自动进入画中画",
                subtitle = "播放时按主页键或用手势返回桌面，可在小窗中继续观看",
                checked = snapshot.autoPictureInPicture,
                onCheckedChange = { vm.setAutoPictureInPicture(it) },
            )
            RowDivider()
            MobileSwitchRow(
                title = "后台播放（息屏听剧）",
                subtitle = "切出应用或锁屏时继续播放音频，并显示锁屏与通知栏播控",
                checked = snapshot.backgroundPlayback,
                onCheckedChange = { checked ->
                    vm.setBackgroundPlayback(checked)
                    if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                },
            )
            RowDivider()
            MobileSwitchRow(
                title = "竖屏默认隐藏状态栏",
                subtitle = "竖屏播放时自动隐藏顶部时间与电量栏；也可双指捏合切换沉浸模式",
                checked = snapshot.portraitHideStatusBar,
                onCheckedChange = { vm.setPortraitHideStatusBar(it) },
            )
        }

        SettingsChoiceCard(
            title = "默认清晰度",
            subtitle = "优先请求的画质档位，片源不支持时自动匹配最接近档位",
            trailing = qualityShortLabel(currentQuality),
        ) {
            SettingsChips(
                options = qualityOptions.map { qualityShortLabel(it) },
                selectedIndex = qualityIndex,
                columns = 3,
                onSelect = { vm.setQuality(qualityOptions[it]) },
            )
            Text(
                if (PlaybackQuality.normalize(currentQuality) == PlaybackQuality.AUTO_HIGH) {
                    "自动：按当前网络与片源匹配最接近的高清档位。"
                } else {
                    "固定优先请求 ${PlaybackQuality.normalize(currentQuality)}P，片源不支持时自动降档。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }

        SettingsChoiceCard(
            title = "默认倍速",
            subtitle = "新打开播放页时使用的初始倍速",
            trailing = PlaybackSpeed.label(shownSpeed),
        ) {
            SettingsIndexSlider(
                valueIndex = PlaybackSpeed.indexOf(shownSpeed),
                optionCount = PlaybackSpeed.options.size,
                onChange = { index ->
                    liveSpeed = PlaybackSpeed.valueAt(index)
                    vm.previewSpeed(PlaybackSpeed.valueAt(index))
                },
                onCommit = { vm.commitSpeed() },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    PlaybackSpeed.label(PlaybackSpeed.options.first()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Subtle,
                )
                Text(
                    "松开后保存为默认倍速",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Subtle,
                )
                Text(
                    PlaybackSpeed.label(PlaybackSpeed.options.last()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Subtle,
                )
            }
        }

        SettingsChoiceCard(
            title = "长按加速",
            subtitle = "长按画面临时加速到该倍速，松手恢复；长按下滑可锁定倍速",
            trailing = PlaybackSpeed.label(snapshot.longPressSpeed),
        ) {
            SettingsChips(
                options = com.hongguotv.nativeapp.PlaybackExtras.LONG_PRESS_SPEEDS.map { PlaybackSpeed.label(it) },
                selectedIndex = com.hongguotv.nativeapp.PlaybackExtras.LONG_PRESS_SPEEDS.indexOf(snapshot.longPressSpeed).coerceAtLeast(0),
                columns = 2,
                onSelect = { vm.setLongPressSpeed(com.hongguotv.nativeapp.PlaybackExtras.LONG_PRESS_SPEEDS[it]) },
            )
            Text(
                "锁定仅在本次播放内有效（含切换下一集），退出播放器后恢复上方默认倍速。",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }

        SettingsChoiceCard(
            title = "画面模式",
            subtitle = "竖屏短剧建议使用「等比铺满」或「完整画面」",
            trailing = frameModes.getOrElse(frameIndex) { VideoFrameMode.FIT }.label,
        ) {
            SettingsChips(
                options = frameModes.map { it.label },
                selectedIndex = frameIndex,
                onSelect = { vm.setFrameMode(frameModes[it]) },
            )
            Text(
                when (frameModes.getOrElse(frameIndex) { VideoFrameMode.FIT }) {
                    VideoFrameMode.FIT -> "完整展示全部画面，不裁切，最长边贴边显示。"
                    VideoFrameMode.ZOOM -> "保持比例放大铺满屏幕，可裁切少量边缘。"
                    VideoFrameMode.FILL -> "拉伸画面填满屏幕，比例可能变形。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }

        SettingsChoiceCard(
            title = "手势控制",
            subtitle = "设置轻点画面时，单击与双击各自执行的动作",
        ) {
            GestureOptionGroup(
                title = "单击",
                options = TapGestureAction.entries,
                selected = snapshot.tapGestures.singleTap,
                labelOf = { it.label },
                onSelect = { vm.setSingleTapGesture(it) },
            )
            RowDivider()
            GestureOptionGroup(
                title = "双击",
                options = TapGestureAction.entries,
                selected = snapshot.tapGestures.doubleTap,
                labelOf = { it.label },
                onSelect = { vm.setDoubleTapGesture(it) },
            )
            Text(
                "「唤醒播控 / 关闭播控」指进度条、播放按钮等控制栏的显隐；两种手势可各自设置，互不影响。",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
            )
        }

        LandscapeGestureSettingsCard(
            gestures = snapshot.playerGestures,
            onPickVertical = { zone, gesture -> vm.setLandscapeVerticalGesture(zone, gesture) },
            onPickHorizontal = { gesture -> vm.setLandscapeHorizontalGesture(gesture) },
        )
    }
}

@Composable
private fun LandscapeGestureSettingsCard(
    gestures: PlayerGestureSettings,
    onPickVertical: (GestureZone, LandscapeVerticalGesture) -> Unit,
    onPickHorizontal: (LandscapeHorizontalGesture) -> Unit,
) {
    SettingsChoiceCard(
        title = "横屏手势设置",
        subtitle = "横屏全屏播放时，按屏幕左 / 中 / 右三栏分别配置上下滑动动作",
    ) {
        LandscapeGestureDiagram(
            gestures = gestures,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        GestureOptionGroup(
            title = "左侧上下滑动",
            options = LandscapeVerticalGesture.entries,
            selected = gestures.leftVertical,
            labelOf = { it.label },
            onSelect = { onPickVertical(GestureZone.LEFT, it) },
        )
        RowDivider()
        GestureOptionGroup(
            title = "中间上下滑动",
            options = LandscapeVerticalGesture.entries,
            selected = gestures.middleVertical,
            labelOf = { it.label },
            onSelect = { onPickVertical(GestureZone.MIDDLE, it) },
        )
        RowDivider()
        GestureOptionGroup(
            title = "右侧上下滑动",
            options = LandscapeVerticalGesture.entries,
            selected = gestures.rightVertical,
            labelOf = { it.label },
            onSelect = { onPickVertical(GestureZone.RIGHT, it) },
        )
        RowDivider()
        GestureOptionGroup(
            title = "横向左右滑动",
            options = LandscapeHorizontalGesture.entries,
            selected = gestures.horizontal,
            labelOf = { it.label },
            onSelect = { onPickHorizontal(it) },
        )
        Text(
            "设为切换剧集后，上滑播放下一集，下滑播放上一集。\n长按画面加速的倍速可在「长按加速」中调整。",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun LandscapeGestureDiagram(
    gestures: PlayerGestureSettings,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(shape)
            .background(MobileColors.Canvas)
            .border(1.dp, MobileColors.Line, shape),
    ) {
        val cells = listOf(
            Triple("左侧", GestureZone.LEFT, gestures.leftVertical),
            Triple("中间", GestureZone.MIDDLE, gestures.middleVertical),
            Triple("右侧", GestureZone.RIGHT, gestures.rightVertical),
        )
        cells.forEachIndexed { index, (position, zone, action) ->
            if (index > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(56.dp)
                        .align(Alignment.CenterVertically)
                        .background(MobileColors.Line),
                )
            }
            val center = zone == GestureZone.MIDDLE
            val icon = when (action) {
                LandscapeVerticalGesture.BRIGHTNESS -> Icons.Rounded.Brightness6
                LandscapeVerticalGesture.VOLUME -> Icons.AutoMirrored.Rounded.VolumeUp
                LandscapeVerticalGesture.SWITCH_EPISODE -> Icons.Rounded.SwapVert
                LandscapeVerticalGesture.NONE -> Icons.Rounded.Remove
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .background(if (center) MobileColors.SoftAccent else Color.Transparent)
                    .padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(position, color = MobileColors.Muted, fontSize = 11.sp)
                Spacer(Modifier.height(3.dp))
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (center) MobileColors.AccentText else MobileColors.Ink,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    action.label,
                    color = MobileColors.Ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun <T> GestureOptionGroup(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MobileColors.Ink,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                labelOf(selected),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MobileColors.AccentText,
            )
        }
        SettingsChips(
            options = options.map(labelOf),
            selectedIndex = options.indexOf(selected).coerceAtLeast(0),
            onSelect = { onSelect(options[it]) },
            modifier = Modifier.padding(top = 0.dp),
        )
    }
}

// ── 弹幕设置 ────────────────────────────────────────────────────────────────

private enum class DanmakuSubPage { FOCUS, BLOCKED }

private val DanmakuColorNames = listOf("白色", "红色", "橙色", "黄色", "绿色", "青色", "蓝色", "紫色")
private val DanmakuColorArgb = listOf(
    0xFFFFFFFF, 0xFFF25B5B, 0xFFFF9A4D, 0xFFFFE066,
    0xFF5CD68A, 0xFF4FD6D6, 0xFF6BA8FF, 0xFFB98CFF,
)
private val DanmakuOpacityOptions = (25..100 step 5).toList()

private fun danmakuColorLabel(mode: Int): String = when (mode) {
    0 -> "默认"
    1 -> "多彩"
    else -> DanmakuColorNames.getOrElse(mode - 2) { "默认" }
}

@Composable
internal fun DanmakuSettingsPage(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    var subPage by remember { mutableStateOf<DanmakuSubPage?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    if (subPage == DanmakuSubPage.FOCUS) {
        BackHandler { subPage = null }
        FocusDetailSettingsPage(snapshot = snapshot, vm = vm, onBack = { subPage = null })
        return
    }
    if (subPage == DanmakuSubPage.BLOCKED) {
        BackHandler { subPage = null }
        DanmakuBlockedWordsPage(words = snapshot.blockedWords, vm = vm, onBack = { subPage = null })
        return
    }

    // 滑块拖动期间用本地值驱动实时预览；设置落盘刷新快照后自动交还。
    var liveFont by remember { mutableStateOf<Int?>(null) }
    var liveSpeed by remember { mutableStateOf<Int?>(null) }
    var liveRows by remember { mutableStateOf<Int?>(null) }
    var liveOpacity by remember { mutableStateOf<Int?>(null) }
    var liveWindow by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(
        snapshot.danmakuFont,
        snapshot.danmakuSpeed,
        snapshot.danmakuRows,
        snapshot.danmakuOpacity,
        snapshot.danmakuWindowSec,
    ) {
        liveFont = null
        liveSpeed = null
        liveRows = null
        liveOpacity = null
        liveWindow = null
    }
    val font = (liveFont ?: snapshot.danmakuFont).coerceIn(0, DanmakuPrefs.FONT_LABELS.lastIndex)
    val speed = (liveSpeed ?: snapshot.danmakuSpeed).coerceIn(0, DanmakuPrefs.SPEED_LABELS.lastIndex)
    val rows = (liveRows ?: snapshot.danmakuRows).coerceIn(DanmakuPrefs.ROWS_MIN, DanmakuPrefs.ROWS_MAX)
    val opacity = (liveOpacity ?: snapshot.danmakuOpacity).coerceIn(25, 100)
    val opacityIndex = ((opacity - 25) / 5f).roundToInt().coerceIn(0, DanmakuOpacityOptions.lastIndex)
    val windowSec = DanmakuPrefs.windowSec(liveWindow ?: snapshot.danmakuWindowSec)
    val windowIndex = DanmakuPrefs.WINDOW_SEC_OPTIONS.indexOf(windowSec).coerceAtLeast(0)
    val colorMode = snapshot.danmakuColor.coerceIn(0, 1 + DanmakuColorNames.size)

    SettingsPageScaffold(title = "弹幕设置", onBack = onBack) {
        // 实时预览：直接反映字号、速度、行数、不透明度、颜色与合并数量当前档位。
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp)
                .padding(10.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF07070A)),
            ) {
                DanmakuPreview(
                    fontIndex = font,
                    speedIndex = speed,
                    rows = rows,
                    opacity = opacity,
                    colorMode = colorMode,
                    showCount = snapshot.danmakuShowN,
                )
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0x66000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF0C27A)),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("弹幕预览", color = Color(0xE6FFFFFF), fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                }
                if (!snapshot.danmaku) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color(0x99000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("弹幕已关闭", color = Color(0xD9FFFFFF), fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "字号 ${DanmakuPrefs.FONT_LABELS[font]} · 速度 ${DanmakuPrefs.SPEED_LABELS[speed]} · 共 ${rows} 行 · 不透明度 ${opacity}% · 颜色 ${danmakuColorLabel(colorMode)}",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        SettingsGroup("显示") {
            MobileSwitchRow(
                title = "默认开启弹幕",
                subtitle = "进入播放页时显示弹幕，播放页内仍可随时开关",
                checked = snapshot.danmaku,
                onCheckedChange = { vm.setDanmaku(it) },
            )
        }

        SettingsChoiceCard(
            title = "弹幕颜色",
            subtitle = "默认保留接口原色，也可以统一成一种颜色",
            trailing = danmakuColorLabel(colorMode),
        ) {
            SettingsChips(
                options = listOf("默认", "多彩") + DanmakuColorNames,
                selectedIndex = colorMode,
                onSelect = { vm.setDanmakuColor(it) },
                columns = 5,
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp)
                .padding(vertical = 4.dp),
        ) {
            SettingsStepSlider(
                title = "弹幕字号",
                helper = "正文字号，焦点弹幕会按倍数联动",
                valueIndex = font,
                optionCount = DanmakuPrefs.FONT_LABELS.size,
                labelFor = { DanmakuPrefs.FONT_LABELS[it] },
                onChange = { index ->
                    liveFont = index
                    vm.setDanmakuFont(index, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            SettingsStepSlider(
                title = "弹幕速度",
                helper = "滚动弹幕穿过屏幕的快慢",
                valueIndex = speed,
                optionCount = DanmakuPrefs.SPEED_LABELS.size,
                labelFor = { DanmakuPrefs.SPEED_LABELS[it] },
                onChange = { index ->
                    liveSpeed = index
                    vm.setDanmakuSpeed(index, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            SettingsStepSlider(
                title = "显示行数",
                helper = "同时展示的滚动弹幕轨道数",
                valueIndex = rows - 1,
                optionCount = DanmakuPrefs.ROWS_MAX,
                labelFor = { "${it + 1} 行" },
                onChange = { index ->
                    liveRows = index + 1
                    vm.setDanmakuRows(index + 1, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            SettingsStepSlider(
                title = "不透明度",
                helper = "弹幕整体透明度，越低越不挡画面",
                valueIndex = opacityIndex,
                optionCount = DanmakuOpacityOptions.size,
                labelFor = { "${DanmakuOpacityOptions[it]}%" },
                onChange = { index ->
                    liveOpacity = DanmakuOpacityOptions[index]
                    vm.setDanmakuOpacity(DanmakuOpacityOptions[index], silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
        }

        SettingsGroup("合并与焦点") {
            MobileSwitchRow(
                title = "合并重复弹幕",
                subtitle = "短时间内重复刷屏的文案合并成一条并显示 ×N",
                checked = snapshot.danmakuMergeRepeat,
                onCheckedChange = { vm.setDanmakuMergeRepeat(it) },
            )
            RowDivider()
            SettingsStepSlider(
                title = "统计时间窗",
                helper = "合并去重与焦点峰值共用这个时间窗，越大越容易攒够刷屏条数",
                valueIndex = windowIndex,
                optionCount = DanmakuPrefs.WINDOW_SEC_OPTIONS.size,
                labelFor = { "${DanmakuPrefs.WINDOW_SEC_OPTIONS[it]} 秒" },
                onChange = { index ->
                    val value = DanmakuPrefs.WINDOW_SEC_OPTIONS[index]
                    liveWindow = value
                    vm.setDanmakuWindowSec(value, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            MobileSwitchRow(
                title = "显示合并数量",
                subtitle = "在被合并的滚动弹幕末尾显示 ×N",
                checked = snapshot.danmakuShowN,
                onCheckedChange = { vm.setDanmakuShowN(it) },
            )
            RowDivider()
            MobileSwitchRow(
                title = "刷屏升格为焦点弹幕",
                subtitle = "高频重复的文案在中部定格放大展示",
                checked = snapshot.danmakuFocus,
                onCheckedChange = { vm.setDanmakuFocus(it) },
            )
        }

        // 「刷屏升格为焦点弹幕」未开启时，焦点弹幕的详细设置没有意义，动态隐藏入口。
        if (snapshot.danmakuFocus) {
            SettingsGroup("焦点弹幕样式") {
                SettingsActionRow(
                    title = "焦点弹幕设置",
                    subtitle = "触发条数、定格时长、评论互动、字号、同屏数量、位置、字体色与背景配色",
                    onClick = { subPage = DanmakuSubPage.FOCUS },
                )
            }
        }

        SettingsGroup("屏蔽与重置") {
            SettingsActionRow(
                title = "屏蔽词",
                subtitle = if (snapshot.blockedWords.isEmpty()) {
                    "还没有屏蔽词，命中任意一个词的弹幕都不会显示"
                } else {
                    "已屏蔽 ${snapshot.blockedWords.size} 个词，点击管理"
                },
                onClick = { subPage = DanmakuSubPage.BLOCKED },
            )
            RowDivider()
            SettingsActionRow(
                title = "恢复弹幕默认",
                subtitle = "不透明度、字号、颜色、速度、行数与合并焦点恢复出厂值，屏蔽词不删除",
                onClick = { confirmReset = true },
            )
        }

        Text(
            "以上参数会实时预览，返回播放页后立即生效。",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
            modifier = Modifier.padding(start = 6.dp),
        )
    }

    if (confirmReset) {
        SettingsConfirmDialog(
            title = "恢复弹幕默认",
            message = "弹幕显示效果、合并与焦点规则都会恢复为默认值，屏蔽词不会删除。",
            confirmText = "确认恢复",
            onConfirm = {
                confirmReset = false
                vm.resetDanmakuPreferences()
            },
            onDismiss = { confirmReset = false },
        )
    }
}

/** 焦点弹幕细节设置：触发与节奏、字体与位置、配色，与 TV 端焦点面板逐项对齐。 */
@Composable
private fun FocusDetailSettingsPage(
    snapshot: SettingsSnapshot,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    var liveThreshold by remember { mutableStateOf<Int?>(null) }
    var liveHold by remember { mutableStateOf<Int?>(null) }
    var liveScale by remember { mutableStateOf<Int?>(null) }
    var liveSlots by remember { mutableStateOf<Int?>(null) }
    var liveBgAlpha by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(
        snapshot.danmakuFocusThreshold,
        snapshot.danmakuHoldSteps,
        snapshot.danmakuFocusScale,
        snapshot.danmakuFocusSlots,
        snapshot.danmakuFocusBgAlpha,
    ) {
        liveThreshold = null
        liveHold = null
        liveScale = null
        liveSlots = null
        liveBgAlpha = null
    }
    val threshold = DanmakuPrefs.focusThreshold(liveThreshold ?: snapshot.danmakuFocusThreshold)
    val thresholdIndex = DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS.indexOf(threshold).coerceAtLeast(0)
    val hold = DanmakuPrefs.holdSteps(liveHold ?: snapshot.danmakuHoldSteps)
    val scale = DanmakuPrefs.focusScaleIdx(liveScale ?: snapshot.danmakuFocusScale)
    val slots = DanmakuPrefs.focusSlotsIdx(liveSlots ?: snapshot.danmakuFocusSlots)
    val bgAlpha = DanmakuPrefs.focusBgAlphaIdx(liveBgAlpha ?: snapshot.danmakuFocusBgAlpha)
    val bgOrder = DanmakuPrefs.FOCUS_BG_DISPLAY_ORDER
    val bgLabels = remember { bgOrder.map { DanmakuPrefs.FOCUS_BG_LABELS[it] } }
    val bgSelected = bgOrder.indexOf(DanmakuPrefs.focusBg(snapshot.danmakuFocusBg)).coerceAtLeast(0)

    SettingsPageScaffold(title = "焦点弹幕设置", onBack = onBack) {
        Text(
            "刷屏文案居中放大定格，调出你要的高亮效果；以上参数对普通弹幕无影响。",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Muted,
            modifier = Modifier.padding(start = 6.dp),
        )

        SettingsGroup("触发与节奏") {
            SettingsStepSlider(
                title = "触发条数",
                helper = "滑动窗内峰值达到该条数才显为焦点，越小焦点越多",
                valueIndex = thresholdIndex,
                optionCount = DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS.size,
                labelFor = { DanmakuPrefs.focusThresholdLabel(DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS[it]) },
                onChange = { index ->
                    val value = DanmakuPrefs.FOCUS_THRESHOLD_OPTIONS[index]
                    liveThreshold = value
                    vm.setDanmakuFocusThreshold(value, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            SettingsStepSlider(
                title = "定格时长",
                helper = "焦点弹幕在画面中停留的时长，越长越醒目",
                valueIndex = hold - DanmakuPrefs.HOLD_STEPS_MIN,
                optionCount = DanmakuPrefs.HOLD_STEPS_MAX - DanmakuPrefs.HOLD_STEPS_MIN + 1,
                labelFor = { DanmakuPrefs.holdLabel(it + DanmakuPrefs.HOLD_STEPS_MIN) },
                onChange = { index ->
                    val value = index + DanmakuPrefs.HOLD_STEPS_MIN
                    liveHold = value
                    vm.setDanmakuHoldSteps(value, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            MobileSwitchRow(
                title = "剧集评论参与互动",
                subtitle = "焦点弹幕量少时，用热门剧评补充上屏",
                checked = snapshot.danmakuCommentFocus,
                onCheckedChange = { vm.setDanmakuCommentFocus(it) },
            )
        }

        SettingsGroup("字体与位置") {
            SettingsStepSlider(
                title = "焦点字号",
                helper = "相对普通弹幕字号的倍数，随正文字号联动",
                valueIndex = scale,
                optionCount = DanmakuPrefs.FOCUS_SCALE_OPTIONS.size,
                labelFor = { DanmakuPrefs.focusScaleLabel(it) },
                onChange = { index ->
                    liveScale = index
                    vm.setDanmakuFocusScale(index, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
            RowDivider()
            SettingsStepSlider(
                title = "同屏数量",
                helper = "同时展示的焦点弹幕条数，越多越热闹",
                valueIndex = slots,
                optionCount = DanmakuPrefs.FOCUS_SLOTS_OPTIONS.size,
                labelFor = { DanmakuPrefs.focusSlotsLabel(it) },
                onChange = { index ->
                    liveSlots = index
                    vm.setDanmakuFocusSlots(index, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
        }

        SettingsChoiceCard(
            title = "位置样式",
            subtitle = "四面环绕均衡，随机铺满最热闹也最挡画面",
            trailing = DanmakuPrefs.focusPositionLabel(snapshot.danmakuFocusPosition),
        ) {
            SettingsChips(
                options = DanmakuPrefs.FOCUS_POSITION_LABELS,
                selectedIndex = DanmakuPrefs.focusPosition(snapshot.danmakuFocusPosition),
                onSelect = { vm.setDanmakuFocusPosition(it) },
                columns = 2,
            )
        }

        SettingsChoiceCard(
            title = "字体颜色",
            subtitle = "跟随原色可保留弹幕自身颜色",
            trailing = DanmakuPrefs.FOCUS_FONT_COLOR_LABELS.getOrElse(
                DanmakuPrefs.focusFontColor(snapshot.danmakuFocusFontColor),
            ) { "默认" },
        ) {
            SettingsChips(
                options = DanmakuPrefs.FOCUS_FONT_COLOR_LABELS,
                selectedIndex = DanmakuPrefs.focusFontColor(snapshot.danmakuFocusFontColor),
                onSelect = { vm.setDanmakuFocusFontColor(it) },
                columns = 3,
            )
        }

        SettingsChoiceCard(
            title = "背景配色",
            subtitle = "推荐档同屏多条自动轮换配色，随机每次不同",
            trailing = DanmakuPrefs.FOCUS_BG_LABELS.getOrElse(DanmakuPrefs.focusBg(snapshot.danmakuFocusBg)) { "默认" },
        ) {
            SettingsChips(
                options = bgLabels,
                selectedIndex = bgSelected,
                onSelect = { index -> vm.setDanmakuFocusBg(bgOrder[index]) },
                columns = 4,
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp)
                .padding(vertical = 4.dp),
        ) {
            SettingsStepSlider(
                title = "背景透明度",
                helper = "胶囊底色不透明度，越大底色越实，越小越通透，不影响文字",
                valueIndex = bgAlpha,
                optionCount = DanmakuPrefs.FOCUS_BG_ALPHA_OPTIONS.size,
                labelFor = { DanmakuPrefs.focusBgAlphaLabel(it) },
                onChange = { index ->
                    liveBgAlpha = index
                    vm.setDanmakuFocusBgAlpha(index, silent = true)
                },
                onCommit = { vm.commitSliderSetting() },
            )
        }
    }
}

/** 屏蔽词管理：添加/移除即时生效，命中任意词的弹幕不展示。 */
@Composable
private fun DanmakuBlockedWordsPage(
    words: List<String>,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit() {
        val word = draft.trim()
        if (word.isEmpty()) return
        vm.addBlockedWord(word)
        draft = ""
        focusManager.clearFocus()
        keyboard?.hide()
    }

    SettingsPageScaffold(title = "屏蔽词", onBack = onBack) {
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp)
                .padding(14.dp),
        ) {
            Text("添加屏蔽词", style = MaterialTheme.typography.titleSmall, color = MobileColors.Ink)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            "输入要屏蔽的词",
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
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (draft.isNotBlank()) MobileColors.Accent else MobileColors.Cream)
                        .clickable(enabled = draft.isNotBlank()) { submit() }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "添加",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (draft.isNotBlank()) Color.White else MobileColors.Subtle,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "命中任意一个词的弹幕都不会显示，不区分大小写。",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
            )
        }

        SettingsGroup("已屏蔽（${words.size}）") {
            if (words.isEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text("还没有屏蔽词", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                }
            } else {
                words.forEachIndexed { index, word ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MobileColors.Cream)
                            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            word,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MobileColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { vm.removeBlockedWord(word) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Remove,
                                "取消屏蔽",
                                tint = MobileColors.Muted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (index != words.lastIndex) Spacer(Modifier.height(6.dp))
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** 弹幕预览画面：用 Canvas 绘制几条按当前参数滚动、合并的示例弹幕。 */
@Composable
private fun DanmakuPreview(
    fontIndex: Int,
    speedIndex: Int,
    rows: Int,
    opacity: Int,
    colorMode: Int,
    showCount: Boolean,
) {
    val textMeasurer = rememberTextMeasurer()
    val alpha = opacity.coerceIn(21, 100) / 100f
    val fontSizeSp = when (fontIndex.coerceIn(0, 4)) {
        0 -> 9.5f
        1 -> 11f
        2 -> 12.5f
        3 -> 14.5f
        else -> 16.5f
    }
    val styles = remember(fontSizeSp, alpha, colorMode) {
        List(6) { index ->
            val argb = when (colorMode) {
                0 -> 0xFFFFFFFF
                1 -> DanmakuColorArgb[index % DanmakuColorArgb.size]
                else -> DanmakuColorArgb[(colorMode - 2).coerceIn(0, DanmakuColorArgb.lastIndex)]
            }
            TextStyle(
                color = Color(argb).copy(alpha = alpha),
                fontSize = fontSizeSp.sp,
                fontWeight = FontWeight.Medium,
                shadow = Shadow(color = Color(0xB3000000), offset = Offset(0f, 1.5f), blurRadius = 4f),
            )
        }
    }
    val layouts = remember(styles, showCount) {
        val texts = listOf("这剧情太上头了", "男主好帅啊啊啊", "一集入坑根本停不下来", "前方高能！", "这部真的好看", "笑死我了")
        texts.mapIndexed { index, text ->
            val label = if (showCount && index == 2) "$text ×12" else text
            textMeasurer.measure(AnnotatedString(label), styles[index % styles.size])
        }
    }
    val visibleRows = rows.coerceIn(1, 5)
    val duration = when (speedIndex.coerceIn(0, 4)) {
        0 -> 14000
        1 -> 12000
        2 -> 10000
        3 -> 8200
        else -> 6800
    }
    val transition = rememberInfiniteTransition(label = "danmaku_preview")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "danmaku_progress",
    )
    Canvas(Modifier.fillMaxSize()) {
        if (layouts.isEmpty()) return@Canvas
        val rowHeight = size.height / (visibleRows + 0.8f)
        val topPad = rowHeight * 0.25f
        for (row in 0 until visibleRows) {
            val layout = layouts[row % layouts.size]
            // 每行两条错开相位，形成连续弹幕流。
            for (lane in 0..1) {
                val phase = (row * 0.27f + lane * 0.5f) % 1f
                val t = (progress + phase) % 1f
                val x = size.width - t * (size.width + layout.size.width)
                drawText(layout, topLeft = Offset(x, topPad + row * rowHeight))
            }
        }
    }
}

// ── 存储与重置 ───────────────────────────────────────────────────────────────

@Composable
internal fun StorageSettingsPage(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val update by vm.update.collectAsStateWithLifecycle()
    val rotation by vm.rotation.collectAsStateWithLifecycle()
    var snapshot by remember { mutableStateOf<CacheSnapshot?>(null) }
    var clearing by remember { mutableStateOf<CacheCategory?>(null) }
    var clearingAll by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmClearSearch by remember { mutableStateOf(false) }
    var confirmResetDevice by remember { mutableStateOf(false) }
    var confirmResetRotation by remember { mutableStateOf(false) }
    var showRotation by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }

    val updatesDownloading = update.phase == UpdatePhase.DOWNLOADING || update.phase == UpdatePhase.VERIFYING
    val busy = clearing != null || clearingAll
    val total = snapshot?.totalBytes ?: 0L

    LaunchedEffect(Unit) {
        snapshot = MobileCacheStorage.measure(context)
    }

    fun clearSingle(category: CacheCategory) {
        if (busy) return
        if (category == CacheCategory.UPDATES && updatesDownloading) {
            feedback = "更新包正在下载中，暂不可清理"
            return
        }
        val before = snapshot?.bytesOf(category) ?: 0L
        if (before <= 0L) return
        clearing = category
        scope.launch {
            val next = MobileCacheStorage.clear(
                context,
                category,
                allowUpdatesCleanup = !updatesDownloading,
            )
            snapshot = next
            clearing = null
            val freed = (before - next.bytesOf(category)).coerceAtLeast(0L)
            feedback = "已清理${category.title}（释放 ${MobileCacheStorage.formatBytes(freed)}）"
        }
    }

    fun clearAll() {
        if (busy || total <= 0L) return
        val before = total
        clearingAll = true
        scope.launch {
            val allowUpdates = !updatesDownloading
            val next = MobileCacheStorage.clearAll(context, allowUpdatesCleanup = allowUpdates)
            snapshot = next
            clearingAll = false
            val freed = (before - next.totalBytes).coerceAtLeast(0L)
            feedback = if (allowUpdates) {
                "已清理全部缓存（释放 ${MobileCacheStorage.formatBytes(freed)}）"
            } else {
                "已清理视频、图片与字节码缓存，正在下载的更新包已跳过"
            }
        }
    }

    SettingsPageScaffold(title = "存储与重置", onBack = onBack) {
        // 占用概览卡片：大数字 + 分段占比条 + 图例 + 一键清理 + 结果反馈。
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(24.dp)
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("当前缓存占用", style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (snapshot == null) "计算中…" else MobileCacheStorage.formatBytes(total),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MobileColors.Ink,
                    )
                }
                Box(
                    Modifier
                        .padding(top = 2.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        if (total > 0L) "均可安全清理" else "空间整洁",
                        fontSize = 11.sp,
                        color = MobileColors.Muted,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            val safeTotal = total.coerceAtLeast(1L).toFloat()
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(MobileColors.Cream),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (snapshot != null && total > 0L) {
                    CacheCategory.entries.forEach { category ->
                        val bytes = snapshot!!.bytesOf(category)
                        if (bytes > 0L) {
                            Box(
                                Modifier
                                    .weight((bytes / safeTotal).coerceAtLeast(0.04f))
                                    .fillMaxHeight()
                                    .background(cacheCategoryColor(category)),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            CacheCategory.entries.chunked(2).forEachIndexed { index, rowCategories ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    rowCategories.forEach { category ->
                        Row(
                            Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(cacheCategoryColor(category)),
                            )
                            Text(
                                "${category.shortLabel} ${MobileCacheStorage.formatBytes(snapshot?.bytesOf(category) ?: 0L)}",
                                fontSize = 11.sp,
                                color = MobileColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (rowCategories.size < 2) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(14.dp))

            val canClearAll = snapshot != null && total > 0L && !busy
            val highlightAll = canClearAll || clearingAll
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(23.dp))
                    .background(if (highlightAll) MobileColors.Accent else MobileColors.Cream)
                    .clickable(enabled = canClearAll) { clearAll() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (clearingAll) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(
                        Icons.Rounded.CleaningServices,
                        null,
                        tint = if (canClearAll) Color.White else MobileColors.Subtle,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    when {
                        clearingAll -> "正在清理缓存…"
                        canClearAll -> "一键清理全部缓存（${MobileCacheStorage.formatBytes(total)}）"
                        else -> if (snapshot == null) "统计中…" else "缓存已清空"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (highlightAll) Color.White else MobileColors.Subtle,
                )
            }

            feedback?.let { message ->
                Spacer(Modifier.height(12.dp))
                val (bg, fg) = settingsToneColors(SettingsTone.GREEN)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(bg)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = fg, modifier = Modifier.size(16.dp))
                    Text(message, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // 分类缓存列表：每项可单独清理。
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(22.dp),
        ) {
            CacheCategory.entries.forEachIndexed { index, category ->
                if (index > 0) RowDivider()
                val bytes = snapshot?.bytesOf(category) ?: 0L
                val blockedByDownload = category == CacheCategory.UPDATES && updatesDownloading
                CacheItemRow(
                    title = category.title,
                    subtitle = if (blockedByDownload) "正在下载更新包，暂不可清理" else category.subtitle,
                    bytes = bytes,
                    dotColor = cacheCategoryColor(category),
                    enabled = snapshot != null && !busy && !blockedByDownload && bytes > 0L,
                    clearing = clearing == category,
                    onClear = { clearSingle(category) },
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .mobileCard(18.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.CheckCircle,
                null,
                tint = settingsToneColors(SettingsTone.GREEN).second,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(16.dp),
            )
            Text(
                "清理缓存仅删除临时播放、图片、安装包与字节码文件，不会移除登录状态、收藏与观看记录。",
                color = MobileColors.Muted,
                fontSize = 12.sp,
                lineHeight = 19.sp,
            )
        }

        SettingsGroup("历史与设备") {
            SettingsActionRow(
                title = "清空观看历史",
                subtitle = "删除本机全部观看记录与续播进度，收藏不受影响",
                onClick = { confirmClearHistory = true },
            )
            RowDivider()
            SettingsActionRow(
                title = "清空搜索历史",
                subtitle = "只清除本机保存的搜索词",
                onClick = { confirmClearSearch = true },
            )
            RowDivider()
            SettingsActionRow(
                title = "播放诊断记录",
                subtitle = "查看播放现场记录，支持一键复制或清空",
                onClick = { showDiagnostics = true },
            )
        }

        SettingsGroup("设备身份") {
            SettingsActionRow(
                title = "重置设备身份",
                subtitle = "清除本机设备注册信息，重新注册一台新设备",
                onClick = { confirmResetDevice = true },
            )
            RowDivider()
            SettingsActionRow(
                title = "轮换设备身份",
                subtitle = if (rotation.last != null) {
                    "从云端设备身份池换一台更不易被限制的设备（已用 ${rotation.used} 台，上次 ${rotation.last}）"
                } else {
                    "从云端设备身份池换一台更不易被限制的设备"
                },
                onClick = {
                    vm.resetRotationProgress()
                    showRotation = true
                },
            )
            RowDivider()
            SettingsActionRow(
                title = "重置轮换记录",
                subtitle = "清空已抽过的身份记录，让设备池里的全部身份重新可抽",
                onClick = { confirmResetRotation = true },
            )
        }

        SettingsGroup("播放偏好") {
            SettingsActionRow(
                title = "恢复默认播放偏好",
                subtitle = "倍速、清晰度、弹幕与画面设置，不影响收藏与历史",
                onClick = { confirmReset = true },
            )
        }

        SettingsGroup("危险操作") {
            SettingsActionRow(
                title = "清除全部应用数据",
                subtitle = "收藏、历史、设置、缓存、账号与脚本全部删除，不可恢复",
                danger = true,
                onClick = { confirmWipe = true },
            )
        }
    }

    if (confirmReset) {
        SettingsConfirmDialog(
            title = "恢复默认播放偏好",
            message = "将把倍速、清晰度、弹幕与画面设置恢复为默认值。收藏、观看历史与账号数据不受影响。",
            confirmText = "确认恢复",
            onConfirm = {
                confirmReset = false
                vm.resetPlaybackPreferences()
            },
            onDismiss = { confirmReset = false },
        )
    }
    if (confirmClearHistory) {
        SettingsConfirmDialog(
            title = "清空观看历史",
            message = "将清空本机保存的全部观看记录与续播进度，收藏不受影响。此操作不可恢复。",
            confirmText = "确认清空",
            danger = true,
            onConfirm = {
                confirmClearHistory = false
                vm.clearHistory()
            },
            onDismiss = { confirmClearHistory = false },
        )
    }
    if (confirmClearSearch) {
        SettingsConfirmDialog(
            title = "清空搜索历史",
            message = "清除本机保存的全部搜索词？",
            confirmText = "确认清空",
            onConfirm = {
                confirmClearSearch = false
                vm.clearSearchHistory()
            },
            onDismiss = { confirmClearSearch = false },
        )
    }
    if (confirmResetDevice) {
        SettingsConfirmDialog(
            title = "重置设备身份",
            message = "将清除本机保存的设备注册信息，下次联网时重新注册一台新设备。收藏与观看历史不受影响。确认后应用会自动重启。",
            confirmText = "确认重置",
            onConfirm = {
                confirmResetDevice = false
                vm.resetDeviceIdentity()
            },
            onDismiss = { confirmResetDevice = false },
        )
    }
    if (confirmResetRotation) {
        SettingsConfirmDialog(
            title = "重置轮换记录",
            message = "清空已抽过的身份记录，让云端设备池里的全部身份重新可抽。当前设备身份保持不变。",
            confirmText = "确认重置",
            onConfirm = {
                confirmResetRotation = false
                vm.resetDeviceRotation()
            },
            onDismiss = { confirmResetRotation = false },
        )
    }
    if (confirmWipe) {
        SettingsConfirmDialog(
            title = "清除全部应用数据",
            message = "将清除本机全部应用数据，包括收藏、观看历史、设置、账号、缓存和脚本。应用不会卸载，下次打开会像首次安装一样重新初始化并下载脚本。此操作不可恢复。",
            confirmText = "清除全部数据",
            danger = true,
            onConfirm = {
                confirmWipe = false
                vm.clearAllData()
            },
            onDismiss = { confirmWipe = false },
        )
    }
    if (showRotation) {
        DeviceRotationDialog(
            vm = vm,
            onDismiss = { showRotation = false },
        )
    }
    if (showDiagnostics) {
        DiagnosticsDialog(
            onDismiss = { showDiagnostics = false },
            onCopied = { vm.toast("播放诊断记录已复制") },
        )
    }
}

private val CacheCategory.title: String
    get() = when (this) {
        CacheCategory.MEDIA -> "视频播放缓存"
        CacheCategory.IMAGE -> "封面图片缓存"
        CacheCategory.UPDATES -> "更新安装包"
        CacheCategory.BYTECODE -> "脚本字节码缓存"
    }

private val CacheCategory.shortLabel: String
    get() = when (this) {
        CacheCategory.MEDIA -> "视频"
        CacheCategory.IMAGE -> "图片"
        CacheCategory.UPDATES -> "安装包"
        CacheCategory.BYTECODE -> "脚本"
    }

private val CacheCategory.subtitle: String
    get() = when (this) {
        CacheCategory.MEDIA -> "剧集分段缓冲与预加载文件"
        CacheCategory.IMAGE -> "首页、榜单与收藏剧集封面"
        CacheCategory.UPDATES -> "已下载待安装或残留的 APK"
        CacheCategory.BYTECODE -> "加速脚本启动的编译缓存，清理后自动重建"
    }

private fun CacheSnapshot.bytesOf(category: CacheCategory): Long = when (category) {
    CacheCategory.MEDIA -> mediaBytes
    CacheCategory.IMAGE -> imageBytes
    CacheCategory.UPDATES -> updatesBytes
    CacheCategory.BYTECODE -> bytecodeBytes
}

@Composable
private fun cacheCategoryColor(category: CacheCategory): Color {
    val dark = LocalMobilePalette.current.isDark
    return when (category) {
        CacheCategory.MEDIA -> MobileColors.Accent
        CacheCategory.IMAGE -> if (dark) Color(0xFF8FB4FF) else Color(0xFF3F7BE0)
        CacheCategory.UPDATES -> if (dark) Color(0xFF7FD3B0) else Color(0xFF2E9E6B)
        CacheCategory.BYTECODE -> if (dark) Color(0xFFC6A6FF) else Color(0xFF7A5BD0)
    }
}

@Composable
private fun CacheItemRow(
    title: String,
    subtitle: String,
    bytes: Long,
    dotColor: Color,
    enabled: Boolean,
    clearing: Boolean,
    onClear: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(MobileCacheStorage.formatBytes(bytes), color = MobileColors.Muted, fontSize = 12.sp)
            }
            Text(
                subtitle,
                color = MobileColors.Muted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .clip(CircleShape)
                .background(if (enabled) MobileColors.Cream else Color.Transparent)
                .clickable(enabled = enabled, onClick = onClear)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = when {
                    clearing -> "清理中"
                    bytes > 0L -> "清理"
                    else -> "已清"
                },
                color = if (enabled) MobileColors.Ink else MobileColors.Muted.copy(alpha = 0.65f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** 播放诊断记录弹窗：滚动查看最近几段播放现场，可一键复制或清空。 */
@Composable
private fun DiagnosticsDialog(
    onDismiss: () -> Unit,
    onCopied: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(PlaybackDiagnostics.readAll()) }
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
                    .padding(18.dp),
            ) {
                Text("播放诊断记录", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(6.dp))
                Text(
                    "仅记录播放器运行现场；若上次未正常结束，会保留最后一段记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                val lines = remember(text) { text.lineSequence().toList() }
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Cream)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(lines.size) { lineIndex ->
                        Text(
                            lines[lineIndex],
                            fontSize = 11.sp,
                            color = MobileColors.InkSoft,
                            lineHeight = 16.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(MobileColors.SoftAccent)
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("播放诊断记录", text))
                                onCopied()
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "一键复制",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MobileColors.AccentText,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .clickable {
                            PlaybackDiagnostics.clear()
                            text = "暂无播放诊断记录"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("清空记录", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = MobileColors.Muted)
                }
            }
        }
    }
}

/** 轮换设备身份弹窗：确认 → 加载中 → 完成/自动重启倒计时 → 失败重试。 */
@Composable
private fun DeviceRotationDialog(
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val progress by vm.rotationProgress.collectAsStateWithLifecycle()
    val countdown by vm.rotationRestartCountdown.collectAsStateWithLifecycle()
    val busy = progress is AppViewModel.RotationProgress.Loading ||
        progress is AppViewModel.RotationProgress.Success
    val message = when (val p = progress) {
        is AppViewModel.RotationProgress.Idle ->
            "将从云端设备身份池挑一个更不容易被接口限制的设备身份。重启应用后生效，收藏与观看历史不受影响。"
        is AppViewModel.RotationProgress.Loading ->
            "正在从云端设备身份池挑一个更不容易被限制的设备身份，请稍候…"
        is AppViewModel.RotationProgress.Success ->
            "${p.message}\n轮换设备身份成功，${countdown} 秒后自动重启，或点「完成」立即重启"
        is AppViewModel.RotationProgress.Failure ->
            "轮换失败：${p.message}\n可重试，或关闭后检查网络。"
    }
    val confirmText = when (progress) {
        is AppViewModel.RotationProgress.Idle -> "确认"
        is AppViewModel.RotationProgress.Loading -> "加载中…"
        is AppViewModel.RotationProgress.Success -> if (countdown > 0) "完成($countdown)" else "完成"
        is AppViewModel.RotationProgress.Failure -> "重试"
    }
    val confirmEnabled = when (progress) {
        is AppViewModel.RotationProgress.Idle,
        is AppViewModel.RotationProgress.Failure -> true
        is AppViewModel.RotationProgress.Success -> countdown >= 0
        is AppViewModel.RotationProgress.Loading -> false
    }
    val dismissText = when (progress) {
        is AppViewModel.RotationProgress.Idle -> "取消"
        is AppViewModel.RotationProgress.Failure -> "关闭"
        else -> null
    }
    fun closeIfAllowed() {
        if (busy) return
        onDismiss()
        vm.resetRotationProgress()
    }
    Dialog(
        onDismissRequest = { closeIfAllowed() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(22.dp),
            ) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(
                            when (progress) {
                                is AppViewModel.RotationProgress.Failure -> MobileColors.Danger.copy(alpha = 0.14f)
                                is AppViewModel.RotationProgress.Success -> settingsToneColors(SettingsTone.GREEN).first
                                else -> MobileColors.SoftAccent
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    when (progress) {
                        is AppViewModel.RotationProgress.Loading -> CircularProgressIndicator(
                            Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = MobileColors.Accent,
                        )
                        is AppViewModel.RotationProgress.Success -> Icon(
                            Icons.Rounded.CheckCircle,
                            null,
                            tint = settingsToneColors(SettingsTone.GREEN).second,
                            modifier = Modifier.size(24.dp),
                        )
                        is AppViewModel.RotationProgress.Failure -> Icon(
                            Icons.Rounded.WarningAmber,
                            null,
                            tint = MobileColors.Danger,
                            modifier = Modifier.size(24.dp),
                        )
                        is AppViewModel.RotationProgress.Idle -> Icon(
                            Icons.Rounded.SwapVert,
                            null,
                            tint = MobileColors.Accent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("轮换设备身份", style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (dismissText != null) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(23.dp))
                                .border(1.dp, MobileColors.Line, RoundedCornerShape(23.dp))
                                .clickable { closeIfAllowed() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(dismissText, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MobileColors.Ink)
                        }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(23.dp))
                            .background(if (confirmEnabled) MobileColors.Accent else MobileColors.Cream)
                            .clickable(enabled = confirmEnabled) {
                                when (progress) {
                                    is AppViewModel.RotationProgress.Idle,
                                    is AppViewModel.RotationProgress.Failure -> vm.rotateDeviceIdentity()
                                    is AppViewModel.RotationProgress.Success -> vm.restartForRotation()
                                    is AppViewModel.RotationProgress.Loading -> Unit
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            confirmText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (confirmEnabled) Color.White else MobileColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) MobileColors.Danger else MobileColors.Ink,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            null,
            tint = if (danger) MobileColors.Danger.copy(alpha = 0.7f) else MobileColors.Subtle,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ── 关于与更新 ───────────────────────────────────────────────────────────────

@Composable
internal fun AboutSettingsPage(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val update by vm.update.collectAsStateWithLifecycle()
    var showSoftwareInfo by remember { mutableStateOf(false) }
    var showComponents by remember { mutableStateOf(false) }
    SettingsPageScaffold(title = "关于与更新", onBack = onBack) {
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(24.dp)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(66.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MobileColors.SoftAccent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayCircle,
                    null,
                    tint = MobileColors.Accent,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text("红果TV", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MobileColors.Ink)
            Spacer(Modifier.height(4.dp))
            Text(
                "手机 · 电视 单包自适应",
                style = MaterialTheme.typography.bodySmall,
                color = MobileColors.Muted,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MobileColors.InkSoft,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MobileColors.Cream)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            )
        }

        SettingsGroup("更新") {
            SettingsValueRow(
                title = "检查更新",
                value = updateStatusLabel(update),
                onClick = { vm.openUpdateDialog() },
            )
        }

        // 接口状态与版本：从「网络」页迁移至检查更新下方，复用同一套自包含区块。
        ApiStatusSection(vm)

        SettingsGroup("关于") {
            SettingsActionRow(
                title = "软件说明",
                subtitle = "免责声明与使用须知",
                onClick = { showSoftwareInfo = true },
            )
            RowDivider()
            SettingsActionRow(
                title = "组件列表",
                subtitle = "开源组件、版本与许可详情",
                onClick = { showComponents = true },
            )
            RowDivider()
            SettingsActionRow(
                title = "开源许可",
                subtitle = "GPL-3.0-only · 点击访问仓库",
                onClick = {
                    val url = "https://github.com/xycvip/HongGuoTV"
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val opened = runCatching { context.startActivity(intent) }.isSuccess
                    if (!opened) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("仓库地址", url))
                        vm.toast("无法打开浏览器，仓库地址已复制")
                    }
                },
            )
        }

        SettingsGroup("说明") {
            AboutNoteRow("收藏、观看历史与播放偏好保存在本机。")
            RowDivider()
            AboutNoteRow("登录红果账号后，可在账号面板手动开启云同步。")
            RowDivider()
            AboutNoteRow("电视端与手机端共用同一安装包，启动时按设备形态自动切换界面。")
        }

        Text(
            "红果TV 手机版 ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = MobileColors.Subtle,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }

    if (showSoftwareInfo) {
        MobileSoftwareInfoDialog(onDismiss = { showSoftwareInfo = false })
    }
    if (showComponents) {
        MobileComponentsDialog(onDismiss = { showComponents = false })
    }
}

@Composable
private fun AboutNoteRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(MobileColors.Accent.copy(alpha = 0.65f)),
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MobileColors.InkSoft)
    }
}

private fun updateStatusLabel(state: UpdateUiState): String = when (state.phase) {
    UpdatePhase.CHECKING -> "检查中…"
    UpdatePhase.AVAILABLE -> "发现 ${state.update?.versionName.orEmpty()}"
    UpdatePhase.DOWNLOADING -> "下载中 ${state.progress}%"
    UpdatePhase.VERIFYING -> "校验中…"
    UpdatePhase.READY -> "安装包已就绪"
    UpdatePhase.UP_TO_DATE -> "已是最新"
    UpdatePhase.ERROR -> "检查失败"
    UpdatePhase.IDLE -> "点击检查"
}

// ── 通用控件 ─────────────────────────────────────────────────────────────────

/** 带标题/说明/当前档位的整行滑块，用于弹幕参数等离散档位设置。 */
@Composable
internal fun SettingsStepSlider(
    title: String,
    helper: String?,
    valueIndex: Int,
    optionCount: Int,
    labelFor: (Int) -> String,
    onChange: (Int) -> Unit,
    onCommit: () -> Unit,
) {
    val maxIndex = (optionCount - 1).coerceAtLeast(1)
    val safeIndex = valueIndex.coerceIn(0, maxIndex)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MobileColors.Ink)
                if (!helper.isNullOrBlank()) {
                    Text(helper, style = MaterialTheme.typography.bodySmall, color = MobileColors.Muted)
                }
            }
            Text(
                labelFor(safeIndex),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MobileColors.AccentText,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MobileColors.SoftAccent)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
        SettingsIndexSlider(
            valueIndex = safeIndex,
            optionCount = optionCount,
            onChange = onChange,
            onCommit = onCommit,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

/** 离散档位滑块：拖动时按最近档位回调，松手提交；档位圆点隐藏，保持轨道干净。 */
@Composable
internal fun SettingsIndexSlider(
    valueIndex: Int,
    optionCount: Int,
    onChange: (Int) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxIndex = (optionCount - 1).coerceAtLeast(1)
    var drag by remember { mutableStateOf<Float?>(null) }
    var lastSent by remember { mutableIntStateOf(-1) }
    val shown = drag ?: valueIndex.coerceIn(0, maxIndex).toFloat()
    Slider(
        value = shown,
        onValueChange = { raw ->
            drag = raw
            val idx = raw.roundToInt().coerceIn(0, maxIndex)
            if (idx != lastSent) {
                lastSent = idx
                onChange(idx)
            }
        },
        onValueChangeFinished = {
            val idx = (drag ?: valueIndex.toFloat()).roundToInt().coerceIn(0, maxIndex)
            drag = null
            lastSent = -1
            onChange(idx)
            onCommit()
        },
        valueRange = 0f..maxIndex.toFloat(),
        steps = (optionCount - 2).coerceAtLeast(0),
        colors = SliderDefaults.colors(
            thumbColor = MobileColors.Accent,
            activeTrackColor = MobileColors.Accent,
            inactiveTrackColor = MobileColors.Line,
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent,
            disabledThumbColor = MobileColors.Subtle,
            disabledActiveTrackColor = MobileColors.Line,
            disabledInactiveTrackColor = MobileColors.Line,
            disabledActiveTickColor = Color.Transparent,
            disabledInactiveTickColor = Color.Transparent,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** 二次确认弹窗：危险操作使用红色图标与确认按钮。 */
@Composable
internal fun SettingsConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MobileColors.Card)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(26.dp))
                    .padding(22.dp),
            ) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (danger) MobileColors.Danger.copy(alpha = 0.14f) else MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (danger) Icons.Rounded.WarningAmber else Icons.Rounded.RestartAlt,
                        null,
                        tint = if (danger) MobileColors.Danger else MobileColors.Accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(title, style = MaterialTheme.typography.titleLarge, color = MobileColors.Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MobileColors.Muted,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(18.dp))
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
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MobileColors.Ink)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(23.dp))
                            .background(if (danger) MobileColors.Danger else MobileColors.Accent)
                            .clickable(onClick = onConfirm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            confirmText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
