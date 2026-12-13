// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.hongguotv.nativeapp.ui.data.IdleStage

/**
 * 无人观看当前阶段（正常 / 变暗）。
 *
 * 主窗口的遮罩盖不到弹窗：Compose 的 Dialog 是独立 Window，绘制在主窗口之上。
 * 用这个 Local 把阶段带进自绘弹窗，让它们跟着变暗，整屏观感一致——
 * 预约弹窗停在剧终画面时同样会被压暗。
 *
 * 只影响显示，不参与任何电源/休眠决策。
 */
val LocalIdleStage = compositionLocalOf { IdleStage.NONE }

/**
 * 弹窗内的按键唤醒回调。
 *
 * 变暗时按键走的是 Dialog 自己的 Window，Activity.dispatchKeyEvent 收不到，
 * 没有这条通道，预约弹窗停在暗屏上按什么都没反应。由 Activity 在 setContent 里提供。
 */
val LocalIdleWakeup = compositionLocalOf<() -> Unit> { {} }

/**
 * 音量类按键：不属于界面操作，唤醒时点亮的同时照常生效。
 * 吞掉它们会让「调音量」变成按两次，而屏幕上本来就有系统音量条反馈。
 */
internal val AudioKeyCodes = intArrayOf(
    android.view.KeyEvent.KEYCODE_VOLUME_UP,
    android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
    android.view.KeyEvent.KEYCODE_VOLUME_MUTE,
)

/**
 * 无人观看遮罩：盖在整个应用之上（所有页面），但盖不到 Dialog 自己的 Window。
 * 变暗阶段半透明压暗；纯绘制层——不设焦点、不拦按键。
 *
 * 动画只在自身重组，不带动下面的页面。
 */
@Composable
fun IdleStageOverlay(stage: IdleStage, modifier: Modifier = Modifier) {
    val alpha by animateFloatAsState(
        targetValue = stage.maskAlpha(),
        animationSpec = tween(1500),
        label = "idleStageOverlay",
    )
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = alpha)))
}

/**
 * 自绘弹窗（Dialog / ChoiceDialog 等独立 Window）专用修饰符：
 * 跟随全局阶段压暗，并在任意按键/点击时把交互回报给 Activity。
 *
 * 变暗时的第一下输入在这里被消费，不交给按钮——画面暗着看不清焦点，
 * 按一下确定就把预约提交了。这一下只负责点亮，第二次输入才正常生效。
 *
 * 按键和触摸都要拦：Dialog 是自己的 Window，Activity.dispatchKeyEvent 与
 * dispatchTouchEvent 都收不到它的事件，这条通道是弹窗唯一的唤醒路径。
 */
@Composable
fun Modifier.idleAware(): Modifier {
    val stage = LocalIdleStage.current
    val wakeup = LocalIdleWakeup.current
    val alpha by animateFloatAsState(
        targetValue = stage.maskAlpha(),
        animationSpec = tween(1500),
        label = "idleAwareDialog",
    )
    return this
        .onPreviewKeyEvent {
            val wasIdle = stage != IdleStage.NONE
            wakeup()
            // 音量键与主窗口保持一致：点亮归点亮，音量照常调。
            wasIdle && it.nativeKeyEvent.keyCode !in AudioKeyCodes
        }
        .pointerInput(stage) {
            if (stage == IdleStage.NONE) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) {
                        wakeup()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
        .drawWithContent {
            drawContent()
            if (alpha > 0.001f) drawRect(Color.Black.copy(alpha = alpha))
        }
}

private fun IdleStage.maskAlpha(): Float = when (this) {
    IdleStage.NONE -> 0f
    // 压暗遮罩：与窗口亮度一起调暗。0.75 black 叠加 0.16 窗口亮度，画面仅透出约 4%，
    // 隐约可见但不刺眼；仍保留轮廓，不做纯黑（纯黑会被误判为崩屏/电视坏）。
    IdleStage.DIM -> 0.75f
}
