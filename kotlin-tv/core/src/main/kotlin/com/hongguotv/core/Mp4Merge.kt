// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/** 合并被用户取消。 */
class MergeCancelledException : RuntimeException("合并已取消")

/** 合并时对源文件的随机读（本地文件 / Android content URI 的 fd 均可接入）。 */
interface MergeRandomSource : Closeable {
    val size: Long

    /** 从 position 读取 length 字节到 buffer[offset..]；读不满时抛 IOException。 */
    fun readFully(position: Long, buffer: ByteArray, offset: Int, length: Int)
}

/** 本地文件源。 */
class FileMergeSource(file: File) : MergeRandomSource {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long get() = raf.length()
    override fun readFully(position: Long, buffer: ByteArray, offset: Int, length: Int) {
        raf.seek(position)
        raf.readFully(buffer, offset, length)
    }

    override fun close() {
        runCatching { raf.close() }
    }
}

/**
 * 一条轨道的兼容指纹：同 handler + 同一份精简解码配置即可无损拼进同一轨。
 *
 * 注意 [timescale] 仅参与合并时的时间轴换算，不参与“能否合并”的比较：
 * 各集单独封装时 mdhd timescale 可能不同，但帧时长等价，合并器会按首集时间基重采样。
 */
data class Mp4TrackSignature(
    val handler: String,
    val timescale: Long,
    /**
     * 精简后的解码配置（不含码率、ES_ID 等会逐集变化的字段）：
     * 视频=格式+宽高+avcC/hvcC 等配置盒；音频=格式+声道+采样率+objectType+AudioSpecificConfig。
     */
    val config: ByteArray,
) {
    /** 参数比较键：不含 timescale，配置走 SHA-256。 */
    fun key(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(config)
        return "$handler:${digest.joinToString("") { "%02x".format(it) }}"
    }

    override fun equals(other: Any?): Boolean =
        other is Mp4TrackSignature && handler == other.handler && config.contentEquals(other.config)

    override fun hashCode(): Int = 31 * handler.hashCode() + config.contentHashCode()
}

/** 单集探测结果：合并前用来按参数分组与命名。 */
class Mp4EpisodeInfo(
    val label: String,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val tracks: List<Mp4TrackSignature>,
) {
    /** 按短边命名的画质标签（竖屏 1080x1920 → 1080p）。 */
    val qualityLabel: String
        get() {
            val short = minOf(width, height)
            if (short <= 0) return "原画"
            return when {
                short >= 2000 -> "2160p"
                short >= 1300 -> "1440p"
                short >= 1000 -> "1080p"
                short >= 850 -> "900p"
                short >= 670 -> "720p"
                short >= 520 -> "540p"
                short >= 450 -> "480p"
                short >= 330 -> "360p"
                else -> "${short}p"
            }
        }

    /** 全部轨道参数一致的集才能合并进同一个文件。 */
    fun signatureKey(): String = tracks.joinToString("|") { it.key() }

    override fun toString(): String = "Mp4EpisodeInfo($label, ${width}x$height, ${tracks.size}轨)"
}

/** 合并输入：探测信息 + 打开源文件的方式（合并中途才打开，避免 100 个 fd 同时占用）。 */
class MergeInput(val info: Mp4EpisodeInfo, val open: () -> MergeRandomSource)

/** 合并结果摘要。 */
data class Mp4MergeSummary(
    val fileBytes: Long,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val episodeCount: Int,
)

/**
 * 纯 JVM 的 MP4 合并器（无 ffmpeg / 无额外 so）。
 *
 * 把多集已解密的普通 MP4（ftyp + moov + mdat）重新封装成一个文件：
 *  - 以首集为模板保留 ftyp/moov 结构、stsd 解码配置、udta 等附属盒子；
 *  - 逐集逐轨按 chunk 拷贝样本数据到新 mdat，重映射 chunk 偏移；
 *  - 合并 stts/ctts/stsc/stsz/stss 等样本表并累计时间戳，输出 moov 放在文件尾。
 *
 * 调用方需保证同一组内各集参数完全一致（用 [signatureKey] 分组）；不一致时 [merge] 会抛 IOException。
 */
object Mp4Merge {

    // ------------------------------------------------------------ 对外 API

    /** 探测一集：读取 moov，返回画质与轨道参数指纹。文件损坏/分片 MP4 会抛 IOException。 */
    fun probe(label: String, open: () -> MergeRandomSource): Mp4EpisodeInfo {
        open().use { src ->
            val header = readFileHeader(src)
            val parsed = parseMoovTree(header.moov)
            val width = parsed.tracks.firstOrNull { it.handler == "vide" }?.width ?: parsed.tracks.firstOrNull()?.width ?: 0
            val height = parsed.tracks.firstOrNull { it.handler == "vide" }?.height ?: parsed.tracks.firstOrNull()?.height ?: 0
            val durationTicks = parsed.tracks.firstOrNull { it.handler == "vide" }?.durationTicks
                ?: parsed.tracks.firstOrNull()?.let { it.durationTicks * 1_000_000L / it.timescale } ?: 0L
            val video = parsed.tracks.firstOrNull { it.handler == "vide" }
            val durationUs = if (video != null && video.timescale > 0) {
                video.durationTicks * 1_000_000L / video.timescale
            } else durationTicks
            return Mp4EpisodeInfo(
                label = label,
                durationUs = durationUs,
                width = width,
                height = height,
                tracks = parsed.tracks.map { it.signature() },
            )
        }
    }

    /**
     * 按顺序合并 [episodes] 为一个 MP4 写入 [output]（不负责关闭 output）。
     * 中途取消抛 [MergeCancelledException]，调用方应删除半成品输出。
     */
    fun merge(
        episodes: List<MergeInput>,
        output: OutputStream,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Mp4MergeSummary {
        if (episodes.isEmpty()) throw IOException("没有可合并的剧集")
        // 1) 扫描：读取每集 moov 与样本表，校验轨道参数一致，累计样本数据总量。
        val plans = ArrayList<EpisodePlan>(episodes.size)
        var templateMoov: MNode? = null
        var templateParsed: ParsedMoov? = null
        var ftypBytes: ByteArray? = null
        var totalDataBytes = 0L
        for ((index, episode) in episodes.withIndex()) {
            if (isCancelled()) throw MergeCancelledException()
            episode.open().use { src ->
                val header = readFileHeader(src)
                if (index == 0) {
                    templateMoov = header.moov
                    ftypBytes = header.ftyp
                }
                val parsed = parseMoovTree(header.moov)
                if (templateParsed == null) templateParsed = parsed
                val expected = templateParsed!!.tracks
                if (parsed.tracks.size != expected.size) {
                    throw IOException("第 ${episode.info.label} 集轨道数量与首集不一致，无法合并")
                }
                for (t in expected.indices) {
                    val a = expected[t].signature()
                    val b = parsed.tracks[t].signature()
                    if (a != b) {
                        throw IOException("第 ${episode.info.label} 集编码参数与首集不一致，无法合并")
                    }
                }
                plans += EpisodePlan(parsed.tracks, computeAudioTrims(parsed.tracks))
                parsed.tracks.forEach { totalDataBytes += it.dataBytes }
            }
        }
        val firstTables = plans.first().tracks
        val trackCount = firstTables.size
        val ftyp = ftypBytes ?: defaultFtyp()
        val template = templateParsed ?: throw IOException("缺少 MP4 索引")
        val movieTimescale = template.movieTimescale.takeIf { it > 0 } ?: 1000L

        // 2) 计算输出布局：ftyp + mdat(数据) + moov。
        //    mdat 超过 32 位长度时用 largesize 头；数据末超出 4GB 时用 co64 偏移表。
        val smallMdatHeader = 8L
        val needLargeMdat = ftyp.size + smallMdatHeader + totalDataBytes > 0xFFFF_FFFFL
        val mdatHeaderLen = if (needLargeMdat) 16L else 8L
        val dataStart = ftyp.size.toLong() + mdatHeaderLen
        val useCo64 = dataStart + totalDataBytes > 0xFFFF_FFFFL

        // 3) 输出 ftyp + mdat 头，再逐集逐轨拷贝样本数据并累计新表。
        val merged = Array(trackCount) { MergedTrack(firstTables[it]) }
        // ctts：只要有一集带 ctts，就给没带的集补全 0 偏移，保证样本表等长。
        val cttsPlan = Array(trackCount) { t ->
            val withCtts = plans.filter { it.tracks[t].cttsCounts != null }
            if (withCtts.isEmpty()) null
            else {
                val versions = withCtts.map { it.tracks[t].cttsVersion }.distinct()
                if (versions.size > 1) throw IOException("轨道 composition offset 版本不一致，无法合并")
                versions.first()
            }
        }

        val out = BufferedOutputStream(output, BUFFER_SIZE)
        out.write(ftyp)
        // mdat header
        val mdatHeader = ByteArray(mdatHeaderLen.toInt())
        if (needLargeMdat) {
            mdatHeader.putU32(0, 1L)
            mdatHeader.putType(4, "mdat")
            mdatHeader.putU64(8, 16L + totalDataBytes)
        } else {
            mdatHeader.putU32(0, 8L + totalDataBytes)
            mdatHeader.putType(4, "mdat")
        }
        out.write(mdatHeader)

        val copyBuf = ByteArray(COPY_BUFFER_SIZE)
        var written = 0L
        var lastReportedAt = 0L
        val startNanos = System.nanoTime()

        for (plan in plans) {
            if (isCancelled()) throw MergeCancelledException()
            val episode = episodes[plans.indexOf(plan)]
            episode.open().use { src ->
                for (t in 0 until trackCount) {
                    val tbl = plan.tracks[t]
                    val m = merged[t]
                    var sampleIdx = 0
                    for (chunk in tbl.chunkOffsets.indices) {
                        val n = tbl.chunkSampleCounts[chunk]
                        var len = 0
                        for (k in 0 until n) len += tbl.sampleSizes[sampleIdx + k]
                        m.chunkOffsets.add(dataStart + written)
                        var remaining = len
                        var srcPos = tbl.chunkOffsets[chunk]
                        while (remaining > 0) {
                            val take = minOf(remaining, copyBuf.size)
                            src.readFully(srcPos, copyBuf, 0, take)
                            out.write(copyBuf, 0, take)
                            srcPos += take
                            remaining -= take
                            written += take
                        }
                        for (k in 0 until n) m.sampleSizes.add(tbl.sampleSizes[sampleIdx + k])
                        sampleIdx += n
                    }
                    if (sampleIdx != tbl.sampleCount) throw IOException("样本表不一致（${tbl.sampleCount} != $sampleIdx）")

                    // stts：按首集（模板）timescale 换算后合并相邻同 delta。
                    // 各集单独封装时 mdhd timescale 可能不同（例如 90000 / 1000 / 16000），
                    // 但只是时间基不同，帧时长等价，可直接重采样进同一时间轴。
                    val trackDstTs = m.template.timescale.coerceAtLeast(1L)
                    val trackSrcTs = tbl.timescale.coerceAtLeast(1L)
                    // 音轨：从 stts 首样本扣掉应裁剪量，让本集音轨呈现时长与该集视轨对齐。
                    // 不能只裁固定 priming（如 2048≈46ms）：源素材每集 AAC 帧取整 + elst 尾差不同，
                    // 音轨普遍比视轨长几十~上百 ms，固定裁剪补不齐，差值逐集累加 → 长剧音画漂移。
                    // computeAudioTrims 按每集视轨实际呈现时长动态计算裁剪量，每集边界重新对齐。
                    // 不依赖多段 elst 跳过 priming（播放器兼容问题：后续集时间戳回退）。
                    // 视轨 priming 是 B 帧 composition 延迟（ctts 已表达），不能裁样本，保持原样。
                    val trimTicks = plan.audioTrimTicks.getOrNull(t) ?: tbl.primingTicks
                    val (srcCounts, srcDeltas) = if (trimTicks > 0L && tbl.sttsCounts.isNotEmpty()) {
                        trimFirstSampleDelta(tbl.sttsCounts, tbl.sttsDeltas, trimTicks)
                    } else {
                        tbl.sttsCounts to tbl.sttsDeltas
                    }
                    val scaledTicks = appendScaledStts(
                        m, srcCounts, srcDeltas, trackSrcTs, trackDstTs,
                    )

                    // ctts
                    val cttsVersion = cttsPlan[t]
                    if (cttsVersion != null) {
                        if (tbl.cttsCounts != null && tbl.cttsOffsets != null) {
                            for (i in tbl.cttsCounts.indices) {
                                if (tbl.cttsCounts[i] <= 0L) continue
                                val scaledOffset = scaleCompositionOffset(
                                    tbl.cttsOffsets[i], cttsVersion == 1, trackSrcTs, trackDstTs,
                                )
                                m.cttsCounts.add(tbl.cttsCounts[i])
                                m.cttsOffsets.add(scaledOffset)
                            }
                        } else if (tbl.sampleCount > 0) {
                            m.cttsCounts.add(tbl.sampleCount.toLong())
                            m.cttsOffsets.add(0L)
                        }
                    }

                    // stsc：按 chunk 累计位置重映射；相邻同配置延续即省略新条目。
                    for (i in tbl.stscFirst.indices) {
                        val spc = tbl.stscSpc[i].toLong()
                        val desc = tbl.stscDesc[i].toLong()
                        if (m.curSpc == spc && m.curDesc == desc) continue
                        m.stscFirst.add(m.chunkBase + tbl.stscFirst[i])
                        m.stscSpc.add(spc)
                        m.stscDesc.add(desc)
                        m.curSpc = spc
                        m.curDesc = desc
                    }
                    m.chunkBase += tbl.chunkOffsets.size

                    // stss：先记录每集同步样本表，最后统一换算样本基址。
                    m.syncEpisodes.add(SyncEpisode(m.totalSamples, tbl.sampleCount.toLong(), tbl.syncSamples))
                    if (tbl.syncSamples != null) m.anyStss = true
                    m.totalSamples += tbl.sampleCount
                    m.totalDurationTicks += scaledTicks
                }
            }
            val now = System.nanoTime()
            if (totalDataBytes > 0 && (now - lastReportedAt > 60_000_000L || written >= totalDataBytes)) {
                lastReportedAt = now
                onProgress((written.toDouble() / totalDataBytes.toDouble()).toFloat().coerceIn(0f, 1f))
            }
        }
        if (isCancelled()) throw MergeCancelledException()
        if (written != totalDataBytes) throw IOException("写入数据量与样本表不符")
        onProgress(1f)

        // 4) 合并同步样本表（stss）。
        for (t in 0 until trackCount) {
            val m = merged[t]
            if (!m.anyStss) continue
            for (ep in m.syncEpisodes) {
                val sync = ep.sync
                if (sync != null) {
                    for (s in sync) m.syncSamples.add((ep.sampleBase + s).toInt())
                } else {
                    var i = 1L
                    while (i <= ep.sampleCount) {
                        m.syncSamples.add((ep.sampleBase + i).toInt())
                        i++
                    }
                }
            }
        }

        // 5) 以首集 moov 为模板更新各轨时长与样本表，写在文件尾。
        val moovNode = templateMoov ?: throw IOException("缺少模板 moov")
        val movieDurationUs: Long
        val primaryTrack = merged.firstOrNull { it.template.handler == "vide" } ?: merged.first()
        val newMovieDuration = ticksToTimescale(primaryTrack.totalDurationTicks, primaryTrack.template.timescale, movieTimescale)
        val mvhd = moovNode.requireChild("mvhd")
        mvhd.writeDuration(16, 24, newMovieDuration)
        val trackNodes = moovNode.requireChildren("trak")
        if (trackNodes.size != trackCount) throw IOException("moov 轨道数量异常")
        for (t in 0 until trackCount) {
            val m = merged[t]
            val tbl = m.template
            val trak = trackNodes[t]
            val movieDur = ticksToTimescale(m.totalDurationTicks, tbl.timescale, movieTimescale)
            trak.requireChild("tkhd").writeDuration(20, 28, movieDur)
            val mdhd = trak.requirePath("mdia", "mdhd")
            mdhd.writeDuration(16, 24, m.totalDurationTicks)
            // edit list：单段。音轨 priming 已在 stts 首样本层裁掉，媒体时间轴天然连续，
            // media_time=0；视轨首帧仍有 B 帧 composition 延迟（ctts offset），保留首集
            // 的 media_time 把它对齐到 presentation 0。绝不再用多段 elst 逐集跳 priming——
            // 播放器对多段 elst 处理有兼容问题，会让后续集时间戳回退（音画逐集漂移）。
            val edtsNode = trak.child("edts")
            if (edtsNode != null) {
                val elstMediaTime = if (tbl.handler == "soun") 0L else tbl.primingTicks
                rebuildEditList(edtsNode, movieDur, elstMediaTime)
            }
            val stbl = trak.requirePath("mdia", "minf", "stbl")
            rebuildStbl(stbl, m, cttsPlan[t], useCo64)
        }
        movieDurationUs = (primaryTrack.totalDurationTicks * 1_000_000L) / primaryTrack.template.timescale.coerceAtLeast(1L)
        val moovBytes = moovNode.toBytes()
        out.write(moovBytes)
        out.flush()
        val fileBytes = dataStart + totalDataBytes + moovBytes.size
        return Mp4MergeSummary(
            fileBytes = fileBytes,
            durationUs = movieDurationUs,
            width = primaryTrack.template.width,
            height = primaryTrack.template.height,
            episodeCount = episodes.size,
        )
    }

    // ------------------------------------------------------------ 合并期数据结构

    private class EpisodePlan(
        val tracks: List<TrackTables>,
        /** 每集每条音轨应裁剪的 ticks（本轨 timescale），下标与 tracks 对齐；视轨为 0。 */
        val audioTrimTicks: LongArray = LongArray(0),
    )

    private class SyncEpisode(val sampleBase: Long, val sampleCount: Long, val sync: IntArray?)

    private class MergedTrack(val template: TrackTables) {
        val sttsCounts = ArrayList<Long>()
        val sttsDeltas = ArrayList<Long>()
        val cttsCounts = ArrayList<Long>()
        val cttsOffsets = ArrayList<Long>()
        val stscFirst = ArrayList<Long>()
        val stscSpc = ArrayList<Long>()
        val stscDesc = ArrayList<Long>()
        val sampleSizes = IntList()
        val chunkOffsets = LongList()
        val syncEpisodes = ArrayList<SyncEpisode>()
        val syncSamples = IntList()
        var anyStss = false
        var curSpc = -1L
        var curDesc = -1L
        var totalSamples = 0L
        var chunkBase = 0L
        var totalDurationTicks = 0L
    }

    /**
     * 计算每集音轨应从 stts 首样本裁剪的 ticks，使合并后音轨呈现时长与该集视轨对齐。
     *
     * 源素材每集音轨 stts 总时长普遍比视轨长几十~上百毫秒（AAC 帧取整 + 各集 elst 尾差不同），
     * 若只裁固定 priming（如 2048 ticks≈46ms），补不齐这个差值，差值会逐集累加——
     * 实测 14 集漂移 0.39s，3 小时长剧会漂移到数秒，表现为音画完全不同步。
     * 改为按本集视轨实际呈现时长动态对齐：裁剪量 = 音轨时长 − 视轨呈现时长（换算到音轨时间基），
     * 每集边界重新对齐，不产生累积误差。
     *
     * 视轨呈现时长取视轨 stts 总 ticks / 视轨 timescale；视轨 elst 的 composition 延迟已由
     * ctts 表达，其 media_time 在合并后清零，故呈现时长即 stts 总时长，无需额外补偿。
     * 音轨裁剪量需 ≥0；音轨本就短于视轨（罕见）时不裁，避免把音轨拉得更短。
     */
    private fun computeAudioTrims(tracks: List<TrackTables>): LongArray {
        val trims = LongArray(tracks.size) { 0L }
        val video = tracks.firstOrNull { it.handler == "vide" } ?: return trims
        if (video.timescale <= 0L || video.durationTicks <= 0L) return trims
        // 视轨呈现秒数（用 Double 保留亚 tick 精度，避免按整 tick 截断后再放大）。
        val videoSeconds = video.durationTicks.toDouble() / video.timescale.toDouble()
        for (i in tracks.indices) {
            val t = tracks[i]
            if (t.handler != "soun" || t.timescale <= 0L) continue
            val targetTicks = Math.round(videoSeconds * t.timescale.toDouble())
            val trim = t.durationTicks - targetTicks
            trims[i] = trim.coerceAtLeast(0L)
        }
        return trims
    }

    /**
     * 从 stts 的第一个样本里扣掉 [trimTicks]（本轨 timescale），返回新的 counts/deltas。
     *
     * 音轨首样本是 AAC encoder delay（priming），单集靠 elst media_time 跳过它；合并后
     * 不能再用多段 elst 逐个跳过（播放器兼容问题），因此直接在样本时长层面把它变成 0：
     * 把首个 run 拆成 (1, delta-trim) + (count-1, delta)，样本数不变，stsz/stsc/stco 无需改。
     * 若 trim 覆盖不止第一个样本（罕见），逐个扣减直到扣完。
     */
    private fun trimFirstSampleDelta(
        counts: LongArray,
        deltas: LongArray,
        trimTicks: Long,
    ): Pair<LongArray, LongArray> {
        if (trimTicks <= 0L || counts.isEmpty()) return counts to deltas
        var remaining = trimTicks
        val outC = ArrayList<Long>(counts.size + 2)
        val outD = ArrayList<Long>(deltas.size + 2)
        var i = 0
        // 每个样本 delta 至少保留 1 tick，否则 dts 非严格递增，ffmpeg/播放器会报
        // "non monotonically increasing dts" 并可能丢帧。所以每个样本最多能裁 (d-1) ticks。
        while (i < counts.size && remaining > 0L) {
            val c = counts[i]
            val d = deltas[i]
            if (c <= 0L || d <= 1L) { outC.add(c); outD.add(d); i++; continue }
            val perSample = d - 1L
            val canTrim = remaining / perSample
            if (canTrim >= c) {
                // 整个 run 都裁到每样本 1 tick
                outC.add(c); outD.add(1L)
                remaining -= c * perSample
            } else {
                // 前 canTrim 个裁到 1 tick，第 canTrim+1 个裁掉 partial，其余原样。
                if (canTrim > 0L) { outC.add(canTrim); outD.add(1L) }
                val left = c - canTrim
                val partial = remaining - canTrim * perSample // 0 until perSample
                outC.add(1L); outD.add((d - partial).coerceAtLeast(1L))
                if (left > 1L) { outC.add(left - 1L); outD.add(d) }
                remaining = 0L
            }
            i++
        }
        // 剩余未处理的 run 原样保留
        while (i < counts.size) {
            outC.add(counts[i]); outD.add(deltas[i]); i++
        }
        return outC.toLongArray() to outD.toLongArray()
    }

    /**
     * 把一集的 stts 追加进合并轨，必要时从 [srcTs] 换算到 [dstTs]（首集时间基）。
     * 返回该集在目标时间基下的总时长 ticks。
     */
    private fun appendScaledStts(
        m: MergedTrack,
        counts: LongArray,
        deltas: LongArray,
        srcTs: Long,
        dstTs: Long,
    ): Long {
        fun emit(count: Long, delta: Long) {
            if (count <= 0L) return
            if (m.sttsDeltas.isNotEmpty() && m.sttsDeltas.last() == delta) {
                m.sttsCounts[m.sttsCounts.size - 1] = m.sttsCounts.last() + count
            } else {
                m.sttsCounts.add(count)
                m.sttsDeltas.add(delta)
            }
        }
        if (srcTs == dstTs) {
            var total = 0L
            for (i in counts.indices) {
                val c = counts[i]
                if (c <= 0L) continue
                val d = deltas[i]
                total += c * d
                emit(c, d)
            }
            return total
        }
        var srcCum = 0L
        var dstEmitted = 0L
        for (i in counts.indices) {
            val c = counts[i]
            if (c <= 0L) continue
            val d = deltas[i]
            srcCum += c * d
            // 按累计时长取整，避免逐段舍入造成整集漂移。
            val dstEnd = (srcCum * dstTs) / srcTs
            val out = (dstEnd - dstEmitted).coerceAtLeast(c)
            val base = out / c
            val extra = out % c
            emit(c - extra, base)
            emit(extra, base + 1)
            dstEmitted += out
        }
        return dstEmitted
    }

    /** 换算 ctts 的 composition offset；version 1 为有符号 32 位。返回按无符号存储的 32 位值。 */
    private fun scaleCompositionOffset(offset: Long, signed: Boolean, srcTs: Long, dstTs: Long): Long {
        if (srcTs == dstTs) return offset
        if (!signed) {
            return Math.round(offset.toDouble() * dstTs.toDouble() / srcTs.toDouble())
        }
        val v = if (offset >= 0x8000_0000L) offset - 0x1_0000_0000L else offset
        val scaled = Math.round(v.toDouble() * dstTs.toDouble() / srcTs.toDouble())
        return scaled and 0xFFFF_FFFFL
    }

    private fun ticksToTimescale(ticks: Long, from: Long, to: Long): Long {
        if (from <= 0L || from == to) return ticks
        val scaled = (ticks.toDouble() / from.toDouble() * to.toDouble())
        return if (scaled >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else Math.round(scaled)
    }

    private fun throwIf(cond: Boolean, message: String) {
        if (cond) throw IOException(message)
    }

    // ------------------------------------------------------------ moov 修改与重建

    private fun rebuildStbl(stbl: MNode, m: MergedTrack, cttsVersion: Int?, useCo64: Boolean) {
        val children = stbl.children ?: throw IOException("stbl 结构异常")
        children.removeAll {
            it.type in setOf("stts", "ctts", "stsc", "stsz", "stz2", "stco", "co64", "stss", "stps", "sdtp", "sgpd", "sbgp")
        }
        // stts
        children += MNode("stts", buildStts(m), null)
        if (cttsVersion != null) children += MNode("ctts", buildCtts(m, cttsVersion), null)
        children += MNode("stsc", buildStsc(m), null)
        children += MNode("stsz", buildStsz(m), null)
        children += if (useCo64) MNode("co64", buildCo64(m), null) else MNode("stco", buildStco(m), null)
        if (m.anyStss) children += MNode("stss", buildStss(m), null)
    }

    private fun buildStts(m: MergedTrack): ByteArray {
        val out = ByteArrayOutputStream(8 + m.sttsCounts.size * 8)
        out.writeU32(0L)
        out.writeU32(m.sttsCounts.size.toLong())
        for (i in m.sttsCounts.indices) {
            out.writeU32(m.sttsCounts[i])
            out.writeU32(m.sttsDeltas[i])
        }
        return out.toByteArray()
    }

    private fun buildCtts(m: MergedTrack, version: Int): ByteArray {
        val out = ByteArrayOutputStream(8 + m.cttsCounts.size * 8)
        out.writeU32(version.toLong())
        out.writeU32(m.cttsCounts.size.toLong())
        for (i in m.cttsCounts.indices) {
            out.writeU32(m.cttsCounts[i])
            out.writeU32(m.cttsOffsets[i])
        }
        return out.toByteArray()
    }

    private fun buildStsc(m: MergedTrack): ByteArray {
        val out = ByteArrayOutputStream(8 + m.stscFirst.size * 12)
        out.writeU32(0L)
        out.writeU32(m.stscFirst.size.toLong())
        for (i in m.stscFirst.indices) {
            out.writeU32(m.stscFirst[i])
            out.writeU32(m.stscSpc[i])
            out.writeU32(m.stscDesc[i])
        }
        return out.toByteArray()
    }

    private fun buildStsz(m: MergedTrack): ByteArray {
        val count = m.sampleSizes.size
        val out = ByteArrayOutputStream(12 + count * 4)
        out.writeU32(0L)
        out.writeU32(0L) // sample_size = 0 → 使用 samples 表
        out.writeU32(count.toLong())
        for (i in 0 until count) out.writeU32(m.sampleSizes[i].toLong())
        return out.toByteArray()
    }

    private fun buildStco(m: MergedTrack): ByteArray {
        val out = ByteArrayOutputStream(8 + m.chunkOffsets.size * 4)
        out.writeU32(0L)
        out.writeU32(m.chunkOffsets.size.toLong())
        for (i in 0 until m.chunkOffsets.size) out.writeU32(m.chunkOffsets[i])
        return out.toByteArray()
    }

    private fun buildCo64(m: MergedTrack): ByteArray {
        val out = ByteArrayOutputStream(8 + m.chunkOffsets.size * 8)
        out.writeU32(0L)
        out.writeU32(m.chunkOffsets.size.toLong())
        for (i in 0 until m.chunkOffsets.size) out.writeU64(m.chunkOffsets[i])
        return out.toByteArray()
    }

    private fun buildStss(m: MergedTrack): ByteArray {
        val out = ByteArrayOutputStream(8 + m.syncSamples.size * 4)
        out.writeU32(0L)
        out.writeU32(m.syncSamples.size.toLong())
        for (i in 0 until m.syncSamples.size) out.writeU32(m.syncSamples[i].toLong())
        return out.toByteArray()
    }

    /**
     * 重建 edit list 为单段，覆盖整条合并轨。
     *
     * 多段 elst（每集一段跳过 priming）在ffmpeg/ExoPlayer/部分系统解码器上有兼容问题：
     * 它们按 media_time 在媒体时间轴定位后又叠加段偏移，导致后续集时间戳回退、重复解码
     * （实测音频包 135→221、集边界 dts 从 44032 跳回 0），表现为「越到后面越音画不同步」。
     * 因此改为：音轨在 stts 首样本层裁掉 priming（见 trimFirstSampleDelta），媒体时间轴
     * 天然连续，elst 单段 media_time=0；视轨保留首帧 B 帧延迟，单段 media_time=首集 priming。
     * 用 version 1（64 位）避免长剧总时长溢出 32 位。
     */
    private fun rebuildEditList(edts: MNode, segmentDuration: Long, mediaTime: Long) {
        val out = ByteArrayOutputStream(8 + 20)
        out.write(1) // version 1
        out.write(0); out.write(0); out.write(0) // flags
        out.writeU32(1L) // 单段
        out.writeU64(segmentDuration) // segment_duration，movie timescale
        out.writeU64(mediaTime)       // media_time，本轨 timescale，有符号
        // media_rate 16.16 定点 1.0 = 0x00010000。
        out.write(0); out.write(1); out.write(0); out.write(0)
        val payload = out.toByteArray()
        // 替换 edts 下的 elst 节点（改变长度，不能原地改 payload）。
        val children = edts.children ?: return
        val idx = children.indexOfFirst { it.type == "elst" }
        if (idx >= 0) {
            children[idx] = MNode("elst", payload, null)
        } else {
            children.add(MNode("elst", payload, null))
        }
    }

    // ------------------------------------------------------------ 解析

    private class FileHeader(val moov: MNode, val ftyp: ByteArray?)

    private class ParsedMoov(
        val tracks: List<TrackTables>,
        val movieTimescale: Long,
        val movieDuration: Long,
    )

    /**
     * 读顶层 box 定位 moov/ftyp。拒绝分片 MP4（moof）：端上缓存都是普通渐进式 MP4，
     * 真有分片文件直接报错让调用方跳过/提示，不冒险拼坏。
     */
    private fun readFileHeader(src: MergeRandomSource): FileHeader {
        val size = src.size
        val head = ByteArray(16)
        var moov: MNode? = null
        var ftyp: ByteArray? = null
        var pos = 0L
        while (pos + 8L <= size) {
            src.readFully(pos, head, 0, 8)
            var boxSize = head.u32be(0)
            val type = String(head, 4, 4, Charsets.US_ASCII)
            var headerLen = 8L
            if (boxSize == 1L) {
                if (pos + 16L > size) throw IOException("MP4 box 头不完整")
                src.readFully(pos + 8, head, 8, 8)
                boxSize = head.u64be(8)
                headerLen = 16L
            } else if (boxSize == 0L) {
                boxSize = size - pos
            }
            if (boxSize < headerLen || pos + boxSize > size) throw IOException("MP4 box 长度异常：$type")
            when (type) {
                "moof" -> throw IOException("不支持分片 MP4（moof），请重新缓存后再试")
                "moov" -> {
                    if (boxSize > MAX_MOOV_BYTES) throw IOException("MP4 moov 过大")
                    val raw = ByteArray(boxSize.toInt())
                    src.readFully(pos, raw, 0, raw.size)
                    moov = parseBoxes(raw, 0, raw.size).firstOrNull { it.type == "moov" }
                }
                "ftyp" -> {
                    if (ftyp == null) {
                        if (boxSize > 4096L) throw IOException("MP4 ftyp 异常")
                        val raw = ByteArray(boxSize.toInt())
                        src.readFully(pos, raw, 0, raw.size)
                        ftyp = raw
                    }
                }
            }
            pos += boxSize
        }
        return FileHeader(moov ?: throw IOException("MP4 缺少 moov 索引"), ftyp)
    }

    private fun defaultFtyp(): ByteArray {
        val payload = ByteArray(20)
        payload.putType(0, "isom")
        payload.putU32(4, 512L)
        payload.putType(8, "isom")
        payload.putType(12, "iso2")
        payload.putType(16, "mp41")
        return boxBytes("ftyp", payload)
    }

    private fun parseMoovTree(moov: MNode): ParsedMoov {
        val mvhd = moov.requireChild("mvhd")
        val (mvhdVersion, mvhdTimescale, mvhdDuration) = readTimescaleDuration(mvhd, 12, 16, 20, 24)
        if (mvhdVersion > 1) throw IOException("mvhd 版本异常")
        val tracks = moov.children.orEmpty().filter { it.type == "trak" }.map { parseTrack(it) }
        if (tracks.isEmpty()) throw IOException("MP4 没有轨道")
        return ParsedMoov(tracks, mvhdTimescale, mvhdDuration)
    }

    /** 读取 full box 的 timescale/duration（按 version 选 v0/v1 偏移）。 */
    private fun readTimescaleDuration(
        node: MNode,
        tsV0: Int, durV0: Int,
        tsV1: Int, durV1: Int,
    ): Triple<Int, Long, Long> {
        val p = node.payload ?: throw IOException("${node.type} 结构异常")
        if (p.size < 20) throw IOException("${node.type} 过短")
        val version = p[0].toInt() and 0xFF
        return if (version == 1) {
            if (p.size < durV1 + 8) throw IOException("${node.type} 过短")
            Triple(version, p.u32be(tsV1), p.u64be(durV1))
        } else {
            Triple(version, p.u32be(tsV0), p.u32be(durV0))
        }
    }

    private class TrackTables(
        val handler: String,
        val timescale: Long,
        val config: ByteArray,
        val width: Int,
        val height: Int,
        val sampleCount: Int,
        val sampleSizes: IntArray,
        val chunkOffsets: LongArray,
        val chunkSampleCounts: IntArray,
        val sttsCounts: LongArray,
        val sttsDeltas: LongArray,
        val cttsVersion: Int,
        val cttsCounts: LongArray?,
        val cttsOffsets: LongArray?,
        val stscFirst: IntArray,
        val stscSpc: IntArray,
        val stscDesc: IntArray,
        val syncSamples: IntArray?,
        /**
         * edit list（elst）的全部有效段。单集 MP4 通常用一段 edit 跳过开头 priming：
         * 音轨跳过 AAC encoder delay（如 1024 samples），视轨跳过 B 帧重排延迟（如 512 ticks）。
         * 合并后必须为每集/每个源各生成一段并把 media_time 平移到合并轨，否则只有首集的
         * 延迟被跳过，后续逐集累积偏移 → 音画不同步。合并产物作为源时本身已有多段，需全部保留。
         */
        val edits: List<EditEntry> = emptyList(),
        /**
         * 音轨开头 priming（本轨 timescale，来自 elst 第一段 media_time）。合并时把它
         * 从 stts 首样本的 delta 里扣掉，让样本时间轴天然连续；否则若靠多段 elst 跳过，
         * 播放器（ExoPlayer/系统解码器）对多段 elst 处理有兼容问题，后续集时间戳会回退，
         * 表现为「越到后面越音画不同步」。视轨 priming 是 B 帧 composition 延迟，不能裁样本。
         */
        val primingTicks: Long = 0L,
    ) {
        val durationTicks: Long =
            (0 until sttsCounts.size).sumOf { sttsCounts[it] * sttsDeltas[it] }
        val dataBytes: Long = sampleSizes.sumOf { it.toLong() }
        fun signature() = Mp4TrackSignature(handler, timescale, config)
    }

    /** 一段 edit list：段时长（movie timescale）、media 起点（本轨 timescale）、播放速率（16.16）。 */
    private data class EditEntry(val segmentDuration: Long, val mediaTime: Long, val rate: Long)

    /**
     * 显示尺寸的签名归一化：抹平同一画质下 1920 vs 1924 这类几像素的显示宽/高浮动。
     *
     * 依据：
     *  - 真正的编码尺寸写在 SPS 里，而 [canonicalVideoConfig] 已把 SPS/PPS 内容屏蔽，
     *    说明各集实际编码尺寸一致——差异只在 stsd/tkhd 的显示尺寸元数据；
     *  - 合并以首集 moov 为模板，显示尺寸取首集，差几像素肉眼不可见，不影响解码。
     *
     * 保留三个维度避免误合并真正不同的画面：
     *  - 短边画质档（720/1080/2160…）：保证 720p 与 1080p 分开；
     *  - 宽高比档（长边×10/短边）：保证 16:9 与 21:9 分开；
     *  - 横竖方向：保证 1080x1920 与 1920x1080 分开。
     */
    internal fun canonicalResolutionKey(width: Int, height: Int): Long {
        val short = minOf(width, height)
        val long = maxOf(width, height)
        if (short <= 0) return 0L
        val band = when {
            short >= 2000 -> 2160L
            short >= 1300 -> 1440L
            short >= 1000 -> 1080L
            short >= 850 -> 900L
            short >= 670 -> 720L
            short >= 520 -> 540L
            short >= 450 -> 480L
            short >= 330 -> 360L
            else -> short.toLong()
        }
        val aspect = (long * 10L) / short // 16:9≈17, 4:3≈13, 21:9≈23
        val orientation = if (width >= height) 1L else 0L
        return (band shl 20) or (aspect shl 1) or orientation
    }

    /**
     * 视频解码配置盒的规范化：只保留"决定画面解码兼容性"的固定头，忽略逐集变化的
     * 参数集内容。实测同一部剧同一画质下，每集的 hvcC/avcC 会因子集内容不同而逐集变化：
     *  - HEVC(hvcC)：固定头 23 字节（profile/level/chroma/bitdepth/兼容标志等）完全相同，
     *    差异全在 VPS/SPS/PPS 的 NAL 内容里，且主要是 SPS 的 VUI（帧率/码率/时序）字段；
     *  - AVC(avcC)：固定头 7 字节（version/profile/compat/level/lengthSize/SPS数/PPS数）相同，
     *    差异在 SPS/PPS 内容。
     * 分辨率/宽高已由 [canonicalTrackConfig] 单独写入指纹，合并又以首集配置为模板，
     * 因此这些 NAL 内容差异不影响能否安全合并。若保留完整配置盒，同画质会被误拆成多组。
     * 无法识别的配置盒原样返回（保守处理，避免误合并真正不同的编码）。
     */
    internal fun canonicalVideoConfig(type: String, payload: ByteArray): ByteArray = when (type) {
        "hvcC" -> {
            // HEVCDecoderConfigurationRecord 固定头 23 字节。按字节含义规范化，
            // 只保留「决定跨集能否共用同一套 SPS/PPS 解码」的字段，屏蔽逐集变化的元数据，
            // 让同画质整剧尽量压到 1 组（用户诉求：别因零星波动把剧切成很多合并产物）。
            //   byte0..11  : version/profile/兼容/约束标志        —— 保留（真正的编码规格）
            //   byte12     : general_level_idc（解码能力上限）    —— 屏蔽（实测同画质真实解码参数一致）
            //   byte13..18 : 色度/位深等                          —— 保留（规格差异不能误合并）
            //   byte19..20 : avgFrameRate（随内容逐集变化）       —— 屏蔽
            //   byte21     : 高6位=帧率模式/时间层/嵌套标志       —— 屏蔽
            //                低2位=lengthSizeMinusOne（NAL 长度字段字节数）—— 保留，必须一致
            //   byte22     : numOfArrays（VPS/SPS/PPS 数组个数，逐集不同）—— 屏蔽
            val head = payload.copyOf(minOf(23, payload.size))
            if (head.size > 12) head[12] = 0
            if (head.size > 20) {
                head[19] = 0
                head[20] = 0
            }
            if (head.size > 21) head[21] = (head[21].toInt() and 0x03).toByte() // 仅留 lengthSizeMinusOne
            if (head.size > 22) head[22] = 0
            head
        }
        "avcC" -> {
            // AVCConfigurationRecord 前 7 字节：
            //   byte0=version, byte1=profile, byte2=兼容标志, byte3=level,
            //   byte4=lengthSizeMinusOne(低2位), byte5=SPS数量, byte6=PPS数量。
            // byte3(level) 是能力上限，屏蔽；SPS/PPS 数量逐集可能增减，屏蔽；
            // byte4 的 lengthSizeMinusOne 必须保留（NAL 长度字段字节数，跨集要一致）。
            val head = payload.copyOf(minOf(7, payload.size))
            if (head.size > 3) head[3] = 0
            if (head.size > 4) head[4] = (head[4].toInt() and 0x03).toByte()
            if (head.size > 5) head[5] = 0
            if (head.size > 6) head[6] = 0
            head
        }
        else -> payload
    }

    /**
     * 把 stsd 精简成「真正影响解码的配置」。不能直接比 stsd 全字节：同一部剧每集的
     * esds 里 max/avg bitrate、ES_ID 会随内容变化，分辨率/编码其实完全一样；
     * 直接比 stsd 会把每集误判成不同参数组，导致整部剧无法合并。
     */
    private fun canonicalTrackConfig(handler: String, stsd: ByteArray): ByteArray {
        if (stsd.size < 16) return stsd
        val count = stsd.u32be(4)
        if (count <= 0L) return stsd
        var pos = 8
        val entrySize = stsd.u32be(pos)
        if (entrySize < 8L || pos + entrySize > stsd.size) return stsd
        val entryEnd = (pos + entrySize).toInt()
        val format = String(stsd, pos + 4, 4, Charsets.US_ASCII)
        val out = ByteArrayOutputStream()
        out.writeType(format)
        when {
            handler == "vide" -> {
                if (entrySize < 86L) return stsd
                // stsd 里的 width/height 是「显示尺寸」（16 位整数），不是真正的编码尺寸。
                // 同一部剧同一画质下，各集可能因 crop/封装差异出现 1920 vs 1924 这类几像素浮动
                // （1924 不可能是 HEVC 编码宽度——编码宽度必须是 8 的倍数），真正决定解码的
                // 编码尺寸在 SPS 里（已在 canonicalVideoConfig 中规范化屏蔽）。
                // 因此签名只保留「短边画质档 + 宽高比档 + 横竖方向」，抹平显示尺寸的微小差异，
                // 同时保证 720p/1080p/2160p 及横竖屏不会被误合并。
                val displayW = (stsd.u32be(pos + 32) ushr 16).toInt()
                val displayH = (stsd.u32be(pos + 34) ushr 16).toInt()
                out.writeU32(canonicalResolutionKey(displayW, displayH))
                // 解码配置盒：avcC / hvcC / av1C / vpcC 等。
                val configTypes = setOf("avcC", "hvcC", "av1C", "vpcC", "dvcC", "dvvC", "m4ds")
                var p = pos + 86
                var found = false
                while (p + 8 <= entryEnd) {
                    val size = stsd.u32be(p)
                    if (size < 8L || p + size > entryEnd) break
                    val type = String(stsd, p + 4, 4, Charsets.US_ASCII)
                    if (type in configTypes) {
                        out.writeType(type)
                        val raw = stsd.copyOfRange(p + 8, (p + size).toInt())
                        out.write(canonicalVideoConfig(type, raw))
                        found = true
                    }
                    p += size.toInt()
                }
                if (!found) out.write(stsd, pos + 8, entryEnd - pos - 8)
            }
            handler == "soun" -> {
                if (entrySize < 36L) return stsd
                // 声道/采样位数/采样率；version/revision/vendor 只是编码器标记，
                // 同平台不同工具链封装时可能逐集变化，不参与能否合并的判断。
                out.write(stsd, pos + 24, 12)
                val esds = findBoxPayload(stsd, pos + 36, entryEnd, "esds")
                if (esds != null) {
                    val parsed = parseEsds(esds)
                    if (parsed != null) {
                        out.write(parsed) // objectType + AudioSpecificConfig
                    }
                    // 解析失败时不再退回去比较原始 esds：里面含逐集变化的 max/avg bitrate、ES_ID，
                    // 会让同编码的集全部误判为不同参数组。声道/采样率/格式已经足够判定兼容。
                } else {
                    out.write(stsd, pos + 36, entryEnd - pos - 36)
                }
            }
            else -> out.write(stsd, pos + 8, entryEnd - pos - 8)
        }
        return out.toByteArray()
    }

    private fun findBoxPayload(data: ByteArray, from: Int, to: Int, type: String): ByteArray? {
        var p = from
        while (p + 8 <= to) {
            val size = data.u32be(p)
            if (size < 8L || p + size > to) return null
            val t = String(data, p + 4, 4, Charsets.US_ASCII)
            if (t == type) return data.copyOfRange(p + 8, (p + size).toInt())
            p += size.toInt()
        }
        return null
    }

    /**
     * 解析 mp4a 的 esds：只保留 objectType（DecoderConfigDescriptor 首字节）与
     * DecoderSpecificInfo（AudioSpecificConfig）——码率/ES_ID 不参与比较。
     */
    private fun parseEsds(payload: ByteArray): ByteArray? {
        if (payload.size < 8) return null
        // esds 是 full box：跳过 version/flags 4 字节。
        var pos = 4
        val end = payload.size
        val es = readDescriptor(payload, pos, end) ?: return null
        if (es.first.tag != 0x03) return null
        var p = es.first.start
        val esEnd = es.first.end
        if (p + 3 > esEnd) return null
        p += 2 // ES_ID
        val flags = payload[p++].toInt() and 0xFF
        if (flags and 0x80 != 0) { if (p + 2 > esEnd) return null; p += 2 }
        if (flags and 0x40 != 0) {
            if (p + 1 > esEnd) return null
            val urlLen = payload[p++].toInt() and 0xFF
            if (p + urlLen > esEnd) return null
            p += urlLen
        }
        if (flags and 0x20 != 0) { if (p + 2 > esEnd) return null; p += 2 }
        // 找 DecoderConfigDescriptor
        while (p < esEnd) {
            val (d, next) = readDescriptor(payload, p, esEnd) ?: return null
            if (d.tag == 0x04) {
                if (d.start + 13 > d.end) return null
                val objectType = payload[d.start]
                var q = d.start + 13 // objectType(1)+streamType(1)+bufferSize(3)+maxBitrate(4)+avgBitrate(4)
                while (q < d.end) {
                    val (sub, subNext) = readDescriptor(payload, q, d.end) ?: return null
                    if (sub.tag == 0x05) {
                        val asc = payload.copyOfRange(sub.start, sub.end)
                        val out = ByteArray(1 + asc.size)
                        out[0] = objectType
                        System.arraycopy(asc, 0, out, 1, asc.size)
                        return out
                    }
                    q = subNext
                }
                return byteArrayOf(objectType)
            }
            p = next
        }
        return null
    }

    private class Descriptor(val tag: Int, val start: Int, val end: Int)

    private fun readDescriptor(data: ByteArray, pos: Int, limit: Int): Pair<Descriptor, Int>? {
        if (pos >= limit) return null
        val tag = data[pos].toInt() and 0xFF
        var p = pos + 1
        var len = 0
        var count = 0
        while (p < limit && count < 4) {
            val b = data[p++].toInt() and 0xFF
            len = (len shl 7) or (b and 0x7F)
            count++
            if (b and 0x80 == 0) break
        }
        if (p + len > limit) return null
        return Descriptor(tag, p, p + len) to (p + len)
    }

    private fun parseTrack(trak: MNode): TrackTables {
        val tkhd = trak.requireChild("tkhd")
        val tkhdPayload = tkhd.payload ?: throw IOException("tkhd 结构异常")
        val width: Int
        val height: Int
        if (tkhdPayload.size >= 8) {
            width = (tkhdPayload.u32be(tkhdPayload.size - 8) ushr 16).toInt()
            height = (tkhdPayload.u32be(tkhdPayload.size - 4) ushr 16).toInt()
        } else {
            width = 0
            height = 0
        }
        val mdia = trak.requireChild("mdia")
        val hdlr = mdia.requireChild("hdlr")
        val hp = hdlr.payload ?: throw IOException("hdlr 结构异常")
        if (hp.size < 12) throw IOException("hdlr 过短")
        val handler = String(hp, 8, 4, Charsets.US_ASCII)
        val mdhd = mdia.requireChild("mdhd")
        val (_, timescale, _) = readTimescaleDuration(mdhd, 12, 16, 20, 24)
        if (timescale <= 0L) throw IOException("mdhd timescale 异常")

        // ---- elst：读取全部有效 edit。elst 挂在 trak/edts 下（不是 mdia）；
        // segment_duration 用 movie timescale，media_time 用本轨 timescale。
        val edits = parseEdits(trak.child("edts")?.child("elst"))
        // 音轨 priming = elst 第一段 media_time（AAC encoder delay，通常 1024 samples）。
        // 合并时从样本层裁掉它（见 appendScaledStts 调用处），使时间轴连续、单段 elst 即可。
        val primingTicks = edits.firstOrNull()?.mediaTime?.coerceAtLeast(0L) ?: 0L

        val stbl = mdia.requirePath("minf", "stbl")
        val stsdNode = stbl.requireChild("stsd")
        val stsd = stsdNode.payload ?: throw IOException("stsd 结构异常")
        val config = canonicalTrackConfig(handler, stsd)

        // ---- stts
        val sttsNode = stbl.requireChild("stts")
        val sp = sttsNode.payload ?: throw IOException("stts 结构异常")
        val sttsCount = sp.u32be(4)
        if (sttsCount < 0 || sttsCount > 10_000_000L || sp.size < 8 + sttsCount * 8) throw IOException("stts 表损坏")
        val sttsCounts = LongArray(sttsCount.toInt())
        val sttsDeltas = LongArray(sttsCount.toInt())
        var p = 8
        for (i in sttsCounts.indices) {
            sttsCounts[i] = sp.u32be(p)
            sttsDeltas[i] = sp.u32be(p + 4)
            p += 8
        }

        // ---- ctts（可选）
        var cttsVersion = 0
        var cttsCounts: LongArray? = null
        var cttsOffsets: LongArray? = null
        stbl.child("ctts")?.let { node ->
            val cp = node.payload ?: throw IOException("ctts 结构异常")
            cttsVersion = cp[0].toInt() and 0xFF
            val n = cp.u32be(4)
            if (n < 0 || n > 10_000_000L || cp.size < 8 + n * 8) throw IOException("ctts 表损坏")
            val counts = LongArray(n.toInt())
            val offsets = LongArray(n.toInt())
            var q = 8
            for (i in counts.indices) {
                counts[i] = cp.u32be(q)
                offsets[i] = cp.u32be(q + 4)
                q += 8
            }
            cttsCounts = counts
            cttsOffsets = offsets
        }

        // ---- sample sizes（stsz / stz2）
        var sampleCount: Int
        val sampleSizes: IntArray
        val stsz = stbl.child("stsz")
        val stz2 = stbl.child("stz2")
        when {
            stsz != null -> {
                val z = stsz.payload ?: throw IOException("stsz 结构异常")
                val constantSize = z.u32be(4)
                val count = z.u32be(8)
                if (count < 0 || count > 50_000_000L) throw IOException("stsz 样本数异常")
                sampleCount = count.toInt()
                sampleSizes = if (constantSize != 0L) {
                    IntArray(sampleCount) { constantSize.toInt() }
                } else {
                    if (z.size < 12 + sampleCount * 4L) throw IOException("stsz 表不完整")
                    IntArray(sampleCount) { i -> z.u32be(12 + i * 4).toInt() }
                }
            }
            stz2 != null -> {
                val z = stz2.payload ?: throw IOException("stz2 结构异常")
                if (z.size < 12) throw IOException("stz2 过短")
                val fieldSize = z[7].toInt() and 0xFF
                val count = z.u32be(8)
                if (count < 0 || count > 50_000_000L) throw IOException("stz2 样本数异常")
                sampleCount = count.toInt()
                sampleSizes = IntArray(sampleCount)
                var bitPos = 12 * 8
                for (i in 0 until sampleCount) {
                    sampleSizes[i] = when (fieldSize) {
                        4 -> {
                            val b = z[bitPos / 8].toInt() and 0xFF
                            val v = if (bitPos % 8 == 0) (b ushr 4) else (b and 0x0F)
                            bitPos += 4
                            v
                        }
                        8 -> {
                            val v = z[bitPos / 8].toInt() and 0xFF
                            bitPos += 8
                            v
                        }
                        16 -> {
                            val o = bitPos / 8
                            if (o + 1 >= z.size) throw IOException("stz2 表不完整")
                            val v = (z[o].toInt() and 0xFF shl 8) or (z[o + 1].toInt() and 0xFF)
                            bitPos += 16
                            v
                        }
                        else -> throw IOException("stz2 字段宽度异常：$fieldSize")
                    }
                }
            }
            else -> throw IOException("MP4 缺少 stsz/stz2")
        }

        // ---- chunk 偏移（stco / co64）
        val chunkOffsets: LongArray = stbl.child("stco")?.let { node ->
            val q = node.payload ?: throw IOException("stco 结构异常")
            val n = q.u32be(4)
            if (n < 0 || n > 10_000_000L || q.size < 8 + n * 4) throw IOException("stco 表损坏")
            LongArray(n.toInt()) { i -> q.u32be(8 + i * 4) }
        } ?: stbl.child("co64")?.let { node ->
            val q = node.payload ?: throw IOException("co64 结构异常")
            val n = q.u32be(4)
            if (n < 0 || n > 10_000_000L || q.size < 8 + n * 8) throw IOException("co64 表损坏")
            LongArray(n.toInt()) { i -> q.u64be(8 + i * 8) }
        } ?: throw IOException("MP4 缺少 stco/co64")

        // ---- stsc
        val stscNode = stbl.requireChild("stsc")
        val sc = stscNode.payload ?: throw IOException("stsc 结构异常")
        val scCount = sc.u32be(4)
        if (scCount < 0 || scCount > 10_000_000L || sc.size < 8 + scCount * 12) throw IOException("stsc 表损坏")
        val stscFirst = IntArray(scCount.toInt())
        val stscSpc = IntArray(scCount.toInt())
        val stscDesc = IntArray(scCount.toInt())
        var r = 8
        for (i in stscFirst.indices) {
            stscFirst[i] = sc.u32be(r).toInt()
            stscSpc[i] = sc.u32be(r + 4).toInt()
            stscDesc[i] = sc.u32be(r + 8).toInt()
            r += 12
        }

        // ---- stss（可选：没有则视为全帧同步）
        val stssNode = stbl.child("stss")
        val syncSamples: IntArray? = stssNode?.let { node ->
            val q = node.payload ?: throw IOException("stss 结构异常")
            val n = q.u32be(4)
            if (n < 0 || n > 50_000_000L || q.size < 8 + n * 4) throw IOException("stss 表损坏")
            IntArray(n.toInt()) { i -> q.u32be(8 + i * 4).toInt() }
        }

        // ---- 校验表间一致性并计算每 chunk 样本数
        val sttsTotal = sttsCounts.sum()
        if (sttsTotal != sampleCount.toLong()) {
            throw IOException("MP4 样本表不一致（stts=$sttsTotal stsz=$sampleCount）")
        }
        if (chunkOffsets.isEmpty() && sampleCount > 0) throw IOException("MP4 缺少数据块")
        val chunkSampleCounts = IntArray(chunkOffsets.size)
        for (i in stscFirst.indices) {
            val first = stscFirst[i] - 1
            val next = if (i + 1 < stscFirst.size) stscFirst[i + 1] - 1 else chunkOffsets.size
            if (first < 0 || first > chunkOffsets.size || next < first) throw IOException("stsc 块范围异常")
            for (c in first until minOf(next, chunkOffsets.size)) chunkSampleCounts[c] = stscSpc[i]
        }
        if (chunkSampleCounts.sum() != sampleCount) {
            throw IOException("MP4 样本表不一致（stsc/chunk=${chunkSampleCounts.sum()} stsz=$sampleCount）")
        }
        // 同步样本索引范围校验（1 基）。
        syncSamples?.forEach { if (it < 1 || it > sampleCount) throw IOException("stss 索引越界") }

        return TrackTables(
            handler = handler,
            timescale = timescale,
            config = config,
            width = width,
            height = height,
            sampleCount = sampleCount,
            sampleSizes = sampleSizes,
            chunkOffsets = chunkOffsets,
            chunkSampleCounts = chunkSampleCounts,
            sttsCounts = sttsCounts,
            sttsDeltas = sttsDeltas,
            cttsVersion = cttsVersion,
            cttsCounts = cttsCounts,
            cttsOffsets = cttsOffsets,
            stscFirst = stscFirst,
            stscSpc = stscSpc,
            stscDesc = stscDesc,
            syncSamples = syncSamples,
            edits = edits,
            primingTicks = if (handler == "soun") primingTicks else 0L,
        )
    }

    /**
     * 把 elst media_time 的原始位模式还原为有符号值。
     * version 0 的 media_time 是 32 位有符号整数，raw 来自 u32be（无符号 Long，范围
     * 0..0xFFFFFFFF），必须按低 32 位还原符号；否则 -1（空编辑 0xFFFFFFFF）会被读成
     * 4294967295 并被误判为有效段，污染合并后的时间轴。
     * version 1 的 raw 来自 u64be，位模式本身已带符号，直接返回。
     */
    internal fun editMediaTime(raw: Long, version: Int): Long =
        if (version == 1) raw else raw.toInt().toLong()

    /**
     * 读 elst 全部有效 edit 段。空编辑（media_time<0）跳过。
     * 合并产物作为源时本身已有多段，必须全部保留，否则续合并会丢内容。
     */
    private fun parseEdits(elst: MNode?): List<EditEntry> {
        val p = elst?.payload ?: return emptyList()
        if (p.size < 8) return emptyList()
        val version = p[0].toInt() and 0xFF
        val count = p.u32be(4)
        if (count <= 0L || count > 100_000L) return emptyList()
        val out = ArrayList<EditEntry>(minOf(count, 1024L).toInt())
        var pos = 8
        for (i in 0 until count) {
            if (version == 1) {
                if (pos + 20 > p.size) break
                val segDur = p.u64be(pos)
                val mediaTime = editMediaTime(p.u64be(pos + 8), version)
                val rate = p.u32be(pos + 16)
                pos += 20
                if (mediaTime >= 0 && segDur > 0) out += EditEntry(segDur, mediaTime, rate)
            } else {
                if (pos + 12 > p.size) break
                val segDur = p.u32be(pos)
                val mediaTime = editMediaTime(p.u32be(pos + 4), version)
                val rate = p.u32be(pos + 8)
                pos += 12
                if (mediaTime >= 0 && segDur > 0) out += EditEntry(segDur, mediaTime, rate)
            }
        }
        return out
    }

    // ------------------------------------------------------------ box 树

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "edts")

    /** 轻量 box 树：容器保留子节点（可改），叶子保留原始 payload（可原地改字节）。 */
    private class MNode(val type: String, val payload: ByteArray?, val children: MutableList<MNode>?) {
        fun toBytes(): ByteArray {
            val body: ByteArray = payload ?: run {
                val out = ByteArrayOutputStream()
                children!!.forEach { out.write(it.toBytes()) }
                out.toByteArray()
            }
            val total = 8L + body.size
            val out = ByteArrayOutputStream((total).toInt())
            if (total > 0xFFFF_FFFFL) {
                out.writeU32(1L)
                out.writeType(type)
                out.writeU64(total + 8L)
            } else {
                out.writeU32(total)
                out.writeType(type)
            }
            out.write(body)
            return out.toByteArray()
        }

        fun child(type: String): MNode? = children?.firstOrNull { it.type == type }
        fun requireChild(type: String): MNode = child(type) ?: throw IOException("MP4 ${this.type} 缺少 $type")

        fun requirePath(vararg path: String): MNode {
            var node: MNode = this
            for (t in path) node = node.requireChild(t)
            return node
        }

        fun requireChildren(type: String): List<MNode> {
            val list = children?.filter { it.type == type }.orEmpty()
            if (list.isEmpty()) throw IOException("MP4 ${this.type} 缺少 $type")
            return list
        }

        /** 写 full box 的 duration 字段，保持原 version 宽度。 */
        fun writeDuration(offsetV0: Int, offsetV1: Int, value: Long) {
            val p = payload ?: throw IOException("${this.type} 不是叶子盒子")
            val version = p[0].toInt() and 0xFF
            if (version == 1) {
                if (offsetV1 + 8 > p.size) throw IOException("${this.type} 过短")
                p.putU64(offsetV1, value)
            } else {
                if (offsetV0 + 4 > p.size) throw IOException("${this.type} 过短")
                p.putU32(offsetV0, value.coerceAtMost(0xFFFF_FFFFL))
            }
        }
    }

    private fun parseBoxes(bytes: ByteArray, from: Int, to: Int): List<MNode> {
        val nodes = ArrayList<MNode>()
        var p = from
        while (p + 8 <= to) {
            var size = bytes.u32be(p)
            val type = String(bytes, p + 4, 4, Charsets.US_ASCII)
            var headerLen = 8
            if (size == 1L) {
                if (p + 16 > to) throw IOException("MP4 box 头不完整")
                size = bytes.u64be(p + 8)
                headerLen = 16
            } else if (size == 0L) {
                size = (to - p).toLong()
            }
            if (size < headerLen || p + size > to) throw IOException("MP4 box 结构异常：$type")
            val bodyStart = p + headerLen
            val bodyEnd = (p + size).toInt()
            if (type in CONTAINERS) {
                nodes += MNode(type, null, parseBoxes(bytes, bodyStart, bodyEnd).toMutableList())
            } else {
                nodes += MNode(type, bytes.copyOfRange(bodyStart, bodyEnd), null)
            }
            p = bodyEnd
        }
        return nodes
    }

    private fun boxBytes(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        out.putU32(0, (8 + payload.size).toLong())
        out.putType(4, type)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    // ------------------------------------------------------------ 基础容器与字节工具

    private class IntList(initialCapacity: Int = 256) {
        private var data = IntArray(initialCapacity)
        var size = 0
            private set

        fun add(v: Int) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        operator fun get(i: Int): Int = data[i]
    }

    private class LongList(initialCapacity: Int = 256) {
        private var data = LongArray(initialCapacity)
        var size = 0
            private set

        fun add(v: Long) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        operator fun get(i: Int): Long = data[i]
    }

    private fun ByteArray.u32be(o: Int): Long =
        ((this[o].toLong() and 0xFF) shl 24) or
            ((this[o + 1].toLong() and 0xFF) shl 16) or
            ((this[o + 2].toLong() and 0xFF) shl 8) or
            (this[o + 3].toLong() and 0xFF)

    private fun ByteArray.u64be(o: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (this[o + i].toLong() and 0xFF)
        return v
    }

    private fun ByteArray.putU32(o: Int, v: Long) {
        this[o] = (v ushr 24 and 0xFF).toByte()
        this[o + 1] = (v ushr 16 and 0xFF).toByte()
        this[o + 2] = (v ushr 8 and 0xFF).toByte()
        this[o + 3] = (v and 0xFF).toByte()
    }

    private fun ByteArray.putU64(o: Int, v: Long) {
        for (i in 0 until 8) this[o + i] = (v ushr (56 - i * 8) and 0xFF).toByte()
    }

    private fun ByteArray.putType(o: Int, type: String) {
        for (i in 0 until 4) this[o + i] = type[i].code.toByte()
    }

    private fun ByteArrayOutputStream.writeU32(v: Long) {
        write((v ushr 24 and 0xFF).toInt())
        write((v ushr 16 and 0xFF).toInt())
        write((v ushr 8 and 0xFF).toInt())
        write((v and 0xFF).toInt())
    }

    private fun ByteArrayOutputStream.writeU64(v: Long) {
        for (i in 0 until 8) write((v ushr (56 - i * 8) and 0xFF).toInt())
    }

    private fun ByteArrayOutputStream.writeType(type: String) {
        for (i in 0 until 4) write(type[i].code)
    }

    private const val BUFFER_SIZE = 1 shl 20
    private const val COPY_BUFFER_SIZE = 1 shl 20
    private const val MAX_MOOV_BYTES = 64L * 1024 * 1024
}
