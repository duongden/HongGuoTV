// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 弹幕窗口数据源装饰：命中本地整集缓存时直接按窗口切片返回（零网络、零 JS），
 * 未命中走 [delegate] 并把拉到的窗口增量回填，供下次命中或生成 ASS 使用。
 *
 * 只把「完整预热过」的剧集视为命中（[DanmakuCacheStore.put] 的 complete=true）；
 * 在线边播边存只做增量累积，不误判为整集齐全，避免半截缓存顶掉在线弹幕。
 *
 * 接入方式：PlayerSession 构造 DanmakuLoader 时把本类包在 HongguoJsDanmaku 外，
 * DanmakuLoader / DanmakuView / 渲染链路完全不变。
 */
class CachingDanmakuSource(
    private val delegate: DanmakuWindowSource,
    private val store: DanmakuCacheStore,
) : DanmakuWindowSource {
    @Throws(java.io.IOException::class)
    override fun window(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow {
        store.window(seriesId, vid, startMs)?.let { return it }
        val remote = delegate.window(seriesId, vid, durationMs, startMs)
        runCatching { store.mergeWindow(seriesId, vid, durationMs, remote, complete = false) }
        return remote
    }
}

/**
 * 弹幕预热：把一集的 30 秒窗口从 0 拉到 [durationMs]，落盘为完整缓存，
 * 并可顺带产出供外部播放器加载的同名 `.ass`。
 *
 * 纯 JVM，运行于调用方后台线程；任何失败都被吞掉，弹幕是装饰，绝不能影响视频缓存/合并结果。
 */
object DanmakuCacheWarmup {
    /** 逐窗拉满整集并落盘；返回该集弹幕列表（失败返回已拉到的部分或空）。 */
    fun warmEpisode(
        source: DanmakuWindowSource,
        store: DanmakuCacheStore,
        seriesId: String,
        vid: String,
        durationMs: Long,
        maxWindows: Int = 200,
        isCancelled: () -> Boolean = { false },
    ): List<Danmaku> {
        if (seriesId.isBlank() || vid.isBlank() || durationMs <= 0L) return emptyList()
        // 已完整预热且时长一致则直接复用，避免重复占用 JS runtime。
        // 合并分段用 (endUs/1000 - startUs/1000)、单集用 durationUs/1000，微秒取整可能差 1ms，
        // 给 2 秒容差避免误判为不同版本而重新逐窗拉取。
        store.get(seriesId, vid)?.takeIf { it.complete && kotlin.math.abs(it.durationMs - durationMs) <= 2_000L }
            ?.let { return it.comments }
        val collected = LinkedHashMap<String, Danmaku>()
        var frontier = 0L
        var count = 0
        var failed = false
        while (frontier < durationMs && count < maxWindows && !isCancelled()) {
            val window = runCatching { source.window(seriesId, vid, durationMs, frontier) }.getOrNull()
            if (window == null) {
                failed = true
                break
            }
            window.comments.forEach { c ->
                val key = if (c.id.isNotEmpty()) "id:${c.id}" else "a:${c.offsetMs}:${c.text}"
                collected.putIfAbsent(key, c)
            }
            val next = if (window.nextStartMs > frontier) window.nextStartMs else frontier + DanmakuLoader.WINDOW_MS
            frontier = next
            count++
        }
        if (isCancelled()) return emptyList()
        val all = collected.values.sortedBy { it.offsetMs }
        // 只有完整拉到结尾才算 complete；中途失败只存增量，避免半截缓存顶掉在线弹幕。
        val complete = !failed && frontier >= durationMs
        store.put(seriesId, vid, durationMs, all, complete = complete)
        return all
    }

    /** 从已预热缓存生成单集 ASS；无缓存返回 null。 */
    fun assForEpisode(
        store: DanmakuCacheStore,
        seriesId: String,
        vid: String,
        startOffsetMs: Long = 0L,
        endOffsetMs: Long = Long.MAX_VALUE,
    ): String? {
        val ep = store.get(seriesId, vid)?.takeIf { it.complete } ?: return null
        if (ep.comments.isEmpty()) return null
        return DanmakuAssWriter.build(
            listOf(DanmakuAssWriter.AssEpisode(ep.comments, startOffsetMs, endOffsetMs)),
        )
    }

    /** 合并产物的一段：该集 vid 与其在合并产物中的起止偏移（毫秒）。 */
    data class Segment(val vid: String, val startOffsetMs: Long, val endOffsetMs: Long)

    /** 从已预热缓存按各集时间轴偏移生成合并产物 ASS；没有任何弹幕返回 null。 */
    fun assForMerged(
        store: DanmakuCacheStore,
        seriesId: String,
        segments: List<Segment>,
    ): String? {
        val episodes = segments.mapNotNull { seg ->
            if (seg.vid.isBlank()) return@mapNotNull null
            val ep = store.get(seriesId, seg.vid)?.takeIf { it.complete } ?: return@mapNotNull null
            DanmakuAssWriter.AssEpisode(ep.comments, seg.startOffsetMs, seg.endOffsetMs)
        }
        if (episodes.isEmpty()) return null
        val total = episodes.sumOf { it.comments.size }
        if (total == 0) return null
        return DanmakuAssWriter.build(episodes)
    }
}
