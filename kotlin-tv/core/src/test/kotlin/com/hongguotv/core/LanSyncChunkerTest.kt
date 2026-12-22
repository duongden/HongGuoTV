// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LanSyncChunkerTest {
    @Test fun splitsLargePayloadIntoBoundedChunksAndMergesBack() {
        val favorites = JSONArray()
        repeat(400) { i ->
            favorites.put(JSONObject().put("id", "fav-$i").put("title", "收藏剧 $i").put("description", "简介".repeat(120)))
        }
        val history = JSONArray()
        repeat(300) { i ->
            history.put(
                JSONObject().put("episodeId", "ep-$i").put("episodeIndex", i % 20)
                    .put("series", JSONObject().put("id", "s-$i").put("title", "历史剧 $i").put("description", "长简介".repeat(80))),
            )
        }
        val sessions = JSONArray()
        repeat(2000) { i ->
            sessions.put(
                JSONObject().put("id", "s-${i % 300}").put("t", "剧 $i").put("ty", "anime")
                    .put("sa", 1_700_000_000_000L + i).put("ea", 1_700_000_060_000L + i).put("s", 60L),
            )
        }
        val days = JSONObject().put("2026-12-22", JSONObject().put("s-1", 3600L))
        val titles = JSONObject().put("s-1", JSONArray().put("剧1").put("").put("anime"))
        val payload = JSONObject()
            .put("favorites", favorites)
            .put("history", history)
            .put("watchDays", days)
            .put("watchSessions", sessions)
            .put("titles", titles)

        assertTrue("测试负载应超过单帧上限", payload.toString().toByteArray(Charsets.UTF_8).size > LanProtocol.MAX_JSON_BYTES)

        val parts = LanSyncChunker.split(payload, 64 * 1024)
        assertTrue(parts.size > 1)
        parts.forEach { part ->
            val bytes = part.toString().toByteArray(Charsets.UTF_8).size
            assertTrue("分片 ${bytes}B 超过上限", bytes <= 64 * 1024)
        }

        val merged = LanSyncChunker.merge(parts)
        assertEquals(favorites.length(), merged.getJSONArray("favorites").length())
        assertEquals(history.length(), merged.getJSONArray("history").length())
        assertEquals(sessions.length(), merged.getJSONArray("watchSessions").length())
        assertEquals(3600L, merged.getJSONObject("watchDays").getJSONObject("2026-12-22").getLong("s-1"))
        assertEquals("剧1", merged.getJSONObject("titles").getJSONArray("s-1").getString(0))
        // 保持一致顺序：合并后的每条内容与原负载逐项相同。
        assertEquals("fav-399", merged.getJSONArray("favorites").getJSONObject(399).getString("id"))
        assertEquals("s-199", merged.getJSONArray("watchSessions").getJSONObject(1999).getString("id"))
    }

    @Test fun smallPayloadIsSingleChunk() {
        val payload = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "a")))
        val parts = LanSyncChunker.split(payload)
        assertEquals(1, parts.size)
        assertEquals(1, LanSyncChunker.merge(parts).getJSONArray("favorites").length())
    }
}
