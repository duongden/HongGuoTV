// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LanModelsTest {
    @Test fun playbackRoundTrip() {
        val pb = LanModels.Playback(
            seriesId = "hongguo:123", title = "悲仙路", cover = "https://x/c.jpg",
            episodeId = "ep-9", episodeIndex = 8, episodeCount = 40, episodeLabel = "第9集",
            positionMs = 125_000L, durationMs = 600_000L, playing = true,
            episodes = listOf("ep-1", "ep-2", "ep-9"), senderName = "客厅电视",
        )
        val parsed = LanModels.Playback.fromJson(JSONObject(pb.toJson().toString()))
        assertEquals(pb, parsed)
    }

    @Test fun commandAndDanmaku() {
        val cmd = LanModels.Command(LanProtocol.Action.SEEK, positionMs = 30_000L)
        assertEquals(cmd, LanModels.Command.fromJson(JSONObject(cmd.toJson().toString())))
        val d = LanModels.Danmaku("好看！", 0xFFFFFF, "手机", 12L)
        assertEquals(d, LanModels.Danmaku.fromJson(JSONObject(d.toJson().toString())))
        assertNull(LanModels.Danmaku.fromJson(JSONObject().put("text", "   ")))
        assertNull(LanModels.Command.fromJson(JSONObject()))
    }

    @Test fun syncMergeFavoritesAndHistory() {
        val a = Series("s1", "剧A", cover = "", tags = "古装", episodes = listOf("e1"))
        val b = Series("s1", "", cover = "https://c", tags = "", episodes = listOf("e1", "e2"))
        val merged = LanModels.SyncMerge.favorites(listOf(a), listOf(b))
        assertEquals(1, merged.size)
        assertEquals("剧A", merged[0].title)
        assertEquals("https://c", merged[0].cover)
        assertEquals("古装", merged[0].tags)
        assertEquals(2, merged[0].episodes.size)

        val old = BackupProgress(a, "e1", 0, 1000L, 60_000L, false, 100L)
        val newer = BackupProgress(a, "e2", 1, 5000L, 60_000L, false, 200L)
        assertEquals("e2", LanModels.SyncMerge.history(listOf(old), listOf(newer)).first().episodeId)
        assertEquals("e2", LanModels.SyncMerge.history(listOf(newer), listOf(old)).first().episodeId)
    }

    @Test fun syncMergeWatchTimeAndSessions() {
        val local = mapOf("2026-12-22" to mapOf("s1" to 100L, "s2" to 40L))
        val remote = mapOf("2026-12-22" to mapOf("s1" to 60L, "s3" to 30L))
        val merged = LanModels.SyncMerge.watchDays(local, remote)
        assertEquals(100L, merged["2026-12-22"]!!["s1"])
        assertEquals(40L, merged["2026-12-22"]!!["s2"])
        assertEquals(30L, merged["2026-12-22"]!!["s3"])

        val row = LanModels.SyncMerge.SessionRow("s1", "剧A", "short", 1000L, 2000L, 60L)
        assertEquals(1, LanModels.SyncMerge.sessions(listOf(row), listOf(row)).size)
        assertEquals(2, LanModels.SyncMerge.sessions(listOf(row), listOf(row.copy(startAt = 3000L))).size)
    }
}
