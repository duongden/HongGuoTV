// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 合并分组数上限判断的验证。
 *
 * 规则：一部剧按「连续集段 + 画质参数指纹」切出的组数严格大于 [MAX_MERGE_GROUPS] 时
 * 跳过合并（碎片化产物 + 外部播放器累积音画误差），否则正常合并。
 */
class MergeGroupLimitTest {

    @Test
    fun `阈值固定为5组`() {
        assertEquals(5, MAX_MERGE_GROUPS)
    }

    @Test
    fun `5组及以下正常合并`() {
        for (n in 1..MAX_MERGE_GROUPS) {
            assertFalse("groupCount=$n 应合并", shouldSkipMergeForGroups(n))
        }
    }

    @Test
    fun `严格大于5组才跳过`() {
        assertTrue(shouldSkipMergeForGroups(6))
        assertTrue(shouldSkipMergeForGroups(7))
        assertTrue(shouldSkipMergeForGroups(100))
    }

    @Test
    fun `边界值6是第一个被跳过的组数`() {
        assertFalse(shouldSkipMergeForGroups(MAX_MERGE_GROUPS))
        assertTrue(shouldSkipMergeForGroups(MAX_MERGE_GROUPS + 1))
    }

    @Test
    fun `提示文案包含实际组数与阈值`() {
        val msg = mergeGroupLimitMessage(8)
        assertTrue(msg, msg.contains("8 段"))
        assertTrue(msg, msg.contains("$MAX_MERGE_GROUPS 段"))
        assertTrue(msg, msg.contains("跳过合并"))
    }
}
