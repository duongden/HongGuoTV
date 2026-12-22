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

    @Test fun danmakuPositionRepeatAndSeasonCommand() {
        val d = LanModels.Danmaku(
            text = "太燃了", color = null, sender = "手机", atMs = 99L,
            position = 2, repeat = 999,
        )
        assertEquals(d, LanModels.Danmaku.fromJson(JSONObject(d.toJson().toString())))
        assertEquals(0, LanModels.danmakuPosition(-5))
        assertEquals(3, LanModels.danmakuPosition(9))
        assertEquals(1, LanModels.danmakuRepeat(0))
        assertEquals(999, LanModels.danmakuRepeat(5000))
        // 老端报文缺字段时回退到兼容默认
        val legacy = LanModels.Danmaku.fromJson(JSONObject().put("text", "老弹幕"))
        assertEquals(0, legacy?.position)
        assertEquals(1, legacy?.repeat)

        val cmd = LanModels.Command(LanProtocol.Action.SERIES, episodeIndex = 7, seriesId = "season-2")
        assertEquals(cmd, LanModels.Command.fromJson(JSONObject(cmd.toJson().toString())))
    }

    @Test fun handoffAckAndFallbackPacket() {
        val pb = LanModels.Playback("s1", "剧A", episodes = listOf("e1", "e2"), positionMs = 5_000L)
        val full = LanModels.handoffJson(pb, 42L)
        assertEquals(42L, full.optLong("requestId"))
        assertEquals(2, full.optJSONArray("episodes")!!.length())
        val lean = LanModels.handoffJson(pb, 42L, includeEpisodes = false)
        assertEquals(0, lean.optJSONArray("episodes")!!.length())
        assertEquals(5_000L, lean.optLong("positionMs"))

        val ack = LanModels.HandoffAck(42L, true, "剧A")
        assertEquals(ack, LanModels.HandoffAck.fromJson(JSONObject(ack.toJson().toString())))
        assertEquals(LanProtocol.Type.HANDOFF_ACK, LanProtocol.Type.from("handoff_ack"))
    }

    @Test fun watchPartyInviteAcceptRoundTrip() {
        val invite = LanModels.WatchParty(
            enabled = true, seriesId = "s1", title = "剧A",
            episodeIndex = 3, episodeLabel = "第4集", positionMs = 12_000L,
            hostId = "phone-1", isHost = false, stage = LanModels.WatchParty.STAGE_INVITE,
        )
        assertEquals(invite, LanModels.WatchParty.fromJson(JSONObject(invite.toJson().toString())))
        val accept = LanModels.WatchParty(
            enabled = true, seriesId = "s1", title = "剧A",
            hostId = "tv-1", isHost = true, stage = LanModels.WatchParty.STAGE_ACCEPT,
        )
        assertEquals(LanModels.WatchParty.STAGE_ACCEPT, LanModels.WatchParty.fromJson(JSONObject(accept.toJson().toString())).stage)
        // 旧端报文无 stage 默认 sync，兼容解析
        assertEquals(LanModels.WatchParty.STAGE_SYNC, LanModels.WatchParty.fromJson(JSONObject().put("enabled", true)).stage)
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
