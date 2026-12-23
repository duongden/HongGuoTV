package com.hongguotv.core

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress

class FasterBrowsingTest {
    @Test fun cacheIsBoundedAndRejectsCorruptionClockRollbackAndStaleData() {
        val items=(1..40).map { Series(it.toString(),"剧 $it",description="介绍".repeat(1000)) }
        val value=CatalogSnapshot.encode(items,true,1000)
        val page=CatalogSnapshot.decode(value,1100)!!
        assertEquals(30,page.items.size); assertTrue(page.hasMore); assertEquals(1500,page.items.first().description.length)
        assertNull(CatalogSnapshot.decode(value,999)); assertNull(CatalogSnapshot.decode(value,1000+8*24*60*60*1000L))
        assertNull(CatalogSnapshot.decode("{bad",1100)); assertNull(CatalogSnapshot.decode("x".repeat(200001),1100))
    }
    @Test fun cachedVideoPrefixServesRepeatReadsAndFetchesOnlyMissingTail() {
        fun box(type: String,body: ByteArray)=be32(body.size+8)+type.toByteArray()+body
        val head=box("ftyp","isom0000".toByteArray())+box("moov",byteArrayOf())
        val data=head+ByteArray(4*1024*1024-head.size) { (it%239).toByte() }
        val ranges=java.util.Collections.synchronizedList(mutableListOf<String>())
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/video") { exchange ->
            val range=exchange.requestHeaders.getFirst("Range"); ranges+=range
            val (start,requested)=range.removePrefix("bytes=").split('-').map(String::toInt)
            val end=minOf(data.lastIndex,requested); val bytes=data.copyOfRange(start,end+1)
            exchange.responseHeaders.add("Content-Range","bytes $start-$end/${data.size}")
            exchange.sendResponseHeaders(206,bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client=OkHttpClient()
        try {
            // Disable read-ahead here so this test deterministically checks reader-side chunk caching.
            // Keep the production 2 MiB chunk size: warm() fetches the first chunk, and a seek into
            // the second chunk must fetch only that missing chunk.
            val remote=RemoteVideo(
                client,
                StreamInfo("http://127.0.0.1:${server.address.port}/video",null,"720P"),
                aheadBytes=0
            ).warm()
            assertEquals(listOf("bytes=0-2097151"),ranges.toList())
            assertArrayEquals(data.copyOfRange(11,700011),remote.read(11,700000))
            assertEquals(1,ranges.size)
            assertArrayEquals(data.copyOfRange(2500000,2700000),remote.read(2500000,200000))
            assertEquals(listOf("bytes=0-2097151","bytes=2097152-4194303"),ranges.toList())
            remote.close(); assertThrows(java.io.IOException::class.java) { remote.read(0,1) }
        } finally { server.stop(0); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdownNow() }
    }
}
