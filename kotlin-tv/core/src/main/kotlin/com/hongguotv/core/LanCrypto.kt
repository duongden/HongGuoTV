// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 局域网点对点加密原语（纯 JVM，无 Android 依赖）。
 *
 * - 首次配对：6 位配对码 + 手机随机 nonce 经 PBKDF2-HMAC-SHA256 派生一次性配对密钥，
 *   电视用该密钥加密下发 32 字节长期共享密钥 [secret]；配对码不直接作为长期密钥。
 * - 免密重连：双方以 [secret] 对各自随机 nonce 计算 HMAC 挑战应答，密文回执证明对端持有
 *   [secret]，token 永不明文上线，随机 nonce 防重放。
 * - 会话帧：由 [secret] 与双方 nonce 派生两个方向独立的 AES-256 密钥，
 *   AES-256-GCM 加密，每帧 12 字节 nonce（4 字节方向前缀 + 8 字节递增计数），
 *   AAD 绑定帧类型，接收端强制递增计数防重放。
 */
object LanCrypto {
    const val KEY_BYTES = 32
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    /** 每帧密文相对明文的固定开销：12B nonce + 16B GCM tag。 */
    const val OVERHEAD = NONCE_BYTES + TAG_BYTES
    private const val GCM_TAG_BITS = TAG_BYTES * 8
    private const val PBKDF2_ITERATIONS = 12_000

    fun randomHex(bytes: Int = KEY_BYTES): String = LanProtocol.hex(randomBytes(bytes))

    fun randomBytes(bytes: Int): ByteArray = ByteArray(bytes).also { SecureRandom().nextBytes(it) }

    fun unhex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        return runCatching {
            ByteArray(text.length / 2) { i ->
                text.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    fun hmac(key: ByteArray, message: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
    }

    fun hmacHex(keyHex: String, message: String): String {
        val key = unhex(keyHex) ?: return ""
        return LanProtocol.hex(hmac(key, message))
    }

    /** 首次配对的一次性密钥：6 位码熵低，仅用于配对窗口内加密下发长期共享密钥。 */
    fun derivePairKey(pin: String, nonceC: String): ByteArray {
        val salt = ("hongguotv-pair|$nonceC").toByteArray(Charsets.UTF_8)
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BYTES * 8)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** 手机 → 电视与电视 → 手机两个方向独立的会话密钥。 */
    fun deriveSessionKeys(secretHex: String, nonceC: String, nonceS: String): Pair<ByteArray, ByteArray> {
        val secret = requireNotNull(unhex(secretHex)) { "非法共享密钥" }
        val c2s = hmac(secret, "hongguotv-c2s|$nonceC|$nonceS")
        val s2c = hmac(secret, "hongguotv-s2c|$nonceC|$nonceS")
        return c2s to s2c
    }

    /** 握手回执专用 nonce（12 字节）：由本轮随机的 nonceC 决定，每轮唯一。 */
    fun ackNonce(nonceC: String): ByteArray {
        val text = "ACK" + nonceC.take(NONCE_BYTES - 3)
        return text.toByteArray(Charsets.UTF_8)
    }

    fun ackAad(nonceC: String): ByteArray =
        "HELLO_ACK|$nonceC".toByteArray(Charsets.UTF_8)

    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        require(nonce.size == NONCE_BYTES) { "GCM nonce 必须为 12 字节" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return nonce + cipher.doFinal(plain)
    }

    /** 解密并校验 GCM tag 与 AAD；任何篡改/密钥不符都会抛异常。 */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size >= NONCE_BYTES + TAG_BYTES) { "密文过短" }
        val nonce = sealed.copyOfRange(0, NONCE_BYTES)
        val body = sealed.copyOfRange(NONCE_BYTES, sealed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(body)
    }
}

/**
 * 单条 TCP 连接的帧加解密器。
 *
 * 每个方向有独立密钥与 4 字节 nonce 前缀，8 字节计数器单调递增；
 * 接收端拒绝重复或倒退的计数，防止重放攻击。AAD 绑定明文 flags，防止帧类型混淆。
 */
class LanFrameCipher(
    sendKey: ByteArray,
    recvKey: ByteArray,
    sendPrefix: ByteArray,
    recvPrefix: ByteArray,
) {
    private val sendKeySpec = SecretKeySpec(sendKey, "AES")
    private val recvKeySpec = SecretKeySpec(recvKey, "AES")
    private val sendPrefix = sendPrefix.copyOf(4)
    private val recvPrefix = recvPrefix.copyOf(4)
    private val sendCounter = AtomicLong(0L)
    @Volatile private var recvMaxCounter = -1L

    fun seal(baseFlags: Int, plain: ByteArray): ByteArray {
        val counter = sendCounter.getAndIncrement()
        val nonce = ByteArray(LanCrypto.NONCE_BYTES)
        System.arraycopy(sendPrefix, 0, nonce, 0, 4)
        for (i in 0..7) nonce[4 + i] = (counter shr (56 - 8 * i)).toByte()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(LanCrypto.TAG_BYTES * 8, nonce))
        cipher.updateAAD(byteArrayOf(baseFlags.toByte()))
        return nonce + cipher.doFinal(plain)
    }

    @Synchronized
    fun open(baseFlags: Int, sealed: ByteArray): ByteArray {
        if (sealed.size < LanCrypto.NONCE_BYTES + LanCrypto.TAG_BYTES) throw IOException("密文帧过短")
        for (i in 0..3) {
            if (sealed[i] != recvPrefix[i]) throw IOException("帧 nonce 前缀不匹配")
        }
        var counter = 0L
        for (i in 0..7) counter = (counter shl 8) or (sealed[4 + i].toLong() and 0xFFL)
        if (counter <= recvMaxCounter) throw IOException("重放或乱序帧")
        val nonce = sealed.copyOfRange(0, LanCrypto.NONCE_BYTES)
        val body = sealed.copyOfRange(LanCrypto.NONCE_BYTES, sealed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(LanCrypto.TAG_BYTES * 8, nonce))
        cipher.updateAAD(byteArrayOf(baseFlags.toByte()))
        val plain = cipher.doFinal(body)
        recvMaxCounter = counter
        return plain
    }
}
