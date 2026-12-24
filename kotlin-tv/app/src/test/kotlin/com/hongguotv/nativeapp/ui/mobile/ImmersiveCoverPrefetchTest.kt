// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.core.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 暗场首页封面 +1…+3 预取的边界测试。 */
class ImmersiveCoverPrefetchTest {

    private fun pool(covers: List<String>): List<Series> = covers.mapIndexed { i, url ->
        Series(id = "s$i", title = "剧$i", cover = url)
    }

    @Test
    fun `停稳后预取后续三张封面`() {
        val items = pool(listOf("c0", "c1", "c2", "c3", "c4", "c5"))
        assertEquals(listOf("c2", "c3", "c4"), immersiveCoverPrefetchUrls(items, 1))
    }

    @Test
    fun `空串与重复封面被过滤`() {
        val items = pool(listOf("c0", "", "c2", "c2", "c4"))
        assertEquals(listOf("c2", "c4"), immersiveCoverPrefetchUrls(items, 1))
    }

    @Test
    fun `接近池尾时只取存在的封面`() {
        val items = pool(listOf("c0", "c1", "c2", "c3"))
        assertEquals(listOf("c2", "c3"), immersiveCoverPrefetchUrls(items, 1))
        assertEquals(emptyList<String>(), immersiveCoverPrefetchUrls(items, 3))
    }

    @Test
    fun `越界页码不预取`() {
        val items = pool(listOf("c0", "c1"))
        assertEquals(emptyList<String>(), immersiveCoverPrefetchUrls(items, -1))
        assertEquals(emptyList<String>(), immersiveCoverPrefetchUrls(items, 2))
        assertEquals(emptyList<String>(), immersiveCoverPrefetchUrls(emptyList(), 0))
    }

    @Test
    fun `全屏海报只停留一眼不拖慢切剧`() {
        assertTrue(IMMERSIVE_POSTER_HOLD_MS in 1L..200L)
    }
}
