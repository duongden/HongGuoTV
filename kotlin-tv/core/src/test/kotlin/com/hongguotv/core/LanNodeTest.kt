// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LanNodeTest {
    private val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address

    @Test fun pairAndExchangeMessages() {
        val tvMessages = mutableListOf<Pair<LanProtocol.Type, JSONObject>>()
        val phoneMessages = mutableListOf<Pair<LanProtocol.Type, JSONObject>>()
        val tvGotHandoff = CountDownLatch(1)
        val phoneGotState = CountDownLatch(1)
        val tvDevice = LanProtocol.Device("tv-1", "客厅电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-1", "我的手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV,
            onMessage = { t, d, _ -> tvMessages += t to d; if (t == LanProtocol.Type.HANDOFF) tvGotHandoff.countDown() },
            allowLoopback = true, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE,
            onMessage = { t, d, _ -> phoneMessages += t to d; if (t == LanProtocol.Type.PLAY_STATE) phoneGotState.countDown() },
            allowLoopback = true, port = 0)
        try {
            val pin = tv.issuePin()
            assertEquals(6, pin.length)
            val tvPeer = LanProtocol.Device("tv-1", "客厅电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(tvPeer, pin = pin))
            assertTrue(phone.send("tv-1", LanProtocol.Type.HANDOFF, JSONObject().put("seriesId", "s1")))
            assertTrue(tvGotHandoff.await(3, TimeUnit.SECONDS))
            assertTrue(tv.send("phone-1", LanProtocol.Type.PLAY_STATE, JSONObject().put("positionMs", 1234)))
            assertTrue(phoneGotState.await(3, TimeUnit.SECONDS))
            assertEquals("s1", tvMessages.first { it.first == LanProtocol.Type.HANDOFF }.second.optString("seriesId"))
            assertEquals(1234L, phoneMessages.first { it.first == LanProtocol.Type.PLAY_STATE }.second.optLong("positionMs"))
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun wrongPinRejected() {
        val tvDevice = LanProtocol.Device("tv-2", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-2", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            tv.issuePin()
            val peer = LanProtocol.Device("tv-2", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertFalse(phone.connectTo(peer, pin = "000000"))
            assertTrue(tv.connectedPeers.isEmpty())
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun allInteractionMessagesFlow() {
        val tvSeen = mutableListOf<LanProtocol.Type>()
        val phoneSeen = mutableListOf<LanProtocol.Type>()
        val tvReady = CountDownLatch(4)
        val phoneReady = CountDownLatch(2)
        val tvDevice = LanProtocol.Device("tv-4", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-4", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV,
            onMessage = { t, _, _ -> tvSeen += t; tvReady.countDown() }, allowLoopback = true, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE,
            onMessage = { t, _, _ -> phoneSeen += t; phoneReady.countDown() }, allowLoopback = true, port = 0)
        try {
            val pin = tv.issuePin()
            val peer = LanProtocol.Device("tv-4", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer, pin = pin))
            tv.trustDevice("phone-4")
            // 手机 → 电视：4 类消息
            phone.send("tv-4", LanProtocol.Type.HANDOFF, LanModels.handoffJson(LanModels.Playback("s1", "剧"), 1L))
            phone.send("tv-4", LanProtocol.Type.COMMAND, LanModels.Command(LanProtocol.Action.PLAY).toJson())
            phone.send("tv-4", LanProtocol.Type.DANMAKU, LanModels.Danmaku("好看", null, "手机").toJson())
            phone.send("tv-4", LanProtocol.Type.SYNC_DATA, JSONObject().put("favorites", org.json.JSONArray()))
            // 电视 → 手机：播放状态 + 一起看
            tv.send("phone-4", LanProtocol.Type.PLAY_STATE, LanModels.Playback("s1", "剧").toJson())
            tv.send("phone-4", LanProtocol.Type.WATCH_PARTY, LanModels.WatchParty(true, "s1").toJson())
            assertTrue("tv seen=$tvSeen", tvReady.await(3, TimeUnit.SECONDS))
            assertTrue("phone seen=$phoneSeen", phoneReady.await(3, TimeUnit.SECONDS))
            assertTrue(LanProtocol.Type.HANDOFF in tvSeen)
            assertTrue(LanProtocol.Type.COMMAND in tvSeen)
            assertTrue(LanProtocol.Type.DANMAKU in tvSeen)
            assertTrue(LanProtocol.Type.SYNC_DATA in tvSeen)
            assertTrue(LanProtocol.Type.PLAY_STATE in phoneSeen)
            assertTrue(LanProtocol.Type.WATCH_PARTY in phoneSeen)
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun knownDeviceSkipsPin() {
        val tvDevice = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-3", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, trustedDeviceIds = setOf("phone-3"), port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            val peer = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer))
            assertEquals(1, tv.connectedPeers.size)
        } finally {
            phone.close(); tv.close()
        }
    }
}
