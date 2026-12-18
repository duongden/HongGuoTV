// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** 脚本未返回 referer 时的兜底值，保持改动前行为。 */
private const val DEFAULT_REFERER = "https://novel.snssdk.com/"

/** One playback stream. No listening socket or local HTTP service.
 *  Reads are served from an in-memory chunk cache keyed by absolute offset. A daemon
 *  read-ahead thread keeps [aheadBytes] of upcoming chunks downloading in the background,
 *  so playback almost never waits on a network round trip. The reader path and the
 *  read-ahead thread may fetch different chunks in parallel; the same chunk is deduplicated. */
class RemoteVideo(
    private val http: OkHttpClient,
    val info: StreamInfo,
    private val chunkBytes: Int = 2*1024*1024,
    private val aheadBytes: Long = 8*1024*1024L,
    /** 离线播放：本地已解密的明文 MP4。非空时所有 range 读取走本地文件，不联网。 */
    private val localFile: File? = null,
): Closeable {
    @Volatile private var closed=false
    private val calls=mutableSetOf<Call>()
    @Volatile private var localRaf: RandomAccessFile? = null
    /** 视频轨道显示宽高，来自 MP4 tkhd（与 ExoPlayer 上报同源）。prepare() 之后才可用，懒解析一次。 */
    private var parsedSize: Pair<Int,Int>? = null
    @get:Synchronized val videoSize: Pair<Int,Int> get() {
        parsedSize?.let { return it }
        if (!::prepared.isInitialized) return 0 to 0
        val size = runCatching { MediaCrypto.videoSize(prepared.header) }.getOrDefault(0 to 0)
        parsedSize = size
        return size
    }
    data class Range(val bytes: ByteArray,val total: Long)
    @Volatile var total: Long=0; private set
    private lateinit var prepared: MediaCrypto.Prepared

    /** Number of CENC samples prepared for the current media resource. */
    val preparedSampleCount: Int get() = if (::prepared.isInitialized) prepared.samples.size else 0
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock=Object()
    private val cache=HashMap<Long,ByteArray>()
    private var fetchingRead=-1L
    private var fetchingAhead=-1L
    // Failed prefetch offsets are skipped by the worker; the foreground reader can retry them.
    private val aheadFailed=mutableSetOf<Long>()
    private val aheadAttempts=HashMap<Long,Int>()
    private var lastRead=0L
    private var aheadThread: Thread?=null
    private var hitChunks=0
    private var missChunks=0
    private var readerChunks=0
    private var aheadChunks=0
    private var fetchedBytes=0L
    /** Playback-side counters. Pure JVM module: the app logs this, core never touches android.util.Log. */
    data class Stats(val readerChunks:Int,val aheadChunks:Int,val cacheHits:Int,val cacheMisses:Int,val fetchedBytes:Long) {
        val aheadShare: Int get() { val all=readerChunks+aheadChunks; return if(all==0) 0 else aheadChunks*100/all }
        override fun toString()="$readerChunks reader / $aheadChunks ahead chunks, hit=$cacheHits miss=$cacheMisses, aheadShare=$aheadShare%, fetched=${fetchedBytes/1048576}MB"
    }
    fun stats(): Stats = synchronized(lock) { Stats(readerChunks,aheadChunks,hitChunks,missChunks,fetchedBytes) }

    private fun range(start: Long,end: Long,maxAttempts: Int = 3): Range {
        if(closed) throw IOException("播放请求已取消")
        require(start>=0 && end>=start && end-start<8*1024*1024)
        val local = localFile
        if (local != null) {
            synchronized(calls) {
                if (closed) throw IOException("播放请求已取消")
                if (localRaf == null) localRaf = RandomAccessFile(local, "r")
            }
            val raf = localRaf ?: throw IOException("本地缓存文件无法打开")
            val full = local.length()
            val last = minOf(end, full - 1)
            if (last < start) throw IOException("本地缓存文件读取范围无效")
            val size = (last - start + 1).toInt()
            val bytes = ByteArray(size)
            synchronized(raf) {
                raf.seek(start)
                raf.readFully(bytes)
            }
            return Range(bytes, full)
        }
        val builder=Request.Builder().url(info.url)
            .header("User-Agent", info.headers["User-Agent"] ?: info.headers["user-agent"] ?: VendorConstants.VIDEO_UA)
            .header("Referer", info.referer?.takeIf { it.isNotBlank() } ?: DEFAULT_REFERER)
            .header("Range","bytes=$start-$end").header("Accept-Encoding","identity")
        // 脚本返回的额外请求头（签名/防抖相关）逐条透传，同名不覆盖上面四个关键头。
        for ((k, v) in info.headers) {
            if (k.equals("User-Agent", true) || k.equals("Referer", true) ||
                k.equals("Range", true) || k.equals("Accept-Encoding", true)) continue
            builder.header(k, v)
        }
        val request=builder.build()
        return NetworkRetry.execute(request, maxAttempts) {
            val call=http.newCall(request)
            synchronized(calls) { if(closed) throw IOException("播放请求已取消"); calls+=call }
            try {
                RequestScope.execute(call) { response ->
                    if(response.code!=206) throw HttpStatusException(
                        response.code,response.header("Retry-After"),
                        "视频服务器不支持分段读取（HTTP ${response.code}）"
                    )
                    val match=Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(response.header("Content-Range").orEmpty()) ?: throw IOException("视频分段响应异常")
                    val (begin,finish,size)=match.destructured
                    val full=size.toLong(); val last=minOf(end,full-1)
                    if(begin.toLong()!=start || finish.toLong()!=last || full<=0) throw IOException("视频分段范围不匹配")
                    if(total!=0L && full!=total) throw IOException("视频资源已变化，请重试")
                    val n=(last-start+1).toInt(); val body=response.body ?: throw IOException("视频分段为空")
                    val bytes=body.source().readByteArray(n.toLong())
                    if(bytes.size!=n) throw java.io.EOFException("视频分段长度不完整：期望 ${n} 字节，实际 ${bytes.size} 字节")
                    Range(bytes,full)
                }
            } finally { synchronized(calls) { calls-=call } }
        }
    }
    private fun fetchChunk(start: Long,maxAttempts: Int = 3): Range {
        val requestedEnd=if(start>Long.MAX_VALUE-chunkBytes.toLong()) Long.MAX_VALUE else start+chunkBytes.toLong()
        val end=if(total>0) minOf(total,requestedEnd)-1 else requestedEnd-1
        return range(start,end,maxAttempts)
    }
    private fun inFlightLocked(start: Long)=fetchingRead==start || fetchingAhead==start
    /** Fetch one chunk into the cache from the reader path; waits out an in-flight duplicate. */
    private fun readChunk(start: Long) {
        synchronized(lock) {
            if(closed) throw IOException("播放请求已取消")
            try { while(!closed && inFlightLocked(start) && !cache.containsKey(start)) lock.wait(500) }
            catch(e: InterruptedException) { throw IOException("播放请求已取消") }
            if(closed) throw IOException("播放请求已取消")
            if(cache.containsKey(start)) return
            fetchingRead=start
        }
        try {
            val chunk=fetchChunk(start)
            synchronized(lock) { if(total==0L) total=chunk.total; if(!closed) cache[start]=chunk.bytes; aheadFailed.remove(start); aheadAttempts.remove(start); fetchingRead=-1L; readerChunks++; fetchedBytes+=chunk.bytes.size; lock.notifyAll() }
        } catch(e: Throwable) {
            synchronized(lock) { fetchingRead=-1L; lock.notifyAll() }
            throw e
        }
    }
    private fun cached(k: Long)=synchronized(lock) { cache.containsKey(k) }
    /** Chunk bytes from cache. A concurrent eviction (backward seek while read-ahead advances) may drop a
     *  chunk between planning and assembly, so re-fetch instead of trusting the map. */
    private fun chunkOrFetch(k: Long): ByteArray {
        synchronized(lock) { cache[k] }?.let { return it }
        readChunk(k)
        return synchronized(lock) { cache[k] } ?: throw IOException("视频缓存块丢失")
    }
    @Synchronized fun prepare(): RemoteVideo {
        if(::prepared.isInitialized) return this
        readChunk(0L)
        if (info.requireOoiUaMp4Validation) {
            val boxes = scanTopLevelBoxes()
            if (boxes.firstOrNull()?.type != "ftyp") throw IOException("MP4 缺少 ftyp 文件头")
            val moovBoxes = boxes.filter { it.type == "moov" }
            if (moovBoxes.size != 1) throw IOException("MP4 moov 索引缺失或重复")
            val moov = moovBoxes.single()
            val moovBytes = readRange(moov.start, moov.end - moov.start)
            val playbackKey = info.key
            prepared = MediaCrypto.prepare(moovBytes, playbackKey, true, moov.start)
                .copy(topLevelPsshOffsets = boxes.filter { it.type == "pssh" }.map { it.start + 4 })
            if (prepared.samples.any { it.start < 0 || it.end > total || it.end <= it.start }) {
                throw IOException("视频样本超出资源大小")
            }
            val mdatRanges = boxes.filter { it.type == "mdat" }.map { it.payloadStart to it.end }
            if (mdatRanges.isEmpty()) throw IOException("MP4 缺少 mdat 数据区间")
            for (sample in prepared.samples) {
                if (mdatRanges.none { sample.start >= it.first && sample.end <= it.second }) {
                    throw IOException("CENC 样本不在 mdat 数据区间内")
                }
            }
            if (playbackKey != null) {
                MediaCrypto.verifyVideoIv(prepared, playbackKey) { sample ->
                    range(sample.start, sample.end - 1).bytes
                }
            }
        } else {
            val first = chunkOrFetch(0L)
            val headerEnd = MediaCrypto.headerEnd(first, total)
            val header = if (headerEnd > first.size) first + range(first.size.toLong(), headerEnd - 1L).bytes
                else first.copyOf(headerEnd)
            prepared = MediaCrypto.prepare(header, info.key)
            if (prepared.samples.any { it.end > total }) throw IOException("视频样本超出资源大小")
        }
        return this
    }

    private data class TopLevelBox(
        val type: String,
        val start: Long,
        val payloadStart: Long,
        val end: Long
    )

    /** Scan top-level ISO-BMFF headers only; media payloads are skipped by declared size. */
    private fun scanTopLevelBoxes(): List<TopLevelBox> {
        val boxes = mutableListOf<TopLevelBox>()
        var offset = 0L
        while (offset + 8 <= total) {
            if (boxes.size >= 100_000) throw IOException("MP4 顶层 box 数量过多")
            val head = range(offset, offset + 7).bytes
            val size32 = ((head[0].toLong() and 255) shl 24) or
                ((head[1].toLong() and 255) shl 16) or
                ((head[2].toLong() and 255) shl 8) or
                (head[3].toLong() and 255)
            val type = String(head, 4, 4, Charsets.US_ASCII)
            if (type == "moof" || type == "mfra" || type == "sidx") throw IOException("不支持分片或索引式 MP4：$type")
            var headerSize = 8L
            val size = when (size32) {
                0L -> total - offset
                1L -> {
                    val extended = range(offset, offset + 15).bytes
                    headerSize = 16L
                    var value = 0L
                    for (i in 8..15) {
                        if (value > (Long.MAX_VALUE ushr 8)) throw IOException("MP4 扩展 box 大小溢出")
                        value = (value shl 8) or (extended[i].toLong() and 255)
                    }
                    value
                }
                else -> size32
            }
            if (size < headerSize || offset > Long.MAX_VALUE - size || offset + size > total) {
                throw IOException("MP4 顶层 box 范围异常")
            }
            boxes += TopLevelBox(type, offset, offset + headerSize, offset + size)
            offset += size
            if (size32 == 0L) break
        }
        if (offset != total || boxes.isEmpty()) throw IOException("MP4 顶层 box 链不完整")
        return boxes
    }

    /** Read a bounded metadata box in normal playback-sized HTTP ranges. */
    private fun readRange(start: Long, length: Long): ByteArray {
        if (length <= 0 || length > 16L * 1024 * 1024 || length > Int.MAX_VALUE) {
            throw IOException("MP4 moov 索引大小异常")
        }
        val result = ByteArray(length.toInt())
        var copied = 0
        while (copied < result.size) {
            val count = minOf(chunkBytes, result.size - copied)
            val bytes = range(start + copied, start + copied + count - 1L).bytes
            if (bytes.size != count) throw IOException("MP4 moov 分段读取不完整")
            bytes.copyInto(result, copied)
            copied += count
        }
        return result
    }

    /** Bounded warm-up: parses the header, keeps the first chunk resident, starts read-ahead. */
    @Synchronized fun warm(): RemoteVideo {
        prepare()
        synchronized(lock) { lastRead=0; ensureAheadLocked(); lock.notifyAll() }
        return this
    }
    private fun ensureAheadLocked() {
        if(aheadBytes<=0 || aheadThread!=null || closed || total<=chunkBytes) return
        val thread=Thread({ aheadLoop() },"RemoteVideo-ahead")
        thread.isDaemon=true; aheadThread=thread; thread.start()
    }
    private fun nextMissingLocked(): Long {
        if(total<=0) return -1
        val aheadEnd=if(lastRead>Long.MAX_VALUE-aheadBytes) Long.MAX_VALUE else lastRead+aheadBytes
        val target=minOf(total,aheadEnd)
        var at=lastRead-lastRead%chunkBytes
        while(at<target) { if(!cache.containsKey(at) && !inFlightLocked(at) && at !in aheadFailed) return at; at+=chunkBytes }
        return -1
    }
    private fun evictLocked() {
        val floor=lastRead-lastRead%chunkBytes
        cache.keys.filter { it!=0L && it<floor }.forEach { cache.remove(it) }

        // Failure bookkeeping is only useful while a failed chunk is inside the active
        // prefetch window. Drop stale offsets after forward playback or a seek.
        val aheadEnd=if(lastRead>Long.MAX_VALUE-aheadBytes) Long.MAX_VALUE else lastRead+aheadBytes
        val target=minOf(total,aheadEnd)
        val stale = { offset: Long -> offset < floor || offset >= target }
        aheadFailed.removeAll(stale)
        aheadAttempts.keys.removeAll(stale)
    }
    private fun aheadLoop() {
        while(true) {
            val next: Long
            try {
                next=synchronized(lock) {
                    var candidate=-1L
                    while(!closed && candidate<0L) {
                        candidate=nextMissingLocked()
                        if(candidate<0L) lock.wait()
                    }
                    if(closed) -1L else { fetchingAhead=candidate; candidate }
                }
            } catch(e: InterruptedException) { return }
            if(next<0) return
            try {
                val chunk=fetchChunk(next,maxAttempts=1)
                synchronized(lock) { if(total==0L) total=chunk.total; if(!closed) { cache[next]=chunk.bytes; evictLocked() }; aheadFailed.remove(next); aheadAttempts.remove(next); fetchingAhead=-1L; aheadChunks++; fetchedBytes+=chunk.bytes.size; lock.notifyAll() }
            } catch(e: Exception) {
                // Runtime/parse errors from a malformed response must not escape this
                // daemon worker as an uncaught exception and crash the whole process.
                // They are marked permanent for this offset; foreground reads can retry.
                val stopRetry = synchronized(lock) {
                    fetchingAhead=-1L
                    val attempts = (aheadAttempts[next] ?: 0) + 1
                    aheadAttempts[next] = attempts
                    val permanent = e !is IOException || !NetworkRetry.isRetryable(e) || attempts >= 3
                    if (permanent) aheadFailed += next
                    lock.notifyAll()
                    permanent
                }
                if(closed || Thread.currentThread().isInterrupted) return
                if (stopRetry) continue
                try { Thread.sleep(1500) } catch(interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }
    fun read(start: Long,length: Int): ByteArray {
        val (size,end)=beginRead(start,length) ?: return byteArrayOf()
        val raw=ByteArray(size)
        copyInto(raw,0,start,end)
        // 明文流没有任何字节需要改写：decrypt 会把 raw 原样返回，不再复制一份。
        return MediaCrypto.decrypt(raw,start,info.key,prepared)
    }

    /**
     * 把 [start, start+length) 直接填进调用方缓冲（从 [targetOffset] 起），返回写入字节数；已到 EOF 返回 0。
     * 播放路径复用同一个缓冲，避免每次 512KB 都新分配一块再拷一遍（明文流全程只有「缓存块→目标缓冲」一次拷贝）。
     */
    fun readInto(target: ByteArray,targetOffset: Int,start: Long,length: Int): Int {
        require(targetOffset>=0 && length>=0 && targetOffset<=target.size-length) { "视频读取缓冲区范围无效" }
        val (size,end)=beginRead(start,length) ?: return 0
        copyInto(target,targetOffset,start,end)
        if(info.key==null && prepared.headerStart==0L && prepared.topLevelPsshOffsets.isEmpty()) return size
        // 密文流 / 需要改写 header 的流：解密要一份独立缓冲，与 read() 等价。
        val decrypted=MediaCrypto.decrypt(target.copyOfRange(targetOffset,targetOffset+size),start,info.key,prepared)
        decrypted.copyInto(target,targetOffset)
        return size
    }

    /** 校验读取范围、推进预读游标、把覆盖到的缓存块补齐。返回 (字节数, 结束偏移)；已到 EOF 返回 null。 */
    private fun beginRead(start: Long,length: Int): Pair<Int,Long>? {
        require(length in 1..chunkBytes && start>=0)
        if(closed) throw IOException("播放请求已取消")
        if(start>=total) return null
        val requestedEnd=if(start>Long.MAX_VALUE-length.toLong()) Long.MAX_VALUE else start+length.toLong()
        val end=minOf(total,requestedEnd)
        synchronized(lock) {
            if(closed) throw IOException("播放请求已取消")
            lastRead=start
            // Keep the current chunk and the first parsed header chunk; discard stale chunks after seeks.
            evictLocked()
            ensureAheadLocked()
            lock.notifyAll()
        }
        var at=start
        while(at<end) {
            val k=at-at%chunkBytes
            if(cached(k)) synchronized(lock) { hitChunks++ } else { synchronized(lock) { missChunks++ }; readChunk(k) }
            at=k+chunkBytes
        }
        return (end-start).toInt() to end
    }

    private fun copyInto(target: ByteArray,targetOffset: Int,start: Long,end: Long) {
        var pos=start; var written=0
        while(pos<end) {
            val k=pos-pos%chunkBytes
            val chunk=chunkOrFetch(k)
            val from=(pos-k).toInt()
            val count=minOf(chunk.size-from,(end-pos).toInt())
            if(count<=0) throw IOException("视频分段数据不完整")
            System.arraycopy(chunk,from,target,targetOffset+written,count); written+=count; pos+=count
        }
    }
    override fun close() {
        synchronized(lock) { closed=true; lock.notifyAll() }
        aheadThread?.interrupt()
        synchronized(calls) { closed=true; calls.toList().forEach { it.cancel() }; calls.clear() }
        runCatching { localRaf?.close() }
        localRaf = null
    }
}
