// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.hongguotv.core.Series
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 观看时长账本：按「自然日 + 剧 ID」累加真实观看秒数，供「观看统计」页使用。
 *
 * 与 Library 的观看历史（看到哪）完全解耦——历史每部剧一条、覆盖更新，撑不起时长统计。
 * 本账本独立存一个 prefs key，内存 map + 懒加载，写入合并后异步落盘，跟 episodeProgress 同款模式。
 *
 * 秒数口径：只记真实在播时间（playing 且非缓冲非后台），由 PlayerSession 用 elapsedRealtime
 * 差值喂进来，倍速/拖动/seek 都不影响。
 */
class WatchTimeStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("native-watch-time-v1", Context.MODE_PRIVATE)
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val loaded = AtomicBoolean(false)
    /** 上次落盘的 elapsedRealtime；用于心跳高频累加时的写盘节流。 */
    @Volatile private var lastSaveRealtime = 0L
    /** 保护 days map 的累加/落盘/清理，避免心跳(IO线程)与结算/清理并发改动。 */
    private val lock = Any()

    /** 单条：某天看某剧的累计秒数 + 剧元信息快照（避免统计页反查已被清理的 series）。 */
    data class Entry(
        var seconds: Long = 0L,
        var title: String = "",
        var cover: String = "",
        /** 剧种：ContentType.storedValue（short/comic/ai）。旧数据为空，按真人剧处理。 */
        var type: String = "",
        /** 当天各小时观看秒数（0~23），供「每天」24 小时柱状图。旧数据为空。 */
        var hours: HashMap<Int, Long> = HashMap(),
        /** 当天首次观看时间戳(ms, epoch)，精确到分钟。旧数据为 0。 */
        var firstAt: Long = 0L,
        /** 当天最后观看时间戳(ms, epoch)，精确到分钟。旧数据为 0。 */
        var lastAt: Long = 0L,
    )

    /** day(yyyy-MM-dd) -> seriesId -> Entry */
    private val days = HashMap<String, HashMap<String, Entry>>()

    private fun dayKey(date: LocalDate): String = date.toString()

    private fun load() {
        if (!loaded.compareAndSet(false, true)) return
        runCatching {
            val root = org.json.JSONObject(prefs.getString(KEY, null) ?: return)
            root.keys().forEach { day ->
                val bySeries = root.optJSONObject(day) ?: return@forEach
                val inner = HashMap<String, Entry>()
                bySeries.keys().forEach { sid ->
                    val o = bySeries.optJSONObject(sid) ?: return@forEach
                    val hours = HashMap<Int, Long>()
                    o.optJSONObject("hr")?.let { ho ->
                        ho.keys().forEach { h ->
                            runCatching { hours[h.toInt()] = ho.optLong(h) }
                        }
                    }
                    inner[sid] = Entry(
                        seconds = o.optLong("s"),
                        title = o.optString("t"),
                        cover = o.optString("c"),
                        type = o.optString("ty"),
                        hours = hours,
                        firstAt = o.optLong("fa"),
                        lastAt = o.optLong("la"),
                    )
                }
                if (inner.isNotEmpty()) days[day] = inner
            }
        }
    }

    private fun save() {
        val root = org.json.JSONObject()
        days.forEach { (day, inner) ->
            val bySeries = org.json.JSONObject()
            inner.forEach { (sid, e) ->
                val ho = org.json.JSONObject()
                e.hours.forEach { (h, sec) -> ho.put(h.toString(), sec) }
                bySeries.put(
                    sid,
                    org.json.JSONObject()
                        .put("s", e.seconds)
                        .put("t", e.title)
                        .put("c", e.cover)
                        .put("ty", e.type)
                        .put("hr", ho)
                        .put("fa", e.firstAt)
                        .put("la", e.lastAt),
                )
            }
            root.put(day, bySeries)
        }
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    /**
     * 累加一段真实观看秒数到今天，并记入当前小时桶。seconds<=0 直接忽略。
     *
     * @param flush 是否强制落盘。高频心跳传 false，靠 [SAVE_INTERVAL_MS] 节流；
     *              切剧/暂停/退出结算传默认 true，立即落盘不丢账。
     */
    fun addSeconds(
        series: Series,
        seconds: Long,
        now: LocalDateTime = LocalDateTime.now(zone),
        flush: Boolean = true,
    ) {
        if (seconds <= 0) return
        synchronized(lock) {
            load()
            val inner = days.getOrPut(dayKey(now.toLocalDate())) { HashMap() }
            val entry = inner.getOrPut(series.id) { Entry(title = series.title, cover = series.cover) }
            // 元信息快照以最新一次为准（剧名/封面/剧种可能更新）。
            if (series.title.isNotBlank()) entry.title = series.title
            if (series.cover.isNotBlank()) entry.cover = series.cover
            if (series.contentType.storedValue.isNotBlank()) entry.type = series.contentType.storedValue
            entry.seconds += seconds
            // 首末观看时间戳（精确到分钟，导出用）。now 带时区，转 epoch millis。
            val nowMs = now.atZone(zone).toInstant().toEpochMilli()
            if (entry.firstAt == 0L || nowMs < entry.firstAt) entry.firstAt = nowMs
            if (nowMs > entry.lastAt) entry.lastAt = nowMs
            // 这段观看归到当前小时（心跳粒度 5s，跨小时边界误差最多几秒，可接受）。
            val hour = now.hour
            entry.hours[hour] = (entry.hours[hour] ?: 0L) + seconds
            // 落盘节流：强制 flush 立即写；否则距上次落盘满 30s 才写。
            val rt = SystemClock.elapsedRealtime()
            if (flush || rt - lastSaveRealtime >= SAVE_INTERVAL_MS) {
                save()
                lastSaveRealtime = rt
            }
        }
    }

    /** 某天各剧时长，按秒数降序。 */
    fun dayEntries(date: LocalDate = LocalDate.now(zone)): List<SeriesTime> {
        load()
        val inner = days[dayKey(date)] ?: return emptyList()
        return inner.map { (sid, e) ->
            SeriesTime(
                sid, e.title, e.cover, e.seconds, e.type,
                firstAt = e.firstAt, lastAt = e.lastAt, days = 1, hours = e.hours,
            )
        }.sortedByDescending { it.seconds }
    }

    /** 某天总秒数。 */
    fun dayTotal(date: LocalDate = LocalDate.now(zone)): Long =
        dayEntries(date).sumOf { it.seconds }

    /** 区间总秒数（含首尾）。 */
    fun rangeTotal(from: LocalDate, to: LocalDate): Long {
        load()
        var sum = 0L
        var d = from
        while (!d.isAfter(to)) {
            sum += dayTotal(d)
            d = d.plusDays(1)
        }
        return sum
    }

    /** 区间内按剧聚合的时长排行（跨天累加），降序。 */
    fun rangeEntries(from: LocalDate, to: LocalDate): List<SeriesTime> {
        load()
        // 用可变累加器，避免 data class copy 反复分配、也避免元信息回写遗漏。
        val acc = LinkedHashMap<String, MutableSeriesTime>()
        var d = from
        while (!d.isAfter(to)) {
            dayEntries(d).forEach { st ->
                val cur = acc.getOrPut(st.seriesId) { MutableSeriesTime(st.title, st.cover, st.type) }
                if (cur.title.isBlank() && st.title.isNotBlank()) cur.title = st.title
                if (cur.cover.isBlank() && st.cover.isNotBlank()) cur.cover = st.cover
                if (cur.type.isBlank() && st.type.isNotBlank()) cur.type = st.type
                cur.seconds += st.seconds
                cur.days += 1
                // 首末时间：取区间内最早/最晚（0 视为无，跳过）。
                if (st.firstAt > 0L && (cur.firstAt == 0L || st.firstAt < cur.firstAt)) cur.firstAt = st.firstAt
                if (st.lastAt > cur.lastAt) cur.lastAt = st.lastAt
                // 小时分布累加，供「最常观看时段」。
                st.hours.forEach { (h, sec) -> cur.hours[h] = (cur.hours[h] ?: 0L) + sec }
            }
            d = d.plusDays(1)
        }
        return acc.map { (sid, v) ->
            SeriesTime(sid, v.title, v.cover, v.seconds, v.type, v.firstAt, v.lastAt, v.days, v.hours)
        }.sortedByDescending { it.seconds }
    }

    /** 最近 N 天（含今天）每日总秒数，从旧到新，供柱状图。 */
    fun dailyTotals(daysCount: Int, end: LocalDate = LocalDate.now(zone)): List<DayTotal> {
        load()
        val out = ArrayList<DayTotal>(daysCount)
        for (i in daysCount - 1 downTo 0) {
            val d = end.minusDays(i.toLong())
            out += DayTotal(d, dayTotal(d))
        }
        return out
    }

    /** 某天按剧种聚合的秒数：storedValue(short/comic/ai) -> 秒数。 */
    fun dayTypeTotals(date: LocalDate = LocalDate.now(zone)): Map<String, Long> {
        load()
        val inner = days[dayKey(date)] ?: return emptyMap()
        val out = HashMap<String, Long>()
        inner.values.forEach { e ->
            val t = e.type.ifBlank { "short" }
            out[t] = (out[t] ?: 0L) + e.seconds
        }
        return out
    }

    /** 区间按剧种聚合的秒数（跨天累加）。 */
    fun rangeTypeTotals(from: LocalDate, to: LocalDate): Map<String, Long> {
        load()
        val out = HashMap<String, Long>()
        var d = from
        while (!d.isAfter(to)) {
            dayTypeTotals(d).forEach { (t, s) -> out[t] = (out[t] ?: 0L) + s }
            d = d.plusDays(1)
        }
        return out
    }

    /**
     * 某天 24 小时分布：hour(0~23) -> (剧种 storedValue -> 秒数)。供「每天」24 小时堆叠柱。
     * 只返回有数据的小时桶（空桶由 UI 补 0）。
     */
    fun dayHourTypeTotals(date: LocalDate = LocalDate.now(zone)): Map<Int, Map<String, Long>> {
        load()
        val inner = days[dayKey(date)] ?: return emptyMap()
        val out = HashMap<Int, HashMap<String, Long>>()
        inner.values.forEach { e ->
            val t = e.type.ifBlank { "short" }
            e.hours.forEach { (h, sec) ->
                if (sec > 0) {
                    val bucket = out.getOrPut(h) { HashMap() }
                    bucket[t] = (bucket[t] ?: 0L) + sec
                }
            }
        }
        return out
    }

    private data class MutableSeriesTime(
        var title: String,
        var cover: String,
        var type: String,
        var seconds: Long = 0L,
        var firstAt: Long = 0L,
        var lastAt: Long = 0L,
        var days: Int = 0,
        val hours: HashMap<Int, Long> = HashMap(),
    )

    /** 清理 90 天前的账本，避免无限膨胀。启动时调用一次。 */
    fun prune(retentionDays: Int = 90, now: LocalDate = LocalDate.now(zone)) {
        synchronized(lock) {
            load()
            val cutoff = now.minusDays(retentionDays.toLong())
            var changed = false
            days.keys.toList().forEach { day ->
                runCatching {
                    if (LocalDate.parse(day).isBefore(cutoff)) {
                        days.remove(day)
                        changed = true
                    }
                }
            }
            if (changed) {
                save()
                lastSaveRealtime = SystemClock.elapsedRealtime()
            }
        }
    }

    data class SeriesTime(
        val seriesId: String,
        val title: String,
        val cover: String,
        val seconds: Long,
        val type: String = "",
        /** 区间内首次观看时间戳(ms, epoch)；旧数据为 0。 */
        val firstAt: Long = 0L,
        /** 区间内最后观看时间戳(ms, epoch)；旧数据为 0。 */
        val lastAt: Long = 0L,
        /** 区间内观看天数（聚合跨天时统计）；单日查询恒为 1。 */
        val days: Int = 1,
        /** 区间内各小时累计秒数（0~23），供「最常观看时段」；单日查询为该天小时桶。 */
        val hours: Map<Int, Long> = emptyMap(),
    )

    data class DayTotal(
        val date: LocalDate,
        val seconds: Long,
    )

    private companion object {
        const val KEY = "watchTime-v1"
        /** 心跳累加上，距上次落盘至少间隔这么久才写一次盘（30 秒）。结算路径强制落盘不受此限。 */
        const val SAVE_INTERVAL_MS = 30_000L
    }
}
