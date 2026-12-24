// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * 播放缓冲两档预算（对齐 MyDouyin 的分层策略）。
 *
 * 为什么必须分档：ExoPlayer 默认 `DefaultLoadControl` 是 50s/50s，主播放器在第一层
 * feed 起播时会激进拉取几十秒数据，和首帧预热槽（只要第 0 帧）抢同一条带宽与内存，
 * 结果是「预热没解出首帧、主画面也在转圈」。把两档显式拉开后：
 *  - [warm]：只保第 0 帧，1s/2.5s、500ms 起播阈值，绝不长时间占带宽；
 *  - [main]：连续播放 15s/30s，弱网够用又不至于堆 50 秒；下一集走同播放器 playlist 预载。
 */
@UnstableApi
internal object PlaybackBufferPolicy {
    const val WARM_MIN_MS = 1_000
    const val WARM_MAX_MS = 2_500
    const val WARM_PLAYBACK_MS = 500
    const val WARM_REBUFFER_MS = 500

    const val MAIN_MIN_MS = 15_000
    const val MAIN_MAX_MS = 30_000
    const val MAIN_PLAYBACK_MS = 2_500
    const val MAIN_REBUFFER_MS = 5_000

    fun warm(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(WARM_MIN_MS, WARM_MAX_MS, WARM_PLAYBACK_MS, WARM_REBUFFER_MS)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    fun main(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(MAIN_MIN_MS, MAIN_MAX_MS, MAIN_PLAYBACK_MS, MAIN_REBUFFER_MS)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
}

/**
 * 主播放器的「首帧优先」动态缓冲档（A 方案，不增加解码器）。
 *
 * 切剧/手动切集进入 [beginFastStart]：只用 1s/2.5s、500ms 起播阈值，先把第 0 帧抢出来；
 * [onRenderedFirstFrame] 后调 [endFastStart] 切回 15s/30s 主档，保证稳定播放不卡顿。
 * 两档共享同一 [DefaultAllocator]，切换时不会出现分配器身份变化或内存双算。
 */
@UnstableApi
internal class FastStartLoadControl : LoadControl {
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    private val fast = DefaultLoadControl.Builder()
        .setAllocator(allocator)
        .setBufferDurationsMs(
            PlaybackBufferPolicy.WARM_MIN_MS, PlaybackBufferPolicy.WARM_MAX_MS,
            PlaybackBufferPolicy.WARM_PLAYBACK_MS, PlaybackBufferPolicy.WARM_REBUFFER_MS,
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    private val steady = DefaultLoadControl.Builder()
        .setAllocator(allocator)
        .setBufferDurationsMs(
            PlaybackBufferPolicy.MAIN_MIN_MS, PlaybackBufferPolicy.MAIN_MAX_MS,
            PlaybackBufferPolicy.MAIN_PLAYBACK_MS, PlaybackBufferPolicy.MAIN_REBUFFER_MS,
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    /** true=首帧优先小缓冲；false=稳定播放主缓冲。 */
    @Volatile
    var fastStart: Boolean = true
        private set

    fun beginFastStart() { fastStart = true }
    fun endFastStart() { fastStart = false }

    private val active: DefaultLoadControl get() = if (fastStart) fast else steady

    override fun getAllocator(playerId: androidx.media3.exoplayer.analytics.PlayerId): Allocator =
        allocator

    override fun onPrepared(playerId: androidx.media3.exoplayer.analytics.PlayerId) {
        fast.onPrepared(playerId)
        steady.onPrepared(playerId)
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelection: Array<out ExoTrackSelection?>,
    ) {
        fast.onTracksSelected(parameters, trackGroups, trackSelection)
        steady.onTracksSelected(parameters, trackGroups, trackSelection)
    }

    override fun onStopped(playerId: androidx.media3.exoplayer.analytics.PlayerId) {
        fast.onStopped(playerId)
        steady.onStopped(playerId)
    }

    override fun onReleased(playerId: androidx.media3.exoplayer.analytics.PlayerId) {
        fast.onReleased(playerId)
        steady.onReleased(playerId)
    }

    override fun getBackBufferDurationUs(playerId: androidx.media3.exoplayer.analytics.PlayerId): Long =
        active.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: androidx.media3.exoplayer.analytics.PlayerId): Boolean =
        active.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
        active.shouldContinueLoading(parameters)

    override fun shouldContinuePreloading(
        playerId: androidx.media3.exoplayer.analytics.PlayerId,
        timeline: androidx.media3.common.Timeline,
        mediaPeriodId: androidx.media3.exoplayer.source.MediaSource.MediaPeriodId,
        loadPositionUs: Long,
    ): Boolean = active.shouldContinuePreloading(playerId, timeline, mediaPeriodId, loadPositionUs)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        active.shouldStartPlayback(parameters)
}

/** Android 6- 或低内存机给解码器更长的释放窗口，避免旧实例还没让出 surface 时下一集起不来。 */
@UnstableApi
internal fun ExoPlayer.Builder.waitForSlowCodecRelease(context: Context): ExoPlayer.Builder {
    val lowRam = runCatching {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
    }.getOrDefault(false)
    return if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.M || lowRam) {
        // 单个 wait 阻塞主线程，4s 低于 Android 5s ANR 门槛。
        setReleaseTimeoutMs(4_000L).setDetachSurfaceTimeoutMs(4_000L)
    } else this
}
