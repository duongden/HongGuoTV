// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * User-tunable bullet-comment (弹幕) rendering preferences. Values persist as plain ints in
 * backups and on disk, so every write must pass through these normalizers; both player UIs
 * share the same labels and rendering scales from here.
 */
object DanmakuPrefs {
    const val OPACITY_MIN = 21
    const val OPACITY_MAX = 100
    const val OPACITY_DEFAULT = 100
    const val FONT_DEFAULT = 2
    const val SPEED_DEFAULT = 2
    const val ROWS_MIN = 1
    const val ROWS_MAX = 10
    const val ROWS_DEFAULT = 2
    /** 「合并弹幕」窗口：同一文本在这段毫秒内的重复合并为一条，末尾显示 ×N。 */
    const val MERGE_REPEAT_WINDOW_MS = 10_000L
    val FONT_LABELS = listOf("小", "较小", "适中", "大", "较大")
    val SPEED_LABELS = listOf("慢", "较慢", "适中", "快", "较快")

    // ---- 合并规则（时间窗 / 滚动 ×N / 焦点）----
    /** 统计时间窗档位（秒）。合并去重与焦点峰值共用这一个窗口；两开关全关也仍生效。 */
    val WINDOW_SEC_OPTIONS = listOf(3, 5, 8, 10, 15, 20, 30)
    const val WINDOW_SEC_DEFAULT = 10
    /**
     * 焦点升格条数档位：滑动窗峰值达到该值才成为焦点弹幕。
     * 特殊档 -1 = 彩蛋：门槛降到 1，任意文案（哪怕只出现一次）都升格为焦点。
     */
    val FOCUS_THRESHOLD_OPTIONS = listOf(-1, 2, 3, 5, 8, 10, 15, 20, 30)
    const val FOCUS_THRESHOLD_DEFAULT = 10
    /** 彩蛋档：所有文案都升格为焦点。 */
    const val FOCUS_THRESHOLD_EGG = -1
    /** 档位显示文案：彩蛋档显示「彩蛋」，其余显示「N 条」。 */
    fun focusThresholdLabel(value: Int) = if (focusThreshold(value) == FOCUS_THRESHOLD_EGG) "彩蛋" else "$value 条"
    /**
     * 定格时长步进：单位为 0.5 秒（stairs）。默认 8=4.0 秒，范围 1.0~5.0 秒。
     * 用整数存盘，避免浮点精度与备份序列化问题。
     */
    const val HOLD_STEPS_MIN = 2      // 1.0 秒
    const val HOLD_STEPS_MAX = 10     // 5.0 秒
    const val HOLD_STEPS_DEFAULT = 8  // 4.0 秒

    /** 剧集评论参与互动（评论作为补充焦点上屏）：默认关闭。 */
    const val COMMENT_FOCUS_DEFAULT = false

    fun opacity(value: Int) = if (value in OPACITY_MIN..OPACITY_MAX) value else OPACITY_DEFAULT
    fun font(value: Int) = value.coerceIn(0, FONT_LABELS.lastIndex)
    fun speed(value: Int) = value.coerceIn(0, SPEED_LABELS.lastIndex)
    fun rows(value: Int) = if (value in ROWS_MIN..ROWS_MAX) value else ROWS_DEFAULT
    fun fontLabel(value: Int) = FONT_LABELS[font(value)]
    fun speedLabel(value: Int) = SPEED_LABELS[speed(value)]

    /** Text size multiplier per font choice. */
    fun fontScale(value: Int) = when (font(value)) {
        0 -> 0.72f; 1 -> 0.85f; 2 -> 1f; 3 -> 1.18f; else -> 1.36f
    }

    /** Cross-screen time multiplier per speed choice; a larger factor drifts slower. */
    fun speedScale(value: Int) = when (speed(value)) {
        0 -> 1.5f; 1 -> 1.25f; 2 -> 1f; 3 -> 0.8f; else -> 0.65f
    }

    // ---- 合并规则归一化 ----
    fun windowSec(value: Int) = if (value in WINDOW_SEC_OPTIONS) value else WINDOW_SEC_DEFAULT
    fun windowMs(value: Int) = windowSec(value) * 1_000L
    fun focusThreshold(value: Int) = if (value in FOCUS_THRESHOLD_OPTIONS) value else FOCUS_THRESHOLD_DEFAULT
    fun holdSteps(value: Int) = value.coerceIn(HOLD_STEPS_MIN, HOLD_STEPS_MAX)
    /** 定格总时长（毫秒）= 步进 × 500ms。 */
    fun holdMs(steps: Int) = holdSteps(steps) * 500L
    fun holdLabel(steps: Int): String {
        val s = holdSteps(steps) / 2f
        return if (s == s.toLong().toFloat()) "${s.toLong()} 秒" else "${s} 秒"
    }

    /**
     * 剧集评论焦点的 ×N 上限（硬顶，点赞再多也不超过）：
     * cap = round(999 × √(档位/10))。档位 2..10（1.0~5.0 秒）依次为
     * 447 / 547 / 632 / 706 / 774 / 836 / 894 / 948 / 999。
     * 命中热度 = min(点赞数, cap)，实际值在 [热度×0.9, 热度] 内向下取整随机（见渲染层）。
     */
    fun commentRepeatCap(steps: Int) = (999.0 * kotlin.math.sqrt(holdSteps(steps) / 10.0) + 0.5).toInt()

    // ---- 焦点外观（全部设备本地偏好）----
    /**
     * 焦点字号相对普通弹幕字号的倍数档位。普通弹幕字号一变，焦点跟着变（联动）。
     * 存档位下标，避免浮点落盘；默认下标 2 = 1.0×。
     */
    val FOCUS_SCALE_OPTIONS = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f)
    const val FOCUS_SCALE_DEFAULT = 2  // 1.0×
    fun focusScaleIdx(value: Int) = value.coerceIn(FOCUS_SCALE_OPTIONS.indices)
    fun focusScaleValue(idx: Int) = FOCUS_SCALE_OPTIONS[focusScaleIdx(idx)]
    fun focusScaleLabel(idx: Int) = "${focusScaleValue(idx)}×"

    /**
     * 同屏焦点数量档位：1 / 2 / 3 / 4 / 全屏。全屏内部用一个较大的上限值表示。
     * 存档位下标，默认下标 4 = 全屏（32）。
     */
    val FOCUS_SLOTS_OPTIONS = listOf(1, 2, 3, 4, 32)
    const val FOCUS_SLOTS_DEFAULT = 4
    fun focusSlotsIdx(value: Int) = value.coerceIn(FOCUS_SLOTS_OPTIONS.indices)
    fun focusSlotsCount(idx: Int) = FOCUS_SLOTS_OPTIONS[focusSlotsIdx(idx)]
    fun focusSlotsLabel(idx: Int) = if (focusSlotsCount(idx) >= 32) "全屏" else "${focusSlotsCount(idx)} 条"

    /**
     * 焦点弹幕位置样式档位：
     * 0=四面环绕（默认，上/左/右/下四点），1=上方横排，2=左右两侧，3=随机铺满（全部随机、无固定锚点）。
     * 每档只决定"前几条"的固定落点，超出该档锚点数的焦点自动走随机铺满。
     */
    val FOCUS_POSITION_LABELS = listOf("四面环绕", "上方横排", "左右两侧", "随机铺满")
    const val FOCUS_POSITION_DEFAULT = 0
    fun focusPosition(value: Int) = value.coerceIn(FOCUS_POSITION_LABELS.indices)
    fun focusPositionLabel(idx: Int) = FOCUS_POSITION_LABELS.getOrElse(focusPosition(idx)) { "四面环绕" }

    /** 焦点字体色模式：0 跟随原色 / 1 纯白 / 2 鎏金 / 3 暖白 / 4 随机。 */
    val FOCUS_FONT_COLOR_LABELS = listOf("跟随原色", "纯白", "鎏金", "暖白", "随机")
    const val FOCUS_FONT_COLOR_DEFAULT = 2  // 鎏金
    const val FOCUS_FONT_COLOR_RANDOM = 4
    fun focusFontColor(value: Int) = value.coerceIn(FOCUS_FONT_COLOR_LABELS.indices)

    /**
     * 焦点胶囊背景配色。0 = 推荐（同屏多条自动用不同颜色），1..32 = 指定第 N 组，33 = 随机（默认）。
     * 32 组色值定义在渲染层（DanmakuView），这里只放名字给用户选。
     * 存档索引保持不变（老用户升级不串位）；UI 下拉顺序用 [FOCUS_BG_DISPLAY_ORDER] 调为推荐→随机→32组。
     */
    val FOCUS_BG_NAMES = listOf(
        "红金", "鎏金", "赤霞", "玫瑰金", "琥珀", "橙焰",
        "深海蓝", "冰蓝", "靛青", "湖蓝", "青绿", "翡翠",
        "橄榄", "紫罗兰", "品红", "薰衣草", "深墨", "银灰",
        "香槟", "暮色", "朱砂", "绯红", "深青", "孔雀",
        "风信子", "豆蔻", "电光紫", "玄金", "石墨", "古铜",
        "竹青", "檀木",
    )
    /** 索引 → 文案：0=推荐、1..32=指定色、33=随机。用于显示当前选中值。 */
    val FOCUS_BG_LABELS = listOf("推荐") + FOCUS_BG_NAMES + listOf("随机")
    /** 下拉显示顺序（索引）：推荐 → 随机 → 32 组指定色。与存档索引解耦。 */
    val FOCUS_BG_DISPLAY_ORDER = listOf(0, 33) + (1..32).toList()
    /** 「推荐」档位的存档索引（同屏多条自动轮换不同配色），仅用于渲染层识别该档。 */
    const val FOCUS_BG_RECOMMEND = 0
    /** 出厂默认：随机底色。 */
    const val FOCUS_BG_DEFAULT = 33
    const val FOCUS_BG_RANDOM = 33
    fun focusBg(value: Int) = value.coerceIn(FOCUS_BG_LABELS.indices)

    /**
     * 焦点背景透明度档位（胶囊背景不透明度，作用于背景色、不影响文字）。
     * 线性 0%~100%，每 10% 一档共 11 档，默认下标 8 = 80%。
     */
    val FOCUS_BG_ALPHA_OPTIONS = (0..10).map { it / 10f }
    const val FOCUS_BG_ALPHA_DEFAULT = 8
    fun focusBgAlphaIdx(value: Int) = value.coerceIn(FOCUS_BG_ALPHA_OPTIONS.indices)
    fun focusBgAlphaValue(idx: Int) = FOCUS_BG_ALPHA_OPTIONS[focusBgAlphaIdx(idx)]
    fun focusBgAlphaLabel(idx: Int) = "${(focusBgAlphaValue(idx) * 100).toInt()}%"
}

/** 剧集评论焦点的一条来源：[text] 正文、[likes] 真实点赞数（作为热度值）。 */
data class CommentFocusItem(val text: String, val likes: Int)
