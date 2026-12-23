// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.hongguotv.core.Series
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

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
    /** 按设备当前时区划分自然日与小时分布，海外设备与当地时间一致。 */
    private val zone: ZoneId = ZoneId.systemDefault()
    /** 仅由 [lock] 保护：load() 必须读到完整数据后才置 true。 */
    private var loaded = false
    /** 上次落盘的 elapsedRealtime；用于心跳高频累加时的写盘节流。 */
    @Volatile private var lastSaveRealtime = 0L
    /** 保护 days / sessions / activeSession 的读写、加载、落盘与清理。 */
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

    /**
     * 会话流水：每一次「开始播放 → 结算」记一条，用于导出「监控式流水」。
     * 独立于按天聚合的 [days]，只增不改，按开始时间排序。旧数据为空。
     */
    data class Session(
        val seriesId: String,
        val title: String,
        val type: String,
        /** 这一段开始播放的墙钟时间(ms, epoch)。 */
        val startAt: Long,
        /** 这一段结算的墙钟时间(ms, epoch)。 */
        val endAt: Long,
        /** 这一段真实观看秒数（心跳分片累计 + 结算残余，即整段累计，不是残余）。 */
        val seconds: Long,
    )

    private val sessions = ArrayList<Session>()

    /**
     * 进行中的会话状态（受 [lock] 保护）：[activeSessionStartAt] 为墙钟开始时间，
     * [activeSessionSeconds] 为心跳分片累计的真实观看秒数。放这里与 days 同一把锁，
     * 避免播放侧跨线程读写累加器带来可见性/一致性问题。结算时再补上残余秒数落一条流水。
     */
    private var activeSessionStartAt = 0L
    private var activeSessionSeconds = 0L

    private fun dayKey(date: LocalDate): String = date.toString()

    /** 仅供 [lock] 内调用：完整读取落盘数据后才发布 loaded，避免并发线程读到半加载状态。 */
    private fun load() {
        if (loaded) return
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
            // 会话流水（独立 key，兼容旧数据：没有就是空）。
            val sRoot = org.json.JSONObject(prefs.getString(SESSIONS_KEY, null) ?: "{}")
            sRoot.optJSONArray("list")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    sessions += Session(
                        seriesId = o.optString("id"),
                        title = o.optString("t"),
                        type = o.optString("ty"),
                        startAt = o.optLong("sa"),
                        endAt = o.optLong("ea"),
                        seconds = o.optLong("s"),
                    )
                }
            }
        }
        // 按开始时间归序后剪掉最早的超出部分，避免长期膨胀。
        sessions.sortBy { it.startAt }
        trimSessionsLocked()
        loaded = true
    }

    /** 会话流水数量上限：防止长时间高频播放导致 sessions 无限膨胀、每次 save 全量序列化成本失控。 */
    private fun trimSessionsLocked() {
        if (sessions.size > MAX_SESSIONS) {
            val drop = sessions.size - MAX_SESSIONS
            sessions.subList(0, drop).clear()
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
        val sRoot = org.json.JSONObject()
        val arr = org.json.JSONArray()
        sessions.forEach { s ->
            arr.put(
                org.json.JSONObject()
                    .put("id", s.seriesId)
                    .put("t", s.title)
                    .put("ty", s.type)
                    .put("sa", s.startAt)
                    .put("ea", s.endAt)
                    .put("s", s.seconds),
            )
        }
        sRoot.put("list", arr)
        prefs.edit().putString(KEY, root.toString()).putString(SESSIONS_KEY, sRoot.toString()).apply()
    }

    /**
     * 局域网资料同步：把对端的按天账本与会话流水合并进本机（同锁、同一次落盘）。
     *
     * 与 [SyncMerge] 口径一致：按 (day, seriesId) 取较大秒数（两端都看不重复累加）；
     * 小时分布同样按 (day, seriesId, hour) 取较大值，避免「每天」柱状图与总时长脱节；
     * 会话流水按 (seriesId, startAt, seconds) 去重。返回是否有新增/更新。
     */
    fun mergeRemote(
        remoteDays: Map<String, Map<String, Long>>,
        remoteSessions: List<com.hongguotv.core.LanModels.SyncMerge.SessionRow>,
        remoteTitles: Map<String, Triple<String, String, String>> = emptyMap(),
        remoteHours: Map<String, Map<String, Map<Int, Long>>> = emptyMap(),
    ): Boolean {
        synchronized(lock) {
            load()
            var changed = false
            remoteDays.forEach { (day, bySeries) ->
                runCatching { LocalDate.parse(day) }.getOrNull() ?: return@forEach
                val inner = days.getOrPut(day) { HashMap() }
                val dayHours = remoteHours[day]
                bySeries.forEach { (sid, seconds) ->
                    if (seconds <= 0L) return@forEach
                    val entry = inner.getOrPut(sid) { Entry() }
                    if (seconds > entry.seconds) {
                        entry.seconds = seconds
                        remoteTitles[sid]?.let { (title, cover, type) ->
                            if (title.isNotBlank()) entry.title = title
                            if (cover.isNotBlank()) entry.cover = cover
                            if (type.isNotBlank()) entry.type = type
                        }
                        changed = true
                    }
                    dayHours?.get(sid)?.forEach { (hour, sec) ->
                        if (hour in 0..23 && sec > 0L && sec > (entry.hours[hour] ?: 0L)) {
                            entry.hours[hour] = sec
                            changed = true
                        }
                    }
                }
            }
            val existing = sessions.map { com.hongguotv.core.LanModels.SyncMerge.SessionRow(
                it.seriesId, it.title, it.type, it.startAt, it.endAt, it.seconds,
            ) }.toSet()
            val extra = remoteSessions.filter { it !in existing }
            if (extra.isNotEmpty()) {
                extra.forEach { s ->
                    sessions += Session(s.seriesId, s.title, s.type, s.startAt, s.endAt, s.seconds)
                }
                sessions.sortBy { it.startAt }
                trimSessionsLocked()
                changed = true
            }
            if (changed) {
                save()
                lastSaveRealtime = SystemClock.elapsedRealtime()
            }
            return changed
        }
    }

    /** 同步包用的账本快照：按天秒数、小时分布、会话流水在同一次加锁内读取，保证口径一致。 */
    data class Snapshot(
        val days: Map<String, Map<String, Long>>,
        val hours: Map<String, Map<String, Map<Int, Long>>>,
        val sessions: List<com.hongguotv.core.LanModels.SyncMerge.SessionRow>,
    )

    /** 导出本机账本快照，供局域网同步打包。 */
    fun snapshot(): Snapshot = synchronized(lock) {
        // 与其他入口一致，load() 必须在同一把锁内，避免首次初始化与播放心跳并发读非线程安全的 days/sessions。
        load()
        Snapshot(
            days = days.mapValues { (_, inner) -> inner.mapValues { (_, e) -> e.seconds } },
            hours = days.mapValues { (_, inner) -> inner.mapValues { (_, e) -> e.hours.filterValues { it > 0L } } },
            sessions = sessions.map {
                com.hongguotv.core.LanModels.SyncMerge.SessionRow(it.seriesId, it.title, it.type, it.startAt, it.endAt, it.seconds)
            },
        )
    }

    /** 仅供锁内调用：把 seconds 累加进 days 账本与当前小时桶，不落盘。 */
    private fun accumulateLocked(series: Series, seconds: Long, now: LocalDateTime) {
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
    }

    /**
     * 累加一段真实观看秒数到账本，并计入当前会话累计。seconds<=0 直接忽略。
     *
     * 心跳分片传 flush=false，靠 [SAVE_INTERVAL_MS] 节流；结算残余由 [settleSession] 统一处理并落盘。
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
            accumulateLocked(series, seconds, now)
            // 会话累计与账本同一把锁内更新，避免跨线程可见性/一致性问题。
            if (activeSessionStartAt > 0L) activeSessionSeconds += seconds
            // 落盘节流：强制 flush 立即写；否则距上次落盘满 30s 才写。
            val rt = SystemClock.elapsedRealtime()
            if (flush || rt - lastSaveRealtime >= SAVE_INTERVAL_MS) {
                save()
                lastSaveRealtime = rt
            }
        }
    }

    /** 开始一段会话：仅内存登记墙钟起点、清零累计，不落盘、不触碰起播路径。 */
    fun beginSession(startAt: Long) {
        synchronized(lock) {
            load()
            activeSessionStartAt = startAt
            activeSessionSeconds = 0L
        }
    }

    /**
     * 结算一段会话：把残余秒数补进账本，连同心跳累计合成一条流水，一次落盘。
     *
     * 关键：记录的是「心跳分片累计 + 结算残余」的整段累计秒数，不是残余；
     * 即使残余为 0，只要心跳累计过（activeSessionSeconds>0）也照记一条，避免整段丢失。
     * 账本残余累加与会话流水落在同一把锁、同一次 save 中，消除重复落盘。
     */
    fun settleSession(
        series: Series,
        residualSeconds: Long,
        endAt: Long,
        now: LocalDateTime = LocalDateTime.now(zone),
    ) {
        synchronized(lock) {
            load()
            if (activeSessionStartAt <= 0L) return
            if (residualSeconds > 0L) {
                accumulateLocked(series, residualSeconds, now)
                activeSessionSeconds += residualSeconds
            }
            if (activeSessionSeconds > 0L) {
                sessions += Session(
                    seriesId = series.id,
                    title = series.title,
                    type = series.contentType.storedValue,
                    startAt = activeSessionStartAt,
                    endAt = endAt,
                    seconds = activeSessionSeconds,
                )
                trimSessionsLocked()
            }
            activeSessionStartAt = 0L
            activeSessionSeconds = 0L
            save()
            lastSaveRealtime = SystemClock.elapsedRealtime()
        }
    }

    /** 区间内的会话流水，按开始时间正序（旧→新）。用开始时间落在区间内判定归属。 */
    fun rangeSessions(from: LocalDate, to: LocalDate): List<Session> = synchronized(lock) {
        load()
        val startMs = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        sessions.filter { it.startAt in startMs until endMs }
            .sortedBy { it.startAt }
    }

    /** 某天各剧时长，按秒数降序。 */
    fun dayEntries(date: LocalDate = LocalDate.now(zone)): List<SeriesTime> = synchronized(lock) {
        load()
        dayEntriesLocked(date)
    }

    private fun dayEntriesLocked(date: LocalDate): List<SeriesTime> {
        val inner = days[dayKey(date)] ?: return emptyList()
        return inner.map { (sid, e) ->
            SeriesTime(
                sid, e.title, e.cover, e.seconds, e.type,
                firstAt = e.firstAt, lastAt = e.lastAt, days = 1, hours = e.hours,
            )
        }.sortedByDescending { it.seconds }
    }

    /** 某天总秒数。 */
    fun dayTotal(date: LocalDate = LocalDate.now(zone)): Long = synchronized(lock) {
        load()
        dayEntriesLocked(date).sumOf { it.seconds }
    }

    /** 区间总秒数（含首尾）。 */
    fun rangeTotal(from: LocalDate, to: LocalDate): Long = synchronized(lock) {
        load()
        var sum = 0L
        var d = from
        while (!d.isAfter(to)) {
            sum += dayEntriesLocked(d).sumOf { it.seconds }
            d = d.plusDays(1)
        }
        sum
    }

    /** 区间内按剧聚合的时长排行（跨天累加），降序。 */
    fun rangeEntries(from: LocalDate, to: LocalDate): List<SeriesTime> = synchronized(lock) {
        load()
        // 用可变累加器，避免 data class copy 反复分配、也避免元信息回写遗漏。
        val acc = LinkedHashMap<String, MutableSeriesTime>()
        var d = from
        while (!d.isAfter(to)) {
            dayEntriesLocked(d).forEach { st ->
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
        acc.map { (sid, v) ->
            SeriesTime(sid, v.title, v.cover, v.seconds, v.type, v.firstAt, v.lastAt, v.days, v.hours)
        }.sortedByDescending { it.seconds }
    }

    /** 最近 N 天（含今天）每日总秒数，从旧到新，供柱状图。 */
    fun dailyTotals(daysCount: Int, end: LocalDate = LocalDate.now(zone)): List<DayTotal> = synchronized(lock) {
        load()
        val out = ArrayList<DayTotal>(daysCount)
        for (i in daysCount - 1 downTo 0) {
            val d = end.minusDays(i.toLong())
            out += DayTotal(d, dayEntriesLocked(d).sumOf { it.seconds })
        }
        out
    }

    /** 某天按剧种聚合的秒数：storedValue(short/comic/ai) -> 秒数。 */
    fun dayTypeTotals(date: LocalDate = LocalDate.now(zone)): Map<String, Long> = synchronized(lock) {
        load()
        dayTypeTotalsLocked(date)
    }

    private fun dayTypeTotalsLocked(date: LocalDate): Map<String, Long> {
        val inner = days[dayKey(date)] ?: return emptyMap()
        val out = HashMap<String, Long>()
        inner.values.forEach { e ->
            val t = e.type.ifBlank { "short" }
            out[t] = (out[t] ?: 0L) + e.seconds
        }
        return out
    }

    /** 区间按剧种聚合的秒数（跨天累加）。 */
    fun rangeTypeTotals(from: LocalDate, to: LocalDate): Map<String, Long> = synchronized(lock) {
        load()
        val out = HashMap<String, Long>()
        var d = from
        while (!d.isAfter(to)) {
            dayTypeTotalsLocked(d).forEach { (t, s) -> out[t] = (out[t] ?: 0L) + s }
            d = d.plusDays(1)
        }
        out
    }

    /**
     * 某天 24 小时分布：hour(0~23) -> (剧种 storedValue -> 秒数)。供「每天」24 小时堆叠柱。
     * 只返回有数据的小时桶（空桶由 UI 补 0）。
     */
    fun dayHourTypeTotals(date: LocalDate = LocalDate.now(zone)): Map<Int, Map<String, Long>> = synchronized(lock) {
        load()
        val inner = days[dayKey(date)] ?: return@synchronized emptyMap()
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
        out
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
            // 会话流水同样按开始时间清理过期项。
            val cutoffMs = cutoff.atStartOfDay(zone).toInstant().toEpochMilli()
            val before = sessions.size
            sessions.removeAll { it.startAt < cutoffMs }
            if (sessions.size != before) changed = true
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
        /** 会话流水独立 key，与按天聚合的 [KEY] 分开，互不干扰。 */
        const val SESSIONS_KEY = "watchTime-sessions-v1"
        /** 心跳累加上，距上次落盘至少间隔这么久才写一次盘（30 秒）。结算路径强制落盘不受此限。 */
        const val SAVE_INTERVAL_MS = 30_000L
        /** 会话流水条数上限：即便每天高频播放，也把全量序列化成本钉死在上限内。 */
        const val MAX_SESSIONS = 5_000
    }
}
