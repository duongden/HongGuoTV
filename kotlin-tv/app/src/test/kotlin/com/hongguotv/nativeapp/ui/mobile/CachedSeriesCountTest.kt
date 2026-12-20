package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.data.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Test

/** 缓存角标按剧去重、且排除失败/取消任务的计数逻辑。 */
class CachedSeriesCountTest {

    private fun count(
        vararg items: Pair<String, DownloadState>,
        merges: List<String> = emptyList(),
    ): Int = cachedSeriesIdSet(items.toList(), merges).size

    @Test
    fun `已完成任务计入`() {
        assertEquals(1, count("A" to DownloadState.COMPLETED))
    }

    @Test
    fun `进行中任务计入`() {
        assertEquals(1, count("A" to DownloadState.DOWNLOADING))
        assertEquals(1, count("A" to DownloadState.QUEUED))
        assertEquals(1, count("A" to DownloadState.PAUSED))
    }

    @Test
    fun `失败与取消任务不计入`() {
        assertEquals(0, count("A" to DownloadState.FAILED))
        assertEquals(0, count("A" to DownloadState.CANCELLED))
    }

    @Test
    fun `同一剧多状态去重且只要有有效态就计入`() {
        // A 有一集成功、一集失败；仍应算 1 部。
        assertEquals(
            1,
            count(
                "A" to DownloadState.COMPLETED,
                "A" to DownloadState.FAILED,
            ),
        )
        // A 全部失败，B 成功 → 只算 B。
        assertEquals(
            1,
            count(
                "A" to DownloadState.FAILED,
                "A" to DownloadState.CANCELLED,
                "B" to DownloadState.COMPLETED,
            ),
        )
    }

    @Test
    fun `合并产物始终计入`() {
        assertEquals(1, count(merges = listOf("M1")))
        // 合并产物 + 其原分集被删除，仍算 1 部。
        assertEquals(1, count(merges = listOf("M1", "M1")))
    }

    @Test
    fun `混合场景完整计数`() {
        // A 完成、C 下载中 → 计入；B 失败但有合并产物 → 计入；D 仅取消 → 不计；E 合并产物 → 计入。
        assertEquals(
            4,
            count(
                "A" to DownloadState.COMPLETED,
                "B" to DownloadState.FAILED,
                "C" to DownloadState.DOWNLOADING,
                "D" to DownloadState.CANCELLED,
                merges = listOf("B", "E"),
            ),
        ) // A, C, B, E = 4 部
    }
}
