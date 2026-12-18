// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.Context
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.hongguotv.nativeapp.ui.player.VideoPlaybackCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal enum class CacheCategory { MEDIA, IMAGE, UPDATES, BYTECODE }

internal data class CacheSnapshot(
    val mediaBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val updatesBytes: Long = 0L,
    val bytecodeBytes: Long = 0L,
) {
    val totalBytes: Long get() = mediaBytes + imageBytes + updatesBytes + bytecodeBytes
}

/**
 * 存储与重置页使用的缓存统计与清理，只碰可自动重建的临时目录：
 * 视频播放缓存（cacheDir/media）、封面图片缓存（Coil 磁盘缓存）、更新安装包（cacheDir/updates）、
 * 脚本字节码缓存（filesDir/js-bytecode）。收藏、历史、设置与账号数据完全不动。
 */
internal object MobileCacheStorage {
    suspend fun measure(context: Context): CacheSnapshot =
        withContext(Dispatchers.IO) { measureBlocking(context) }

    fun measureBlocking(context: Context): CacheSnapshot {
        val app = context.applicationContext
        return CacheSnapshot(
            mediaBytes = dirBytes(File(app.cacheDir, "media")),
            imageBytes = dirBytes(File(app.cacheDir, "image_cache")),
            updatesBytes = dirBytes(File(app.cacheDir, "updates")),
            bytecodeBytes = dirBytes(File(app.filesDir, "js-bytecode")),
        )
    }

    suspend fun clear(
        context: Context,
        category: CacheCategory,
        allowUpdatesCleanup: Boolean = true,
    ): CacheSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        when (category) {
            CacheCategory.MEDIA -> clearMedia(app)
            CacheCategory.IMAGE -> clearImages(app)
            CacheCategory.UPDATES -> if (allowUpdatesCleanup) deleteChildren(File(app.cacheDir, "updates"))
            CacheCategory.BYTECODE -> deleteChildren(File(app.filesDir, "js-bytecode"))
        }
        measureBlocking(app)
    }

    suspend fun clearAll(
        context: Context,
        allowUpdatesCleanup: Boolean = true,
    ): CacheSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        clearMedia(app)
        clearImages(app)
        if (allowUpdatesCleanup) deleteChildren(File(app.cacheDir, "updates"))
        deleteChildren(File(app.filesDir, "js-bytecode"))
        measureBlocking(app)
    }

    private fun clearMedia(app: Context) {
        // 先释放 SimpleCache 实例，索引与文件句柄关闭后再删目录；下次播放会按需重建。
        VideoPlaybackCache.release()
        deleteChildren(File(app.cacheDir, "media"))
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun clearImages(app: Context) {
        val loader = runCatching { Coil.imageLoader(app) }.getOrNull()
        if (loader != null) {
            runCatching { loader.memoryCache?.clear() }
            runCatching { loader.diskCache?.clear() }
        } else {
            deleteChildren(File(app.cacheDir, "image_cache"))
        }
    }

    private fun dirBytes(dir: File): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        var total = 0L
        runCatching {
            dir.listFiles()?.forEach { child ->
                total += if (child.isDirectory) dirBytes(child) else child.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun deleteChildren(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        runCatching {
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) deleteChildren(child)
                runCatching { child.delete() }
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024 * 1024))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }
}
