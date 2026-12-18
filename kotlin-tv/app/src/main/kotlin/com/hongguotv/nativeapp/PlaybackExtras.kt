// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context

/**
 * 电视端本地播放增强设置：弹幕屏蔽词与遥控器按键。
 * 设置保存在本机。
 */
class PlaybackExtras(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 弹幕屏蔽词：命中任意一个即不展示该条弹幕。 */
    var blockedWords: Set<String>
        get() = prefs.getStringSet(KEY_BLOCKED, DEFAULT_BLOCKED)?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        set(value) { prefs.edit().putStringSet(KEY_BLOCKED, value.map { it.trim() }.filter { it.isNotEmpty() }.toSet()).apply() }

    fun blocks(text: String) = blockedWords.any { it.isNotEmpty() && text.contains(it, ignoreCase = true) }

    /**
     * 启动落地目标：五个内置 tab（存 Tab.name）／推荐放映／搜索／投播／外部应用快捷方式（shortcut:<id>）。
     * 存字符串而非枚举，兼容外部应用这种动态目标，老值也不会错位。
     *
     * 默认「推荐放映」：开机直接进选剧画面，不再先闪一下首页。只对**没改过**这一项的用户生效
     * （改过的人 prefs 里已落盘，保持自己的选择）。
     */
    var startupTarget: String
        get() = prefs.getString(KEY_STARTUP_TARGET, STARTUP_DEFAULT) ?: STARTUP_DEFAULT
        set(value) { prefs.edit().putString(KEY_STARTUP_TARGET, value).apply() }

    /** 无感连播：开启时第二个播放器预渲染下一集首帧并接管；关闭时同一播放器用 playlist 预载下一集。 */
    var seamlessPlayback: Boolean
        get() = prefs.getBoolean(KEY_SEAMLESS, false)
        set(value) { prefs.edit().putBoolean(KEY_SEAMLESS, value).apply() }

    /** 返回桌面时自动进入画中画（小窗继续播放）。 */
    var autoPictureInPicture: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PIP, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_PIP, value).apply() }

    /** 后台播放（息屏听剧）：切到后台/锁屏时继续播放声音，并显示通知栏与锁屏播控。 */
    var backgroundPlayback: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_PLAYBACK, false)
        set(value) { prefs.edit().putBoolean(KEY_BACKGROUND_PLAYBACK, value).apply() }

    /** 竖屏播放时默认隐藏状态栏（可双指捏合临时切换沉浸模式）。 */
    var portraitHideStatusBar: Boolean
        get() = prefs.getBoolean(KEY_PORTRAIT_HIDE_STATUS, false)
        set(value) { prefs.edit().putBoolean(KEY_PORTRAIT_HIDE_STATUS, value).apply() }

    /**
     * 长按画面（及长按下滑锁定）的加速倍率：2× 或 3×，默认 2×。
     * 只是本次长按/会话锁定的目标倍速，不改写用户的默认倍速设置。
     */
    var longPressSpeed: Float
        get() = prefs.getFloat(KEY_LONG_PRESS_SPEED, 2f).takeIf { it in LONG_PRESS_SPEEDS } ?: 2f
        set(value) { prefs.edit().putFloat(KEY_LONG_PRESS_SPEED, if (value in LONG_PRESS_SPEEDS) value else 2f).apply() }

    /** 横屏手势配置：左/中/右三栏上下滑动与横向滑动的动作。 */
    val playerGestures: PlayerGestureSettings
        get() = PlayerGestureSettings.fromStored(
            left = prefs.getString(KEY_GESTURE_LEFT, null),
            middle = prefs.getString(KEY_GESTURE_MIDDLE, null),
            right = prefs.getString(KEY_GESTURE_RIGHT, null),
            horizontal = prefs.getString(KEY_GESTURE_HORIZONTAL, null),
        )

    fun setPlayerGestures(next: PlayerGestureSettings) {
        prefs.edit()
            .putString(KEY_GESTURE_LEFT, next.leftVertical.key)
            .putString(KEY_GESTURE_MIDDLE, next.middleVertical.key)
            .putString(KEY_GESTURE_RIGHT, next.rightVertical.key)
            .putString(KEY_GESTURE_HORIZONTAL, next.horizontal.key)
            .apply()
    }

    /** 单击/双击画面的动作配置。 */
    val tapGestures: TapGestureSettings
        get() = TapGestureSettings.fromStored(
            single = prefs.getString(KEY_TAP_SINGLE, null),
            double = prefs.getString(KEY_TAP_DOUBLE, null),
        )

    fun setTapGestures(next: TapGestureSettings) {
        prefs.edit()
            .putString(KEY_TAP_SINGLE, next.singleTap.key)
            .putString(KEY_TAP_DOUBLE, next.doubleTap.key)
            .apply()
    }

    /** 首页/剧场每行海报数，0 表示按屏幕宽度自动。 */
    var posterColumns: Int
        get() = prefs.getInt(KEY_POSTER_COLUMNS, 0).coerceIn(0, 8)
        set(value) { prefs.edit().putInt(KEY_POSTER_COLUMNS, value.coerceIn(0, 8)).apply() }

    /**
     * 首页大海报的取数来源（综合 / 真人剧 / 漫剧 / AI 剧）。
     * 存字符串而非序号，后续新增来源时老值不会错位。
     */
    var heroSource: String
        get() = prefs.getString(KEY_HERO_SOURCE, HeroSource.MIXED.storedValue) ?: HeroSource.MIXED.storedValue
        set(value) { prefs.edit().putString(KEY_HERO_SOURCE, HeroSource.fromStored(value).storedValue).apply() }

    /** 弹幕颜色：0 默认、1 多彩、2..9 固定色。 */
    var danmakuColorMode: Int
        get() = prefs.getInt(KEY_DANMAKU_COLOR, 0).coerceIn(0, 9)
        set(value) { prefs.edit().putInt(KEY_DANMAKU_COLOR, value.coerceIn(0, 9)).apply() }

    /** 遥控器左右短按的快进步长（秒）。 */
    var seekStepSeconds: Int
        get() = prefs.getInt(KEY_SEEK_STEP, 10).takeIf { it in SEEK_STEPS } ?: 10
        set(value) { prefs.edit().putInt(KEY_SEEK_STEP, value).apply() }

    /** 首页指示灯点按后的响应：默认直接进入推荐放映，也可切换为看网络状态。 */
    var homeIndicatorAction: String
        get() = prefs.getString(KEY_HOME_INDICATOR, INDICATOR_RECOMMEND)
            ?.takeIf { it in HOME_INDICATOR_ACTIONS } ?: INDICATOR_RECOMMEND
        set(value) { prefs.edit().putString(KEY_HOME_INDICATOR, value.takeIf { it in HOME_INDICATOR_ACTIONS } ?: INDICATOR_RECOMMEND).apply() }

    private fun remoteAction(key: String, fallback: String) =
        prefs.getString(key, fallback)?.takeIf { it in REMOTE_ACTIONS } ?: fallback

    var remoteUpAction: String
        get() = remoteAction(KEY_REMOTE_UP, REMOTE_PREVIOUS)
        set(value) { prefs.edit().putString(KEY_REMOTE_UP, value.takeIf { it in REMOTE_ACTIONS } ?: REMOTE_NONE).apply() }

    var remoteDownAction: String
        get() = remoteAction(KEY_REMOTE_DOWN, REMOTE_NEXT)
        set(value) { prefs.edit().putString(KEY_REMOTE_DOWN, value.takeIf { it in REMOTE_ACTIONS } ?: REMOTE_NONE).apply() }

    var remoteConfirmAction: String
        get() = remoteAction(KEY_REMOTE_CONFIRM, REMOTE_PLAY_PAUSE)
        set(value) { prefs.edit().putString(KEY_REMOTE_CONFIRM, value.takeIf { it in REMOTE_ACTIONS } ?: REMOTE_NONE).apply() }

    var remoteMenuAction: String
        get() = remoteAction(KEY_REMOTE_MENU, REMOTE_MENU)
        set(value) { prefs.edit().putString(KEY_REMOTE_MENU, value.takeIf { it in REMOTE_ACTIONS } ?: REMOTE_NONE).apply() }

    companion object {
        private const val PREFS = "playback-extras-v1"
        private const val KEY_BLOCKED = "blockedWords"
        private const val KEY_SEEK_STEP = "seekStepSeconds"
        private const val KEY_REMOTE_UP = "remoteUpAction"
        private const val KEY_REMOTE_DOWN = "remoteDownAction"
        private const val KEY_REMOTE_CONFIRM = "remoteConfirmAction"
        private const val KEY_REMOTE_MENU = "remoteMenuAction"
        private const val KEY_STARTUP_TARGET = "startupTarget"
        private const val KEY_SEAMLESS = "seamlessPlayback"
        private const val KEY_AUTO_PIP = "autoPictureInPicture"
        private const val KEY_BACKGROUND_PLAYBACK = "backgroundPlayback"
        private const val KEY_PORTRAIT_HIDE_STATUS = "portraitHideStatusBar"
        private const val KEY_LONG_PRESS_SPEED = "longPressSpeed"
        /** 长按加速可选倍率：设置页与播放器提示共用，避免两处对不上。 */
        val LONG_PRESS_SPEEDS = listOf(2f, 3f)
        private const val KEY_GESTURE_LEFT = "gestureLeftVertical"
        private const val KEY_GESTURE_MIDDLE = "gestureMiddleVertical"
        private const val KEY_GESTURE_RIGHT = "gestureRightVertical"
        private const val KEY_GESTURE_HORIZONTAL = "gestureHorizontal"
        private const val KEY_TAP_SINGLE = "tapGestureSingle"
        private const val KEY_TAP_DOUBLE = "tapGestureDouble"
        private const val KEY_POSTER_COLUMNS = "posterColumns"
        private const val KEY_HERO_SOURCE = "heroSource"
        private const val KEY_DANMAKU_COLOR = "danmakuColorMode"
        private const val KEY_HOME_INDICATOR = "homeIndicatorAction"
        const val INDICATOR_NETWORK = "network"
        const val INDICATOR_RECOMMEND = "recommend"
        private val HOME_INDICATOR_ACTIONS = listOf(INDICATOR_NETWORK, INDICATOR_RECOMMEND)

        // ---- 启动落地目标 ----
        // 内置 tab 直接用 Tab.name（HOME/THEATER/RANK/LIBRARY/SETTINGS）；下面是非 tab 目标。
        const val STARTUP_RECOMMEND = "RECOMMEND"
        const val STARTUP_SEARCH = "SEARCH"
        const val STARTUP_CAST = "CAST"
        const val STARTUP_SHORTCUT_PREFIX = "shortcut:"
        const val STARTUP_HOME = "HOME"
        /** 未设置过启动页时的落地目标。 */
        const val STARTUP_DEFAULT = STARTUP_RECOMMEND

        const val REMOTE_PREVIOUS = "previous"
        const val REMOTE_NEXT = "next"
        const val REMOTE_MENU = "menu"
        const val REMOTE_COMMENTS = "comments"
        const val REMOTE_PLAY_PAUSE = "play_pause"
        const val REMOTE_EPISODES = "episodes"
        const val REMOTE_SLEEP_TIMER = "sleep_timer"
        const val REMOTE_NONE = "none"
        private val REMOTE_ACTIONS = listOf(
            REMOTE_PREVIOUS, REMOTE_NEXT, REMOTE_MENU, REMOTE_COMMENTS,
            REMOTE_PLAY_PAUSE, REMOTE_EPISODES, REMOTE_SLEEP_TIMER, REMOTE_NONE
        )
        val SEEK_STEPS = listOf(10, 15, 30, 60)
        private val DEFAULT_BLOCKED = setOf("加群", "微信", "公众号", "QQ群")

        /** 遥控器动作的标准文案：设置页的下拉项和播放器提示共用，避免两处对不上。 */
        val REMOTE_ACTION_LABELS: List<Pair<String, String>> = listOf(
            REMOTE_PREVIOUS to "上一集",
            REMOTE_NEXT to "下一集",
            REMOTE_PLAY_PAUSE to "播放 / 暂停",
            REMOTE_EPISODES to "打开选集",
            REMOTE_COMMENTS to "弹幕开关",
            REMOTE_MENU to "打开播放设置",
            REMOTE_SLEEP_TIMER to "定时关闭",
            REMOTE_NONE to "无操作",
        )

        fun actionLabel(action: String): String =
            REMOTE_ACTION_LABELS.firstOrNull { it.first == action }?.second ?: "无操作"

        /** 首页指示灯点按行为的高级文案，设置项与摘要共用。 */
        val HOME_INDICATOR_LABELS: List<Pair<String, String>> = listOf(
            INDICATOR_RECOMMEND to "开启推荐放映",
            INDICATOR_NETWORK to "查看链路状态",
        )

        fun homeIndicatorLabel(action: String): String =
            HOME_INDICATOR_LABELS.firstOrNull { it.first == action }?.second ?: "查看链路状态"

        /**
         * 播放器右下角的按键提示。完全由用户设置推导，设置一改这里就跟着变，
         * 不再是一句写死的「左右快进 · 确定暂停 · 下键选集」。
         */
        fun remoteHintLines(
            up: String,
            down: String,
            menu: String,
            seekSeconds: Int,
        ): List<String> {
            val first = buildList {
                add("左右 ±${seekSeconds}s")
                if (up != REMOTE_NONE) add("上 ${actionLabel(up)}")
                if (down != REMOTE_NONE) add("下 ${actionLabel(down)}")
            }
            val second = buildList {
                if (menu != REMOTE_NONE) add("菜单 ${actionLabel(menu)}")
            }
            return listOfNotNull(
                first.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                second.takeIf { it.isNotEmpty() }?.joinToString(" · "),
            )
        }

        /** 播放器按钮行里的单行简化提示：并入按钮行时只占一行，动作名压到最短。 */
        fun remoteHintSingle(
            up: String,
            down: String,
            menu: String,
            seekSeconds: Int,
        ): String {
            fun short(action: String): String = when (action) {
                REMOTE_PLAY_PAUSE -> "播放"
                REMOTE_EPISODES -> "选集"
                REMOTE_COMMENTS -> "弹幕"
                REMOTE_MENU -> "设置"
                REMOTE_SLEEP_TIMER -> "定时"
                REMOTE_PREVIOUS -> "上集"
                REMOTE_NEXT -> "下集"
                else -> actionLabel(action)
            }
            fun isCut(action: String) = action == REMOTE_PREVIOUS || action == REMOTE_NEXT
            val parts = buildList {
                // 左右键固定快退/快进（左=快退、右=快进）；步长仍由设置控制，但提示里不再显示秒数，整行更短。
                add("左/右 快退快进")
                // 上下键都配成切集时合并成「上/下 切集」，否则各自按配置显示，避免文案与实际按键不符。
                if (up != REMOTE_NONE && down != REMOTE_NONE && isCut(up) && isCut(down)) {
                    add("上/下 切集")
                } else {
                    if (up != REMOTE_NONE) add("上 ${short(up)}")
                    if (down != REMOTE_NONE) add("下 ${short(down)}")
                }
                // 确定键提示已移除：播放器有显式的播放/暂停主键，无需在文字提示里再占一段。
                if (menu != REMOTE_NONE) add("菜单 ${short(menu)}")
            }
            return parts.joinToString(" · ")
        }
    }
}
