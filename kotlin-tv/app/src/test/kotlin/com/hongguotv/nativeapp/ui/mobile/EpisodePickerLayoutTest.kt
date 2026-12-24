// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手机播放页选集面板：整行高度与段胶囊区间一致性测试。 */
class EpisodePickerLayoutTest {

    private val cellHeight = 44f
    private val cellGap = 9f
    private val columns = 5

    @Test
    fun `网格高度精确到整行且不超出可用高度`() {
        for (available in listOf(120f, 200f, 309f, 320f, 420f, 500f)) {
            val (rows, height, segmentSize) = mobileEpisodeGridMetrics(available, cellHeight, cellGap, columns)
            assertTrue("可用 $available 下网格高度 $height 不得超出", height <= available + 0.001f)
            assertEquals(columns * rows, segmentSize)
            assertEquals(cellHeight * rows + cellGap * (rows - 1), height, 0.001f)
        }
    }

    @Test
    fun `竖屏常见高度得六行整三十集一段`() {
        val (rows, height, segmentSize) = mobileEpisodeGridMetrics(320f, cellHeight, cellGap, columns)
        assertEquals(6, rows)
        assertEquals(309f, height, 0.001f)
        assertEquals(30, segmentSize)
    }

    @Test
    fun `横屏矮高度自适应整行不露半排`() {
        val (rows, height, segmentSize) = mobileEpisodeGridMetrics(160f, cellHeight, cellGap, columns)
        assertEquals(3, rows)
        assertEquals(150f, height, 0.001f)
        assertEquals(15, segmentSize)
    }

    @Test
    fun `极小高度仍保底一行`() {
        val (rows, _, segmentSize) = mobileEpisodeGridMetrics(12f, cellHeight, cellGap, columns)
        assertEquals(1, rows)
        assertEquals(columns, segmentSize)
    }

    @Test
    fun `最后一段覆盖到最后一集`() {
        val total = 217
        val (_, _, segmentSize) = mobileEpisodeGridMetrics(320f, cellHeight, cellGap, columns)
        val segmentCount = (total + segmentSize - 1) / segmentSize
        val lastStart = (segmentCount - 1) * segmentSize + 1
        val lastEnd = minOf(segmentCount * segmentSize, total)
        assertEquals(8, segmentCount)
        assertEquals(211, lastStart)
        assertEquals(217, lastEnd)
    }
}
