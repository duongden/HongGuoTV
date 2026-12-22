// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LanDiscoveryTest {
    private val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address

    /**
     * 通配监听下能收到发往本机的 BEACON，且设备地址以真实包源 IP 为准，
     * 不被广播 payload 里的 addr 覆盖（多网卡下 payload 的 addr 可能与可达 IP 不符）。
     */
    @Test fun wildcardReceiveAnd_realSourceIpOverridesPayload() {
        val got = CountDownLatch(1)
        var discovered: LanProtocol.Device? = null
        val self = LanProtocol.Device("self", "本机", LanProtocol.Role.PHONE, 9899, "127.0.0.1")
        val discovery = LanDiscovery(
            address = loopback,
            self = self,
            onDevicesChanged = { list ->
                val tv = list.firstOrNull { it.role == LanProtocol.Role.TV }
                if (tv != null) { discovered = tv; got.countDown() }
            },
            allowLoopback = true,
            beaconIntervalMs = 60_000L, // 测试中不主动发心跳，只验证接收
        )
        try {
            val beacon = LanProtocol.envelope(
                LanProtocol.Type.BEACON,
                self.copy(id = "tv-1", name = "客厅电视", role = LanProtocol.Role.TV, tcpPort = 9899)
                    .toJson().put("addr", "9.9.9.9"), // 故意伪造一个不可达地址
            ).toString().toByteArray(Charsets.UTF_8)
            val sender = DatagramSocket()
            sender.use {
                val pkt = DatagramPacket(beacon, beacon.size, loopback, LanProtocol.DISCOVERY_PORT)
                it.send(pkt)
            }
            assertTrue("应在通配监听上收到 BEACON", got.await(3, TimeUnit.SECONDS))
            assertEquals("tv-1", discovered?.id)
            assertEquals("真实包源 IP 应覆盖 payload 的 addr", "127.0.0.1", discovered?.address)
        } finally {
            discovery.close()
        }
    }
}
