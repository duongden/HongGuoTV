// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.Locale

/**
 * 局域网点对点互动协议（纯 JVM，无 Android 依赖）。
 *
 * 设计要点：
 * - 只走 Wi-Fi / 网线的 IPv4 局域网地址（[isLanAddress]），移动数据/公网地址一律拒绝。
 * - 帧格式：4 字节 magic("HGLN") + 1 字节 flags + 4 字节大端长度 + payload。
 *   flags=0 为一行 UTF-8 JSON 控制消息；flags=1 为文件数据块（离线片源互传）。
 * - 控制消息统一信封：{"v":1,"t":"类型","d":{...}}，未知类型直接忽略，向前兼容。
 * - 所有输入都有长度上限，防止畸形报文撑爆内存。
 */
object LanProtocol {
    const val MAGIC = 0x48474C4E // "HGLN"
    /** 协议版本 2：双向认证 + AES-256-GCM 帧加密，不与明文旧包互通。 */
    const val VERSION = 2
    const val FLAG_JSON = 0
    const val FLAG_FILE_CHUNK = 1
    /** 帧 flags 最高位置 1 表示 payload 为 AES-256-GCM 密文（nonce + ciphertext + tag）。 */
    const val FLAG_ENCRYPTED = 0x80
    /** 控制消息最大 512 KB；文件块最大 64 KB（含 12 字节头）。 */
    const val MAX_JSON_BYTES = 512 * 1024
    const val MAX_CHUNK_BYTES = 64 * 1024
    const val CHUNK_HEADER_BYTES = 12 // transferId(8) + seq(4)
    const val MAX_CHUNK_DATA = MAX_CHUNK_BYTES - CHUNK_HEADER_BYTES

    /** UDP 发现端口与心跳周期。 */
    const val DISCOVERY_PORT = 9898
    const val BEACON_INTERVAL_MS = 1_500L
    const val DEVICE_TTL_MS = 5_000L

    /** TCP 握手/心跳周期。 */
    const val PING_INTERVAL_MS = 5_000L
    const val PONG_TIMEOUT_MS = 15_000L
    const val CONNECT_TIMEOUT_MS = 2_500L
    const val SOCKET_TIMEOUT_MS = 20_000L
    /** 默认 TCP 端口；被占用时由系统分配并写进发现广播。 */
    const val DEFAULT_TCP_PORT = 9899

    /** 6 位配对码有效期。 */
    const val PIN_TTL_MS = 60_000L

    enum class Role(val wire: String) { TV("tv"), PHONE("phone");
        companion object { fun from(wire: String?): Role? = entries.firstOrNull { it.wire == wire } }
    }

    /** 消息类型。新增类型不影响旧端忽略未知消息。 */
    enum class Type(val wire: String) {
        BEACON("beacon"),
        HELLO("hello"), HELLO_CHALLENGE("hello_challenge"), HELLO_AUTH("hello_auth"),
        HELLO_ACK("hello_ack"), HELLO_REJECT("hello_reject"),
        PING("ping"), PONG("pong"),
        PLAY_STATE("play_state"),
        /** 手机连上后主动向电视索取一次当前播放态，消除连接瞬间的「未播放」空窗。 */
        STATE_REQUEST("state_request"),
        COMMAND("command"),
        HANDOFF("handoff"), HANDOFF_ACK("handoff_ack"),
        DANMAKU("danmaku"),
        SYNC_DATA("sync_data"),
        /** 手动点同步时顺带请求对端回发一份资料，让「点一次」就是真双向。 */
        SYNC_REQUEST("sync_request"),
        FILE_OFFER("file_offer"), FILE_ACCEPT("file_accept"), FILE_REJECT("file_reject"),
        FILE_DONE("file_done"), FILE_ACK("file_ack"), FILE_ERROR("file_error"),
        NOTICE("notice"),
        ;
        companion object { fun from(wire: String?): Type? = entries.firstOrNull { it.wire == wire } }
    }

    enum class Action(val wire: String) {
        PLAY("play"), PAUSE("pause"), TOGGLE_PLAY("toggle_play"),
        SEEK("seek"), SEEK_BY("seek_by"),
        EPISODE("episode"), NEXT("next"), PREV("prev"),
        SERIES("series"), STOP("stop"),
        /** 设置对端媒体音量（volume 为 0..100 百分比）。 */
        VOLUME("volume"),
        /** 注入按键（keyCode 为 Android KeyEvent.KEYCODE_*，用于方向/确定/返回）。 */
        KEY("key"),
        ;
        companion object { fun from(wire: String?): Action? = entries.firstOrNull { it.wire == wire } }
    }

    /** 局域网站点本地 IPv4；回环地址仅用于本机测试，真实连接不接受。 */
    fun isLanAddress(address: InetAddress?, allowLoopback: Boolean = false): Boolean {
        if (address !is Inet4Address) return false
        return address.isSiteLocalAddress || (allowLoopback && address.isLoopbackAddress)
    }

    /**
     * 严格解析 IPv4 点分字面量并校验为局域网地址；绝不触发 DNS 解析。
     * 用于主动建连前把关，杜绝「域名被解析到公网」这类绕过 [isLanAddress] 的边界。
     */
    fun parseLanIpv4(text: String, allowLoopback: Boolean = false): Inet4Address? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0..3) {
            val p = parts[i]
            val v = p.toIntOrNull() ?: return null
            if (v !in 0..255 || (p.length > 1 && p.startsWith('0'))) return null
            bytes[i] = v.toByte()
        }
        val addr = runCatching { InetAddress.getByAddress(bytes) as? Inet4Address }.getOrNull() ?: return null
        return addr.takeIf { isLanAddress(it, allowLoopback) }
    }

    /** 枚举本机所有可用局域网 IPv4（Wi-Fi / 网线），不含回环与移动数据虚拟网卡。 */
    fun localLanAddresses(): List<Inet4Address> {
        val out = LinkedHashSet<Inet4Address>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        for (ni in interfaces) {
            if (runCatching { !ni.isUp || ni.isLoopback || ni.isVirtual }.getOrDefault(true)) continue
            val addrs = runCatching { ni.inetAddresses }.getOrNull() ?: continue
            for (addr in addrs) {
                if (addr is Inet4Address && addr.isSiteLocalAddress) out += addr
            }
        }
        return out.toList()
    }

    /** 首选局域网 IPv4：优先非虚拟网卡（通常 Wi-Fi），给服务绑定与广播用。 */
    fun primaryLanAddress(): Inet4Address? = localLanAddresses().firstOrNull()

    /** 按前缀长度判断两个 IPv4 是否在同一子网；拿不到掩码时按常见 /24 比较。 */
    fun sameSubnet(local: Inet4Address, target: Inet4Address, prefixLength: Int? = null): Boolean {
        if (local.address.size != 4 || target.address.size != 4) return false
        val prefix = (prefixLength ?: 24).coerceIn(0, 32)
        val a = local.address.map { it.toInt() and 0xFF }
        val b = target.address.map { it.toInt() and 0xFF }
        val fullBytes = prefix / 8
        for (i in 0 until fullBytes) if (a[i] != b[i]) return false
        val remain = prefix % 8
        if (remain > 0) {
            val mask = (0xFF shl (8 - remain)) and 0xFF
            if ((a[fullBytes] and mask) != (b[fullBytes] and mask)) return false
        }
        return true
    }

    /**
     * 目标 IPv4 是否与本机任一局域网网卡同子网。
     * 用于换 Wi-Fi 后拦住「拿记忆电视旧 IP 直连」的无意义 TCP 超时与错误提示。
     */
    fun isTargetInLocalSubnet(targetText: String): Boolean {
        val target = parseLanIpv4(targetText) ?: return false
        for (local in localLanAddresses()) {
            val prefix = runCatching {
                NetworkInterface.getByInetAddress(local)?.interfaceAddresses
                    ?.firstOrNull { it.address == local }?.networkPrefixLength?.toInt()
            }.getOrNull()
            if (sameSubnet(local, target, prefix)) return true
        }
        return false
    }

    /** 由本机 IPv4 推算子网定向广播地址；失败时回退受限广播 255.255.255.255。 */
    fun subnetBroadcast(address: Inet4Address): Inet4Address? {
        val ni = runCatching { NetworkInterface.getByInetAddress(address) }.getOrNull() ?: return null
        val mask = runCatching { ni.interfaceAddresses }
            .getOrNull()?.firstOrNull { it.address == address }?.networkPrefixLength ?: return null
        if (mask !in 0..32) return null
        val ip = address.address.map { it.toInt() and 0xFF }
        val prefix = mask / 8
        val bits = mask % 8
        val bytes = ByteArray(4)
        for (i in 0..3) {
            bytes[i] = when {
                i < prefix -> ip[i].toByte()
                i == prefix && bits > 0 -> (ip[i] or (0xFF ushr bits)).toByte()
                else -> 0xFF.toByte()
            }
        }
        return runCatching { InetAddress.getByAddress(bytes) as? Inet4Address }.getOrNull()
    }

    /** 构造一条控制消息信封。 */
    fun envelope(type: Type, data: JSONObject = JSONObject()): JSONObject =
        JSONObject().put("v", VERSION).put("t", type.wire).put("d", data)

    /** 解析控制消息；版本不符或格式错误返回 null（忽略，不抛异常）。 */
    fun decodeEnvelope(bytes: ByteArray): Pair<Type, JSONObject>? {
        if (bytes.isEmpty() || bytes.size > MAX_JSON_BYTES) return null
        val json = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return null
        if (json.optInt("v") != VERSION) return null
        val type = Type.from(json.optString("t")) ?: return null
        val data = json.optJSONObject("d") ?: return null
        return type to data
    }

    @Throws(IOException::class)
    fun writeFrame(out: OutputStream, flags: Int, payload: ByteArray) {
        val baseFlags = flags and FLAG_ENCRYPTED.inv()
        val encrypted = (flags and FLAG_ENCRYPTED) != 0
        val max = (if (baseFlags == FLAG_JSON) MAX_JSON_BYTES else MAX_CHUNK_BYTES) +
            if (encrypted) LanCrypto.OVERHEAD else 0
        if (payload.size > max) throw IOException("帧过大: ${payload.size}")
        val header = ByteArrayOutputStream(9)
        DataOutputStream(header).use {
            it.writeInt(MAGIC)
            it.writeByte(flags)
            it.writeInt(payload.size)
        }
        synchronized(out) {
            out.write(header.toByteArray())
            out.write(payload)
            out.flush()
        }
    }

    /** 读一帧；遇到 EOF 抛 [EOFException]，遇到非法帧抛 [IOException]。 */
    @Throws(IOException::class)
    fun readFrame(input: InputStream): Pair<Int, ByteArray> {
        val head = ByteArray(9)
        val data = DataInputStream(input)
        data.readFully(head)
        val hdr = DataInputStream(java.io.ByteArrayInputStream(head))
        val magic = hdr.readInt()
        if (magic != MAGIC) throw IOException("非法帧魔数")
        val flags = hdr.readUnsignedByte()
        val baseFlags = flags and FLAG_ENCRYPTED.inv()
        val encrypted = (flags and FLAG_ENCRYPTED) != 0
        if (baseFlags != FLAG_JSON && baseFlags != FLAG_FILE_CHUNK) throw IOException("非法帧类型")
        val length = hdr.readInt()
        val max = (if (baseFlags == FLAG_JSON) MAX_JSON_BYTES else MAX_CHUNK_BYTES) +
            if (encrypted) LanCrypto.OVERHEAD else 0
        if (length <= 0 || length > max) throw IOException("非法帧长度: $length")
        val payload = ByteArray(length)
        data.readFully(payload)
        return flags to payload
    }

    /** 明文帧发送；握手完成后所有业务帧必须经 [LanFrameCipher] 加密。 */
    @Throws(IOException::class)
    fun sendPlainJson(out: OutputStream, type: Type, data: JSONObject) {
        writeFrame(out, FLAG_JSON, envelope(type, data).toString().toByteArray(Charsets.UTF_8))
    }

    /** 构造文件块 payload：transferId(8) + seq(4) + data。 */
    fun chunkPayload(transferId: Long, seq: Int, data: ByteArray): ByteArray {
        if (data.size > MAX_CHUNK_DATA) throw IOException("文件块数据过大")
        val out = ByteArrayOutputStream(CHUNK_HEADER_BYTES + data.size)
        DataOutputStream(out).use {
            it.writeLong(transferId)
            it.writeInt(seq)
            it.write(data)
        }
        return out.toByteArray()
    }

    data class FileChunk(val transferId: Long, val seq: Int, val data: ByteArray) {
        companion object {
            fun parse(payload: ByteArray): FileChunk? {
                if (payload.size < CHUNK_HEADER_BYTES || payload.size > MAX_CHUNK_BYTES) return null
                val input = DataInputStream(java.io.ByteArrayInputStream(payload))
                return runCatching {
                    val id = input.readLong()
                    val seq = input.readInt()
                    val data = ByteArray(payload.size - CHUNK_HEADER_BYTES)
                    input.readFully(data)
                    FileChunk(id, seq, data)
                }.getOrNull()
            }
        }
    }

    /** 发现广播与握手共用的设备描述。 */
    data class Device(
        val id: String,
        val name: String,
        val role: Role,
        val tcpPort: Int = 0,
        val address: String = "",
        val lastSeenMs: Long = 0L,
        /** 本机应用版本（随 BEACON/HELLO 广播）；0 表示对端是尚未带版本字段的旧包。 */
        val appVersionCode: Long = 0L,
        val appVersionName: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("name", name).put("role", role.wire)
            .put("port", tcpPort).put("addr", address)
            .put("vcode", appVersionCode).put("ver", appVersionName)

        companion object {
            fun fromJson(json: JSONObject, address: String = "", seenAt: Long = 0L): Device? {
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
                val role = Role.from(json.optString("role")) ?: return null
                return Device(
                    id = id,
                    name = json.optString("name").ifBlank { if (role == Role.TV) "红果电视" else "红果手机" },
                    role = role,
                    tcpPort = json.optInt("port"),
                    address = json.optString("addr").ifBlank { address },
                    lastSeenMs = if (seenAt > 0L) seenAt else json.optLong("ts"),
                    appVersionCode = json.optLong("vcode"),
                    appVersionName = json.optString("ver"),
                )
            }
        }
    }

    /** 把字节数组编码为小写十六进制（SHA-256 摘要）。 */
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    /** 计算字节数组的 SHA-256 十六进制摘要；摘要失败返回空串。 */
    fun sha256Hex(data: ByteArray): String = runCatching {
        hex(MessageDigest.getInstance("SHA-256").digest(data))
    }.getOrDefault("")

    /** 流式计算文件 SHA-256，避免大文件整块读入内存。 */
    fun sha256Hex(file: java.io.File): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().buffered().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        hex(digest.digest())
    }.getOrDefault("")

    /** 安全截断字符串，避免异常报文塞进超长 text。 */
    fun safeText(value: String?, max: Int = 200): String =
        value.orEmpty().trim().take(max).filter { !it.isISOControl() || it == '\n' || it == '\t' }

    fun formatAddress(ip: String, port: Int): String =
        if (ip.contains(":")) "[$ip]:$port" else "$ip:$port".lowercase(Locale.ROOT)
}
