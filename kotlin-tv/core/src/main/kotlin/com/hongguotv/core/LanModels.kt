// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 局域网互动的业务数据结构与编解码（纯 JVM）。
 *
 * 覆盖：播放状态上报、甩屏接力、播控指令、跨端弹幕、双屏同看、资料同步、离线片源互传。
 * 所有字符串字段经 [LanProtocol.safeText] 截断，JSON 解析容错，任何异常报文都不应影响播放。
 */
object LanModels {

    /** 一端当前播放状态；供手机副屏、回家续播、双屏同看使用。 */
    data class Playback(
        val seriesId: String = "",
        val title: String = "",
        val cover: String = "",
        val episodeId: String = "",
        val episodeIndex: Int = 0,
        val episodeCount: Int = 0,
        val episodeLabel: String = "",
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val playing: Boolean = false,
        val episodes: List<String> = emptyList(),
        val senderName: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("seriesId", seriesId).put("title", title).put("cover", cover)
            .put("episodeId", episodeId).put("episodeIndex", episodeIndex)
            .put("episodeCount", episodeCount).put("episodeLabel", episodeLabel)
            .put("positionMs", positionMs).put("durationMs", durationMs)
            .put("playing", playing)
            .put("episodes", JSONArray().also { episodes.forEach(it::put) })
            .put("senderName", senderName)

        companion object {
            fun fromJson(json: JSONObject): Playback = Playback(
                seriesId = LanProtocol.safeText(json.optString("seriesId"), 120),
                title = LanProtocol.safeText(json.optString("title"), 120),
                cover = LanProtocol.safeText(json.optString("cover"), 600),
                episodeId = LanProtocol.safeText(json.optString("episodeId"), 120),
                episodeIndex = json.optInt("episodeIndex"),
                episodeCount = json.optInt("episodeCount"),
                episodeLabel = LanProtocol.safeText(json.optString("episodeLabel"), 60),
                positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                durationMs = json.optLong("durationMs").coerceAtLeast(0L),
                playing = json.optBoolean("playing"),
                episodes = json.optJSONArray("episodes")?.let { arr ->
                    (0 until arr.length()).mapNotNull { runCatching { arr.optString(it) }.getOrNull() }
                        .filter { it.isNotBlank() }.take(2000)
                }.orEmpty(),
                senderName = LanProtocol.safeText(json.optString("senderName"), 40),
            )
        }
    }

    /** 甩屏接力：与 [Playback] 同构，额外带「是否请求接管」语义。 */
    fun handoffJson(playback: Playback, requestId: Long): JSONObject =
        playback.toJson().put("requestId", requestId)

    /** 播控指令。 */
    data class Command(
        val action: LanProtocol.Action,
        val positionMs: Long = 0L,
        val deltaMs: Long = 0L,
        val episodeIndex: Int = -1,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("action", action.wire).put("positionMs", positionMs)
            .put("deltaMs", deltaMs).put("episodeIndex", episodeIndex)

        companion object {
            fun fromJson(json: JSONObject): Command? {
                val action = LanProtocol.Action.from(json.optString("action")) ?: return null
                return Command(
                    action = action,
                    positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                    deltaMs = json.optLong("deltaMs"),
                    episodeIndex = json.optInt("episodeIndex", -1),
                )
            }
        }
    }

    /** 一条跨端弹幕（手机发到电视/电视发到手机，实时上屏）。 */
    data class Danmaku(
        val text: String,
        val color: Int? = null,
        val sender: String = "",
        val atMs: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("text", text).put("color", color ?: JSONObject.NULL)
            .put("sender", sender).put("at", atMs)

        companion object {
            fun fromJson(json: JSONObject): Danmaku? {
                val text = LanProtocol.safeText(json.optString("text"), 80).takeIf { it.isNotBlank() } ?: return null
                val colorValue = json.opt("color")
                val color = (colorValue as? Number)?.toInt()
                return Danmaku(
                    text = text,
                    color = color,
                    sender = LanProtocol.safeText(json.optString("sender"), 40),
                    atMs = json.optLong("at"),
                )
            }
        }
    }

    /** 双屏同看状态。 */
    data class WatchParty(
        val enabled: Boolean = false,
        val seriesId: String = "",
        val episodeId: String = "",
        val episodeIndex: Int = 0,
        val positionMs: Long = 0L,
        val playing: Boolean = false,
        val hostId: String = "",
        /** 进度校正是否由 host 主导（guest 只跟随，避免两端互相拉扯）。 */
        val isHost: Boolean = false,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("enabled", enabled).put("seriesId", seriesId).put("episodeId", episodeId)
            .put("episodeIndex", episodeIndex).put("positionMs", positionMs)
            .put("playing", playing).put("hostId", hostId).put("isHost", isHost)

        companion object {
            fun fromJson(json: JSONObject): WatchParty = WatchParty(
                enabled = json.optBoolean("enabled"),
                seriesId = LanProtocol.safeText(json.optString("seriesId"), 120),
                episodeId = LanProtocol.safeText(json.optString("episodeId"), 120),
                episodeIndex = json.optInt("episodeIndex"),
                positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                playing = json.optBoolean("playing"),
                hostId = LanProtocol.safeText(json.optString("hostId"), 120),
                isHost = json.optBoolean("isHost"),
            )
        }
    }

    /** 离线片源互传的描述。 */
    data class FileOffer(
        val transferId: Long,
        val name: String,
        val size: Long,
        /** CACHE / BACKUP / MEDIA */
        val kind: String = "MEDIA",
        val sender: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("transferId", transferId).put("name", name).put("size", size)
            .put("kind", kind).put("sender", sender)

        companion object {
            fun fromJson(json: JSONObject): FileOffer? {
                val name = LanProtocol.safeText(json.optString("name"), 180).takeIf { it.isNotBlank() } ?: return null
                val size = json.optLong("size")
                if (size <= 0L || size > 2L * 1024 * 1024 * 1024) return null
                return FileOffer(
                    transferId = json.optLong("transferId"),
                    name = name,
                    size = size,
                    kind = LanProtocol.safeText(json.optString("kind"), 24).ifBlank { "MEDIA" },
                    sender = LanProtocol.safeText(json.optString("sender"), 40),
                )
            }
        }
    }

    /**
     * 局域网双向资料合并（纯逻辑，不依赖 Android）。
     *
     * 合并规则与时延/冲突处理：
     * - 收藏、稍后看：按 id 取并集，元数据缺失的字段用另一侧补齐。
     * - 历史进度：按 series.id 比较 updatedAt，取较新的一条（不倒退）。
     * - 观看统计：按 (day, seriesId) 取 seconds 较大者（两端都看同一部不重复累加）；
     *   会话流水按 (seriesId, startAt, seconds) 去重后并集。
     */
    object SyncMerge {
        fun favorites(local: List<Series>, remote: List<Series>): List<Series> {
            val merged = LinkedHashMap<String, Series>()
            local.forEach { merged[it.id] = it }
            remote.forEach { incoming ->
                val cur = merged[incoming.id]
                merged[incoming.id] = if (cur == null) incoming else mergeSeries(cur, incoming)
            }
            return merged.values.toList()
        }

        fun history(local: List<BackupProgress>, remote: List<BackupProgress>): List<BackupProgress> {
            val merged = LinkedHashMap<String, BackupProgress>()
            local.forEach { merged[it.series.id] = it }
            remote.forEach { incoming ->
                val cur = merged[incoming.series.id]
                if (cur == null || incoming.updatedAt > cur.updatedAt) {
                    merged[incoming.series.id] = incoming
                }
            }
            return merged.values.toList()
        }

        /** 观看时长按天聚合：day -> seriesId -> 秒数。 */
        fun watchDays(local: Map<String, Map<String, Long>>, remote: Map<String, Map<String, Long>>): Map<String, Map<String, Long>> {
            val out = LinkedHashMap<String, MutableMap<String, Long>>()
            local.forEach { (day, bySeries) ->
                out.getOrPut(day) { LinkedHashMap() }.putAll(bySeries)
            }
            remote.forEach { (day, bySeries) ->
                val target = out.getOrPut(day) { LinkedHashMap() }
                bySeries.forEach { (sid, seconds) ->
                    target[sid] = maxOf(target[sid] ?: 0L, seconds)
                }
            }
            return out
        }

        data class SessionKey(val seriesId: String, val startAt: Long, val seconds: Long)
        data class SessionRow(
            val seriesId: String, val title: String, val type: String,
            val startAt: Long, val endAt: Long, val seconds: Long,
        ) {
            val key get() = SessionKey(seriesId, startAt, seconds)
        }

        fun sessions(local: List<SessionRow>, remote: List<SessionRow>): List<SessionRow> {
            val seen = LinkedHashSet<SessionKey>()
            val out = ArrayList<SessionRow>()
            (local + remote).forEach { row ->
                if (seen.add(row.key)) out += row
            }
            return out.sortedBy { it.startAt }
        }

        private fun mergeSeries(a: Series, b: Series): Series = a.copy(
            title = a.title.ifBlank { b.title },
            cover = a.cover.ifBlank { b.cover },
            tags = a.tags.ifBlank { b.tags },
            badge = a.badge.ifBlank { b.badge },
            description = a.description.ifBlank { b.description },
            episodes = if (a.episodes.size >= b.episodes.size) a.episodes else b.episodes,
            heat = a.heat.ifBlank { b.heat },
            rank = if (a.rank > 0) a.rank else b.rank,
            badgeInfo = if (a.badgeInfo.text.isNotBlank()) a.badgeInfo else b.badgeInfo,
        )
    }
}
