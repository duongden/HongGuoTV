// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * WatchTimeStore 并发读写与流水上限验证。
 *
 * 覆盖审计指出的两类风险：
 * 1. 播放心跳（addSeconds/settleSession）与统计页读取（dayEntries/dayTypeTotals/rangeSessions 等）
 *    并发时，统一走同一把锁且 load() 读完才发布完成状态，不得抛 ConcurrentModificationException
 *    或读到半加载数据。
 * 2. 会话流水受 [WatchTimeStore.MAX_SESSIONS] 上限约束，避免长期膨胀。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchTimeStoreConcurrencyTest {

    private fun newStore(): WatchTimeStore {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("native-watch-time-v1", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        return WatchTimeStore(ctx)
    }

    private fun series(id: String) = Series(id = id, title = "剧$id")

    @Test
    fun concurrentReadWriteIsSafe() {
        val store = newStore()
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone)
        val now = java.time.LocalDateTime.now(zone)
        val pool = Executors.newFixedThreadPool(6)
        val start = CountDownLatch(1)
        val done = CountDownLatch(6)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        repeat(6) { idx ->
            pool.execute {
                try {
                    start.await()
                    if (idx % 2 == 0) {
                        for (i in 0 until 200) {
                            store.addSeconds(series("s$idx"), 1L, now, flush = false)
                        }
                    } else {
                        for (i in 0 until 200) {
                            store.dayEntries(today)
                            store.dayTypeTotals(today)
                            store.dayTotal(today)
                            store.rangeSessions(today, today)
                            store.dayHourTypeTotals(today)
                            store.rangeEntries(today, today)
                            store.dailyTotals(3, today)
                            store.rangeTypeTotals(today, today)
                            store.rangeTotal(today, today)
                        }
                    }
                } catch (t: Throwable) {
                    errors += t
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("workers finished", done.await(30, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertTrue("no concurrency errors: $errors", errors.isEmpty())
        assertEquals(600L, store.dayTotal(today))
    }

    @Test
    fun sessionsAreCapped() {
        val store = newStore()
        val s = series("cap")
        val base = LocalDate.of(2026, 1, 1)
            .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val cap = 5_000
        for (i in 0 until cap + 50) {
            val startAt = base + i * 1_000L
            store.beginSession(startAt)
            store.settleSession(s, 1L, startAt + 500L)
        }
        val rows = store.rangeSessions(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertEquals(cap, rows.size)
    }
}
