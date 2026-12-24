// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import com.hongguotv.core.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 连切时地址预热的分批调度：+1 先落缓存，后面最多两路，绝不把 JS 闸门排满。 */
class ImmersiveWarmScheduleTest {

    private fun pool(n: Int): List<Series> = (0 until n).map { Series(id = "s$it", title = "剧$it") }

    @Test
    fun `下一部单独优先其余两两成批`() {
        val items = pool(4)
        assertEquals(
            listOf(listOf("s0"), listOf("s1", "s2"), listOf("s3")),
            immersiveWarmBatches(items).map { batch -> batch.map { it.id } },
        )
    }

    @Test
    fun `每批并发不超过两路`() {
        for (n in 0..8) {
            immersiveWarmBatches(pool(n)).forEach { batch ->
                assertTrue(batch.size <= 2)
                assertTrue(batch.isNotEmpty())
            }
        }
    }

    @Test
    fun `空目标不产生批次`() {
        assertEquals(emptyList<List<Series>>(), immersiveWarmBatches(emptyList()))
    }

    @Test
    fun `剧内批预热取当前集之后四集`() {
        val vids = (1..10).map { "v$it" }
        assertEquals(listOf("v4", "v5", "v6", "v7"), upcomingEpisodeIds(vids, 2))
    }

    @Test
    fun `剧内批预热不足四集时取到末尾`() {
        val vids = (1..6).map { "v$it" }
        assertEquals(listOf("v5", "v6"), upcomingEpisodeIds(vids, 3))
    }

    @Test
    fun `最后一集与非法索引不预热`() {
        val vids = listOf("v1", "v2")
        assertEquals(emptyList<String>(), upcomingEpisodeIds(vids, 1))
        assertEquals(emptyList<String>(), upcomingEpisodeIds(vids, 9))
        assertEquals(emptyList<String>(), upcomingEpisodeIds(vids, -1, limit = 0))
        assertEquals(listOf("v1", "v2"), upcomingEpisodeIds(vids, -1))
    }
}
