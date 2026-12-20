// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** 用 ffmpeg 生成真实 MP4 验证合并器；环境无 ffmpeg 时跳过。 */
class Mp4MergeTest {

    private val ffmpeg: String? = listOf("/usr/local/bin/ffmpeg", "/usr/bin/ffmpeg")
        .firstOrNull { File(it).canExecute() }

    private fun requireFfmpeg() {
        assumeTrue("环境缺少 ffmpeg，跳过合并器真文件测试", ffmpeg != null)
    }

    private fun run(vararg args: String): Pair<Int, String> {
        val process = ProcessBuilder(listOf(ffmpeg!!) + args)
            .redirectErrorStream(true)
            .start()
        val text = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        return code to text
    }

    private fun makeEpisode(
        dir: File,
        name: String,
        seconds: Double,
        width: Int = 320,
        height: Int = 240,
        videoEncoder: String = "libopenh264",
        extraVideoArgs: List<String> = emptyList(),
        videoTimescale: Int? = null,
        freq: Int = 440,
    ): File {
        val file = File(dir, name)
        val args = mutableListOf(
            "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", "testsrc=size=${width}x${height}:rate=25:duration=$seconds",
            "-f", "lavfi", "-i", "sine=frequency=$freq:duration=$seconds",
            "-c:v", videoEncoder,
        )
        args += extraVideoArgs
        if (videoTimescale != null) args += listOf("-video_track_timescale", videoTimescale.toString())
        args += listOf("-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k", file.absolutePath)
        val (code, out) = run(*args.toTypedArray())
        assertTrue("ffmpeg 生成测试片失败：$out", code == 0)
        return file
    }

    private fun probeDuration(file: File): Double {
        val process = ProcessBuilder(
            ffmpeg!!.replace("ffmpeg", "ffprobe"), "-v", "error",
            "-show_entries", "format=duration", "-of", "default=nk=1:nw=1", file.absolutePath,
        ).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        return text.toDouble()
    }

    private fun probeStreamCount(file: File): Int {
        val process = ProcessBuilder(
            ffmpeg!!.replace("ffmpeg", "ffprobe"), "-v", "error",
            "-show_entries", "format=nb_streams", "-of", "default=nk=1:nw=1", file.absolutePath,
        ).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        return text.toInt()
    }

    private fun decodeClean(file: File) {
        val (code, out) = run("-hide_banner", "-v", "error", "-i", file.absolutePath, "-f", "null", "-")
        assertTrue("合并文件解码报错：$out", code == 0 && out.isBlank())
    }

    @Test
    fun mergesSameParameterEpisodesIntoPlayableFile() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge").toFile()
        try {
            val eps = listOf(
                makeEpisode(dir, "ep1.mp4", 1.0, freq = 440),
                makeEpisode(dir, "ep2.mp4", 1.0, freq = 520),
                makeEpisode(dir, "ep3.mp4", 1.0, freq = 660),
            )
            val infos = eps.mapIndexed { i, f -> Mp4Merge.probe("第${i + 1}集") { FileMergeSource(f) } }
            assertEquals(infos[0].signatureKey(), infos[1].signatureKey())
            assertEquals(240, minOf(infos[0].width, infos[0].height))
            assertEquals("240p", infos[0].qualityLabel)
            assertTrue(infos[0].tracks.any { it.handler == "vide" })
            assertTrue(infos[0].tracks.any { it.handler == "soun" })

            val outFile = File(dir, "merged.mp4")
            val progress = mutableListOf<Float>()
            val summary = outFile.outputStream().use { os ->
                Mp4Merge.merge(
                    eps.mapIndexed { i, f -> MergeInput(infos[i]) { FileMergeSource(f) } },
                    os,
                    onProgress = { progress += it },
                )
            }
            assertTrue(summary.fileBytes > 0)
            assertEquals(3, summary.episodeCount)
            assertTrue("合并总时长异常：${summary.durationUs}", summary.durationUs in 2_700_000..3_300_000)
            assertTrue("未收到进度回调", progress.isNotEmpty())
            assertEquals(1f, progress.last())
            assertEquals(2, probeStreamCount(outFile))
            val dur = probeDuration(outFile)
            assertTrue("合并文件时长异常：$dur", dur in 2.7..3.4)
            decodeClean(outFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mergedProductCanBeContinuationSource() {
        // 续合并：先合并前两集，再把合并产物与第三集作为输入继续合并，验证产物自身可被本合并器解析。
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-continue").toFile()
        try {
            val eps = listOf(
                makeEpisode(dir, "ep1.mp4", 1.0, freq = 440),
                makeEpisode(dir, "ep2.mp4", 1.0, freq = 520),
                makeEpisode(dir, "ep3.mp4", 1.0, freq = 660),
            )
            val infos = eps.mapIndexed { i, f -> Mp4Merge.probe("第${i + 1}集") { FileMergeSource(f) } }
            val mid = File(dir, "mid-1-2.mp4")
            mid.outputStream().use { os ->
                Mp4Merge.merge(
                    listOf(
                        MergeInput(infos[0]) { FileMergeSource(eps[0]) },
                        MergeInput(infos[1]) { FileMergeSource(eps[1]) },
                    ), os,
                )
            }
            val midInfo = Mp4Merge.probe("前两集") { FileMergeSource(mid) }
            assertEquals(infos[2].signatureKey(), midInfo.signatureKey())
            val full = File(dir, "full-1-3.mp4")
            full.outputStream().use { os ->
                Mp4Merge.merge(
                    listOf(
                        MergeInput(midInfo) { FileMergeSource(mid) },
                        MergeInput(infos[2]) { FileMergeSource(eps[2]) },
                    ), os,
                )
            }
            val dur = probeDuration(full)
            assertTrue("续合并时长异常：$dur", dur in 2.7..3.4)
            assertEquals(2, probeStreamCount(full))
            decodeClean(full)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun differingResolutionProducesDifferentSignature() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-sig").toFile()
        try {
            val a = makeEpisode(dir, "a.mp4", 1.0)
            val b = makeEpisode(dir, "b.mp4", 1.0, width = 640, height = 480)
            val ia = Mp4Merge.probe("a") { FileMergeSource(a) }
            val ib = Mp4Merge.probe("b") { FileMergeSource(b) }
            assertNotEquals(ia.signatureKey(), ib.signatureKey())
            assertEquals("480p", ib.qualityLabel)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mergesMpeg4WithBPictureOffsetsAndDecodesCleanly() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-bframes").toFile()
        try {
            val eps = listOf(
                makeEpisode(dir, "ep1.mp4", 1.0, videoEncoder = "mpeg4", extraVideoArgs = listOf("-bf", "2"), freq = 440),
                makeEpisode(dir, "ep2.mp4", 1.0, videoEncoder = "mpeg4", extraVideoArgs = listOf("-bf", "2"), freq = 660),
            )
            val infos = eps.mapIndexed { i, f -> Mp4Merge.probe("第${i + 1}集") { FileMergeSource(f) } }
            assertEquals(infos[0].signatureKey(), infos[1].signatureKey())
            val outFile = File(dir, "merged-b.mp4")
            outFile.outputStream().use { os ->
                Mp4Merge.merge(eps.mapIndexed { i, f -> MergeInput(infos[i]) { FileMergeSource(f) } }, os)
            }
            val dur = probeDuration(outFile)
            assertTrue("带 B 帧合并时长异常：$dur", dur in 1.7..2.4)
            decodeClean(outFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsIncompatibleTracksWhenMergedDirectly() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-reject").toFile()
        try {
            val a = makeEpisode(dir, "a.mp4", 1.0)
            val b = makeEpisode(dir, "b.mp4", 1.0, width = 640, height = 480)
            val ia = Mp4Merge.probe("a") { FileMergeSource(a) }
            val ib = Mp4Merge.probe("b") { FileMergeSource(b) }
            var failed = false
            try {
                ByteArrayOutputStream().use { os ->
                    Mp4Merge.merge(listOf(MergeInput(ia) { FileMergeSource(a) }, MergeInput(ib) { FileMergeSource(b) }), os)
                }
            } catch (e: java.io.IOException) {
                failed = true
            }
            assertTrue("参数不同的集应拒绝合并", failed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun episodesWithDifferentMdhdTimescaleStillMerge() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-timescale").toFile()
        try {
            // 同编码参数，仅容器 mdhd timescale 不同（首集默认 16000，第二集 1000）：
            // 应判为同组并合并，时间轴按首集时间基换算后总时长仍然正确。
            val a = makeEpisode(dir, "a.mp4", 1.0, freq = 440)
            val b = makeEpisode(dir, "b.mp4", 1.0, videoTimescale = 1000, freq = 520)
            val ia = Mp4Merge.probe("第1集") { FileMergeSource(a) }
            val ib = Mp4Merge.probe("第2集") { FileMergeSource(b) }
            assertTrue("仅 timescale 不同不应拆组：${ia.tracks.map { it.timescale }} vs ${ib.tracks.map { it.timescale }}",
                ia.tracks.zip(ib.tracks).all { (x, y) -> x.timescale != y.timescale || x == y } && ia.signatureKey() == ib.signatureKey())
            val outFile = File(dir, "merged.mp4")
            outFile.outputStream().use { os ->
                Mp4Merge.merge(
                    listOf(MergeInput(ia) { FileMergeSource(a) }, MergeInput(ib) { FileMergeSource(b) }),
                    os,
                )
            }
            val dur = probeDuration(outFile)
            assertTrue("合并总时长异常：$dur", dur in 1.8..2.3)
            decodeClean(outFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun hvcCOnlyVuiDiffCollapsesToSameGroup() {
        // 真实样片（360 画质）ep1/ep2/ep4 的 hvcC 固定头完全一致（level=186），
        // 差异只在 SPS 的 VUI（帧率/码率/时序）与 PPS 长度。规范化后应判为同组。
        val fixed186 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,186.toByte(),240.toByte(),0,252.toByte(),253.toByte(),248.toByte(),248.toByte(),0,0,23,4)
        // 模拟 VUI 差异：固定头之后追加不同的 NAL 内容
        val ep1 = fixed186 + byteArrayOf(0,29,66,1,3,1, 0x08,0x39,0xa8.toByte(),0x08,0x10)
        val ep2 = fixed186 + byteArrayOf(0,29,66,1,3,1, 0x08,0x39,0xa8.toByte(),0x08,0x08)
        val ep4 = fixed186 + byteArrayOf(0,26,66,1,3,1, 0x08,0x39,0xa0.toByte(),0x02)
        val c1 = Mp4Merge.canonicalVideoConfig("hvcC", ep1)
        val c2 = Mp4Merge.canonicalVideoConfig("hvcC", ep2)
        val c4 = Mp4Merge.canonicalVideoConfig("hvcC", ep4)
        assertTrue("仅 VUI 不同应归一到同组", c1.contentEquals(c2) && c1.contentEquals(c4))
        assertEquals("hvcC 固定头应为 23 字节", 23, c1.size)
    }

    @Test
    fun hvcCFrameRateAndArrayCountDiffCollapsesToSameGroup() {
        // 减少合并产物分组：avgFrameRate(byte19-20)、时间层标志(byte21 高6位)、numOfArrays(byte22)
        // 都是逐集变化的元数据，不能因此把同画质拆成多组；但 lengthSizeMinusOne(byte21 低2位)
        // 和真正的规格字节(byte0-11/13-18)必须保留，否则会误合并真正不兼容的编码。
        val base = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,186.toByte(),240.toByte(),0,252.toByte(),253.toByte(),248.toByte(),248.toByte(),0,0,23,4)
        val epA = base.clone().also { it[19]=0; it[20]=0; it[21]=23; it[22]=4 }
        val epB = base.clone().also { it[19]=30; it[20]=1; it[21]=175.toByte(); it[22]=3 } // 帧率/时间层/数组数不同，lengthSize 同为3
        val ka = Mp4Merge.canonicalVideoConfig("hvcC", epA)
        val kb = Mp4Merge.canonicalVideoConfig("hvcC", epB)
        assertTrue("帧率/数组数差异应归一为同组", ka.contentEquals(kb))
        // lengthSizeMinusOne 不同（低2位 3 vs 2）：必须判为不同组
        val epC = base.clone().also { it[21]=22 }
        assertFalse("lengthSize 不同不能归一", ka.contentEquals(Mp4Merge.canonicalVideoConfig("hvcC", epC)))
        // 真正的编码规格不同（byte2=profile 兼容标志）：必须判为不同组
        val epD = base.clone().also { it[2]=97 }
        assertFalse("编码规格不同不能归一", ka.contentEquals(Mp4Merge.canonicalVideoConfig("hvcC", epD)))
    }

    @Test
    fun hvcCDifferentLevelMerges() {
        // level=186 与 level=90 仅是能力上限标签不同，真实解码参数一致，规范化后应同组。
        val fixed186 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,186.toByte(),240.toByte(),0,252.toByte(),253.toByte(),248.toByte(),248.toByte(),0,0,23,4)
        val fixed90  = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,90,240.toByte(),0,252.toByte(),253.toByte(),248.toByte(),248.toByte(),0,0,23,4)
        val tail = byteArrayOf(0,29,66,1,3,1,0,0,0,0,0,0)
        val c186 = Mp4Merge.canonicalVideoConfig("hvcC", fixed186 + tail)
        val c90  = Mp4Merge.canonicalVideoConfig("hvcC", fixed90 + tail)
        assertTrue("不同 level 应归一为同组", c186.contentEquals(c90))
    }

    @Test
    fun realSampleHvcCCollapsesToOneGroup() {
        // 真实样片 360 画质 5 组代表集的完整 hvcC：
        // ep1/ep2/ep4 同为 level186，ep6/ep9 同为 level90。
        // 规范化后应恰好 2 组（此前完整比较会拆成 5 组）。
        val hvc1 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,11,72,2,-127,101,-120,36,65,114,72,-111,4,-51,8,68,68,68,68,97,31,-60,-31,-53,-5,-1,95,-51,-97,-105,-2,-65,-103,67,-28,-65,-65,-11,-4,-39,-7,127,-21,-8,-50,16,8,57,-88,8,16,8,32,0,0,3,0,32,0,0,3,3,1,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128)
        val hvc2 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,11,72,2,-127,101,-120,36,65,114,72,-111,4,-51,8,68,68,68,68,97,31,-60,-31,-53,-5,-1,95,-51,-97,-105,-2,-65,-103,67,-28,-65,-65,-11,-4,-39,-7,127,-21,-8,-50,16,8,57,-88,8,8,8,32,0,0,3,0,32,0,0,3,3,1,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128)
        val hvc4 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,81,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,11,72,2,-127,101,-120,36,65,114,72,-111,4,-51,8,68,68,68,68,97,31,-60,-31,-53,-5,-1,95,-51,-97,-105,-2,-65,-103,67,-28,-65,-65,-11,-4,-39,-7,127,-21,-8,-50,16,8,57,-96,32,0,0,3,0,32,0,0,3,3,1,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128)
        val hvc6 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,90,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,28,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,90,0,0,-99,-50,72,18,-95,0,1,0,63,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,90,0,0,-96,11,72,2,-127,101,-99,-50,76,-110,81,11,36,68,-110,98,102,95,103,-41,-101,57,127,94,51,-120,16,-26,-96,32,32,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,8,-112,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,48,46,55,45,111,116,32,-128)
        val hvc9 = byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,90,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,28,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,90,0,0,-99,-50,72,18,-95,0,1,0,63,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,90,0,0,-96,11,72,2,-127,101,-99,-50,76,-110,81,11,36,68,-110,98,102,95,103,-41,-101,57,127,94,51,-120,16,-26,-96,32,64,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,8,-112,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,48,46,55,45,111,116,32,-128)
        val keys = listOf(hvc1,hvc2,hvc4,hvc6,hvc9).map {
            Mp4Merge.canonicalVideoConfig("hvcC", it).contentToString()
        }
        assertEquals("5 组应归一为 1 组（level 已屏蔽）", 1, keys.toSet().size)
        assertTrue("ep1/ep2/ep4 应同组", keys[0]==keys[1] && keys[1]==keys[2])
        assertTrue("ep6/ep9 应同组", keys[3]==keys[4])
        assertTrue("level186 与 level90 也应同组", keys[0]==keys[3])
    }

    @Test
    fun realSample1080pHvcCCollapsesToOneGroup() {
        // 真实样片 1080 画质：此前完整 hvcC 比较会拆成 3 组，
        // 但固定头全部相同（level=186），规范化后应归为 1 组。
        val samples = listOf(
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-96,32,64,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-96,32,32,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,81,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-128,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-96,32,32,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-96,32,64,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
            byteArrayOf(1,1,96,0,0,0,0,0,0,0,0,0,-70,-16,0,-4,-3,-8,-8,0,0,23,4,-96,0,1,0,29,64,1,12,2,-1,-1,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-120,36,65,96,72,-95,0,1,0,84,66,1,3,1,96,0,0,3,0,0,3,0,0,3,0,0,3,0,-70,0,0,-96,2,28,-128,30,5,-106,32,-111,5,-55,34,68,19,52,33,17,17,17,17,-124,127,19,-121,47,-17,-3,127,54,126,95,-6,-2,101,15,-110,-2,-1,-41,-13,103,-27,-1,-81,-29,56,64,32,-26,-96,32,64,32,-128,0,0,3,0,-128,0,0,12,4,-94,0,1,0,7,68,1,-63,37,60,14,-55,39,0,1,0,41,78,1,5,36,44,-94,-34,9,-75,23,71,-37,-69,85,-92,-2,127,-62,-4,78,66,121,116,101,86,67,49,45,118,49,46,57,46,52,46,52,45,111,116,32,-128),
        )
        val keys = samples.map { Mp4Merge.canonicalVideoConfig("hvcC", it).contentToString() }
        assertEquals("1080p 6 集应归一为 1 组", 1, keys.toSet().size)
    }

    @Test
    fun tinyDisplaySizeDifferenceCollapsesToSameResolutionKey() {
        // 同一部剧同一画质下的几像素显示尺寸浮动（1920 vs 1924，典型如第 70/73 集）：
        // 1924 不可能是 HEVC 编码宽度（须为 8 倍数），只是 stsd/tkhd 显示尺寸元数据差异，
        // 归一化后必须归到同一个 key，避免整剧被拆成多组。
        val k1920 = Mp4Merge.canonicalResolutionKey(1920, 1080)
        val k1924 = Mp4Merge.canonicalResolutionKey(1924, 1080)
        assertEquals("1920x1080 与 1924x1080 应同组", k1920, k1924)

        // 竖屏同理：1080x1920 与 1080x1924
        assertEquals(
            "竖屏几像素浮动应同组",
            Mp4Merge.canonicalResolutionKey(1080, 1920),
            Mp4Merge.canonicalResolutionKey(1080, 1924),
        )

        // 短边自身浮动（1080 vs 1084）也应同组
        assertEquals(
            "短边几像素浮动应同组",
            Mp4Merge.canonicalResolutionKey(1920, 1080),
            Mp4Merge.canonicalResolutionKey(1924, 1084),
        )
    }

    @Test
    fun resolutionKeyKeepsRealQualityAspectAndOrientationApart() {
        // 归一化只抹平几像素浮动，真正不同的画面仍须分开。
        assertNotEquals(
            "720p 与 1080p 必须分开",
            Mp4Merge.canonicalResolutionKey(1280, 720),
            Mp4Merge.canonicalResolutionKey(1920, 1080),
        )
        assertNotEquals(
            "横竖屏必须分开",
            Mp4Merge.canonicalResolutionKey(1080, 1920),
            Mp4Merge.canonicalResolutionKey(1920, 1080),
        )
        assertNotEquals(
            "不同宽高比必须分开",
            Mp4Merge.canonicalResolutionKey(1920, 1080), // 16:9
            Mp4Merge.canonicalResolutionKey(2560, 1080), // 21:9
        )
    }

    /**
     * 用 ffprobe 读取音轨所有包的 dts（解码时间戳），返回是否单调递增、包数、回退次数。
     *
     * 这是「越到后面越音画不同步」的回归检测：旧的多段 elst 方案会让播放器在集边界
     * 把音频时间戳回退（实测 dts 从 44032 跳回 0、音轨包从 135 变 221），正确方案下
     * audio dts 必须全程单调、包数 = 每集样本数之和。
     */
    private data class AudioTs(val count: Int, val regressions: Int, val first: Long, val last: Long)

    private fun probeAudioTimestamps(file: File): AudioTs {
        val ffprobe = ffmpeg!!.replace("ffmpeg", "ffprobe")
        val process = ProcessBuilder(
            ffprobe, "-v", "error", "-select_streams", "a",
            "-show_packets", "-show_entries", "packet=dts", "-of", "csv=p=0", file.absolutePath,
        ).redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().readLines().mapNotNull { it.trim().toLongOrNull() }
        process.waitFor()
        if (lines.isEmpty()) return AudioTs(0, -1, 0L, 0L)
        var reg = 0
        for (i in 1 until lines.size) if (lines[i] < lines[i - 1]) reg++
        return AudioTs(lines.size, reg, lines.first(), lines.last())
    }

    @Test
    fun mergedAudioTimelineIsMonotonicForAvSync() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-avsync").toFile()
        try {
            // 每集带 AAC priming（首样本 1024）+ B 帧重排，单集 elst 各有一段跳过开头延迟。
            // 合并后音轨时间戳必须单调递增（无集边界回退），否则越到后面越音画不同步。
            val eps = listOf(
                makeEpisode(dir, "e1.mp4", 1.0, videoEncoder = "mpeg4", extraVideoArgs = listOf("-bf", "2"), freq = 440),
                makeEpisode(dir, "e2.mp4", 1.0, videoEncoder = "mpeg4", extraVideoArgs = listOf("-bf", "2"), freq = 660),
                makeEpisode(dir, "e3.mp4", 1.0, videoEncoder = "mpeg4", extraVideoArgs = listOf("-bf", "2"), freq = 880),
            )
            val infos = eps.mapIndexed { i, f -> Mp4Merge.probe("第${i + 1}集") { FileMergeSource(f) } }
            assertEquals(infos[0].signatureKey(), infos[1].signatureKey())
            val outFile = File(dir, "merged.mp4")
            outFile.outputStream().use { os ->
                Mp4Merge.merge(eps.mapIndexed { i, f -> MergeInput(infos[i]) { FileMergeSource(f) } }, os)
            }
            val dur = probeDuration(outFile)
            assertTrue("合并总时长异常：$dur", dur in 2.7..3.3)
            decodeClean(outFile)
            // 关键断言：合并后音轨 dts 全程单调、无回退。多段 elst 方案此处会失败：
            // 集边界 dts 回退（regressions > 0），且包数膨胀（priming 段被重复解码）。
            val ts = probeAudioTimestamps(outFile)
            assertTrue("音轨时间戳应单调递增，实际回退 ${ts.regressions} 次（包数 ${ts.count}）", ts.regressions == 0)
            // 3 集每集约 45 个 AAC 帧，合并后音轨包数应 ≈135，而不是膨胀到 220+。
            assertTrue("音轨包数异常（${ts.count}），疑似 priming 段被重复解码", ts.count in 120..150)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellationRaisesMergeCancelled() {
        requireFfmpeg()
        val dir = Files.createTempDirectory("mp4merge-cancel").toFile()
        try {
            val a = makeEpisode(dir, "a.mp4", 1.0)
            val ia = Mp4Merge.probe("a") { FileMergeSource(a) }
            var cancelled = false
            try {
                ByteArrayOutputStream().use { os ->
                    Mp4Merge.merge(listOf(MergeInput(ia) { FileMergeSource(a) }), os, isCancelled = { true })
                }
            } catch (e: MergeCancelledException) {
                cancelled = true
            }
            assertTrue("应响应取消信号", cancelled)
        } finally {
            dir.deleteRecursively()
        }
    }
}
