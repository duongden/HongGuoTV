package com.hongguotv.core

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LowEndPlaybackTest {
    private class FakeCall: Call {
        var started=false
        @Volatile var cancelled=false
        override fun request()=Request.Builder().url("https://example.invalid/video").build()
        override fun execute(): Response {
            started=true
            if(cancelled) throw IOException("cancelled")
            return Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("data".toResponseBody()).build()
        }
        override fun enqueue(responseCallback: Callback)=error("not used")
        override fun cancel() { cancelled=true }
        override fun isExecuted()=started
        override fun isCanceled()=cancelled
        override fun timeout()=Timeout.NONE
        override fun clone(): Call=FakeCall()
    }
    @Test fun cancelledNavigationDoesNotStartQueuedNetworkWork() {
        val scope=RequestScope(); val call=FakeCall(); scope.cancel()
        assertThrows(IOException::class.java) { scope.run { RequestScope.execute(call) { it.body!!.string() } } }
        assertFalse(call.started)
    }
    @Test fun cancelStillOwnsCallWhileResponseBodyIsBeingConsumed() {
        val scope=RequestScope(); val call=FakeCall(); val reading=CountDownLatch(1); val finish=CountDownLatch(1)
        val worker=Thread { scope.run { RequestScope.execute(call) { reading.countDown(); finish.await(2,TimeUnit.SECONDS) } } }
        worker.start()
        try {
            assertTrue(reading.await(2,TimeUnit.SECONDS)); scope.cancel(); assertTrue(call.cancelled)
        } finally { finish.countDown(); worker.join(2000) }
        assertFalse(worker.isAlive)
    }
    @Test fun cancellingOldPageDoesNotCancelAnotherPagesOrCompletedCalls() {
        val old=RequestScope(); val current=RequestScope(); val first=FakeCall(); val next=FakeCall()
        assertEquals("data",old.run { RequestScope.execute(first) { it.body!!.string() } })
        old.cancel(); assertFalse(first.cancelled)
        assertEquals("data",current.run { RequestScope.execute(next) { it.body!!.string() } })
        assertFalse(next.cancelled)
    }
}
