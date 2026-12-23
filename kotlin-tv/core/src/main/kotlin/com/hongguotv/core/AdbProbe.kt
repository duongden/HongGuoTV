// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * ADB 5555 端口探测的纯协议层：构造 CNXN 握手段并判别对端回包类型。
 * 不依赖 Android API，便于在 JVM 单元测试中覆盖各类 adbd 与非 ADB 服务。
 */
object AdbProbe {

    enum class Reply { CONFIRMED, NO_REPLY, NOT_ADB }

    /** 构造客户端 CNXN 握手段；adbd 已授权回 CNXN，未授权回 AUTH 挑战。 */
    fun cnxnPacket(payload: String = "host:1.0.0:hongguotv"): ByteArray {
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val crc = CRC32().also { it.update(bytes) }
        return ByteBuffer.allocate(24 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x4E584E43) // "CNXN" 小端
            .putInt(0x01000000) // ADB version
            .putInt(262_144)    // maxdata
            .putInt(0)
            .putInt(bytes.size)
            .putInt(crc.value.toInt())
            .put(bytes)
            .array()
    }

    /**
     * 依据已读到的回包前若干字节判定是否为 adbd。
     * [read] 为实际读取字节数，0 表示 TCP 通但对端未回包（多为主机尚未授权无线调试）。
     */
    fun replyOf(head: ByteArray, read: Int): Reply {
        if (read <= 0) return Reply.NO_REPLY
        val cmd = head.copyOfRange(0, minOf(4, read))
        return when {
            cmd.contentEquals("CNXN".toByteArray(Charsets.UTF_8)) -> Reply.CONFIRMED
            cmd.contentEquals("AUTH".toByteArray(Charsets.UTF_8)) -> {
                // AUTH 包为 4 字节命令 + 4 字节 type + 20 字节数据；只收到命令头也可确认。
                if (read < 8) Reply.CONFIRMED
                else {
                    val type = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (type in 1..3) Reply.CONFIRMED else Reply.NOT_ADB
                }
            }
            else -> Reply.NOT_ADB
        }
    }
}
