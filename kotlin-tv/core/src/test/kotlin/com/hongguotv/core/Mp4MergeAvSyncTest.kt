// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 长剧合并的音画同步回归：音轨与视轨呈现时长必须逐集对齐，不得累积漂移。
 *
 * 真实红果素材每集音轨 stts 总时长比视轨长几十~上百毫秒（AAC 帧取整 + 各集 elst 尾差不同）。
 * 旧实现只裁固定 priming（2048 ticks≈46ms），补不齐差值，14 集实测漂移 0.39s，
 * 3 小时长剧会漂移到数秒 → 音画完全不同步。
 * 修复后每集按视轨实际呈现时长动态裁剪，合并后两轨时长差应恒为 0。
 *
 * 依赖沙箱中的真实缓存素材（buguoe_eps/），无素材时跳过。
 */
class Mp4MergeAvSyncTest {
    private val ffprobe = "/usr/local/bin/ffprobe"
    private val sampleDir = "/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1d9d-f0ee65309000/buguoe_eps"

    /** 分别读音轨/视轨 stream duration（秒）。 */
    private fun streamDurations(file: File): Pair<Double, Double> {
        val p = ProcessBuilder(
            ffprobe, "-v", "error", "-show_streams", "-of", "json", file.absolutePath,
        ).redirectErrorStream(true).start()
        val txt = p.inputStream.bufferedReader().readText()
        p.waitFor()
        var v = -1.0
        var a = -1.0
        // 逐个 stream 对象解析：按 "codec_type" 出现位置切段。
        val typeMatches = Regex("\"codec_type\":\\s*\"(video|audio)\"").findAll(txt).toList()
        for ((i, tm) in typeMatches.withIndex()) {
            val type = tm.groupValues[1]
            val end = typeMatches.getOrNull(i + 1)?.range?.first ?: txt.length
            val segment = txt.substring(tm.range.first, end)
            val dur = Regex("\"duration\":\\s*\"?([0-9.]+)\"?").find(segment)?.groupValues?.get(1)?.toDoubleOrNull()
            if (dur != null) {
                if (type == "video") v = dur
                if (type == "audio") a = dur
            }
        }
        return v to a
    }

    @Test
    fun mergedAudioVideoDurationStaysAlignedAcrossManyEpisodes() {
        val dir = File(sampleDir)
        assumeTrue("无真实素材，跳过", dir.isDirectory && File(ffprobe).canExecute())
        val files = (1..20).map { File(dir, "ep%03d.mp4".format(it)) }.filter { it.exists() }
        assumeTrue("素材不足", files.size >= 10)

        val infos = files.mapIndexed { i, f -> Mp4Merge.probe("ep$i") { FileMergeSource(f) } }
        val key0 = infos[0].signatureKey()
        val group = files.zip(infos).filter { it.second.signatureKey() == key0 }
        assumeTrue("同组素材不足", group.size >= 6)

        for (cnt in listOf(2, 5, group.size)) {
            val out = File.createTempFile("mp4merge-avsync-$cnt-", ".mp4")
            try {
                out.outputStream().use { os ->
                    Mp4Merge.merge(
                        group.take(cnt).map { (f, info) -> MergeInput(info) { FileMergeSource(f) } },
                        os,
                    )
                }
                val (vd, ad) = streamDurations(out)
                val diff = ad - vd
                assertTrue(
                    "${cnt}集音画时长漂移 ${"%.4f".format(diff)}s（应≈0，累积漂移未修复）",
                    vd > 0 && ad > 0 && kotlin.math.abs(diff) < 0.02,
                )
            } finally {
                out.delete()
            }
        }
    }
}
