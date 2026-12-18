// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

/** 横屏上下滑动可配置的动作。 */
enum class LandscapeVerticalGesture(val key: String, val label: String) {
    BRIGHTNESS("brightness", "调节亮度"),
    VOLUME("volume", "调节音量"),
    SWITCH_EPISODE("switch_episode", "切换剧集"),
    NONE("none", "关闭");

    companion object {
        fun fromKey(key: String?, default: LandscapeVerticalGesture): LandscapeVerticalGesture =
            entries.firstOrNull { it.key == key } ?: default
    }
}

/** 横屏直接左右滑动的动作。 */
enum class LandscapeHorizontalGesture(val key: String, val label: String) {
    SEEK("seek", "调节进度"),
    NONE("none", "关闭");

    companion object {
        fun fromKey(key: String?, default: LandscapeHorizontalGesture): LandscapeHorizontalGesture =
            entries.firstOrNull { it.key == key } ?: default
    }
}

/** 单击/双击画面可配置的动作。 */
enum class TapGestureAction(val key: String, val label: String) {
    PLAY_PAUSE("play_pause", "暂停 / 播放"),
    TOGGLE_CONTROLS("toggle_controls", "唤醒播控 / 关闭播控"),
    ;

    companion object {
        fun fromKey(key: String?, default: TapGestureAction): TapGestureAction =
            entries.firstOrNull { it.key == key } ?: default
    }
}

/** 轻点手势配置：单击、双击分别绑定一个动作。默认沿用原行为（单击切换播控、双击暂停/播放）。 */
data class TapGestureSettings(
    val singleTap: TapGestureAction = TapGestureAction.TOGGLE_CONTROLS,
    val doubleTap: TapGestureAction = TapGestureAction.PLAY_PAUSE,
) {
    companion object {
        fun fromStored(single: String?, double: String?): TapGestureSettings {
            val defaults = TapGestureSettings()
            return TapGestureSettings(
                singleTap = TapGestureAction.fromKey(single, defaults.singleTap),
                doubleTap = TapGestureAction.fromKey(double, defaults.doubleTap),
            )
        }
    }
}

/** 横屏手势区域：左侧、中间、右侧三栏。 */
enum class GestureZone { LEFT, MIDDLE, RIGHT }

/**
 * 横屏手势配置：左/中/右三栏的上下滑动与横向滑动分别可配置。
 * 竖屏保持原有的上下滑切集不变。
 */
data class PlayerGestureSettings(
    val leftVertical: LandscapeVerticalGesture = LandscapeVerticalGesture.BRIGHTNESS,
    val middleVertical: LandscapeVerticalGesture = LandscapeVerticalGesture.SWITCH_EPISODE,
    val rightVertical: LandscapeVerticalGesture = LandscapeVerticalGesture.VOLUME,
    val horizontal: LandscapeHorizontalGesture = LandscapeHorizontalGesture.SEEK,
) {
    fun verticalAt(zone: GestureZone): LandscapeVerticalGesture = when (zone) {
        GestureZone.LEFT -> leftVertical
        GestureZone.MIDDLE -> middleVertical
        GestureZone.RIGHT -> rightVertical
    }

    fun withVertical(zone: GestureZone, gesture: LandscapeVerticalGesture): PlayerGestureSettings = when (zone) {
        GestureZone.LEFT -> copy(leftVertical = gesture)
        GestureZone.MIDDLE -> copy(middleVertical = gesture)
        GestureZone.RIGHT -> copy(rightVertical = gesture)
    }

    companion object {
        fun fromStored(
            left: String?,
            middle: String?,
            right: String?,
            horizontal: String?,
        ): PlayerGestureSettings {
            val defaults = PlayerGestureSettings()
            val disabled = LandscapeVerticalGesture.NONE.key
            val middleDefault = if (left == disabled && right == disabled) {
                LandscapeVerticalGesture.NONE
            } else {
                defaults.middleVertical
            }
            return PlayerGestureSettings(
                leftVertical = LandscapeVerticalGesture.fromKey(left, defaults.leftVertical),
                middleVertical = LandscapeVerticalGesture.fromKey(middle, middleDefault),
                rightVertical = LandscapeVerticalGesture.fromKey(right, defaults.rightVertical),
                horizontal = LandscapeHorizontalGesture.fromKey(horizontal, defaults.horizontal),
            )
        }
    }
}
