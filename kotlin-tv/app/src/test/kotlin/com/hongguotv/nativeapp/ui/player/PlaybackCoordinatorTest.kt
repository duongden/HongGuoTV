package com.hongguotv.nativeapp.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全局播放互斥：新会话起播必须立刻停掉旧会话，且同一会话自我 claim 不会误暂停。 */
class PlaybackCoordinatorTest {

    private class FakeOwner : PlaybackCoordinator.Owner {
        var paused = 0
        override fun pauseBecauseOtherStarted() {
            paused++
        }
    }

    @Test
    fun claimPausesEveryOtherOwnerOnly() {
        val feed = FakeOwner()
        val fullscreen = FakeOwner()
        PlaybackCoordinator.register(feed)
        PlaybackCoordinator.register(fullscreen)
        try {
            PlaybackCoordinator.claim(fullscreen)
            assertEquals(1, feed.paused)
            assertEquals(0, fullscreen.paused)

            // 同一会话重复 claim（如进入全屏页再次 play）不能暂停自己。
            PlaybackCoordinator.claim(fullscreen)
            assertEquals(2, feed.paused)
            assertEquals(0, fullscreen.paused)
        } finally {
            PlaybackCoordinator.unregister(feed)
            PlaybackCoordinator.unregister(fullscreen)
        }
        assertEquals(0, PlaybackCoordinator.liveOwnerCount())
    }

    @Test
    fun unregisteredOwnerIsNotPausedAnymore() {
        val released = FakeOwner()
        val active = FakeOwner()
        PlaybackCoordinator.register(released)
        PlaybackCoordinator.register(active)
        PlaybackCoordinator.unregister(released)
        try {
            PlaybackCoordinator.claim(active)
            assertEquals(0, released.paused)
            assertFalse(PlaybackCoordinator.liveOwnerCount() > 1)
            assertTrue(PlaybackCoordinator.liveOwnerCount() == 1)
        } finally {
            PlaybackCoordinator.unregister(active)
        }
    }
}
