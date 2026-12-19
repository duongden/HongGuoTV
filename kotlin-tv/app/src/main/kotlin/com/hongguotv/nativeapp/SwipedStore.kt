// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences

/**
 * 记录用户在启动推荐流第一层「划过 / 切到」过的剧 ID。
 *
 * **当前不参与任何过滤**：重复的防线已改为「feed 游标跨进程只前进」（见
 * [FeedCursorStore]），这才是官方 feed 不重复的真实机制——它不需要用户级黑名单。
 * 保留本类是为了排查问题时能对上「用户在哪一刻看过哪部」的时间线。
 *
 * 时间戳用 System.currentTimeMillis()；超过 [TTL_MS] 的条目在读取时惰性清除，
 * 不另起清理任务（条目量小，最多几十条/天）。
 */
class SwipedStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("swiped-series-v1", Context.MODE_PRIVATE)

    // id -> 最后一次划到的毫秒时间戳；进程内常驻，避免每次判断都读盘。
    // 多个线程会同时访问：feed 滑动时 mark 写入、后台 loadMore/recommendSlice 遍历读取，
    // 普通 HashMap 并发读写会抛 ConcurrentModificationException（崩溃日志即此处），
    // 改用 ConcurrentHashMap：迭代弱一致、不抛 CME。
    private val marks = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val now = System.currentTimeMillis()
            prefs.all.forEach { (key, value) ->
                if (value is Long && now - value in 0..TTL_MS) marks[key] = value
            }
            loaded = true
        }
    }

    /** 标记一部剧已被划到；重复划到会刷新时间戳。 */
    fun mark(seriesId: String) {
        if (seriesId.isBlank()) return
        ensureLoaded()
        val now = System.currentTimeMillis()
        marks[seriesId] = now
        prefs.edit().putLong(seriesId, now).apply()
    }

    /** 批量标记。 */
    fun markAll(ids: Collection<String>) = ids.forEach(::mark)

    /** 是否处于短期去重窗口内（划过未满 [TTL_MS]）。 */
    fun isSwiped(seriesId: String): Boolean {
        if (seriesId.isBlank()) return false
        ensureLoaded()
        val at = marks[seriesId] ?: return false
        if (System.currentTimeMillis() - at > TTL_MS) {
            marks.remove(seriesId)
            prefs.edit().remove(seriesId).apply()
            return false
        }
        return true
    }

    /** 去重窗口内划过的剧 ID（供 main.js guessFeed 的 seen 参数使用）。 */
    fun recentIds(): List<String> {
        ensureLoaded()
        val now = System.currentTimeMillis()
        return marks.entries
            .filter { now - it.value in 0..TTL_MS }
            .sortedByDescending { it.value }
            .map { it.key }
    }

    companion object {
        /** 记录保留 3 天（仅用于排查/统计，当前不参与 feed 过滤）。 */
        private const val TTL_MS = 3L * 24 * 60 * 60 * 1000
    }
}
