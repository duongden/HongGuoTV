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
        val tvMessages = java.util.Collections.synchronizedList(mutableListOf<Pair<LanProtocol.Type, JSONObject>>())
        val phoneMessages = java.util.Collections.synchronizedList(mutableListOf<Pair<LanProtocol.Type, JSONObject>>())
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
        val tvSeen = java.util.Collections.synchronizedList(mutableListOf<LanProtocol.Type>())
        val phoneSeen = java.util.Collections.synchronizedList(mutableListOf<LanProtocol.Type>())
        val tvReady = CountDownLatch(4)
        val phoneReady = CountDownLatch(1)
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
            // 电视 → 手机：播放状态
            tv.send("phone-4", LanProtocol.Type.PLAY_STATE, LanModels.Playback("s1", "剧").toJson())
            assertTrue("tv seen=$tvSeen", tvReady.await(3, TimeUnit.SECONDS))
            assertTrue("phone seen=$phoneSeen", phoneReady.await(3, TimeUnit.SECONDS))
            assertTrue(LanProtocol.Type.HANDOFF in tvSeen)
            assertTrue(LanProtocol.Type.COMMAND in tvSeen)
            assertTrue(LanProtocol.Type.DANMAKU in tvSeen)
            assertTrue(LanProtocol.Type.SYNC_DATA in tvSeen)
            assertTrue(LanProtocol.Type.PLAY_STATE in phoneSeen)
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun knownDeviceWithValidSecretSkipsPin() {
        val tvDevice = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-3", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val secret = LanCrypto.randomHex()
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, trustedTokens = mapOf("phone-3" to secret), port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> },
            allowLoopback = true, selfToken = secret, port = 0)
        try {
            val peer = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer))
            assertEquals(1, tv.connectedPeers.size)
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun phoneRejectsForgedTvAck() {
        // 伪电视不知道真实 secret，无法构造能通过手机校验的加密 HELLO_ACK。
        val secret = LanCrypto.randomHex()
        val fakeTvDevice = LanProtocol.Device("tv-fake", "伪电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-fake", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val fakeTv = LanNode(loopback, fakeTvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, trustedTokens = mapOf("phone-fake" to LanCrypto.randomHex()), port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> },
            allowLoopback = true, selfToken = secret, port = 0)
        try {
            val peer = LanProtocol.Device("tv-fake", "伪电视", LanProtocol.Role.TV, fakeTv.tcpPort, "127.0.0.1")
            assertFalse(phone.connectTo(peer))
            assertTrue(phone.connectedPeers.isEmpty())
        } finally {
            phone.close(); fakeTv.close()
        }
    }

    @Test fun forgedDeviceIdWithoutTokenIsRejected() {
        // 电视已信任 phone-3（绑定了 token）；攻击者伪造同一 id 但不持有 token，必须拒绝。
        val tvDevice = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val forgedPhone = LanProtocol.Device("phone-3", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        var boundId: String? = null
        var boundToken: String? = null
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, trustedTokens = mapOf("phone-3" to "real-token"),
            onPairBound = { id, token -> boundId = id; boundToken = token }, port = 0)
        val attacker = LanNode(loopback, forgedPhone, LanProtocol.Role.PHONE, { _, _, _ -> },
            allowLoopback = true, selfToken = "fake-token", port = 0)
        try {
            val peer = LanProtocol.Device("tv-3", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertFalse(attacker.connectTo(peer))
            assertTrue(tv.connectedPeers.isEmpty())
            assertNull(boundId)
            assertNull(boundToken)
        } finally {
            attacker.close(); tv.close()
        }
    }

    @Test fun firstPairBindsSharedSecret() {
        val tvDevice = LanProtocol.Device("tv-5", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-5", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        var boundId: String? = null
        var boundSecret: String? = null
        var phoneSecret: String? = null
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, onPairBound = { id, secret -> boundId = id; boundSecret = secret }, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> },
            onPairResult = { ok, _, info -> if (ok) phoneSecret = info },
            allowLoopback = true, port = 0)
        try {
            val pin = tv.issuePin()
            val peer = LanProtocol.Device("tv-5", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer, pin = pin))
            assertEquals("phone-5", boundId)
            assertNotNull(boundSecret)
            assertEquals(64, boundSecret!!.length)
            assertEquals(boundSecret, phoneSecret)
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun tvRejectsTvPeer() {
        val tvDevice = LanProtocol.Device("tv-6", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val otherTv = LanProtocol.Device("tv-7", "另一台电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        // 伪造 TV 角色的节点：connectTo 本身就会因角色守卫返回 false，握手侧同样拒绝。
        val peer = LanProtocol.Device("tv-6", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
        val fake = LanNode(loopback, otherTv, LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            assertFalse(fake.connectTo(peer, pin = tv.issuePin()))
            assertTrue(tv.connectedPeers.isEmpty())
        } finally {
            fake.close(); tv.close()
        }
    }

    @Test fun rotatedSecretRequiresNewPin() {
        // 模拟「删除信任设备」：手机轮换共享密钥后，旧绑定失效，必须重新输配对码。
        val tvDevice = LanProtocol.Device("tv-rot", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-rot", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        var boundSecret: String? = null
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> },
            allowLoopback = true, onPairBound = { _, secret -> boundSecret = secret }, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> },
            allowLoopback = true, port = 0)
        try {
            val peer = LanProtocol.Device("tv-rot", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer, pin = tv.issuePin()))
            val firstSecret = boundSecret
            assertNotNull(firstSecret)
            phone.setSelfToken(firstSecret!!)
            phone.disconnect("tv-rot")
            assertTrue(phone.connectTo(peer))
            phone.disconnect("tv-rot")
            // 删除信任后换用新密钥：无配对码的免码连接必须被拒。
            phone.setSelfToken(LanCrypto.randomHex())
            assertFalse(phone.connectTo(peer))
            assertTrue(tv.connectedPeers.isEmpty())
            // 重新输电视上的 6 位码后绑定新密钥，恢复免码。
            assertTrue(phone.connectTo(peer, pin = tv.issuePin()))
            assertNotEquals(firstSecret, boundSecret)
            phone.setSelfToken(boundSecret!!)
            phone.disconnect("tv-rot")
            assertTrue(phone.connectTo(peer))
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun oversizedMessageDoesNotKillSession() {
        val tvDevice = LanProtocol.Device("tv-big", "电视", LanProtocol.Role.TV, 0, "127.0.0.1")
        val phoneDevice = LanProtocol.Device("phone-big", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1")
        val tv = LanNode(loopback, tvDevice, LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        val phone = LanNode(loopback, phoneDevice, LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            val pin = tv.issuePin()
            val peer = LanProtocol.Device("tv-big", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1")
            assertTrue(phone.connectTo(peer, pin = pin))
            // 超过单帧上限的单个 JSON 帧必须只发送失败，不能把已建立的会话关掉。
            val huge = JSONObject().put("blob", "x".repeat(LanProtocol.MAX_JSON_BYTES + 1024))
            assertFalse(phone.send("tv-big", LanProtocol.Type.SYNC_DATA, huge))
            Thread.sleep(200)
            assertTrue(phone.connectedPeers.isNotEmpty())
            assertTrue(tv.connectedPeers.isNotEmpty())
            assertTrue(phone.send("tv-big", LanProtocol.Type.NOTICE, JSONObject().put("text", "still-alive")))
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun pinNeverAppearsInPlainHandshake() {
        val pin = "486920"
        val server = java.net.ServerSocket(0, 8, loopback).apply { soTimeout = 3_000 }
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val capture = Thread({
            runCatching {
                val socket = server.accept()
                val (flags, payload) = LanProtocol.readFrame(socket.getInputStream())
                assertEquals(LanProtocol.FLAG_JSON, flags)
                seen += String(payload, Charsets.UTF_8)
                socket.close()
            }
        }, "capture-hello").apply { isDaemon = true; start() }
        val phone = LanNode(loopback,
            LanProtocol.Device("phone-cap", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1"),
            LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            val peer = LanProtocol.Device("tv-cap", "电视", LanProtocol.Role.TV, server.localPort, "127.0.0.1")
            assertFalse(phone.connectTo(peer, pin = pin))
            capture.join(3_000)
            assertEquals(1, seen.size)
            val hello = seen.first()
            assertFalse("配对码不得出现在明文握手包", hello.contains(pin))
            assertFalse("明文握手包不得含 pin 字段", hello.contains("\"pin\""))
            assertTrue("应携带 SPAKE2 公钥 XA", hello.contains("\"xa\""))
        } finally {
            phone.close(); server.close()
        }
    }

    @Test fun concurrentSendsKeepNonceOrder() {
        val threads = 8
        val perThread = 60
        val chunkCount = 20
        val total = threads * perThread
        val received = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val chunks = java.util.Collections.synchronizedList(mutableListOf<LanProtocol.FileChunk>())
        val allDone = CountDownLatch(total + chunkCount)
        val tv = LanNode(loopback,
            LanProtocol.Device("tv-conc", "电视", LanProtocol.Role.TV, 0, "127.0.0.1"),
            LanProtocol.Role.TV,
            onMessage = { t, d, _ ->
                if (t == LanProtocol.Type.NOTICE) { received += d.optString("text"); allDone.countDown() }
            },
            onFileChunk = { c, _ -> chunks += c; allDone.countDown() },
            allowLoopback = true, port = 0)
        val phone = LanNode(loopback,
            LanProtocol.Device("phone-conc", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1"),
            LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            assertTrue(phone.connectTo(
                LanProtocol.Device("tv-conc", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1"),
                pin = tv.issuePin(),
            ))
            val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
            try {
                val futures = (0 until threads).map { t ->
                    pool.submit {
                        repeat(perThread) { i ->
                            assertTrue(phone.send("tv-conc", LanProtocol.Type.NOTICE,
                                JSONObject().put("text", "$t-$i")))
                        }
                    }
                }
                futures.forEach { it.get(10, TimeUnit.SECONDS) }
                repeat(chunkCount) { i ->
                    assertTrue(phone.sendChunk("tv-conc", LanProtocol.FileChunk(42L, i, ByteArray(1024) { i.toByte() })))
                }
            } finally {
                pool.shutdownNow()
            }
            assertTrue("应收齐全部并发帧，timeout received=${received.size} chunks=${chunks.size}",
                allDone.await(10, TimeUnit.SECONDS))
            assertEquals(total, received.size)
            assertEquals(chunkCount, chunks.size)
            assertTrue("会话不得因乱序帧被关闭", phone.connectedPeers.isNotEmpty())
            assertTrue(tv.connectedPeers.isNotEmpty())
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun playStateHeartbeatContinuouslyDelivered() {
        val ticks = 20
        val positions = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val gotAll = CountDownLatch(ticks)
        val tv = LanNode(loopback,
            LanProtocol.Device("tv-hb", "电视", LanProtocol.Role.TV, 0, "127.0.0.1"),
            LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        val phone = LanNode(loopback,
            LanProtocol.Device("phone-hb", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1"),
            LanProtocol.Role.PHONE,
            onMessage = { t, d, _ ->
                if (t == LanProtocol.Type.PLAY_STATE) {
                    positions += d.optLong("positionMs")
                    gotAll.countDown()
                }
            }, allowLoopback = true, port = 0)
        try {
            assertTrue(phone.connectTo(
                LanProtocol.Device("tv-hb", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1"),
                pin = tv.issuePin(),
            ))
            repeat(ticks) { i ->
                assertTrue(tv.send("phone-hb", LanProtocol.Type.PLAY_STATE,
                    JSONObject().put("seriesId", "s1").put("positionMs", (i + 1) * 1_500L).put("durationMs", 60_000L).put("playing", true)))
                Thread.sleep(100)
            }
            assertTrue("position received=${positions.size}", gotAll.await(5, TimeUnit.SECONDS))
            assertEquals((1..ticks).map { it * 1_500L }, positions)
            assertTrue(tv.connectedPeers.isNotEmpty())
            assertTrue(phone.connectedPeers.isNotEmpty())
        } finally {
            phone.close(); tv.close()
        }
    }

    @Test fun backgroundPongTimeoutWidensSocketReadTimeout() {
        val tv = LanNode(loopback,
            LanProtocol.Device("tv-bg", "电视", LanProtocol.Role.TV, 0, "127.0.0.1"),
            LanProtocol.Role.TV, { _, _, _ -> }, allowLoopback = true, port = 0)
        val phone = LanNode(loopback,
            LanProtocol.Device("phone-bg", "手机", LanProtocol.Role.PHONE, 0, "127.0.0.1"),
            LanProtocol.Role.PHONE, { _, _, _ -> }, allowLoopback = true, port = 0)
        try {
            assertTrue(phone.connectTo(
                LanProtocol.Device("tv-bg", "电视", LanProtocol.Role.TV, tv.tcpPort, "127.0.0.1"),
                pin = tv.issuePin(),
            ))
            val foregroundTimeout = LanProtocol.PONG_TIMEOUT_MS + LanProtocol.PING_INTERVAL_MS
            assertEquals(listOf(foregroundTimeout.toInt()), phone.sessionSocketTimeouts())
            // 切后台放宽到 45s：socket 读超时必须同步放宽，否则 20s 就被读超时抢先掐断。
            phone.setPongTimeoutMs(45_000L)
            assertEquals(listOf((45_000L + LanProtocol.PING_INTERVAL_MS).toInt()), phone.sessionSocketTimeouts())
            assertTrue(phone.connectedPeers.isNotEmpty())
            assertTrue(tv.connectedPeers.isNotEmpty())
            // 回前台恢复快速发现真断联。
            phone.setPongTimeoutMs(LanProtocol.PONG_TIMEOUT_MS)
            assertEquals(listOf(foregroundTimeout.toInt()), phone.sessionSocketTimeouts())
        } finally {
            phone.close(); tv.close()
        }
    }
}
