// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import com.hongguotv.core.CachingDanmakuSource
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.DanmakuCacheStore
import com.hongguotv.core.DanmakuCacheWarmup
import com.hongguotv.core.DanmakuWindowSource
import com.hongguotv.js.HongguoJsDanmaku
import com.hongguotv.js.HongguoJsStore
import java.io.File

/**
 * 应用级弹幕缓存协调器。
 *
 * 私有缓存落 `filesDir/danmaku-cache`，供自家播放器通过 [CachingDanmakuSource] 命中；
 * 下载/合并完成后的预热走同一份 store，并在 MP4 同目录产出同名 `.ass` 供其他播放器加载。
 * 预热串行限速、后台执行，绝不抢起播闸门。
 */
object DanmakuCache {
    @Volatile
    private var store: DanmakuCacheStore? = null

    /** 起播后压制弹幕预热 8 秒，把 JS runtime 并发让给起播。 */
    @Volatile
    var warmupDelayUntilMs: Long = 0L
        private set

    fun notePlaybackStarted() {
        warmupDelayUntilMs = System.currentTimeMillis() + 8_000L
    }

    fun store(context: Context): DanmakuCacheStore = store ?: synchronized(this) {
        store ?: DanmakuCacheStore(File(context.applicationContext.filesDir, "danmaku-cache")).also { store = it }
    }

    /**
     * 单例 OkHttpClient：HongguoJsStore.get 本身只保留首次传入的 client，
     * 若每次 rawSource 都 new ContentRepository().http 会白造连接池/调度器后被丢弃。
     */
    @Volatile
    private var cachedHttp: okhttp3.OkHttpClient? = null

    private fun http(): okhttp3.OkHttpClient = cachedHttp ?: synchronized(this) {
        cachedHttp ?: ContentRepository().http.also { cachedHttp = it }
    }

    /** 裸 JS 数据源（预热用，避免递归包缓存层）。 */
    private fun rawSource(context: Context): DanmakuWindowSource =
        HongguoJsDanmaku(HongguoJsStore.get(context, http()))

    /** 播放器接入的缓存数据源：命中本地零网络零 JS，未命中走 JS 并回填。 */
    fun source(context: Context): DanmakuWindowSource =
        CachingDanmakuSource(rawSource(context), store(context))

    /** 预热一集弹幕落盘，返回是否成功（失败静默，弹幕是装饰）。 */
    fun warmEpisode(
        context: Context,
        seriesId: String,
        vid: String,
        durationMs: Long,
        isCancelled: () -> Boolean = { false },
    ): Boolean = runCatching {
        DanmakuCacheWarmup.warmEpisode(
            source = rawSource(context),
            store = store(context),
            seriesId = seriesId,
            vid = vid,
            durationMs = durationMs,
            isCancelled = isCancelled,
        )
        true
    }.getOrDefault(false)
}
