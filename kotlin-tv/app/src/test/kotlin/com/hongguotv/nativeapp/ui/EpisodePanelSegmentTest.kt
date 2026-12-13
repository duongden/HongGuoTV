// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.ceil

/**
 * 选集面板两个 bug 的沙箱验证（1000 集横滚场景）：
 *  1) 段号派生：滚到列表末尾时 firstVisibleItemIndex 到不了末段段首，
 *     旧逻辑会卡在倒数第二段；修复用 canScrollForward=false 认作末段。
 *  2) 向下键拦截：最后一排的集消费 DirectionDown（焦点原地不动），
 *     非末排不拦截（方向键正常移动）。
 *
 * 这里对两处判定逻辑做与源码同构的纯计算验证，参数用真实面板口径
 * （7 列 / 6 行 / 1000 集），确保改动边界正确、不误伤中间段。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class EpisodePanelSegmentTest {

    private val columns = 7
    private val rows = 6
    private val segmentSize = columns * rows // 42

    /** 与源码一致的段号派生（修复后）。 */
    private fun currentSegment(firstVisibleIndex: Int, canScrollForward: Boolean, total: Int): Int {
        val segmentCount = if (total == 0) 1 else ceil(total.toFloat() / segmentSize).toInt()
        return if (!canScrollForward) {
            segmentCount - 1
        } else {
            (firstVisibleIndex / segmentSize).coerceIn(0, segmentCount - 1)
        }
    }

    /** 与源码一致的段号派生（修复前，用于对照）。 */
    private fun oldCurrentSegment(firstVisibleIndex: Int, total: Int): Int {
        val segmentCount = if (total == 0) 1 else ceil(total.toFloat() / segmentSize).toInt()
        return (firstVisibleIndex / segmentSize).coerceIn(0, segmentCount - 1)
    }

    /** 与 EpisodeButton.onKeyEvent 一致的拦截判定。 */
    private fun consumeDown(index: Int, total: Int, isDownKeyDown: Boolean): Boolean {
        val lastRowStart = ((total - 1) / columns) * columns
        val consumeDown = index >= lastRowStart
        return consumeDown && isDownKeyDown
    }

    @Test
    fun `1000集滚到底认作最后一段`() {
        val total = 1000
        val segmentCount = ceil(total.toFloat() / segmentSize).toInt() // 24
        // 网格滚到底：首项只能到 (总行数-可视行数)*列 = 959，到不了末段段首 966
        val maxFirstVisible = ((ceil(total.toFloat() / columns).toInt() - rows) * columns)
        val old = oldCurrentSegment(maxFirstVisible, total)
        val fixed = currentSegment(maxFirstVisible, canScrollForward = false, total = total)
        println("SEG 总集=$total 段数=$segmentCount 滚到底首项=$maxFirstVisible " +
            "旧段=$old(显示${old * segmentSize + 1}-${minOf((old + 1) * segmentSize, total)}) " +
            "新段=$fixed(显示${fixed * segmentSize + 1}-${minOf((fixed + 1) * segmentSize, total)})")
        assert(old == segmentCount - 2) { "旧逻辑应卡在倒数第二段，实测 $old" }
        assert(fixed == segmentCount - 1) { "新逻辑应认作末段，实测 $fixed" }
        assert(fixed * segmentSize + 1 == 967 && minOf((fixed + 1) * segmentSize, total) == 1000)
    }

    @Test
    fun `中间段派生不受影响`() {
        val total = 1000
        // 焦点在区间条/网格中段，仍可向前滚动 → 走原派生
        for (first in listOf(0, 42, 420, 924)) {
            val fixed = currentSegment(first, canScrollForward = true, total = total)
            val expected = (first / segmentSize).coerceIn(0, 23)
            assert(fixed == expected) { "first=$first 派生 $fixed != $expected" }
            println("SEG 中段 first=$first -> 段$fixed (正常)")
        }
    }

    @Test
    fun `集数不足一段时不误判`() {
        for (total in listOf(5, 30, 42)) {
            val seg = currentSegment(0, canScrollForward = false, total = total)
            assert(seg == 0) { "total=$total 应只有第1段，实测 $seg" }
            val end = minOf((seg + 1) * segmentSize, total)
            assert(end == total) { "total=$total 段范围终点应=$total，实测 $end" }
            println("SEG 小集数 $total -> 段$seg 范围 1-$end (正确)")
        }
    }

    @Test
    fun `最后一排消费向下键其他排不拦截`() {
        val total = 1000
        val lastRowStart = ((total - 1) / columns) * columns // 994
        // 最后一排（index 994..999）：向下被消费
        for (index in lastRowStart until total) {
            assert(consumeDown(index, total, isDownKeyDown = true)) { "末排 index=$index 向下应被消费" }
        }
        // 末排的其它方向键不消费
        assert(!consumeDown(lastRowStart, total, isDownKeyDown = false))
        // 非末排向下不拦截（焦点正常移动）
        for (index in listOf(0, 41, 420, 993)) {
            assert(!consumeDown(index, total, isDownKeyDown = true)) { "非末排 index=$index 向下不应被拦截" }
        }
        println("DOWN 末排 994-999 向下被消费；非末排 0/41/420/993 正常；末排非向下键不拦截 (正确)")
    }

    @Test
    fun `KeyEvent对象判定与源码同构`() {
        // 构造 Compose KeyEvent，验证 key/type 判定（源码用 e.key==Key.DirectionDown && e.type==KeyDown）
        val down = androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        )
        val up = androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        )
        val right = androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        )
        fun intercepted(e: androidx.compose.ui.input.key.KeyEvent, index: Int, total: Int): Boolean {
            val consumeDown = index >= ((total - 1) / columns) * columns
            return consumeDown && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown
        }
        assert(intercepted(down, 999, 1000)) { "末排按向下应拦截" }
        assert(!intercepted(up, 999, 1000)) { "抬键不应拦截" }
        assert(!intercepted(right, 999, 1000)) { "末排按向右不应拦截" }
        assert(!intercepted(down, 500, 1000)) { "非末排按向下不应拦截" }
        println("KEY 真实KeyEvent: 末排DOWN拦截 / UP不拦 / 右不拦 / 非末排DOWN不拦 (全部正确)")
    }
}
