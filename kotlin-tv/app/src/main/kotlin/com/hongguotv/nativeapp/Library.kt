// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.hongguotv.core.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// The backup and native library use the same immutable progress shape.
typealias WatchProgress = BackupProgress

/** Memory-only UI access; disk reads, JSON serialization and commits run on workers. */
class Library(context: Context) {
    /**
     * Persistence belongs to the process, not to an Activity/ViewModel.
     * Reusing the serial queues avoids waiting up to 30 seconds for a retired
     * Activity's writer when the app is opened again in the same process.
     */
    private class PersistenceQueues(context: Context) {
        val prefs: SharedPreferences = context.getSharedPreferences("native-library-v1", Context.MODE_PRIVATE)
        val homePrefs: SharedPreferences = context.getSharedPreferences("native-home-cache-v1", Context.MODE_PRIVATE)
        val writes = LatestWriteQueue<String, () -> Any?>(
            "hongguotv-library-write",
            write = { batch -> commit(prefs, batch) },
            failed = { Log.w("HongGuoTV", "Local library commit failed; pending changes retained for retry") },
        )
        val homeWrites = LatestWriteQueue<String, () -> Any?>(
            "hongguotv-home-write",
            write = { batch -> commit(homePrefs, batch) },
            failed = { Log.w("HongGuoTV", "Home cache commit failed; pending changes retained for retry") },
        )

        private fun commit(target: SharedPreferences, values: Map<String, () -> Any?>): Boolean {
            val edit = target.edit()
            values.forEach { (key, encode) ->
                when (val value = encode()) {
                    null -> edit.remove(key)
                    is String -> edit.putString(key, value)
                    is Int -> edit.putInt(key, value)
                    is Float -> edit.putFloat(key, value)
                    is Boolean -> edit.putBoolean(key, value)
                    is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
                    else -> error("Unsupported library value")
                }
            }
            return edit.commit()
        }
    }

    private companion object {
        const val KEY_EPISODE_PROGRESS = "episodeProgress-v1"
        @Volatile private var processPersistence: PersistenceQueues? = null

        private fun persistenceFor(context: Context): PersistenceQueues {
            processPersistence?.let { return it }
            return synchronized(this) {
                processPersistence ?: PersistenceQueues(context.applicationContext).also { processPersistence = it }
            }
        }
    }

    private val app = context.applicationContext
    private val persistence = persistenceFor(app)

    /** 观看时长账本（按天+剧累加真实秒数），与观看历史解耦，供「观看统计」页使用。 */
    val watchTime = WatchTimeStore(app)

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor { task -> Thread(task, "hongguotv-library-load") }
    private val prefs = persistence.prefs
    private val homePrefs = persistence.homePrefs
    private val writes = persistence.writes
    private val homeWrites = persistence.homeWrites
    private var index: LibraryIndex? = null
    private val homes = mutableMapOf<ContentType, CatalogPage>()
    private val homeSavedAt = mutableMapOf<ContentType, Long>()
    // 启动播放 feed 候选快照：与首页缓存分开存放，命中即零网络起播。
    private var startupFeed: List<Series> = emptyList()
    private var startupFeedSavedAt = 0L

    private data class LoadedState(
        val index: LibraryIndex,
        val homes: Map<ContentType, CatalogPage>,
        val stamps: Map<ContentType, Long>,
        val feed: List<Series>,
        val feedAt: Long,
    )
    private var loading = false
    private var closed = false
    private val readyCallbacks = mutableListOf<() -> Unit>()
    private val errorCallbacks = mutableListOf<(Throwable) -> Unit>()
    val isLoaded get() = index != null

    /** Call before showing the first page. Successful/error callbacks run on the main thread. */
    fun loadAsync(onFailure: (Throwable) -> Unit = { Log.e("HongguoTV", "Local library failed to load", it) }, onReady: () -> Unit) {
        check(!closed)
        if (isLoaded) { onReady(); return }
        readyCallbacks += onReady
        errorCallbacks += onFailure
        if (loading) return
        loading = true
        loader.execute {
            val result = runCatching {
                // Flush the previous session's checkpoints, but never let a failed disk
                // commit hold the second launch behind the old queue for 30 seconds.
                // Both sessions share the same serial writers, so later values still win.
                writes.flush()
                homeWrites.flush()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                val libraryWritesReady = writes.awaitIdle(2, TimeUnit.SECONDS)
                val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L)
                val homeWritesReady = homeWrites.awaitIdle(remaining, TimeUnit.NANOSECONDS)
                if (!libraryWritesReady || !homeWritesReady) {
                    Log.w("HongGuoTV", "Previous library checkpoint is still pending; continuing startup")
                }
                // Read disk and overlay pending/in-flight writes under each queue's state
                // lock. A writer may finish disk I/O concurrently, but cannot clear its
                // in-flight snapshot until this read completes.
                val values = writes.readWithPending(
                    read = { prefs.all.toMutableMap() },
                    overlay = { disk, pending ->
                        pending.forEach { (key, encode) ->
                            val value = encode()
                            if (value == null) disk.remove(key) else disk[key] = value
                        }
                        disk
                    },
                )
                val homeValues = homeWrites.readWithPending(
                    read = { homePrefs.all.toMutableMap() },
                    overlay = { disk, pending ->
                        pending.forEach { (key, encode) ->
                            val value = encode()
                            if (value == null) disk.remove(key) else disk[key] = value
                        }
                        disk
                    },
                )
                val loaded = LibraryDisk.decode(values)
                val now = System.currentTimeMillis()
                val cached = mutableMapOf<ContentType, CatalogPage>()
                val stamps = mutableMapOf<ContentType, Long>()
                val migration = homePrefs.edit()
                val oldKeys = mutableListOf<String>()
                ContentType.entries.forEach { type ->
                    val key = "home-${type.storedValue}"
                    val legacy = values[key] as? String
                    val raw = (homeValues[key] as? String) ?: legacy.orEmpty()
                    CatalogSnapshot.decode(raw, now)?.let { page ->
                        cached[type] = page
                        stamps[type] = org.json.JSONObject(raw).getLong("savedAt")
                        if (!homeValues.containsKey(key)) migration.putString(key, raw)
                    }
                    if (legacy != null) oldKeys += key
                }
                // Do not race an older process-session cache write with migration.
                // A later launch can retry migration after the shared writer becomes idle.
                if (homeWritesReady && oldKeys.isNotEmpty() && migration.commit()) {
                    prefs.edit().also { edit -> oldKeys.forEach(edit::remove) }.commit()
                }
                // 启动 feed 快照：独立 key，坏数据/过期由 StartupFeedSnapshot.decode 挡掉。
                val feedRaw = homeValues["startup-feed"] as? String
                val feed = feedRaw?.let { StartupFeedSnapshot.decode(it, now) }.orEmpty()
                val feedAt = feedRaw?.let { raw ->
                    if (feed.isNotEmpty()) runCatching { org.json.JSONObject(raw).getLong("savedAt") }.getOrDefault(0L) else 0L
                } ?: 0L
                LoadedState(loaded, cached, stamps, feed, feedAt)
            }
            // 观看账本懒加载 + 清理过期（90 天前），同样在 loader 线程完成，不阻塞首屏。
            runCatching { watchTime.prune() }
            main.post {
                loading = false
                if (closed) { readyCallbacks.clear(); errorCallbacks.clear(); return@post }
                val ready = readyCallbacks.toList(); readyCallbacks.clear()
                val errors = errorCallbacks.toList(); errorCallbacks.clear()
                result.onSuccess { state ->
                    index = state.index
                    homes.putAll(state.homes); homeSavedAt.putAll(state.stamps)
                    startupFeed = state.feed; startupFeedSavedAt = state.feedAt
                    ready.forEach { it() }
                }.onFailure { failure -> errors.forEach { it(failure) } }
            }
        }
    }
    private fun state(): LibraryIndex = checkNotNull(index) { "Load the local library before accessing it" }
    private fun put(key: String, value: Any?) { writes.submit(mapOf(key to { value })) }
    private fun persist(vararg keys: String) {
        val state = state()
        val batch = linkedMapOf<String, () -> Any?>()
        keys.forEach { key ->
            // Each lambda captures an immutable snapshot; JSON is built by the serial writer.
            batch[key] = when (key) {
                "favorites" -> state.favorites().let { rows -> { LibraryDisk.series(rows) } }
                "later" -> state.later().let { rows -> { LibraryDisk.series(rows) } }
                "progress" -> state.history().let { rows -> { LibraryDisk.history(rows) } }
                "favoriteUpdates" -> state.updates().let { rows -> { LibraryDisk.updates(rows) } }
                "favoriteGroups" -> state.groupsSnapshot().let { rows -> { LibraryDisk.groups(rows) } }
                "searches" -> state.searches().let { rows -> { SearchHistory.encode(rows) } }
                "watched" -> state.watched().let { ids -> { ids } }
                "hidden" -> state.hidden().let { ids -> { ids } }
                else -> error("Unknown library partition")
            }
        }
        writes.submit(batch)
    }
    fun favorites() = state().favorites()
    fun favorite(id: String) = state().favorite(id)
    fun later() = state().later()
    fun queued(id: String) = state().queued(id)
    fun history(): List<WatchProgress> = state().history()
    fun progress(id: String): WatchProgress? = state().progress(id)
    fun searches() = state().searches()
    fun watched(id: String) = state().watched(id)
    fun hidden() = state().hidden()
    fun favoriteUpdate(id: String) = state().favoriteUpdate(id)
    fun updatedFavorites() = state().updatedFavorites()
    fun updates() = state().updates()
    fun groups() = state().groups()
    fun groupOf(id: String) = state().groupOf(id)
    fun setGroup(id: String, group: String?): Boolean = state().setGroup(id, group).also { if (it) persist("favoriteGroups") }
    fun favoriteLabel(id: String): String = favoriteUpdate(id)?.let {
        val season = if (it.hasNewSeason) "《${it.newSeasonTitle ?: "新季"}》已上线" else ""
        val episodes = if (it.added > 0) "新增 ${it.added} 集 · 更新至 ${it.total} 集" else "更新至 ${it.total} 集"
        listOf(season, episodes).filter { it.isNotEmpty() }.joinToString(" · ")
    } ?: ""
    // 云端收藏没有本地「更新检查」概念，旧版这里返回「尚未检查更新」占位文案，
    // 且 subtitle 非空导致 Media.kt 不会回退到 tags，于是每张云端收藏卡下方都挂着
    // 一句像故障的「尚未检查更新」。无更新记录时返回空串，副标题行自然不渲染。
    fun toggle(series: Series) = state().toggle(series).also { persist("favorites", "favoriteUpdates") }
    fun toggleLater(series: Series) = state().toggleLater(series).also { persist("later") }
    fun save(progress: WatchProgress) { if (state().save(progress)) persist("progress") }
    fun setWatched(id: String, value: Boolean) { if (state().setWatched(id, value)) persist("watched") }
    fun hide(id: String) { state().hide(id); persist("hidden") }
    fun unhideAll() { state().unhideAll(); persist("hidden") }
    fun rememberSearch(query: String, type: ContentType) { state().rememberSearch(query, type); persist("searches") }
    fun clearSearches() { state().clearSearches(); persist("searches") }
    fun removeSearch(query: String) { state().removeSearch(query); persist("searches") }
    fun removeHistory(id: String) { state().removeHistory(id); persist("progress", "watched"); removeEpisodeProgress(id) }
    fun clearHistory() { state().clearHistory(); persist("progress", "watched"); clearEpisodeProgress() }

    /** 云同步合并后一次性写回，避免逐条上传/下载造成 N 次磁盘提交。返回是否真的写了盘。 */
    fun replaceFavoritesMerged(rows: List<Series>): Boolean {
        if (!state().replaceFavorites(rows)) return false
        persist("favorites", "favoriteUpdates", "favoriteGroups")
        return true
    }

    /** 逐条修补收藏元数据（后台补齐剧种等），有变化才落盘。 */
    fun patchFavorites(updates: Map<String, Series>): Boolean {
        if (!state().patchFavorites(updates)) return false
        persist("favorites")
        return true
    }
    fun replaceHistoryMerged(rows: List<BackupProgress>): Boolean {
        if (!state().replaceHistory(rows)) return false
        persist("progress", "watched")
        return true
    }

    fun observeFavorite(id: String, count: Int, now: Long, acknowledge: Boolean = false, newSeason: Series? = null) {
        if (state().observeFavorite(id, count, now, acknowledge, newSeason)) persist("favoriteUpdates")
    }
    fun cachedHome(type: ContentType): CatalogPage? {
        state()
        val age = System.currentTimeMillis() - (homeSavedAt[type] ?: return null)
        return homes[type].takeIf { age in 0..7 * 24 * 60 * 60 * 1000L }
    }
    fun cacheHome(type: ContentType, items: List<Series>, hasMore: Boolean) {
        state()
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        val retained = items.take(30).map { it.copy(description = it.description.take(1500)) }
        homes[type] = CatalogPage(retained, hasMore)
        homeSavedAt[type] = now
        homeWrites.submit(mapOf("home-${type.storedValue}" to { CatalogSnapshot.encode(retained, hasMore, now) }))
    }

    /** 启动播放 feed 候选：命中返回带分集的剧，未加载/过期/坏数据返回空。 */
    fun cachedStartupFeed(): List<Series> {
        state()
        val age = System.currentTimeMillis() - startupFeedSavedAt
        return startupFeed.takeIf { it.isNotEmpty() && age in 0..7 * 24 * 60 * 60 * 1000L } ?: emptyList()
    }

    /** 起播后把最新 feed 快照落盘，下次启动即可零网络起播。 */
    fun cacheStartupFeed(items: List<Series>) {
        state()
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        val retained = items.take(30)
        startupFeed = retained
        startupFeedSavedAt = now
        homeWrites.submit(mapOf("startup-feed" to { StartupFeedSnapshot.encode(retained, now) }))
    }

    /** 脚本切换后剧 ID / 分集 vid 可能对不上，清掉快照避免下次起播旧剧失败。 */
    fun clearStartupFeed() {
        startupFeed = emptyList()
        startupFeedSavedAt = 0L
        homeWrites.submit(mapOf("startup-feed" to { null }))
    }
    var maxQuality: Int
        get() = state().settings.quality
        set(value) { val next = PlaybackQuality.normalize(value); if (next != maxQuality) { state().settings = state().settings.copy(quality = next); put("quality", next) } }
    var autoNext: Boolean
        get() = state().settings.autoNext
        set(value) { if (value != autoNext) { state().settings = state().settings.copy(autoNext = value); put("autoNext", value) } }
    var autoSeason: Boolean
        get() = state().settings.autoSeason
        set(value) { if (value != autoSeason) { state().settings = state().settings.copy(autoSeason = value); put("autoSeason", value) } }
    var danmaku: Boolean
        get() = state().settings.danmaku
        set(value) { if (value != danmaku) { state().settings = state().settings.copy(danmaku = value); put("danmaku", value) } }
    var danmakuOpacity: Int
        get() = state().settings.danmakuOpacity
        set(value) { val next = DanmakuPrefs.opacity(value); if (next != danmakuOpacity) { state().settings = state().settings.copy(danmakuOpacity = next); put("danmakuOpacity", next) } }
    var danmakuFont: Int
        get() = state().settings.danmakuFont
        set(value) { val next = DanmakuPrefs.font(value); if (next != danmakuFont) { state().settings = state().settings.copy(danmakuFont = next); put("danmakuFont", next) } }
    var danmakuSpeed: Int
        get() = state().settings.danmakuSpeed
        set(value) { val next = DanmakuPrefs.speed(value); if (next != danmakuSpeed) { state().settings = state().settings.copy(danmakuSpeed = next); put("danmakuSpeed", next) } }
    var danmakuRows: Int
        get() = state().settings.danmakuRows
        set(value) { val next = DanmakuPrefs.rows(value); if (next != danmakuRows) { state().settings = state().settings.copy(danmakuRows = next); put("danmakuRows", next) } }
    /** 合并弹幕：同一文本 [danmakuWindowSec] 秒内的重复合并为一条。设备本地显示偏好，默认开启。 */
    var danmakuMergeRepeat: Boolean
        get() = prefs.getBoolean("danmakuMergeRepeat", true)
        set(value) { prefs.edit().putBoolean("danmakuMergeRepeat", value).apply() }
    /**
     * 合并规则（全部设备本地偏好，不进备份协议）：
     * - danmakuShowN：滚动弹幕是否显示 ×N。焦点弹幕永远带 N，不受此项影响。
     * - danmakuFocus：是否把刷屏文案升格为焦点弹幕。
     * - danmakuWindowSec：统计时间窗，合并去重与焦点峰值共用；两开关全关也仍生效。
     * - danmakuFocusThreshold：焦点升格条数（滑动窗峰值）。
     * - danmakuHoldSteps：定格总时长，单位 0.5 秒（见 [DanmakuPrefs.holdSteps]）。
     * - danmakuCommentFocus：剧集评论是否参与互动补位（默认关闭；彩蛋档永不参与）。
     */
    var danmakuShowN: Boolean
        get() = prefs.getBoolean("danmakuShowN", true)
        set(value) { prefs.edit().putBoolean("danmakuShowN", value).apply() }
    var danmakuFocus: Boolean
        get() = prefs.getBoolean("danmakuFocus", true)
        set(value) { prefs.edit().putBoolean("danmakuFocus", value).apply() }
    var danmakuWindowSec: Int
        get() = DanmakuPrefs.windowSec(prefs.getInt("danmakuWindowSec", DanmakuPrefs.WINDOW_SEC_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuWindowSec", DanmakuPrefs.windowSec(value)).apply() }
    var danmakuFocusThreshold: Int
        get() = DanmakuPrefs.focusThreshold(prefs.getInt("danmakuFocusThreshold", DanmakuPrefs.FOCUS_THRESHOLD_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusThreshold", DanmakuPrefs.focusThreshold(value)).apply() }
    var danmakuHoldSteps: Int
        get() = DanmakuPrefs.holdSteps(prefs.getInt("danmakuHoldSteps", DanmakuPrefs.HOLD_STEPS_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuHoldSteps", DanmakuPrefs.holdSteps(value)).apply() }
    var danmakuCommentFocus: Boolean
        get() = prefs.getBoolean("danmakuCommentFocus", DanmakuPrefs.COMMENT_FOCUS_DEFAULT)
        set(value) { prefs.edit().putBoolean("danmakuCommentFocus", value).apply() }

    /**
     * 焦点外观（全部设备本地偏好，不进备份协议，全部存档位下标/模式值）：
     * - danmakuFocusScale：字号倍数档位（联动普通弹幕字号）。
     * - danmakuFocusSlots：同屏数量档位（1/2/3/4/全屏）。
     * - danmakuFocusPosition：位置样式档位（四面环绕/上方横排/左右两侧/随机铺满）。
     * - danmakuFocusFontColor：字体色模式（跟随原色/纯白/鎏金/暖白）。
     * - danmakuFocusBg：背景配色（0 推荐 / 1..32 指定 / 33 随机）。
     * - danmakuFocusBgAlpha：背景透明度档位（下标，默认 80%）。
     */
    var danmakuFocusScale: Int
        get() = DanmakuPrefs.focusScaleIdx(prefs.getInt("danmakuFocusScale", DanmakuPrefs.FOCUS_SCALE_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusScale", DanmakuPrefs.focusScaleIdx(value)).apply() }
    var danmakuFocusSlots: Int
        get() = DanmakuPrefs.focusSlotsIdx(prefs.getInt("danmakuFocusSlots", DanmakuPrefs.FOCUS_SLOTS_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusSlots", DanmakuPrefs.focusSlotsIdx(value)).apply() }
    var danmakuFocusPosition: Int
        get() = DanmakuPrefs.focusPosition(prefs.getInt("danmakuFocusPosition", DanmakuPrefs.FOCUS_POSITION_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusPosition", DanmakuPrefs.focusPosition(value)).apply() }
    var danmakuFocusFontColor: Int
        get() = DanmakuPrefs.focusFontColor(prefs.getInt("danmakuFocusFontColor", DanmakuPrefs.FOCUS_FONT_COLOR_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusFontColor", DanmakuPrefs.focusFontColor(value)).apply() }
    var danmakuFocusBg: Int
        get() = DanmakuPrefs.focusBg(prefs.getInt("danmakuFocusBg", DanmakuPrefs.FOCUS_BG_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusBg", DanmakuPrefs.focusBg(value)).apply() }
    var danmakuFocusBgAlpha: Int
        get() = DanmakuPrefs.focusBgAlphaIdx(prefs.getInt("danmakuFocusBgAlpha", DanmakuPrefs.FOCUS_BG_ALPHA_DEFAULT))
        set(value) { prefs.edit().putInt("danmakuFocusBgAlpha", DanmakuPrefs.focusBgAlphaIdx(value)).apply() }
    /**
     * 播控跟随画面旋转：开启后进度条、剧名、选项行、信息行、面板与弹幕都跟着画面一起转，
     * 关掉则只有画面转、播控始终横排。设备本地显示偏好，默认开启。
     *
     * 老 key（danmakuFollowRotation）只作为回退默认值读一次——早期版本只有「弹幕跟随」这一个
     * 开关，把它的值直接继承过来，老用户升级后行为不变，不会被重置成默认值。
     */
    var controlFollowRotation: Boolean
        get() = prefs.getBoolean("controlFollowRotation", prefs.getBoolean("danmakuFollowRotation", true))
        set(value) { prefs.edit().putBoolean("controlFollowRotation", value).apply() }

    // ---- 每集观看进度（选集进度环）----------------------------------------------------
    // 历史库按剧只存一条当前集，无法表达「每集看过多少」。这里用独立 prefs key 存一份
    // seriesId -> (集号 -> 0..1) 的映射，JSON 编解码，与「按剧一条」的 history 完全解耦，
    // 也不进 BackupData / 云同步协议。数据量小（一剧几十集），读写都走这一段同步 prefs，
    // 详情页打开时无需等 library.loadAsync 即可拿到进度。
    private val episodeProgressMap = java.util.concurrent.ConcurrentHashMap<String, MutableMap<Int, Float>>()
    private val episodeProgressLoaded = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun loadEpisodeProgress() {
        if (episodeProgressLoaded.compareAndSet(false, true)) {
            val raw = prefs.getString(KEY_EPISODE_PROGRESS, null) ?: return
            runCatching {
                val root = org.json.JSONObject(raw)
                root.keys().forEach { sid ->
                    val obj = root.optJSONObject(sid) ?: return@forEach
                    val perSeries = HashMap<Int, Float>()
                    obj.keys().forEach { key ->
                        key.toIntOrNull()?.let { idx -> obj.optDouble(key).toFloat().coerceIn(0f, 1f).let { perSeries[idx] = it } }
                    }
                    if (perSeries.isNotEmpty()) episodeProgressMap[sid] = perSeries
                }
            }
        }
    }

    private fun persistEpisodeProgress() {
        val root = org.json.JSONObject()
        episodeProgressMap.forEach { (sid, perSeries) ->
            val obj = org.json.JSONObject()
            perSeries.forEach { (idx, ratio) -> obj.put(idx.toString(), ratio.toDouble()) }
            root.put(sid, obj)
        }
        prefs.edit().putString(KEY_EPISODE_PROGRESS, root.toString()).apply()
    }

    /** 读取某剧的每集进度快照（集号 -> 0..1）。 */
    fun episodeProgress(seriesId: String): Map<Int, Float> {
        loadEpisodeProgress()
        return episodeProgressMap[seriesId]?.toMap() ?: emptyMap()
    }

    /** 记录某剧某集的观看进度（0..1）。退出/切集/播完时由 PlayerSession 调用。 */
    fun saveEpisodeProgress(seriesId: String, index: Int, ratio: Float) {
        loadEpisodeProgress()
        val perSeries = episodeProgressMap.getOrPut(seriesId) { HashMap() }
        perSeries[index] = ratio.coerceIn(0f, 1f)
        persistEpisodeProgress()
    }

    /** 删除某剧的全部每集进度（清除观看记录时调用）。 */
    fun removeEpisodeProgress(seriesId: String) {
        loadEpisodeProgress()
        if (episodeProgressMap.remove(seriesId) != null) persistEpisodeProgress()
    }

    /** 清空全部每集进度（清空观看历史时调用）。 */
    fun clearEpisodeProgress() {
        loadEpisodeProgress()
        if (episodeProgressMap.isNotEmpty()) {
            episodeProgressMap.clear()
            persistEpisodeProgress()
        }
    }
    /**
     * 自动降低分辨率：检测到长边非 8 倍数对齐的 1080p 档（部分设备会顶部绿屏并卡死）时，
     * 自动降到低分辨率播放。设备本地偏好，默认关闭。
     */
    var autoDowngradeNonAligned: Boolean
        get() = prefs.getBoolean("autoDowngradeNonAligned", false)
        set(value) { prefs.edit().putBoolean("autoDowngradeNonAligned", value).apply() }
    var playbackSpeed: Float
        get() = state().settings.speed
        set(value) { val next = PlaybackSpeed.normalize(value); if (next != playbackSpeed) { state().settings = state().settings.copy(speed = next); put("playbackSpeed", next) } }
    var frameMode: VideoFrameMode
        get() = state().settings.frame
        set(value) { if (value != frameMode) { state().settings = state().settings.copy(frame = value); put("frameMode", value.name) } }
    /** 画面旋转：全局设置，播放器进入时读它作默认角度；仅作用播放页画面。 */
    var screenRotation: VideoRotation
        get() = state().settings.rotation
        set(value) { if (value != screenRotation) { state().settings = state().settings.copy(rotation = value); put("screenRotation", value.name) } }
    /** 旋转范围：设备本地偏好（不进云备份），决定播放页旋转图标可切的角度集合，默认横竖旋转。 */
    var rotationScope: RotationScope
        get() = RotationScope.fromStored(prefs.getString("rotationScope", null))
        set(value) { prefs.edit().putString("rotationScope", value.name).apply() }
    var showClock: Boolean
        get() = state().settings.showClock
        set(value) { if (value != showClock) { state().settings = state().settings.copy(showClock = value); put("showClock", value) } }
    /** Player overlays are device-local display preferences, independent of playback and clock visibility. */
    var videoInfoMode: Int
        get() = prefs.getInt("videoInfoMode", 0).coerceIn(0, 3)
        set(value) { prefs.edit().putInt("videoInfoMode", value.coerceIn(0, 3)).apply() }
    /** 界面整体缩放百分比：100 为原尺寸，供字体偏小的电视调大。范围 80–200。 */
    var uiScale: Int
        get() = prefs.getInt("uiScale", 100).coerceIn(80, 200)
        set(value) { prefs.edit().putInt("uiScale", value.coerceIn(80, 200)).apply() }
    var showNetworkSpeed: Boolean
        get() = prefs.getBoolean("showNetworkSpeed", false)
        set(value) { prefs.edit().putBoolean("showNetworkSpeed", value).apply() }
    /** 屏幕最底部常驻一条极细进度条；设备本地显示偏好，默认关闭。 */
    var persistentProgress: Boolean
        get() = prefs.getBoolean("persistentProgress", false)
        set(value) { prefs.edit().putBoolean("persistentProgress", value).apply() }
    /** 是否在页面顶部显示可点击的返回箭头；默认关闭，遥控器返回键始终可用。 */
    var showScreenBack: Boolean
        get() = prefs.getBoolean("showScreenBack", false)
        set(value) { prefs.edit().putBoolean("showScreenBack", value).apply() }
    /** Reset only playback preferences; preserve catalog filters and device/interface preferences. */
    fun resetPlaybackPreferences() {
        val defaults = LibraryDisk.decode(emptyMap<String, Any?>()).settings
        maxQuality = defaults.quality
        playbackSpeed = defaults.speed
        autoNext = defaults.autoNext
        autoSeason = defaults.autoSeason
        frameMode = defaults.frame
        danmaku = defaults.danmaku
        danmakuOpacity = defaults.danmakuOpacity
        danmakuFont = defaults.danmakuFont
        danmakuSpeed = defaults.danmakuSpeed
        danmakuRows = defaults.danmakuRows
        danmakuMergeRepeat = true
        controlFollowRotation = true
        rotationScope = RotationScope.HORIZONTAL_VERTICAL
        autoDowngradeNonAligned = false
    }

    /** Restore playback/interface preferences while retaining all user library data. */
    fun resetSettings() {
        val defaults = LibraryDisk.decode(emptyMap<String, Any?>()).settings
        state().settings = defaults
        prefs.edit().remove("videoInfoMode").remove("showNetworkSpeed")
            .remove("persistentProgress").remove("showScreenBack")
            .remove("danmakuMergeRepeat")
            .remove("danmakuFollowRotation").remove("controlFollowRotation")
            .remove("rotationScope")
            .remove("autoDowngradeNonAligned").apply()
        writes.submit(mapOf(
            "quality" to { defaults.quality }, "playbackSpeed" to { defaults.speed },
            "autoNext" to { defaults.autoNext },
            "frameMode" to { defaults.frame.name }, "autoSeason" to { defaults.autoSeason },
            "danmaku" to { defaults.danmaku }, "danmakuOpacity" to { defaults.danmakuOpacity },
            "danmakuFont" to { defaults.danmakuFont }, "danmakuSpeed" to { defaults.danmakuSpeed },
            "danmakuRows" to { defaults.danmakuRows }, "showClock" to { defaults.showClock }
        ))
    }

    /**
     * Permanently stop this process-owned persistence pair before destructive storage reset.
     * The loader is stopped first because it can still migrate cache data directly; only after
     * it exits are both serial writers closed and drained. A timeout means callers MUST NOT
     * delete preferences, because an in-flight commit could otherwise recreate cleared data.
     */
    fun shutdownAndAwait(timeoutSeconds: Long = 30): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        close()
        if (!loader.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)) return false

        writes.close()
        homeWrites.close()
        val remainingWrites = (deadline - System.nanoTime()).coerceAtLeast(0L)
        if (!writes.awaitClosed(remainingWrites, TimeUnit.NANOSECONDS)) return false
        val remainingHomes = (deadline - System.nanoTime()).coerceAtLeast(0L)
        return homeWrites.awaitClosed(remainingHomes, TimeUnit.NANOSECONDS)
    }

    /** Wait for currently queued writes without permanently shutting down process queues. */
    fun closeAndAwait(timeoutSeconds: Long = 15): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        close()
        val loaderDone = loader.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)
        val afterLoader = (deadline - System.nanoTime()).coerceAtLeast(0L)
        val writesDone = writes.awaitIdle(afterLoader, TimeUnit.NANOSECONDS)
        val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L)
        val homesDone = homeWrites.awaitIdle(remaining, TimeUnit.NANOSECONDS)
        return loaderDone && writesDone && homesDone
    }

    /** Requests prompt background commit, without lifecycle-thread disk waits. */
    fun flush() {
        writes.flush(); homeWrites.flush()
    }
    /** Close this Library view; process-owned persistence queues remain reusable for relaunch. */
    fun close() {
        if (closed) return
        closed = true
        readyCallbacks.clear(); errorCallbacks.clear()
        loader.shutdown()
        // Keep the process-owned queues alive for a quick relaunch; flush without blocking
        // the lifecycle thread. Their single writer preserves ordering across Library instances.
        writes.flush()
        homeWrites.flush()
    }
}
