// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/** Main-thread-owned library. JSON is parsed once, and getters never parse or sort. */
class LibraryIndex(
    data: BackupData,
    updates: Map<String, FavoriteUpdate> = emptyMap(),
    private val maxFavorites: Int = MAX_FAVORITES,
    private val maxHistory: Int = MAX_HISTORY,
) {
    companion object {
        /**
         * 本机收藏/历史上限必须 ≥ 云端可能下发的全集，否则云同步会陷入死循环：
         * 合并出云端全集 → 本机只存前 N 条 → 下一轮把剩下的判成「云端有本机无」再下载一遍，
         * 「已同步 · 下载 N 条」永远降不下来、永远不显示「已是最新」。
         * 真实账号云端历史可达 800+ 条（2026-12 实测 862），旧的 200/500 上限远远不够。
         * 5000 足够覆盖任何合理规模；UI 侧本就按 20 条分页滚动，增大上限不影响渲染性能。
         */
        const val MAX_FAVORITES = 5000
        const val MAX_HISTORY = 5000
    }
    private var favoriteRows = data.favorites.distinctBy { it.id }.take(maxFavorites)
    private var favoriteIds = favoriteRows.map { it.id }.toSet()
    private var laterRows = data.later.distinctBy { it.id }.take(100)
    private var laterIds = laterRows.map { it.id }.toSet()
    private var historyRows = data.history.sortedByDescending { it.updatedAt }.distinctBy { it.series.id }.take(maxHistory)
    private val progressById = historyRows.associateBy { it.series.id }.toMutableMap()
    private var watchedIds = data.watched.toSet()
    private var hiddenIds = data.hidden.take(500).toSet()
    private var searchRows = data.searches.take(20)
    private var updateRows = updates.filterKeys { it in favoriteIds }
    private var updateCount = updateRows.values.count { it.added > 0 }
    private var groupById = data.favoriteGroups.filterKeys { it in favoriteIds }
    var settings = data.settings

    fun favorites() = favoriteRows
    fun favorite(id: String) = id in favoriteIds
    fun later() = laterRows
    fun queued(id: String) = id in laterIds
    fun history() = historyRows
    fun progress(id: String) = progressById[id]
    fun watched(id: String) = id in watchedIds
    fun watched() = watchedIds
    fun hidden() = hiddenIds
    fun searches() = searchRows
    fun updates() = updateRows
    fun favoriteUpdate(id: String) = updateRows[id]
    fun updatedFavorites() = updateCount
    fun groups() = favoriteRows.mapNotNull { groupById[it.id] }.distinct()
    fun groupOf(id: String) = groupById[id]
    fun groupsSnapshot() = groupById.toMap()
    fun setGroup(id: String, group: String?): Boolean {
        if (!favorite(id)) return false
        val name = group?.trim()?.filterNot { it.isISOControl() }?.take(12).orEmpty()
        if (name.isEmpty()) {
            if (id !in groupById) return false
            groupById = groupById - id
            return true
        }
        if (groupById[id] == name) return false
        if (name !in groupById.values && groupById.values.toSet().size >= 20) return false
        groupById = groupById + (id to name)
        return true
    }

    /** 就地修补收藏条目的元数据（剧种/题材/分集等），不改顺序、不增删条目。 */
    fun patchFavorites(updates: Map<String, Series>): Boolean {
        if (updates.isEmpty()) return false
        var changed = false
        val next = favoriteRows.map { row ->
            val patch = updates[row.id]
            if (patch == null || patch == row) row else {
                changed = true
                patch
            }
        }
        if (!changed) return false
        favoriteRows = next
        favoriteIds = favoriteRows.map { it.id }.toSet()
        return true
    }

    fun toggle(series: Series): Boolean {
        val added = !favorite(series.id)
        favoriteRows = (if (added) listOf(series) + favoriteRows else favoriteRows.filterNot { it.id == series.id }).take(maxFavorites)
        favoriteIds = favoriteRows.map { it.id }.toSet()
        updateRows = updateRows.filterKeys { it in favoriteIds }
        updateCount = updateRows.values.count { it.added > 0 }
        if (!added) groupById = groupById - series.id
        return added
    }
    fun toggleLater(series: Series): Boolean {
        val added = !queued(series.id)
        laterRows = (if (added) listOf(series) + laterRows else laterRows.filterNot { it.id == series.id }).take(100)
        laterIds = laterRows.map { it.id }.toSet()
        return added
    }
    /** A paused player's identical checkpoint does not refresh its timestamp or trigger a write. */
    fun save(progress: BackupProgress): Boolean {
        // 落盘前先按「片尾余量」收敛一次：最后几秒退出 / 片源时长高报时播放器收不到 ENDED，
        // 只有在这里补判，历史与详情才不会留下一条 99% 的未看完记录。
        val settled = WatchState.settle(progress)
        val previous = progressById[settled.series.id]
        if (previous != null && previous.copy(updatedAt = settled.updatedAt) == settled) return false
        historyRows = (listOf(settled) + historyRows.filterNot { it.series.id == settled.series.id }).take(maxHistory).sortedByDescending { it.updatedAt }
        progressById.clear()
        historyRows.forEach { progressById[it.series.id] = it }
        return true
    }
    fun setWatched(id: String, value: Boolean): Boolean {
        if (watched(id) == value) return false
        watchedIds = if (value) watchedIds + id else watchedIds - id
        return true
    }
    fun hide(id: String) { hiddenIds = (hiddenIds + id).toList().takeLast(500).toSet() }
    fun unhideAll() { hiddenIds = emptySet() }
    fun rememberSearch(query: String, type: ContentType) { searchRows = SearchHistory.remember(searchRows, query, type) }
    fun clearSearches() { searchRows = emptyList() }
    fun removeSearch(query: String) { searchRows = searchRows.filterNot { it.query == query } }
    fun removeHistory(id: String) {
        historyRows = historyRows.filterNot { it.series.id == id }
        progressById.remove(id)
        watchedIds = watchedIds - id
    }
    fun clearHistory() { historyRows = emptyList(); progressById.clear(); watchedIds = emptySet() }

    /**
     * 判重签名：只取「身份 + 列表展示必需」的字段。
     *
     * 不能直接用 Series 相等性判重——[Series] 里带着 heat（热度文本）、rank、description、
     * badgeInfo 等运营字段，云端每轮返回的热度计数都会变，对象永远不等，
     * 幂等就形同虚设（每 60 秒照写一次盘）。封面换图会改变签名，正常落盘。
     */
    private fun seriesSig(s: Series): String = s.id + '\u0001' + s.title + '\u0001' + s.cover

    /**
     * 云同步合并后一次性写回收藏全集：重建 id 索引与关联的分组/更新元数据。
     *
     * 返回是否真的有变化——自动轮询每分钟跑一次，若无变化必须跳过写盘，
     * 否则会在电视盒子的 eMMC 上无谓地反复落盘（并且触发无意义的 UI 刷新）。
     */
    fun replaceFavorites(rows: List<Series>): Boolean {
        val next = rows.distinctBy { it.id }.take(maxFavorites)
        if (next.size == favoriteRows.size &&
            next.indices.all { seriesSig(next[it]) == seriesSig(favoriteRows[it]) }
        ) return false
        favoriteRows = next
        favoriteIds = favoriteRows.map { it.id }.toSet()
        updateRows = updateRows.filterKeys { it in favoriteIds }
        updateCount = updateRows.values.count { it.added > 0 }
        groupById = groupById.filterKeys { it in favoriteIds }
        return true
    }

    /**
     * 云同步合并后一次性写回历史全集：按时间排序并重建进度索引。
     * 同上，无变化返回 false，调用方据此跳过落盘。
     *
     * 签名含进度字段：播放位置/集数变了必须落盘，但热度等运营字段不参与。
     */
    fun replaceHistory(rows: List<BackupProgress>): Boolean {
        // 云端没有 completed 字段，合并进来的进度一律重新判一次「看完」，与本机口径统一。
        val next = rows.map(WatchState::settle).sortedByDescending { it.updatedAt }.distinctBy { it.series.id }.take(maxHistory)
        val same = next.size == historyRows.size && next.indices.all { i ->
            val a = next[i]
            val b = historyRows[i]
            seriesSig(a.series) == seriesSig(b.series) &&
                a.episodeId == b.episodeId && a.episodeIndex == b.episodeIndex &&
                a.position == b.position && a.duration == b.duration &&
                a.completed == b.completed && a.updatedAt == b.updatedAt
        }
        if (same) return false
        historyRows = next
        progressById.clear()
        historyRows.forEach { progressById[it.series.id] = it }
        watchedIds = watchedIds.intersect(historyRows.map { it.series.id }.toSet())
        return true
    }

    fun observeFavorite(id: String, count: Int, now: Long, acknowledge: Boolean, newSeason: Series? = null): Boolean {
        if (!favorite(id)) return false
        val previous = updateRows[id]
        var next = previous?.observe(count, now, acknowledge) ?: FavoriteUpdate.first(count, now)
        if (!acknowledge) next = next.observeNewSeason(newSeason?.id, newSeason?.title, now)
        if (previous == next) return false
        updateRows = updateRows + (id to next)
        updateCount += (if (next.hasUpdate) 1 else 0) - (if (previous?.hasUpdate == true) 1 else 0)
        return true
    }
    fun snapshot() = BackupData(favoriteRows, historyRows, watchedIds, searchRows, settings, laterRows, hiddenIds, groupById)
}

/** Keeps the native-library-v1 disk keys and rich local metadata compatible with older APKs. */
object LibraryDisk {
    fun decode(values: Map<String, *>): LibraryIndex {
        fun rows(key: String) = runCatching { JSONArray(values[key] as? String ?: "[]") }.getOrDefault(JSONArray())
        fun series(key: String): List<Series> {
            val data = rows(key)
            return (0 until data.length()).mapNotNull { runCatching { Series.fromJson(data.getJSONObject(it)) }.getOrNull() }
        }
        fun ids(key: String) = (values[key] as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
        val history = rows("progress").let { rows ->
            (0 until rows.length()).mapNotNull { i -> runCatching {
                val o = rows.getJSONObject(i)
                BackupProgress(Series.fromJson(o.getJSONObject("series")), o.getString("episodeId"), o.getInt("episodeIndex"),
                    o.getLong("position"), o.getLong("duration"), o.optBoolean("completed"), o.getLong("updatedAt"),
                    // 旧备份没有这个字段，optInt 给 0；UI 侧 0 视为未知。
                    o.optInt("episodeCount"))
            }.getOrNull() }
            // 旧版本只靠 ENDED 标记看完，盘上存着大量「99% 未看完」的记录：读盘时统一补判一次，
            // 用户升级后历史页/详情页立刻就是对的，不必等下一次播放。
        }.map(WatchState::settle)
        val rawUpdates = runCatching { JSONObject(values["favoriteUpdates"] as? String ?: "{}") }.getOrDefault(JSONObject())
        val updates = rawUpdates.keys().asSequence().mapNotNull { id -> FavoriteUpdate.decode(rawUpdates.optJSONObject(id))?.let { id to it } }.toMap()
        val settings = BackupSettings(PlaybackQuality.normalize((values["quality"] as? Number)?.toInt() ?: PlaybackQuality.AUTO_HIGH),
            PlaybackSpeed.normalize((values["playbackSpeed"] as? Number)?.toFloat() ?: 1f), values["autoNext"] as? Boolean ?: true,
            VideoFrameMode.fromStored(values["frameMode"] as? String), values["autoSeason"] as? Boolean ?: true,
            values["danmaku"] as? Boolean ?: true,
            DanmakuPrefs.opacity((values["danmakuOpacity"] as? Number)?.toInt() ?: DanmakuPrefs.OPACITY_DEFAULT),
            DanmakuPrefs.font((values["danmakuFont"] as? Number)?.toInt() ?: DanmakuPrefs.FONT_DEFAULT),
            DanmakuPrefs.speed((values["danmakuSpeed"] as? Number)?.toInt() ?: DanmakuPrefs.SPEED_DEFAULT),
            DanmakuPrefs.rows((values["danmakuRows"] as? Number)?.toInt() ?: DanmakuPrefs.ROWS_DEFAULT),
            values["showClock"] as? Boolean ?: false,
            rotation = VideoRotation.fromStored(values["screenRotation"] as? String))
        val groupMap = runCatching { JSONObject(values["favoriteGroups"] as? String ?: "{}") }.getOrDefault(JSONObject())
            .let { o -> o.keys().asSequence().mapNotNull { k -> (o.opt(k) as? String)?.let { k to it } }.toMap() }
        return LibraryIndex(BackupData(series("favorites"), history, ids("watched"),
            SearchHistory.decode(values["searches"] as? String ?: "[]"), settings, series("later"), ids("hidden"), groupMap), updates)
    }
    fun series(rows: List<Series>) = JSONArray(rows.map { it.toJson() }).toString()
    fun history(rows: List<BackupProgress>) = JSONArray(rows.map { p ->
        JSONObject().put("series", p.series.toJson()).put("episodeId", p.episodeId).put("episodeIndex", p.episodeIndex)
            .put("position", p.position).put("duration", p.duration).put("completed", p.completed).put("updatedAt", p.updatedAt)
            .put("episodeCount", p.episodeCount)
    }).toString()
    fun updates(rows: Map<String, FavoriteUpdate>) = JSONObject().also { result -> rows.forEach { (id, update) -> result.put(id, update.json()) } }.toString()
    fun groups(rows: Map<String, String>) = JSONObject().also { result -> rows.forEach { (id, name) -> result.put(id, name) } }.toString()
}
