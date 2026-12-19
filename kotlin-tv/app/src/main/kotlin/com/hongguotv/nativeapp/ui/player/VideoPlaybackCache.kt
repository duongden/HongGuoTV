// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.hongguotv.core.RemoteVideo
import com.hongguotv.nativeapp.VideoDataSource
import java.io.File

/**
 * 剧集播放磁盘缓存：统一落在 cacheDir/media，按 LRU 限制 256MB。
 * 存储与重置页按同一目录统计与清理；清理前调用 [release] 关闭缓存实例，下次播放自动重建。
 */
@OptIn(UnstableApi::class)
internal object VideoPlaybackCache {
    private const val MAX_BYTES = 256L * 1024 * 1024
    private const val CACHE_DIR_NAME = "media"

    @Volatile
    private var cache: SimpleCache? = null

    @Synchronized
    @Suppress("DEPRECATION")
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        val app = context.applicationContext
        val created = SimpleCache(
            File(app.cacheDir, CACHE_DIR_NAME),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        )
        cache = created
        return created
    }

    /**
     * 播放用数据源。
     * - [localPath] 非空（该集已离线缓存）：读本地明文 MP4，不走网络、不解密、不占在线磁盘缓存。
     *   公共下载目录下保存为 content:// URI（MediaStore），用 [ContentDataSource] 读取；
     *   否则是应用私有目录/旧系统文件路径，用 [FileDataSource] 读取。
     * - 否则命中在线磁盘缓存直接读取，未命中回源并写入；缓存异常时自动回源。
     */
    fun dataSourceFactory(
        context: Context,
        video: RemoteVideo,
        onBytesRead: (Int) -> Unit = {},
        localPath: String? = null,
    ): DataSource.Factory {
        if (!localPath.isNullOrBlank()) {
            if (localPath.startsWith("content://")) {
                val uri = Uri.parse(localPath)
                val usable = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize > 0L } == true
                }.getOrDefault(false)
                if (usable) {
                    // 1.x 的 ContentDataSource 从 DataSpec 读取 URI（MediaItem 已设为同一 content://）。
                    val appContext = context.applicationContext
                    return DataSource.Factory { ContentDataSource(appContext) }
                }
            } else {
                val file = File(localPath)
                if (file.exists() && file.length() > 0L) return DataSource.Factory { FileDataSource() }
            }
        }
        val shared = get(context)
        return CacheDataSource.Factory()
            .setCache(shared)
            .setUpstreamDataSourceFactory { VideoDataSource(video, onBytesRead) }
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(shared))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** 清理缓存前关闭实例，让索引与文件句柄释放；正在播放时由调用方自行决定是否清理。 */
    @Synchronized
    fun release() {
        val current = cache ?: return
        cache = null
        runCatching { current.release() }
    }
}
