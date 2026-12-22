// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 手机端「连接电视设置」的三个开关，进程内单例 + SharedPreferences 持久化。
 *
 * 与 LanHub 共用 `lan-hub-v1` preferences 文件，仅在手机端被 UI 修改；
 * 电视端不展示这组设置，但读取时也能拿到默认值，不影响 TV 行为。
 */
object LanPrefs {
    private const val PREFS_NAME = "lan-hub-v1"
    private const val KEY_AUTO_CONNECT = "auto_connect_tv"
    private const val KEY_AUTO_SYNC = "auto_sync_data"
    private const val KEY_AUTO_HANDOFF = "auto_handoff"
    private const val KEY_DANMAKU_POSITION = "danmaku_position"

    /** 回到同一 Wi-Fi 自动重连上次配对电视、免输配对码。默认开。 */
    var autoConnect by mutableStateOf(true)
        private set

    /** 连接成功后自动同步收藏、历史、预约与进度。默认关（用户要求默认不自动同步数据）。 */
    var autoSync by mutableStateOf(false)
        private set

    /** 手机看剧时自动把当前进度接力到电视继续播。默认关，避免一连上就抢播。 */
    var autoHandoff by mutableStateOf(false)
        private set

    /**
     * 跨端弹幕落点区域：0=随机（默认）、1=屏幕上部、2=屏幕中部、3=屏幕下部。
     * 上/中/下均为所属区域内随机选行，不是固定单行；仅作用于手机发出的弹幕。
     */
    var danmakuPosition by mutableIntStateOf(0)
        private set

    @Volatile
    private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        autoConnect = prefs.getBoolean(KEY_AUTO_CONNECT, true)
        autoSync = prefs.getBoolean(KEY_AUTO_SYNC, false)
        autoHandoff = prefs.getBoolean(KEY_AUTO_HANDOFF, false)
        danmakuPosition = com.hongguotv.core.LanModels.danmakuPosition(prefs.getInt(KEY_DANMAKU_POSITION, 0))
        initialized = true
    }

    private fun write(key: String, value: Boolean, context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(key, value).apply()
    }

    private fun writeInt(key: String, value: Int, context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(key, value).apply()
    }

    fun setAutoConnect(context: Context, value: Boolean) {
        autoConnect = value
        write(KEY_AUTO_CONNECT, value, context)
    }

    fun setAutoSync(context: Context, value: Boolean) {
        autoSync = value
        write(KEY_AUTO_SYNC, value, context)
    }

    fun setAutoHandoff(context: Context, value: Boolean) {
        autoHandoff = value
        write(KEY_AUTO_HANDOFF, value, context)
    }

    fun setDanmakuPosition(context: Context, value: Int) {
        danmakuPosition = com.hongguotv.core.LanModels.danmakuPosition(value)
        writeInt(KEY_DANMAKU_POSITION, danmakuPosition, context)
    }
}
