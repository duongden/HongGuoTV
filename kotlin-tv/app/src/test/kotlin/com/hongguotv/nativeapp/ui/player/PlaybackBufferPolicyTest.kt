// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 两档缓冲预算的单调性与边界测试：预热只保首帧，主档承载连续播放。 */
class PlaybackBufferPolicyTest {

    @Test
    fun `预热档严格小于主播放档`() {
        assertTrue(PlaybackBufferPolicy.WARM_MIN_MS < PlaybackBufferPolicy.MAIN_MIN_MS)
        assertTrue(PlaybackBufferPolicy.WARM_MAX_MS < PlaybackBufferPolicy.MAIN_MAX_MS)
        assertTrue(PlaybackBufferPolicy.WARM_PLAYBACK_MS < PlaybackBufferPolicy.MAIN_PLAYBACK_MS)
        assertTrue(PlaybackBufferPolicy.WARM_REBUFFER_MS < PlaybackBufferPolicy.MAIN_REBUFFER_MS)
    }

    @Test
    fun `每档最小缓冲不超过最大缓冲`() {
        assertTrue(PlaybackBufferPolicy.WARM_MIN_MS <= PlaybackBufferPolicy.WARM_MAX_MS)
        assertTrue(PlaybackBufferPolicy.MAIN_MIN_MS <= PlaybackBufferPolicy.MAIN_MAX_MS)
    }

    @Test
    fun `预热档与起播阈值符合首帧目标`() {
        assertEquals(1_000, PlaybackBufferPolicy.WARM_MIN_MS)
        assertEquals(2_500, PlaybackBufferPolicy.WARM_MAX_MS)
        assertEquals(500, PlaybackBufferPolicy.WARM_PLAYBACK_MS)
        assertEquals(500, PlaybackBufferPolicy.WARM_REBUFFER_MS)
    }

    @Test
    fun `主播放档为 15s 30s`() {
        assertEquals(15_000, PlaybackBufferPolicy.MAIN_MIN_MS)
        assertEquals(30_000, PlaybackBufferPolicy.MAIN_MAX_MS)
        assertEquals(2_500, PlaybackBufferPolicy.MAIN_PLAYBACK_MS)
        assertEquals(5_000, PlaybackBufferPolicy.MAIN_REBUFFER_MS)
    }

    @Test
    fun `切集先走首帧优先档出画后切回主档`() {
        val control = FastStartLoadControl()
        assertTrue(control.fastStart)
        control.endFastStart()
        assertEquals(false, control.fastStart)
        control.beginFastStart()
        assertTrue(control.fastStart)
    }
}
