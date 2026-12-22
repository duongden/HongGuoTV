// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.LinkedHashMap

/**
 * 按 `(seriesId, vid)` 持久化官方弹幕，供离线播放与「缓存剧集时连同弹幕一起缓存」使用。
 *
 * 纯 JVM、无 Android 依赖，落盘为标准 JSON，磁盘目录由调用方指定：
 * - 私有缓存目录：自家 App 通过 [CachingDanmakuSource] 命中后零网络、零 JS 返回；
 * - 可由下载/合并流程读出后生成同目录同名 `.ass`，供其他播放器加载。
 *
 * 只缓存「整集拉满」的弹幕（[put] 的 complete=true）才会在 [window] 中短路返回，
 * 避免边播边存只攒了前几个窗口就被当成整集无弹幕。在线播放可用 [mergeWindow] 增量累积。
 *
 * 容量与条目数均有上限，超出按 LRU 淘汰最旧文件；全部公开方法 synchronized，
 * 读写均发生在 IO 线程，不阻塞播放主链路。
 */
class DanmakuCacheStore(
    private val root: File,
    private val maxEntries: Int = 400,
    private val maxBytes: Long = 64L * 1024 * 1024,
) {
    /** 一集已缓存的弹幕。 */
    data class Episode(
        val comments: List<Danmaku>,
        val durationMs: Long,
        val fetchedAt: Long,
        val complete: Boolean,
    )

    private class Meta(
        val fileName: String,
        val file: File,
        val seriesId: String,
        val vid: String,
        var bytes: Long,
        var durationMs: Long,
        var complete: Boolean,
        var fetchedAt: Long,
    )

    private val index = LinkedHashMap<String, Meta>(64, 0.75f, true)
    private var totalBytes = 0L

    init {
        val loaded = ArrayList<Meta>()
        runCatching {
            root.mkdirs()
            root.listFiles()?.forEach { file ->
                if (!file.isFile || !file.name.endsWith(SUFFIX)) return@forEach
                runCatching {
                    val obj = JSONObject(file.readText(Charsets.UTF_8))
                    val sid = obj.optString("s")
                    val vid = obj.optString("v")
                    if (sid.isBlank() || vid.isBlank()) {
                        // 缺少身份字段的残缺缓存：直接清理，避免长期占位。
                        file.delete()
                        return@forEach
                    }
                    loaded += Meta(
                        fileName = file.name,
                        file = file,
                        seriesId = sid,
                        vid = vid,
                        bytes = file.length(),
                        durationMs = obj.optLong("d"),
                        complete = obj.optBoolean("c", true),
                        fetchedAt = obj.optLong("t"),
                    )
                }.onFailure {
                    // 断电/强杀留下的半截 JSON：主动删除，下次自然重建。
                    file.delete()
                }
            }
        }
        // access-order 的 LinkedHashMap 按插入顺序淘汰：先插最旧的，重启后 LRU 语义仍准确。
        loaded.sortedBy { it.fetchedAt }.forEach { meta ->
            index[meta.fileName] = meta
            totalBytes += meta.bytes
        }
        evict()
    }

    private fun keyOf(seriesId: String, vid: String): String =
        sha256("$seriesId\u0000$vid").take(32) + SUFFIX

    private fun commentKey(c: Danmaku): String =
        if (c.id.isNotEmpty()) "id:${c.id}" else "a:${c.offsetMs}:${c.text}"

    /** 命中且已拉满整集时返回 [startMs, startMs + WINDOW_MS) 的切片；否则返回 null。 */
    @Synchronized
    fun window(seriesId: String, vid: String, startMs: Long): DanmakuWindow? {
        val meta = index[keyOf(seriesId, vid)] ?: return null
        if (!meta.complete) return null
        val episode = read(meta) ?: return null
        if (startMs >= episode.durationMs) return null
        val next = startMs + DanmakuLoader.WINDOW_MS
        val slice = episode.comments.filter { it.offsetMs >= startMs && it.offsetMs < next }
        // 访问顺序刷新 LRU
        index.remove(meta.fileName)
        index[meta.fileName] = meta
        return DanmakuWindow(slice, next)
    }

    @Synchronized
    fun get(seriesId: String, vid: String): Episode? {
        val meta = index[keyOf(seriesId, vid)] ?: return null
        val episode = read(meta) ?: return null
        index.remove(meta.fileName)
        index[meta.fileName] = meta
        return episode
    }

    /** 整集拉满后落盘；complete=true 才允许 [window] 短路返回。 */
    @Synchronized
    fun put(
        seriesId: String,
        vid: String,
        durationMs: Long,
        comments: List<Danmaku>,
        complete: Boolean = true,
    ) {
        if (seriesId.isBlank() || vid.isBlank()) return
        val name = keyOf(seriesId, vid)
        val file = File(root, name)
        val payload = encode(seriesId, vid, durationMs, comments, complete)
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val existing = index[name]
        // 原子写：先写同目录临时文件，再 renameTo 替换，避免中断留下半截 JSON。
        val tmp = File(root, "$name.tmp")
        runCatching {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                // 目标存在时部分系统的 renameTo 不覆盖，退化为删除后重命名。
                file.delete()
                if (!tmp.renameTo(file)) throw java.io.IOException("无法替换缓存文件 $name")
            }
            val meta = Meta(
                fileName = name,
                file = file,
                seriesId = seriesId,
                vid = vid,
                bytes = bytes.size.toLong(),
                durationMs = durationMs,
                complete = complete,
                fetchedAt = System.currentTimeMillis(),
            )
            if (existing != null) {
                totalBytes -= existing.bytes
                index.remove(name)
            }
            index[name] = meta
            totalBytes += meta.bytes
            evict()
        }.onFailure {
            runCatching { tmp.delete() }
        }
    }

    /** 在线播放边播边存：把拉到的窗口增量并入本地；不越过已有 complete 标记。 */
    @Synchronized
    fun mergeWindow(
        seriesId: String,
        vid: String,
        durationMs: Long,
        window: DanmakuWindow,
        complete: Boolean = false,
    ) {
        val existing = get(seriesId, vid)
        val merged = LinkedHashMap<String, Danmaku>()
        existing?.comments?.forEach { merged[commentKey(it)] = it }
        window.comments.forEach { merged.putIfAbsent(commentKey(it), it) }
        val all = merged.values.sortedBy { it.offsetMs }
        put(seriesId, vid, durationMs.coerceAtLeast(existing?.durationMs ?: 0L), all,
            complete || existing?.complete == true)
    }

    @Synchronized
    fun remove(seriesId: String, vid: String) {
        val name = keyOf(seriesId, vid)
        val meta = index.remove(name) ?: return
        totalBytes -= meta.bytes
        runCatching { meta.file.delete() }
    }

    @Synchronized
    fun removeSeries(seriesId: String) {
        index.values.filter { it.seriesId == seriesId }.forEach { meta ->
            index.remove(meta.fileName)
            totalBytes -= meta.bytes
            runCatching { meta.file.delete() }
        }
    }

    @Synchronized
    fun clear() {
        index.values.forEach { runCatching { it.file.delete() } }
        index.clear()
        totalBytes = 0L
    }

    /** 当前缓存条目数（诊断/测试）。 */
    @Synchronized
    fun size(): Int = index.size

    private fun read(meta: Meta): Episode? = runCatching {
        val obj = JSONObject(meta.file.readText(Charsets.UTF_8))
        val arr = obj.optJSONArray("k") ?: JSONArray()
        val comments = ArrayList<Danmaku>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            val text = row.optString(2)
            if (text.isBlank()) continue
            val color = if (row.isNull(4)) null else row.optInt(4)
            comments += Danmaku(
                id = row.optString(0),
                offsetMs = row.optLong(1),
                text = text,
                diggCount = row.optInt(3),
                color = color,
            )
        }
        Episode(
            comments = comments,
            durationMs = obj.optLong("d", meta.durationMs),
            fetchedAt = obj.optLong("t", meta.fetchedAt),
            complete = obj.optBoolean("c", meta.complete),
        )
    }.getOrElse {
        // 运行期读到损坏文件：从索引摘除并删除，避免反复命中坏文件；下次拉取会重建。
        if (index.remove(meta.fileName) != null) totalBytes -= meta.bytes
        runCatching { meta.file.delete() }
        null
    }

    private fun encode(
        seriesId: String,
        vid: String,
        durationMs: Long,
        comments: List<Danmaku>,
        complete: Boolean,
    ): String {
        val arr = JSONArray()
        comments.forEach { c ->
            arr.put(JSONArray().put(c.id).put(c.offsetMs).put(c.text).put(c.diggCount).put(c.color))
        }
        return JSONObject()
            .put("s", seriesId)
            .put("v", vid)
            .put("d", durationMs)
            .put("c", complete)
            .put("t", System.currentTimeMillis())
            .put("k", arr)
            .toString()
    }

    private fun evict() {
        val iterator = index.iterator()
        while (iterator.hasNext() && (index.size > maxEntries || totalBytes > maxBytes)) {
            val meta = iterator.next().value
            iterator.remove()
            totalBytes -= meta.bytes
            runCatching { meta.file.delete() }
        }
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val SUFFIX = ".dm.json"
    }
}
