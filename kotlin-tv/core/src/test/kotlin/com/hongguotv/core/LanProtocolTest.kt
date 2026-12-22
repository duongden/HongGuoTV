// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress

class LanProtocolTest {

    @Test fun frameRoundTrip() {
        val data = LanProtocol.envelope(LanProtocol.Type.HELLO, JSONObject().put("title", "悲仙路").put("n", 12345))
            .toString().toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        LanProtocol.writeFrame(out, LanProtocol.FLAG_JSON, data)
        val (flags, payload) = LanProtocol.readFrame(ByteArrayInputStream(out.toByteArray()))
        assertEquals(LanProtocol.FLAG_JSON, flags)
        assertArrayEquals(data, payload)
        val decoded = LanProtocol.decodeEnvelope(payload)
        assertNotNull(decoded)
        assertEquals(LanProtocol.Type.HELLO, decoded!!.first)
        assertEquals("悲仙路", decoded.second.optString("title"))
    }

    @Test fun rejectsMalformedFrames() {
        val badMagic = ByteArray(9) + byteArrayOf(0, 0, 0, 1)
        assertThrows(java.io.IOException::class.java) {
            LanProtocol.readFrame(ByteArrayInputStream(badMagic))
        }
        val tooLarge = ByteArrayOutputStream()
        val hdr = ByteArrayOutputStream()
        java.io.DataOutputStream(hdr).use {
            it.writeInt(LanProtocol.MAGIC); it.writeByte(LanProtocol.FLAG_JSON)
            it.writeInt(LanProtocol.MAX_JSON_BYTES + 1)
        }
        assertThrows(java.io.IOException::class.java) {
            LanProtocol.readFrame(ByteArrayInputStream(hdr.toByteArray() + tooLarge.toByteArray()))
        }
        assertNull(LanProtocol.decodeEnvelope("{}".toByteArray(Charsets.UTF_8)))
    }

    @Test fun chunkRoundTrip() {
        val bytes = ByteArray(1024) { (it % 251).toByte() }
        val chunk = LanProtocol.FileChunk(987654321L, 7, bytes)
        val payload = LanProtocol.chunkPayload(chunk.transferId, chunk.seq, chunk.data)
        val parsed = LanProtocol.FileChunk.parse(payload)
        assertNotNull(parsed)
        assertEquals(987654321L, parsed!!.transferId)
        assertEquals(7, parsed.seq)
        assertArrayEquals(bytes, parsed.data)
    }

    @Test fun addressFiltering() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val lan = InetAddress.getByName("192.168.1.10")
        val public = InetAddress.getByName("8.8.8.8")
        assertFalse(LanProtocol.isLanAddress(loopback))
        assertTrue(LanProtocol.isLanAddress(loopback, allowLoopback = true))
        assertTrue(LanProtocol.isLanAddress(lan))
        assertFalse(LanProtocol.isLanAddress(public))
        assertFalse(LanProtocol.isLanAddress(InetAddress.getByName("::1")))
    }

    @Test fun parseLanIpv4NeverResolvesDns() {
        assertEquals("192.168.1.10", LanProtocol.parseLanIpv4("192.168.1.10")?.hostAddress)
        assertEquals("10.0.0.7", LanProtocol.parseLanIpv4("10.0.0.7")?.hostAddress)
        assertEquals("172.16.5.2", LanProtocol.parseLanIpv4("172.16.5.2")?.hostAddress)
        assertNull(LanProtocol.parseLanIpv4("8.8.8.8"))
        assertNull(LanProtocol.parseLanIpv4("127.0.0.1"))
        assertEquals("127.0.0.1", LanProtocol.parseLanIpv4("127.0.0.1", allowLoopback = true)?.hostAddress)
        assertNull(LanProtocol.parseLanIpv4("example.com"))
        assertNull(LanProtocol.parseLanIpv4("192.168.01.10"))
        assertNull(LanProtocol.parseLanIpv4("192.168.1.999"))
        assertNull(LanProtocol.parseLanIpv4("::1"))
    }

    @Test fun deviceJsonRoundTrip() {
        val device = LanProtocol.Device("dev-1", "客厅电视", LanProtocol.Role.TV, 9899, "192.168.1.5", 42L)
        val parsed = LanProtocol.Device.fromJson(JSONObject(device.toJson().toString()), "192.168.1.5", 42L)
        assertEquals(device, parsed)
    }
}
