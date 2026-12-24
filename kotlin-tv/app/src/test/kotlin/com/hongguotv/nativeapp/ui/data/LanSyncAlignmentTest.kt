// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import com.hongguotv.core.BackupProgress
import com.hongguotv.core.LanModels
import com.hongguotv.core.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 局域网跨端时钟校正：防止两端系统时间差让旧历史按 updatedAt 压掉新历史。 */
class LanSyncAlignmentTest {

    private fun row(id: String, updatedAt: Long) = BackupProgress(
        series = Series(id = id, title = id),
        episodeId = "v1",
        episodeIndex = 0,
        position = 1000L,
        duration = 60_000L,
        completed = false,
        updatedAt = updatedAt,
    )

    @Test
    fun `时钟偏移按发送时刻估算并限幅`() {
        assertEquals(600_000L, lanClockOffset(1_600_000L, 1_000_000L))
        assertEquals(-600_000L, lanClockOffset(400_000L, 1_000_000L))
        assertEquals(0L, lanClockOffset(1_000_000L + 86_400_001L, 1_000_000L))
    }

    @Test
    fun `远端时钟快十分钟时新历史仍胜过本机旧历史`() {
        val localNow = 10_000_000L
        val offset = 600_000L // 对端快 10 分钟
        val local = listOf(row("s1", localNow - 1_000L))
        // 对端实际在 localNow 刚播，却盖上对端时钟 localNow + offset
        val remote = alignRemoteHistory(listOf(row("s1", localNow + offset)), offset)
        val merged = LanModels.SyncMerge.history(local, remote)
        assertEquals(1, merged.size)
        assertEquals(localNow, merged.first().updatedAt)
    }

    @Test
    fun `远端时钟慢十分钟时本机新历史不会被旧记录压掉`() {
        val localNow = 10_000_000L
        val offset = -600_000L
        val local = listOf(row("s1", localNow))
        val remote = alignRemoteHistory(listOf(row("s1", localNow - 1_000L + offset)), offset)
        val merged = LanModels.SyncMerge.history(local, remote)
        assertEquals(1, merged.size)
        assertEquals(localNow, merged.first().updatedAt)
    }

    @Test
    fun `零偏移保持原样且归一化时间不为负`() {
        val rows = listOf(row("s1", 100L))
        assertEquals(rows, alignRemoteHistory(rows, 0L))
        assertTrue(alignRemoteHistory(rows, 1_000L).all { it.updatedAt == 0L })
    }
}
