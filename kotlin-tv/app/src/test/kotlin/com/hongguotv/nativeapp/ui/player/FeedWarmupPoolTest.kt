// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 首帧预热池的设备分档与页面规划边界测试。
 *
 * 对应约束：TV 与手机同样支持 +2 路暖槽，按硬件并发解码数与运行时成败逐级回退
 * （2 → 1 → 0），不再用低内存判定直接关掉；只有主播放器报解码器故障才禁用。
 */
class FeedWarmupPoolTest {

    @Test
    fun `硬件允许两路以上时开满两槽`() {
        assertEquals(2, feedWarmupCapacity(decoderSlots = 2, decoderHealthy = true))
        assertEquals(2, feedWarmupCapacity(decoderSlots = 4, decoderHealthy = true))
    }

    @Test
    fun `硬件只能再开一路时逐一回退到一槽`() {
        assertEquals(1, feedWarmupCapacity(decoderSlots = 1, decoderHealthy = true))
        assertEquals(0, feedWarmupCapacity(decoderSlots = 0, decoderHealthy = true))
    }

    @Test
    fun `运行时降级按二到一到零逐级回退`() {
        assertEquals(2, feedWarmupCapacity(decoderSlots = 3, decoderHealthy = true, degradedCapacity = 2))
        assertEquals(1, feedWarmupCapacity(decoderSlots = 3, decoderHealthy = true, degradedCapacity = 1))
        assertEquals(0, feedWarmupCapacity(decoderSlots = 3, decoderHealthy = true, degradedCapacity = 0))
    }

    @Test
    fun `仅主播放器解码器故障才一律零槽`() {
        assertEquals(0, feedWarmupCapacity(decoderSlots = 3, decoderHealthy = false))
    }

    @Test
    fun `普通手机保留前后两页且只预热下一页`() {
        val plan = planFeedWarmup(index = 5, pageCount = 10, capacity = 2)
        assertEquals(setOf(4, 6), plan.keep)
        assertEquals(6, plan.warm)
        assertEquals(listOf(6), plan.targets)
    }

    @Test
    fun `容量一槽时只保留并预热下一页`() {
        val plan = planFeedWarmup(index = 5, pageCount = 10, capacity = 1)
        assertEquals(setOf(6), plan.keep)
        assertEquals(6, plan.warm)
    }

    @Test
    fun `TV 向下切按下一部下一部顺序铺两槽`() {
        val plan = planFeedWarmup(index = 5, pageCount = 10, capacity = 2, forward = true)
        assertEquals(setOf(6, 7), plan.keep)
        assertEquals(6, plan.warm)
        assertEquals(listOf(6, 7), plan.targets)
    }

    @Test
    fun `TV 回退到一槽时只铺下一部`() {
        val plan = planFeedWarmup(index = 5, pageCount = 10, capacity = 1, forward = true)
        assertEquals(setOf(6), plan.keep)
        assertEquals(6, plan.warm)
        assertEquals(listOf(6), plan.targets)
    }

    @Test
    fun `TV 切剧瞬间保留当前剧暖帧供贴帧`() {
        val plan = planFeedWarmup(index = 5, pageCount = 10, capacity = 2, forward = true, includeCurrent = true)
        assertEquals(setOf(5, 6), plan.keep)
        assertEquals(listOf(5, 6), plan.targets)
        val one = planFeedWarmup(index = 5, pageCount = 10, capacity = 1, forward = true, includeCurrent = true)
        assertEquals(setOf(5), one.keep)
        assertEquals(listOf(5), one.targets)
    }

    @Test
    fun `首边界不保留负数页`() {
        val plan = planFeedWarmup(index = 0, pageCount = 4, capacity = 2)
        assertEquals(setOf(1), plan.keep)
        assertEquals(1, plan.warm)
        val tv = planFeedWarmup(index = 0, pageCount = 4, capacity = 2, forward = true)
        assertEquals(listOf(1, 2), tv.targets)
    }

    @Test
    fun `末页无下一页可预热`() {
        val plan = planFeedWarmup(index = 3, pageCount = 4, capacity = 2)
        assertEquals(setOf(2), plan.keep)
        assertNull(plan.warm)
        val tv = planFeedWarmup(index = 3, pageCount = 4, capacity = 2, forward = true)
        assertEquals(emptySet<Int>(), tv.keep)
        assertNull(tv.warm)
    }

    @Test
    fun `零容量或越界页码不规划任何槽`() {
        assertEquals(FeedWarmupPlan(emptySet(), null), planFeedWarmup(2, 10, 0))
        assertEquals(FeedWarmupPlan(emptySet(), null), planFeedWarmup(-1, 10, 2))
        assertEquals(FeedWarmupPlan(emptySet(), null), planFeedWarmup(10, 10, 2))
        assertEquals(FeedWarmupPlan(emptySet(), null), planFeedWarmup(2, 0, 2, true))
        assertEquals(FeedWarmupPlan(emptySet(), null), planFeedWarmup(10, 10, 2, true))
    }

    @Test
    fun `暖帧短候缓存不拖慢切剧`() {
        assertTrue(WARM_CACHE_WAIT_TRIES > 0)
        assertTrue((WARM_CACHE_WAIT_TRIES - 1) * WARM_CACHE_WAIT_INTERVAL_MS <= 600L)
    }
}
