// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AdbProbeTest {

    private fun packet(cmd: String, extra: ByteArray = byteArrayOf()): ByteArray =
        ByteBuffer.allocate(4 + extra.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(cmd.toByteArray(Charsets.UTF_8))
            .put(extra)
            .array()

    private fun authPacket(type: Int): ByteArray = packet(
        "AUTH",
        ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(type).array(),
    )

    /** 起一个本地假 adbd，验证真实 socket 上的 CNXN 握手与回包判定。 */
    private fun probeWithServer(
        readTimeoutMs: Int = 400,
        serverReply: (Socket) -> Unit,
    ): AdbProbe.Reply {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newSingleThreadExecutor()
        val task = executor.submit {
            server.accept().use { accepted ->
                accepted.soTimeout = 2_000
                val head = ByteArray(4)
                DataInputStream(accepted.getInputStream()).readFully(head)
                check(head.contentEquals("CNXN".toByteArray(Charsets.UTF_8)))
                serverReply(accepted)
            }
        }
        return try {
            Socket("127.0.0.1", server.localPort).use { client ->
                client.soTimeout = readTimeoutMs
                client.getOutputStream().apply { write(AdbProbe.cnxnPacket()); flush() }
                val head = ByteArray(8)
                var read = 0
                while (read < head.size) {
                    val n = try {
                        client.getInputStream().read(head, read, head.size - read)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    if (n < 0) break
                    read += n
                }
                AdbProbe.replyOf(head, read)
            }
        } finally {
            task.get(3, TimeUnit.SECONDS)
            executor.shutdownNow()
            server.close()
        }
    }

    @Test
    fun cnxnPacketHasValidAdbHeader() {
        val p = AdbProbe.cnxnPacket()
        assertEquals("CNXN", String(p, 0, 4, Charsets.UTF_8))
        assertTrue(p.size > 24)
    }

    @Test
    fun cnxnReplyIsConfirmed() {
        assertEquals(
            AdbProbe.Reply.CONFIRMED,
            probeWithServer { it.getOutputStream().apply { write(packet("CNXN", ByteArray(32))); flush() } },
        )
    }

    @Test
    fun authChallengeIsConfirmed() {
        for (type in 1..3) {
            assertEquals(
                AdbProbe.Reply.CONFIRMED,
                probeWithServer { it.getOutputStream().apply { write(authPacket(type)); flush() } },
            )
        }
    }

    @Test
    fun shortAuthHeaderIsConfirmed() {
        assertEquals(
            AdbProbe.Reply.CONFIRMED,
            probeWithServer { it.getOutputStream().apply { write("AUTH".toByteArray()); flush() } },
        )
    }

    @Test
    fun invalidAuthTypeIsRejected() {
        assertEquals(
            AdbProbe.Reply.NOT_ADB,
            probeWithServer { it.getOutputStream().apply { write(authPacket(0)); flush() } },
        )
    }

    @Test
    fun httpServiceIsRejected() {
        assertEquals(
            AdbProbe.Reply.NOT_ADB,
            probeWithServer {
                it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\n".toByteArray()); flush() }
            },
        )
    }

    @Test
    fun silentTcpPortIsUncertainRatherThanLost() {
        assertEquals(AdbProbe.Reply.NO_REPLY, probeWithServer(readTimeoutMs = 250) { })
    }
}
