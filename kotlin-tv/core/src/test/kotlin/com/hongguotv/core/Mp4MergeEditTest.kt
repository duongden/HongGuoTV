// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * elst media_time 符号还原回归。
 * version 0 的 -1（空编辑 0xFFFFFFFF）必须还原为负，不能被误读成 4294967295 而被当成有效段。
 */
class Mp4MergeEditTest {

    @Test
    fun version0EmptyEditIsNegative() {
        assertEquals(-1L, Mp4Merge.editMediaTime(0xFFFF_FFFFL, 0))
    }

    @Test
    fun version0SignedValuesRestored() {
        assertEquals(0L, Mp4Merge.editMediaTime(0L, 0))
        assertEquals(1024L, Mp4Merge.editMediaTime(1024L, 0))
        assertEquals(0x7FFF_FFFFL, Mp4Merge.editMediaTime(0x7FFF_FFFFL, 0))
        assertEquals(-2_147_483_648L, Mp4Merge.editMediaTime(0x8000_0000L, 0))
    }

    @Test
    fun version1Keeps64BitSigned() {
        assertEquals(-1L, Mp4Merge.editMediaTime(-1L, 1))
        // version 1 不做 32 位截断：0xFFFFFFFF 仍是正数 4294967295
        assertEquals(0xFFFF_FFFFL, Mp4Merge.editMediaTime(0xFFFF_FFFFL, 1))
    }
}
