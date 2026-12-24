// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.player.PlayerSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Field

/**
 * 沙箱实验：复现「首页第一层卡在全屏海报、声音在播、画面不动」。
 *
 * 依据 Media3 1.11.1 源码实证：
 *  - DecoderVideoRenderer.onOutputChanged/onOutputRemoved 会在 surface 重绑时调用
 *    lowerFirstFrameState(NOT_RENDERED)，必须重新渲染一帧才补发 onRenderedFirstFrame；
 *  - maybeNotifyRenderedFirstFrame 要求 output != null，弱网下视频轨缓冲慢、音频先出声时首帧回调迟到；
 *  - 而 PlayerSession.prepare() 无条件把 firstFrameReady 归零，UI 封面/视频层可见性只认这一个易失标志。
 *
 * 实验用真实 PlayerSession + 反射驱动其主监听器，精确重现该事件序列并断言可见性判据。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedFirstFrameExperiment {

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(obj: Any, name: String): T {
        var cls: Class<*> = obj.javaClass
        while (true) {
            val f: Field = try { cls.getDeclaredField(name) } catch (e: NoSuchFieldException) {
                cls = cls.superclass ?: throw e
                continue
            }
            f.isAccessible = true
            return f.get(obj) as T
        }
    }

    /** 绕过 main.js 下载：DanmakuCache.source 构造期只持有 HongguoJs 引用、不调用它。 */
    private fun stubJsStore() {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val alloc = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        val jsClass = Class.forName("com.hongguotv.js.HongguoJs")
        val stub = alloc.invoke(unsafe, jsClass)
        val storeClass = Class.forName("com.hongguotv.js.HongguoJsStore")
        val instance = storeClass.getDeclaredField("instance")
        instance.isAccessible = true
        instance.set(null, stub)
    }

    private fun newSession(ctx: Context): PlayerSession {
        stubJsStore()
        val lib = Library(ctx)
        // 直接注入空索引，避免 loadAsync 的线程池异步加载，让实验完全确定。
        val empty = com.hongguotv.core.LibraryIndex(
            com.hongguotv.core.BackupData(
                favorites = emptyList(),
                history = emptyList(),
                watched = emptySet(),
                searches = emptyList(),
                settings = com.hongguotv.core.BackupSettings(),
            ),
        )
        val indexField = Library::class.java.getDeclaredField("index")
        indexField.isAccessible = true
        indexField.set(lib, empty)
        val series = Series(id = "s1", title = "实验剧", episodes = listOf("v1", "v2"))
        return PlayerSession(
            context = ctx,
            repository = ContentRepository(),
            library = lib,
            extras = PlaybackExtras(ctx),
            initialSeries = series,
            initialEpisodes = series.episodes,
            initialIndex = 0,
            startupMode = true,
            singleViewMode = true,
        )
    }

    /** 取主播放器当前绑定的监听器（buildPlayer 里注册的那一个）。 */
    private fun mainListener(session: PlayerSession): Player.Listener = field(session, "activeMainListener")

    @Test
    fun firstFrameLostAfterSurfaceRebindLeavesCoverStuckWhilePlaying() {
        val ctx = RuntimeEnvironment.getApplication()
        val session = newSession(ctx)
        try {
            val listener = mainListener(session)
            // 1) 正常起播：READY + 视频轨就绪 + 首帧回调 → firstFrameReady=true
            listener.onPlaybackStateChanged(Player.STATE_READY)
            listener.onVideoSizeChanged(VideoSize(720, 1280))
            listener.onRenderedFirstFrame()
            assertTrue("起播后首帧应就绪", session.firstFrameReady)

            // 2) 切下一部剧（或 settlePage 失配触发切剧）→ prepare() 归零首帧
            val method = session.javaClass.getDeclaredMethod("prepare", Int::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            method.isAccessible = true
            method.invoke(session, 1, 0L)
            assertFalse("prepare 后首帧应归零", session.firstFrameReady)

            // 3) 进「连接电视」页返回 / 弱网：surface 重绑后视频轨已 READY、音频在播，
            //    但 onRenderedFirstFrame 因 Media3 的 lowerFirstFrameState 窗口没有补发。
            listener.onPlaybackStateChanged(Player.STATE_READY)
            listener.onVideoSizeChanged(VideoSize(720, 1280))
            listener.onIsPlayingChanged(true)
            // 关键断言：当前实现下，播放器已 READY 且在播，但首帧标志仍为 false →
            // UI 的封面判据 !preview.firstFrame 命中、视频层 alpha=0 → 卡在全屏海报、声音在播。
            assertEquals(
                "复现：声音在播但首帧标志为 false（卡海报窗口）",
                false,
                session.firstFrameReady,
            )
            assertTrue("播放器确实在播（声音在播）", session.playing)
            assertTrue("媒体已 READY", session.ready)
        } finally {
            session.release()
        }
    }

    @Test
    fun fallbackPromotesFirstFrameWhenReadyWithVideoFormat() {
        val ctx = RuntimeEnvironment.getApplication()
        val session = newSession(ctx)
        try {
            val listener = mainListener(session)
            // 模拟 prepare 归零
            val method = session.javaClass.getDeclaredMethod("prepare", Int::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            method.isAccessible = true
            method.invoke(session, 1, 0L)
            assertFalse(session.firstFrameReady)

            // 模拟弱网/重绑后：视频轨已解出格式、播放器 READY、feed surface 已绑定，
            // 但 onRenderedFirstFrame 未补发。
            val exo = session.player!!
            val fmt = Format.Builder().setWidth(720).setHeight(1280).build()
            val fmtField = exo.javaClass.getDeclaredField("videoFormat")
            fmtField.isAccessible = true
            fmtField.set(exo, fmt)
            val infoField = exo.javaClass.getDeclaredField("playbackInfo")
            infoField.isAccessible = true
            val info = infoField.get(exo)
            val stateField = info.javaClass.getDeclaredField("playbackState")
            stateField.isAccessible = true
            stateField.setInt(info, Player.STATE_READY)
            val attached = session.javaClass.getDeclaredField("feedSurfaceAttached")
            attached.isAccessible = true
            attached.setBoolean(session, true)
            // 与真实 attachFeedSurface 保持一致：兜底判据会核对画面层确实绑在当前实例上，
            // 防止 surface 还挂着旧播放器时过早撤掉封面露出黑屏。
            val surfaceField = session.javaClass.getDeclaredField("feedSurfaceView")
            surfaceField.isAccessible = true
            val surface = androidx.media3.ui.PlayerView(ctx)
            surface.player = exo
            surfaceField.set(session, surface)

            listener.onPlaybackStateChanged(Player.STATE_READY)
            assertTrue("兜底：READY+videoFormat+surface 绑定时应撤掉封面", session.firstFrameReady)
        } finally {
            session.release()
        }
    }
}
