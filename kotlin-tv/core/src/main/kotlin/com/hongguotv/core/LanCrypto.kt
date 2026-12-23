// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 局域网点对点加密原语（纯 JVM，无 Android 依赖）。
 *
 * - 首次配对：SPAKE2（RFC 3526 2048-bit MODP 群）密码认证密钥交换，6 位配对码
 *   全程不上线，监听者也无法离线字典破解；双方确认后生成 32 字节长期共享密钥 [secret]。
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

    fun hmacHex(key: ByteArray, message: String): String = LanProtocol.hex(hmac(key, message))

    fun hmacHex(keyHex: String, message: String): String {
        val key = unhex(keyHex) ?: return ""
        return hmacHex(key, message)
    }

    /** 常量时间比较 HMAC/摘要文本，避免逐字节提前返回泄露时序。 */
    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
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
 * SPAKE2 密码认证密钥交换（RFC 3526 2048-bit MODP 群，p = 2q + 1，g = 2）。
 *
 * 首次配对中 6 位配对码熵极低，直接发码或仅用 HMAC 挑战应答都会让局域网监听者
 * 离线枚举 10^6 个码。SPAKE2 在明文链路上交换掩盖后的临时公钥 XA / YB：
 *   XA = g^x · M^w,  YB = g^y · N^w,  w = HMAC(pin, "hongguotv-spake2-w|nc") mod q
 * 双方各自算出同一 K = g^(xy)，监听者无法在不解离散对数的情况下验证某个候选 PIN，
 * 因此既看不到配对码，也无法离线字典破解；再用 transcript 派生会话确认密钥。
 *
 * M、N 为二次剩余子群内随机生成的固定公开常量，其相对 g 的离散对数未知。
 */
class LanSpake2(private val pin: String, private val nonceC: String) {
    private val x = randomScalar()
    private val w = passwordScalar(pin, nonceC)

    /** 手机侧公开值 XA（十六进制，512 字符）：不含任何 PIN 信息。 */
    val publicHex: String = (G.modPow(x, P) * M.modPow(w, P) % P).toString(16).padStart(HEX_LEN, '0')

    /** 手机收到电视 YB 后计算共享密钥；transcript 绑定双方身份、随机数与两个公开值。 */
    fun clientKey(ybHex: String, nonceS: String, phoneId: String, tvId: String): ByteArray {
        val yb = parseGroupElement(ybHex)
        val unmasked = yb * N.modPow(w, P).modInverse(P) % P
        return deriveKey(unmasked.modPow(x, P), nonceC, nonceS, phoneId, tvId, publicHex, ybHex)
    }

    companion object {
        // RFC 3526 2048-bit MODP Group（Oakley Group 14）
        private const val P_HEX =
            "ffffffffffffffffc90fdaa22168c234c4c6628b80dc1cd129024e088a67cc74020bbea63b139b22514a08798e3404dd" +
            "ef9519b3cd3a431b302b0a6df25f14374fe1356d6d51c245e485b576625e7ec6f44c42e9a637ed6b0bff5cb6f406b7ed" +
            "ee386bfb5a899fa5ae9f24117c4b1fe649286651ece45b3dc2007cb8a163bf0598da48361c55d39a69163fa8fd24cf5f" +
            "83655d23dca3ad961c62f356208552bb9ed529077096966d670c354e4abc9804f1746c08ca18217c32905e462e36ce3b" +
            "e39e772c180e86039b2783a2ec07a28fb5c55df06f4c52c9de2bcbf6955817183995497cea956ae515d2261898fa0510" +
            "15728e5a8aacaa68ffffffffffffffff"
        private const val M_HEX =
            "96f934ce643e26c404aa3ca0ea3c8846d25478b0b2faa89eb5d4bb3565744c0248032ff166d61565b0aa7a16390b6ad" +
            "b567b16d64af15d8ea19e61190f850afb44ff08df45d3c54fa87aa9ae842634f509d63fa8a6e64c8884a30349af0c24b" +
            "1ce21248a70439411362c8943e7568259ab76931cd6b9c6cdc9d06a9737a1c99550e9c1dc6722a402787c09fb9756bf" +
            "01d0d171e3872e71853ef8b3c6cb9b647839ef88b0f166af98f065ba84a060f704dcda00081968a77e8b81bd4499f043" +
            "afd28d6711c195a14ac916f0d740edebe363e7184bbbaf0f8bd659eda45fbba5bb0e9b7065264a55b58c78d9806dbc79" +
            "78fc196df2d2c4e6695c64207d1182ce6a"
        private const val N_HEX =
            "f50048df5b35e10636657bb6a958a0a12423444108f40bd2a44368eb2a3a7d8646d95ca88af08277129f479b8bc98616" +
            "a63129d59384da077b73fa489aeab3f53505738a73c8f7d5973784a144208661641c304153968dad90e8ee6d3ae6061b" +
            "996817554fd5e2e00d6b2af6451018b2445b4da6fba9bf70def55b945c00217f4eb31caf3178b3d4d1f551c4d585cc4" +
            "8a3425a24e788c3e68897717b0070d75e4cb5215bd8da0367477d7b0602640a66596eab53899010a6fd6c1b4ea65a10b" +
            "fc02a8ce3b23dbb715db25a879fc4dd8985c0b20ba6e4d2df8bd086b7f35579aba7c1fb46bd71a5bd4e72b65c20085e" +
            "e52d219506c0c2b40805fb9ab8f6130215"
        private const val HEX_LEN = 512 // 2048 bit / 4

        private val P = BigInteger(P_HEX, 16)
        private val Q = P.shiftRight(1) // (p-1)/2，二次剩余子群阶
        private val G = BigInteger.valueOf(2)
        private val M = BigInteger(M_HEX, 16)
        private val N = BigInteger(N_HEX, 16)
        private val ONE = BigInteger.ONE
        private val random = SecureRandom()

        init {
            require(P.bitLength() == 2048 && G.modPow(Q, P) == ONE) { "非法 SPAKE2 群参数" }
            require(M.modPow(Q, P) == ONE && N.modPow(Q, P) == ONE && M != ONE && N != ONE) {
                "SPAKE2 常量必须位于二次剩余子群"
            }
        }

        /** 电视侧：用自身 PIN 与手机 XA 生成 YB 与共享密钥。 */
        fun server(
            pin: String, nonceC: String, xaHex: String,
            nonceS: String, phoneId: String, tvId: String,
        ): Pair<String, ByteArray> {
            val xa = parseGroupElement(xaHex)
            val w = passwordScalar(pin, nonceC)
            val y = randomScalar()
            val yb = G.modPow(y, P) * N.modPow(w, P) % P
            val ybHex = yb.toString(16).padStart(HEX_LEN, '0')
            val unmasked = xa * M.modPow(w, P).modInverse(P) % P
            return ybHex to deriveKey(unmasked.modPow(y, P), nonceC, nonceS, phoneId, tvId, xaHex, ybHex)
        }

        private fun randomScalar(): BigInteger {
            val bytes = ByteArray(32)
            random.nextBytes(bytes)
            return BigInteger(1, bytes).mod(Q.subtract(ONE)).add(ONE)
        }

        private fun passwordScalar(pin: String, nonceC: String): BigInteger =
            BigInteger(1, LanCrypto.hmac(pin.toByteArray(Charsets.UTF_8), "hongguotv-spake2-w|$nonceC")).mod(Q)

        /** 严格校验十六进制长度与子群成员，拒绝小子群/畸形输入。 */
        private fun parseGroupElement(hex: String): BigInteger {
            if (hex.length != HEX_LEN) throw IOException("SPAKE2 公开值长度非法")
            val value = runCatching { BigInteger(hex, 16) }.getOrNull() ?: throw IOException("SPAKE2 公开值格式非法")
            if (value < G || value > P.subtract(G) || value.modPow(Q, P) != ONE) {
                throw IOException("SPAKE2 公开值不在有效子群")
            }
            return value
        }

        private fun deriveKey(
            k: BigInteger, nonceC: String, nonceS: String,
            phoneId: String, tvId: String, xaHex: String, ybHex: String,
        ): ByteArray {
            if (k == ONE || k.modPow(Q, P) != ONE) throw IOException("SPAKE2 共享密钥无效")
            // BigInteger.toByteArray() 可能有前导符号字节；填充到固定长度保证双方输入一致。
            val raw = k.toByteArray()
            val fixed = if (raw.size == 257 && raw[0] == 0.toByte()) raw.copyOfRange(1, 257)
            else ByteArray(256 - raw.size) + raw
            val transcript = "hongguotv-spake2|v1|$phoneId|$tvId|$nonceC|$nonceS|$xaHex|$ybHex"
            return LanCrypto.hmac(fixed, transcript)
        }
    }
}

/**
 * 单条 TCP 连接的帧加解密器。
 *
 * 每个方向有独立密钥与 4 字节 nonce 前缀，8 字节计数器单调递增；
 * 接收端拒绝重复或倒退的计数，防止重放攻击。AAD 绑定明文 flags，防止帧类型混淆。
 * 调用方须把 [seal] 与实际写 socket 放在同一串行任务中，保证计数顺序就是发送顺序。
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
    private val sendLock = Any()
    private var sendCounter = 0L
    @Volatile private var recvMaxCounter = -1L

    fun seal(baseFlags: Int, plain: ByteArray): ByteArray = synchronized(sendLock) {
        val counter = sendCounter++
        val nonce = ByteArray(LanCrypto.NONCE_BYTES)
        System.arraycopy(sendPrefix, 0, nonce, 0, 4)
        for (i in 0..7) nonce[4 + i] = (counter shr (56 - 8 * i)).toByte()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(LanCrypto.TAG_BYTES * 8, nonce))
        cipher.updateAAD(byteArrayOf(baseFlags.toByte()))
        nonce + cipher.doFinal(plain)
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
