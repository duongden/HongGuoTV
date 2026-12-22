// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DanmakuCacheTest {
    private fun tempDir(): File = Files.createTempDirectory("dm-cache-test").toFile().also { it.deleteOnExit() }

    private fun comments(): List<Danmaku> = listOf(
        Danmaku("id1", 1_000L, "开场", color = 0xFFFF0000.toInt()),
        Danmaku("id2", 15_000L, "好看\\{作者}"),
        Danmaku("id3", 35_000L, "第二窗", color = 0xFF00FF00.toInt()),
        Danmaku("id4", 66_000L, "末尾"),
    )

    @Test fun storeRoundTripAndWindowSlice() {
        val dir = tempDir()
        val store = DanmakuCacheStore(dir)
        val all = comments()
        store.put("s1", "v1", 90_000L, all, complete = true)

        val reopened = DanmakuCacheStore(dir)
        val ep = reopened.get("s1", "v1")
        assertNotNull(ep)
        assertTrue(ep!!.complete)
        assertEquals(all, ep.comments)

        val w0 = reopened.window("s1", "v1", 0L)
        assertNotNull(w0)
        assertEquals(2, w0!!.comments.size)
        assertEquals(30_000L, w0.nextStartMs)

        val w1 = reopened.window("s1", "v1", 30_000L)
        assertEquals(listOf("第二窗"), w1!!.comments.map { it.text })
        assertNull("超出整集时长返回 null", reopened.window("s1", "v1", 90_000L))
    }

    @Test fun incompleteCacheDoesNotShortCircuit() {
        val store = DanmakuCacheStore(tempDir())
        store.mergeWindow("s1", "v1", 90_000L, DanmakuWindow(comments().take(1), 30_000L))
        assertNull("半截缓存不能命中", store.window("s1", "v1", 0L))
        store.put("s1", "v1", 90_000L, comments(), complete = true)
        assertNotNull(store.window("s1", "v1", 0L))
    }

    @Test fun lruEvictionByCountAndSize() {
        val store = DanmakuCacheStore(tempDir(), maxEntries = 2, maxBytes = Long.MAX_VALUE)
        store.put("s", "v1", 10_000L, comments())
        store.put("s", "v2", 10_000L, comments())
        store.get("s", "v1") // 刷新 v1 为最近使用
        store.put("s", "v3", 10_000L, comments())
        assertNull(store.get("s", "v2"))
        assertNotNull(store.get("s", "v1"))
        assertNotNull(store.get("s", "v3"))
        assertEquals(2, store.size())
    }

    @Test fun removeAndRemoveSeries() {
        val store = DanmakuCacheStore(tempDir())
        store.put("s1", "v1", 10_000L, comments())
        store.put("s1", "v2", 10_000L, comments())
        store.put("s2", "v3", 10_000L, comments())
        store.remove("s1", "v1")
        assertNull(store.get("s1", "v1"))
        store.removeSeries("s1")
        assertNull(store.get("s1", "v2"))
        assertNotNull(store.get("s2", "v3"))
    }

    @Test fun cachingSourceHitsLocalAndBackfills() {
        val store = DanmakuCacheStore(tempDir())
        var remoteCalls = 0
        val delegate = object : DanmakuWindowSource {
            override fun window(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow {
                remoteCalls++
                return DanmakuWindow(comments().filter { it.offsetMs >= startMs && it.offsetMs < startMs + 30_000L },
                    startMs + 30_000L)
            }
        }
        val source = CachingDanmakuSource(delegate, store)
        // 未命中 → 走 JS 并回填
        assertEquals(2, source.window("s1", "v1", 90_000L, 0L).comments.size)
        assertEquals(1, remoteCalls)
        assertNotNull(store.get("s1", "v1"))
        // 预热整集后置 complete → 命中本地，零 JS
        DanmakuCacheWarmup.warmEpisode(delegate, store, "s1", "v1", 90_000L)
        val before = remoteCalls
        assertEquals(2, source.window("s1", "v1", 90_000L, 0L).comments.size)
        assertEquals("命中本地不应再调 JS", before, remoteCalls)
    }

    @Test fun warmupIsIdempotentAndToleratesFailure() {
        val store = DanmakuCacheStore(tempDir())
        var calls = 0
        val delegate = object : DanmakuWindowSource {
            override fun window(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow {
                calls++
                return DanmakuWindow(comments().filter { it.offsetMs >= startMs && it.offsetMs < startMs + 30_000L },
                    startMs + 30_000L)
            }
        }
        DanmakuCacheWarmup.warmEpisode(delegate, store, "s1", "v1", 90_000L)
        val first = calls
        val cached = DanmakuCacheWarmup.warmEpisode(delegate, store, "s1", "v1", 90_000L)
        assertEquals("已完整预热应直接复用", first, calls)
        assertEquals(4, cached.size)
        // 合并分段 (endUs/1000 - startUs/1000) 与单集 durationUs/1000 可能差 1ms，仍应复用
        val slightlyDifferent = DanmakuCacheWarmup.warmEpisode(delegate, store, "s1", "v1", 90_001L)
        assertEquals("1ms 取整差须复用缓存", first, calls)
        assertEquals(4, slightlyDifferent.size)
    }

    @Test fun reopenedLruEvictsOldestByFetchedAt() {
        val dir = tempDir()
        val store = DanmakuCacheStore(dir, maxEntries = 2, maxBytes = Long.MAX_VALUE)
        store.put("s", "v1", 10_000L, comments())
        store.put("s", "v2", 10_000L, comments())
        // 让 v1 / v2 的 fetchedAt 拉开差距，按文件名（sha256）顺序未必与新旧一致
        val files = dir.listFiles()!!.associateBy {
            JSONObject(it.readText(Charsets.UTF_8)).optString("v")
        }
        // 显式写入 fetchedAt 时间戳，令其新旧顺序与 sha256 文件名顺序脱钩
        fun rewriteFetchedAt(file: File, ts: Long) {
            val obj = JSONObject(file.readText(Charsets.UTF_8)).put("t", ts)
            file.writeText(obj.toString())
        }
        rewriteFetchedAt(files.getValue("v1"), 1_000L)
        rewriteFetchedAt(files.getValue("v2"), 2_000L)
        val reopened = DanmakuCacheStore(dir, maxEntries = 1, maxBytes = Long.MAX_VALUE)
        assertNull("更旧的 v1 应被淘汰", reopened.get("s", "v1"))
        assertNotNull("较新的 v2 应保留", reopened.get("s", "v2"))
    }

    @Test fun warmupFailureDoesNotMarkComplete() {
        val store = DanmakuCacheStore(tempDir())
        val delegate = object : DanmakuWindowSource {
            override fun window(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow {
                if (startMs > 0L) throw IOException("抖动")
                return DanmakuWindow(comments().take(1), 30_000L)
            }
        }
        DanmakuCacheWarmup.warmEpisode(delegate, store, "s1", "v1", 90_000L)
        val ep = store.get("s1", "v1")
        assertNotNull(ep)
        assertFalse("中途失败不得标完整，否则半截缓存顶掉在线弹幕", ep!!.complete)
        assertNull(store.window("s1", "v1", 0L))
    }

    @Test fun assWriterHeaderColorsAndEscaping() {
        val ass = DanmakuAssWriter.build(listOf(DanmakuAssWriter.AssEpisode(comments())))
        assertTrue(ass.contains("[Script Info]"))
        assertTrue(ass.contains("[V4+ Styles]"))
        assertTrue(ass.contains("[Events]"))
        assertTrue(ass.contains("Dialogue: 0,"))
        assertTrue("默认白色", ass.contains("&H00FFFFFF&"))
        assertTrue("红色 ARGB→ASS BBGGRR", ass.contains("&H000000FF&"))
        assertTrue("绿色 ARGB→ASS BBGGRR", ass.contains("&H0000FF00&"))
        assertFalse("ASS 控制字符须转义", ass.contains("\\{作者}"))
        assertTrue(ass.contains("开场"))
        assertEquals("第01集.ass", DanmakuAssWriter.assFileName("第01集.mp4"))
        assertEquals("剧-高清-全10集.ass", DanmakuAssWriter.assFileName("剧-高清-全10集.mp4"))
    }

    @Test fun assWriterMergesTimelineOffsetsAndClampsEpisodeBounds() {
        val ep1 = listOf(Danmaku("a", 1_000L, "第一集"), Danmaku("b", 65_000L, "越界"))
        val ep2 = listOf(Danmaku("c", 2_000L, "第二集"))
        val ass = DanmakuAssWriter.build(
            listOf(
                DanmakuAssWriter.AssEpisode(ep1, startOffsetMs = 0L, endOffsetMs = 60_000L),
                DanmakuAssWriter.AssEpisode(ep2, startOffsetMs = 60_000L, endOffsetMs = 120_000L),
            ),
        )
        assertTrue("第一集时间", ass.contains("0:00:01.00"))
        assertTrue("第二集加偏移", ass.contains("0:01:02.00"))
        assertFalse("越界弹幕被裁掉", ass.contains("越界"))
    }

    @Test fun corruptedFileIsCleanedOnReopen() {
        val dir = tempDir()
        DanmakuCacheStore(dir).put("s1", "v1", 90_000L, comments(), complete = true)
        val cacheFile = dir.listFiles()!!.first { it.name.endsWith(DanmakuCacheStore.SUFFIX) }
        // 模拟断电留下的半截 JSON
        cacheFile.writeText("{\"s\":\"s1\",\"v\":\"v1\",\"k\":[")
        val reopened = DanmakuCacheStore(dir)
        assertEquals("损坏缓存应在启动时清理", 0, reopened.size())
        assertFalse(cacheFile.exists())
        // 清理后可正常重建
        reopened.put("s1", "v1", 90_000L, comments(), complete = true)
        assertNotNull(reopened.window("s1", "v1", 0L))
    }

    @Test fun corruptedFileIsCleanedOnRuntimeRead() {
        val dir = tempDir()
        val store = DanmakuCacheStore(dir)
        store.put("s2", "v2", 90_000L, comments(), complete = true)
        val f2 = dir.listFiles()!!.first { it.name.endsWith(DanmakuCacheStore.SUFFIX) }
        f2.writeText("not json")
        assertNull(store.get("s2", "v2"))
        assertEquals(0, store.size())
        assertFalse(f2.exists())
    }

    @Test fun putLeavesNoTempFile() {
        val dir = tempDir()
        val store = DanmakuCacheStore(dir)
        store.put("s1", "v1", 90_000L, comments(), complete = true)
        val files = dir.listFiles()!!.map { it.name }
        assertEquals(1, files.size)
        assertFalse("不应残留临时文件", files.any { it.endsWith(".tmp") })
        assertNotNull(store.window("s1", "v1", 0L))
    }

    @Test fun assWriterCapsDialogueCountForHugeInput() {
        val huge = (0 until 50_000).map { Danmaku("id$it", it.toLong() * 10L, "弹幕$it") }
        val ass = DanmakuAssWriter.build(listOf(DanmakuAssWriter.AssEpisode(huge)))
        val dialogues = ass.lines().count { it.startsWith("Dialogue:") }
        assertTrue("Dialogue 条数须受 20000 上限约束，实际 $dialogues", dialogues in 1..20_000)
        assertTrue("单集须受 3000 上限约束", dialogues <= 3_000)
    }

    @Test fun assWriterFormatTimeAndWidth() {
        assertEquals("0:00:00.00", DanmakuAssWriter.formatTime(0L))
        assertEquals("0:01:30.50", DanmakuAssWriter.formatTime(90_500L))
        assertEquals("10:00:00.00", DanmakuAssWriter.formatTime(36_000_000L))
        assertEquals("&H00FFFFFF&", DanmakuAssWriter.assColor(null))
        assertTrue(DanmakuAssWriter.estimateWidth("中文", 48) >= 96)
    }

    @Test fun warmupAssForMergedUsesSegmentOffsets() {
        val store = DanmakuCacheStore(tempDir())
        store.put("s1", "v1", 60_000L, listOf(Danmaku("a", 1_000L, "集一")))
        store.put("s1", "v2", 60_000L, listOf(Danmaku("b", 2_000L, "集二")))
        val ass = DanmakuCacheWarmup.assForMerged(
            store, "s1",
            listOf(
                DanmakuCacheWarmup.Segment("v1", 0L, 60_000L),
                DanmakuCacheWarmup.Segment("v2", 60_000L, 120_000L),
            ),
        )
        assertNotNull(ass)
        assertTrue(ass!!.contains("0:00:01.00"))
        assertTrue(ass.contains("0:01:02.00"))
    }
}
