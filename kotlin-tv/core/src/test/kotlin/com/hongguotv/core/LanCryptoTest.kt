// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LanCryptoTest {

    @Test fun spake2AgreesOnPinAndRejectsWrongPin() {
        val nonceC = LanCrypto.randomHex(16)
        val nonceS = LanCrypto.randomHex(16)
        val client = LanSpake2("123456", nonceC)
        val (yb, serverKey) = LanSpake2.server("123456", nonceC, client.publicHex, nonceS, "phone-1", "tv-1")
        val clientKey = client.clientKey(yb, nonceS, "phone-1", "tv-1")
        assertArrayEquals(serverKey, clientKey)
        assertEquals(32, clientKey.size)
        assertEquals(512, client.publicHex.length)
        assertEquals(512, yb.length)
        assertFalse(client.publicHex.contains("123456"))
        assertFalse(yb.contains("123456"))
        // 错误 PIN / 不同 transcript 都得不到同一密钥。
        val (_, wrongPinKey) = LanSpake2.server("654321", nonceC, client.publicHex, nonceS, "phone-1", "tv-1")
        assertFalse(serverKey.contentEquals(wrongPinKey))
        assertFalse(serverKey.contentEquals(client.clientKey(yb, nonceS, "phone-1", "tv-2")))
        assertFalse(serverKey.contentEquals(client.clientKey(yb, nonceS, "phone-2", "tv-1")))
        // 非法/小子群公开值必须拒绝。
        assertThrows(IOException::class.java) { client.clientKey("00".repeat(256), nonceS, "phone-1", "tv-1") }
        assertThrows(IOException::class.java) { LanSpake2.server("123456", nonceC, "zz", nonceS, "phone-1", "tv-1") }
    }

    @Test fun constantTimeEqualsComparesExactText() {
        assertTrue(LanCrypto.constantTimeEquals("abcdef", "abcdef"))
        assertFalse(LanCrypto.constantTimeEquals("abcdef", "abcdeg"))
        assertFalse(LanCrypto.constantTimeEquals("abcdef", "abcde"))
    }

    @Test fun hmacRejectsWrongSecretAndNonce() {
        val secret = LanCrypto.randomHex()
        val nonceC = LanCrypto.randomHex(16)
        val expected = LanCrypto.hmacHex(secret, "hello-c|$nonceC|phone-1")
        assertEquals(expected, LanCrypto.hmacHex(secret, "hello-c|$nonceC|phone-1"))
        assertNotEquals(expected, LanCrypto.hmacHex(LanCrypto.randomHex(), "hello-c|$nonceC|phone-1"))
        assertNotEquals(expected, LanCrypto.hmacHex(secret, "hello-c|${LanCrypto.randomHex(16)}|phone-1"))
    }

    @Test fun gcmRoundTripAndTamperDetection() {
        val key = LanCrypto.randomBytes(32)
        val nonce = LanCrypto.ackNonce(LanCrypto.randomHex(16))
        val aad = "HELLO_ACK|test".toByteArray()
        val plain = "{\"t\":\"hello_ack\"}".toByteArray()
        val sealed = LanCrypto.seal(key, nonce, plain, aad)
        assertArrayEquals(plain, LanCrypto.open(key, sealed, aad))
        assertThrows(Exception::class.java) {
            val tampered = sealed.copyOf()
            tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
            LanCrypto.open(key, tampered, aad)
        }
        assertThrows(Exception::class.java) { LanCrypto.open(LanCrypto.randomBytes(32), sealed, aad) }
        assertThrows(Exception::class.java) { LanCrypto.open(key, sealed, "other".toByteArray()) }
    }

    @Test fun frameCipherRejectsTamperingAndReplay() {
        val secret = LanCrypto.randomHex()
        val nonceC = LanCrypto.randomHex(16)
        val nonceS = LanCrypto.randomHex(16)
        val (c2s, s2c) = LanCrypto.deriveSessionKeys(secret, nonceC, nonceS)
        val sender = LanFrameCipher(
            c2s, s2c,
            LanCrypto.unhex(nonceC)!!.copyOf(4), LanCrypto.unhex(nonceS)!!.copyOf(4),
        )
        val receiver = LanFrameCipher(
            s2c, c2s,
            LanCrypto.unhex(nonceS)!!.copyOf(4), LanCrypto.unhex(nonceC)!!.copyOf(4),
        )
        val frame1 = sender.seal(LanProtocol.FLAG_JSON, "first".toByteArray())
        val frame2 = sender.seal(LanProtocol.FLAG_FILE_CHUNK, "second".toByteArray())
        assertEquals("first", String(receiver.open(LanProtocol.FLAG_JSON, frame1)))
        assertEquals("second", String(receiver.open(LanProtocol.FLAG_FILE_CHUNK, frame2)))
        // 重放旧帧被拒。
        assertThrows(IOException::class.java) { receiver.open(LanProtocol.FLAG_JSON, frame1) }
        // 篡改密文被拒。
        val tampered = frame2.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { receiver.open(LanProtocol.FLAG_FILE_CHUNK, tampered) }
        // AAD 绑定帧类型：用错误的 flags 解密被拒。
        val frame3 = sender.seal(LanProtocol.FLAG_JSON, "third".toByteArray())
        assertThrows(Exception::class.java) { receiver.open(LanProtocol.FLAG_FILE_CHUNK, frame3) }
    }
}
