// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * 设备形态：同一安装包同时支持电视/盒子与手机/平板。
 *
 * 判定顺序：
 * 1. 系统 UI 模式明确为 TELEVISION → TV；
 * 2. 声明了 FEATURE_TELEVISION → TV；
 * 3. 声明了 FEATURE_LEANBACK 且没有触摸屏 → TV（常见纯遥控盒子）；
 * 4. 其余一律按手机处理（带触摸屏的投影/平板也走手机界面，触控体验更自然）。
 */
enum class DeviceForm { TV, PHONE }

/**
 * 界面模式：自动识别，或强制使用手机 / 电视界面。
 * 对应手机端「外观设置 › 界面模式」，在设置里可以随时把同一安装包切到大屏或触控界面。
 */
enum class DisplayMode(val key: String, val label: String) {
    AUTO("auto", "自动"),
    PHONE("phone", "手机"),
    TV("tv", "电视");

    companion object {
        fun fromKey(key: String?): DisplayMode = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** 界面模式偏好；与手机端主题偏好共用同一个 preferences 文件。 */
object DeviceFormPrefs {
    const val PREFS_NAME = "mobile_ui_prefs"
    const val KEY_DISPLAY_MODE = "display_mode"
    /** 电视设备「仅试用一次手机界面」标记：下次冷启动自动回归电视。 */
    private const val KEY_PHONE_TRIAL = "phone_trial_once"

    fun readMode(context: Context): DisplayMode {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return DisplayMode.fromKey(prefs.getString(KEY_DISPLAY_MODE, null))
    }

    fun writeMode(context: Context, mode: DisplayMode) {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DISPLAY_MODE, mode.key).apply()
    }

    /**
     * 写入「手机界面仅试用一次」标记。仅在真电视设备的确认弹窗里选「恢复电视界面」时置位：
     * 本次仍进手机界面给用户试，下次冷启动由 [consumePhoneTrial] 自动回归电视。
     */
    fun markPhoneTrial(context: Context, trial: Boolean) {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PHONE_TRIAL, trial).apply()
    }

    /**
     * 冷启动消费试用标记：若硬件是真电视、当前偏好被切到手机，则改回 AUTO（硬件判定回到电视），
     * 并清除标记。只在真冷启动调用——recreate 时不能消费，否则「试用本次」会被立刻改回电视。
     * @return 是否真的触发了回归（供日志/提示）。
     */
    fun consumePhoneTrial(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PHONE_TRIAL, false)) return false
        prefs.edit().putBoolean(KEY_PHONE_TRIAL, false).apply()
        // 用户后来又手动切回电视/自动，就尊重最后一次选择，不强行改回。
        if (readMode(app) == DisplayMode.PHONE && DeviceFormDetector.hardwareForm(app) == DeviceForm.TV) {
            writeMode(app, DisplayMode.AUTO)
            return true
        }
        return false
    }
}

object DeviceFormDetector {
    @Volatile
    private var cached: DeviceForm? = null

    /** 最终生效的形态：显式选择的界面模式优先，其次按硬件特征判定。 */
    fun detect(context: Context): DeviceForm {
        val app = context.applicationContext
        when (DeviceFormPrefs.readMode(app)) {
            DisplayMode.PHONE -> return DeviceForm.PHONE
            DisplayMode.TV -> return DeviceForm.TV
            DisplayMode.AUTO -> Unit
        }
        return hardwareForm(app)
    }

    /** 只看硬件特征的形态判定，不受界面模式影响。 */
    fun hardwareForm(context: Context): DeviceForm {
        cached?.let { return it }
        val app = context.applicationContext
        val uiMode = app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        val pm = app.packageManager
        val hasLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        // FEATURE_TELEVISION 在新 API 被标记弃用，但仍是判定 Android TV 硬件形态的有效特性，
        // 无等价替代；这是单包双端 TV 判定的一部分，保留原行为，仅抑制编译警告。
        @Suppress("DEPRECATION")
        val hasTelevision = pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
        val hasTouch = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val form = when {
            uiMode == Configuration.UI_MODE_TYPE_TELEVISION -> DeviceForm.TV
            hasTelevision -> DeviceForm.TV
            hasLeanback && !hasTouch -> DeviceForm.TV
            else -> DeviceForm.PHONE
        }
        cached = form
        return form
    }

    /** 按指定界面模式解析目标形态（不改动缓存）。 */
    fun resolveForm(context: Context, mode: DisplayMode): DeviceForm = when (mode) {
        DisplayMode.PHONE -> DeviceForm.PHONE
        DisplayMode.TV -> DeviceForm.TV
        DisplayMode.AUTO -> hardwareForm(context)
    }

    fun resetForTest() {
        cached = null
    }
}
