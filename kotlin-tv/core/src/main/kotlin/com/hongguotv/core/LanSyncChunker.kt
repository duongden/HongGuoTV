// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 局域网资料同步负载分片/合并（纯 JVM）。
 *
 * 单帧 JSON 上限 [LanProtocol.MAX_JSON_BYTES]（512 KB）；收藏/历史/观看记录较多的设备
 * 拼出的同步负载很容易超过上限。这里按条目贪心切成若干小负载，每片都远低于帧上限，
 * 接收端按序合并后再走原有的一次性合并逻辑，语义与单包完全一致。
 *
 * 负载约定字段：
 * - 数组：favorites / history / watchSessions
 * - 对象：watchDays / watchHours / titles
 */
object LanSyncChunker {
    /** 单分片内层负载目标上限：给信封、分片包装和字段名留出充足余量（< 512 KB 帧上限）。 */
    const val MAX_CHUNK_BYTES = 220 * 1024

    private const val KEY_FAVORITES = "favorites"
    private const val KEY_HISTORY = "history"
    private const val KEY_WATCH_DAYS = "watchDays"
    private const val KEY_WATCH_HOURS = "watchHours"
    private const val KEY_WATCH_SESSIONS = "watchSessions"
    private const val KEY_TITLES = "titles"

    /** 把完整同步负载切成每片不超过 [maxBytes] 的负载列表；空负载返回单条空对象。 */
    fun split(payload: JSONObject, maxBytes: Int = MAX_CHUNK_BYTES): List<JSONObject> {
        require(maxBytes > 0) { "maxBytes 必须为正数" }
        val buckets = ArrayList<Bucket>()
        var current = Bucket()

        fun commit() {
            if (!current.isEmpty()) {
                buckets += current
                current = Bucket()
            }
        }

        fun addItem(value: Any?, add: (Bucket) -> Unit, undo: (Bucket) -> Unit) {
            if (value == null) return
            // 逐项估算字节数，避免每加一条都把整桶序列化（5000 条时 O(n²) 会卡主线程）。
            val itemBytes = estimateBytes(value)
            add(current)
            current.bytes += itemBytes
            if (current.bytes > maxBytes && current.count() > 1) {
                undo(current)
                current.bytes -= itemBytes
                commit()
                add(current)
                current.bytes += itemBytes
            }
            // 单条就超限（异常超长单条）只能单独成片，不能无限拆，保证进度。
            if (current.bytes > maxBytes) commit()
        }

        payload.optJSONArray(KEY_FAVORITES)?.let { arr ->
            for (i in 0 until arr.length()) {
                val value = arr.opt(i) ?: continue
                addItem(
                    value,
                    add = { it.favorites += value },
                    undo = { it.favorites.removeAt(it.favorites.lastIndex) },
                )
            }
        }
        payload.optJSONArray(KEY_HISTORY)?.let { arr ->
            for (i in 0 until arr.length()) {
                val value = arr.opt(i) ?: continue
                addItem(
                    value,
                    add = { it.history += value },
                    undo = { it.history.removeAt(it.history.lastIndex) },
                )
            }
        }
        payload.optJSONObject(KEY_WATCH_DAYS)?.let { obj ->
            obj.keys().forEach { key ->
                val value = obj.opt(key) ?: return@forEach
                addItem(
                    value,
                    add = { it.watchDays[key] = value },
                    undo = { it.watchDays.remove(key) },
                )
            }
        }
        payload.optJSONObject(KEY_WATCH_HOURS)?.let { obj ->
            obj.keys().forEach { key ->
                val value = obj.opt(key) ?: return@forEach
                addItem(
                    value,
                    add = { it.watchHours[key] = value },
                    undo = { it.watchHours.remove(key) },
                )
            }
        }
        payload.optJSONArray(KEY_WATCH_SESSIONS)?.let { arr ->
            for (i in 0 until arr.length()) {
                val value = arr.opt(i) ?: continue
                addItem(
                    value,
                    add = { it.watchSessions += value },
                    undo = { it.watchSessions.removeAt(it.watchSessions.lastIndex) },
                )
            }
        }
        payload.optJSONObject(KEY_TITLES)?.let { obj ->
            obj.keys().forEach { key ->
                val value = obj.opt(key) ?: return@forEach
                addItem(
                    value,
                    add = { it.titles[key] = value },
                    undo = { it.titles.remove(key) },
                )
            }
        }
        // 未知字段（向前兼容）：整块挂到最后一片，不丢数据。
        val known = setOf(
            KEY_FAVORITES, KEY_HISTORY, KEY_WATCH_DAYS, KEY_WATCH_HOURS, KEY_WATCH_SESSIONS, KEY_TITLES,
        )
        payload.keys().forEach { key ->
            if (key !in known) {
                val value = payload.opt(key) ?: return@forEach
                current.extra[key] = value
                current.bytes += estimateBytes(value)
            }
        }
        commit()
        if (buckets.isEmpty()) return listOf(JSONObject())
        return buckets.map { it.toJson() }
    }

    /** 粗估一条 JSON 值写入后的 UTF-8 字节数（含引号/逗号/键名余量），宁大勿小。 */
    private fun estimateBytes(value: Any?): Int = when (value) {
        null -> 4
        is String -> value.toByteArray(Charsets.UTF_8).size + 16
        is JSONObject -> value.toString().toByteArray(Charsets.UTF_8).size + 16
        is JSONArray -> value.toString().toByteArray(Charsets.UTF_8).size + 16
        else -> value.toString().toByteArray(Charsets.UTF_8).size + 16
    }

    /** 按顺序把 [split] 产出的分片合并回一个完整负载。 */
    fun merge(parts: List<JSONObject>): JSONObject {
        val favorites = JSONArray()
        val history = JSONArray()
        val watchSessions = JSONArray()
        val watchDays = JSONObject()
        val watchHours = JSONObject()
        val titles = JSONObject()
        val extra = JSONObject()
        parts.forEach { part ->
            part.optJSONArray(KEY_FAVORITES)?.let { arr ->
                for (i in 0 until arr.length()) arr.opt(i)?.let { favorites.put(it) }
            }
            part.optJSONArray(KEY_HISTORY)?.let { arr ->
                for (i in 0 until arr.length()) arr.opt(i)?.let { history.put(it) }
            }
            part.optJSONArray(KEY_WATCH_SESSIONS)?.let { arr ->
                for (i in 0 until arr.length()) arr.opt(i)?.let { watchSessions.put(it) }
            }
            part.optJSONObject(KEY_WATCH_DAYS)?.let { obj ->
                obj.keys().forEach { key -> obj.opt(key)?.let { watchDays.put(key, it) } }
            }
            part.optJSONObject(KEY_WATCH_HOURS)?.let { obj ->
                obj.keys().forEach { key -> obj.opt(key)?.let { watchHours.put(key, it) } }
            }
            part.optJSONObject(KEY_TITLES)?.let { obj ->
                obj.keys().forEach { key -> obj.opt(key)?.let { titles.put(key, it) } }
            }
            part.keys().forEach { key ->
                if (key !in setOf(KEY_FAVORITES, KEY_HISTORY, KEY_WATCH_DAYS, KEY_WATCH_HOURS, KEY_WATCH_SESSIONS, KEY_TITLES)) {
                    part.opt(key)?.let { extra.put(key, it) }
                }
            }
        }
        val out = JSONObject()
        if (favorites.length() > 0) out.put(KEY_FAVORITES, favorites)
        if (history.length() > 0) out.put(KEY_HISTORY, history)
        if (watchDays.length() > 0) out.put(KEY_WATCH_DAYS, watchDays)
        if (watchHours.length() > 0) out.put(KEY_WATCH_HOURS, watchHours)
        if (watchSessions.length() > 0) out.put(KEY_WATCH_SESSIONS, watchSessions)
        if (titles.length() > 0) out.put(KEY_TITLES, titles)
        extra.keys().forEach { key -> extra.opt(key)?.let { out.put(key, it) } }
        return out
    }

    private class Bucket {
        val favorites = ArrayList<Any?>()
        val history = ArrayList<Any?>()
        val watchDays = LinkedHashMap<String, Any?>()
        val watchHours = LinkedHashMap<String, Any?>()
        val watchSessions = ArrayList<Any?>()
        val titles = LinkedHashMap<String, Any?>()
        val extra = LinkedHashMap<String, Any?>()
        var bytes: Int = 0

        fun count(): Int =
            favorites.size + history.size + watchDays.size + watchHours.size +
                watchSessions.size + titles.size + extra.size

        fun isEmpty(): Boolean = count() == 0

        fun sizeBytes(): Int = toJson().toString().toByteArray(Charsets.UTF_8).size

        fun toJson(): JSONObject {
            val out = JSONObject()
            if (favorites.isNotEmpty()) out.put(KEY_FAVORITES, JSONArray(favorites))
            if (history.isNotEmpty()) out.put(KEY_HISTORY, JSONArray(history))
            if (watchDays.isNotEmpty()) {
                val obj = JSONObject()
                watchDays.forEach { (k, v) -> obj.put(k, v) }
                out.put(KEY_WATCH_DAYS, obj)
            }
            if (watchHours.isNotEmpty()) {
                val obj = JSONObject()
                watchHours.forEach { (k, v) -> obj.put(k, v) }
                out.put(KEY_WATCH_HOURS, obj)
            }
            if (watchSessions.isNotEmpty()) out.put(KEY_WATCH_SESSIONS, JSONArray(watchSessions))
            if (titles.isNotEmpty()) {
                val obj = JSONObject()
                titles.forEach { (k, v) -> obj.put(k, v) }
                out.put(KEY_TITLES, obj)
            }
            extra.forEach { (k, v) -> out.put(k, v) }
            return out
        }
    }
}
