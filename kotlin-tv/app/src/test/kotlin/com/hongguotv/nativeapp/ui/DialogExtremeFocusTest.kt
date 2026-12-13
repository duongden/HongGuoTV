// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.hongguotv.nativeapp.ui.components.Choice
import com.hongguotv.nativeapp.ui.components.ChoiceDialog
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.nativeapp.ui.theme.HongguoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 弹窗焦点的「极端情况」压力测试（真实 Compose 组合，Robolectric）。
 *
 * 目的：验证 ChoiceDialog 的跨帧重试修复（repeat(12)）在边界输入下是否稳健，
 * 以及重试次数是否够用。判定方式沿用全量遍历语义树找 isFocused 节点，
 * 避免按文本匹配时焦点落在父容器造成的误判。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class DialogExtremeFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<PreviewActivity>()

    private fun collectFocused(node: SemanticsNode, out: MutableList<String>) {
        if (node.config.getOrNull(SemanticsProperties.Focused) == true) {
            val t = node.config.getOrNull(SemanticsProperties.Text)
                ?.joinToString("|") { it.text } ?: ""
            out.add(t)
        }
        node.children.forEach { collectFocused(it, out) }
    }

    /** 打开弹窗后遍历所有根窗口，返回获焦节点文本列表。 */
    private fun focusedNow(): List<String> {
        compose.waitForIdle()
        compose.waitForIdle()
        val out = mutableListOf<String>()
        compose.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
            .forEach { collectFocused(it, out) }
        return out
    }

    private fun centered(content: @Composable () -> Unit) {
        compose.setContent {
            HongguoTheme { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() } }
        }
    }

    private fun report(tag: String, expect: String, focused: List<String>) {
        val hit = focused.any { it.contains(expect, ignoreCase = true) }
        println("EXTREME $tag | 获焦=$focused | 期望含'$expect'=$hit | ${if (focused.isEmpty()) "无任何节点获焦⚠" else if (hit) "OK" else "焦点在别处⚠"}")
    }

    // 1) 超长列表（35 项，对应 32 组焦点配色 + 余量），选中最后一项。
    //    焦点必须落到列表末尾项，而不是掉回第一项或「关闭」。
    @Test
    fun longList_lastItemSelected() {
        val all = (1..35).map { Choice("k$it", "选项$it") }
        centered {
            ChoiceDialog(title = "超长列表", choices = all, selected = "k35", onSelect = {}, onDismiss = {})
        }
        report("35项_选中末项", "选项35", focusedNow())
    }

    // 2) 超长列表，选中中间靠后（需要滚动才能看到的项）。
    @Test
    fun longList_middleFarItemSelected() {
        val all = (1..35).map { Choice("k$it", "选项$it") }
        centered {
            ChoiceDialog(title = "超长列表", choices = all, selected = "k28", onSelect = {}, onDismiss = {})
        }
        report("35项_选中第28项", "选项28", focusedNow())
    }

    // 3) selected 的 key 不在列表里 → indexOfFirst=-1 → coerceAtLeast(0) 退化到第一项。
    //    极端输入下不应崩溃、不应落空，焦点应稳妥落在第一项。
    @Test
    fun selectedKeyMissing_fallsBackToFirst() {
        val all = listOf(Choice("a", "选项一"), Choice("b", "选项二"), Choice("c", "选项三"))
        centered {
            ChoiceDialog(title = "无效选中值", choices = all, selected = "不存在", onSelect = {}, onDismiss = {})
        }
        report("selected不存在_退化首项", "选项一", focusedNow())
    }

    // 4) 只有一项：selectedIndex=0，焦点应落这一项。
    @Test
    fun singleChoice() {
        centered {
            ChoiceDialog(
                title = "单项",
                choices = listOf(Choice("only", "唯一选项")),
                selected = "only",
                onSelect = {}, onDismiss = {},
            )
        }
        report("单项列表", "唯一选项", focusedNow())
    }

    // 5) 空列表：没有任何可聚焦选项。记录降级表现——预期焦点落到「关闭」，
    //    这属于合理降级（无选项可落），但不应崩溃或产生异常。
    @Test
    fun emptyChoices() {
        centered {
            ChoiceDialog(title = "空列表", choices = emptyList(), selected = "", onSelect = {}, onDismiss = {})
        }
        val f = focusedNow()
        println("EXTREME 空列表 | 获焦=$f | 合理降级(关闭)=${f.any { it.contains("关闭") }} | 崩溃=false")
    }

    // 6) 旋转变换（rotation=90）：graphicsLayer 只改绘制、不改焦点树，
    //    焦点仍应落在选中项。
    @Test
    fun rotatedDialog() {
        val all = listOf(Choice("a", "选项一"), Choice("b", "选项二"), Choice("c", "选项三"))
        centered {
            ChoiceDialog(
                title = "旋转弹窗", choices = all, selected = "b",
                onSelect = {}, onDismiss = {}, rotation = 90,
            )
        }
        report("rotation90", "选项二", focusedNow())
    }

    // 7) 节点延迟 attach 的边界探针：真实 SubcomposeLayout 只延迟 1~2 帧，
    //    这里人为让 focusable 节点延后 N 帧才进入组合，测 repeat(12) 最多覆盖到
    //    第几帧。一次组合里并行渲染所有探针（每个测试只能 setContent 一次）。
    @Test
    fun retryBudgetBoundary() {
        val delays = listOf(1, 2, 5, 11, 12, 13)
        val resultsPerProbe = delays.map { mutableListOf<Boolean>() }
        compose.setContent {
            HongguoTheme {
                Box(Modifier.fillMaxSize()) {
                    delays.forEachIndexed { i, d -> BudgetProbe(d, resultsPerProbe[i]) }
                }
            }
        }
        compose.waitForIdle()
        compose.waitForIdle()
        delays.forEachIndexed { i, d ->
            val r = resultsPerProbe[i]
            val okCount = r.count { it }
            println("EXTREME 延迟${d}帧 | 请求序列=$r | 成功次数=$okCount | 最终成功=${okCount > 0}")
        }
    }

    /**
     * 最小探针：target 节点在 delayFrames 帧后才挂到 focusRequester 上；
     * 另一个 effect 做与修复代码完全一致的 repeat(12) 跨帧重试。
     */
    @Composable
    private fun BudgetProbe(delayFrames: Int, results: MutableList<Boolean>) {
        val target = remember { FocusRequester() }
        var attached by remember { mutableStateOf(false) }

        // 模拟 SubcomposeLayout 延迟子组合：若干帧后才把 target 节点 attach
        LaunchedEffect(Unit) {
            repeat(delayFrames) { withFrameNanos { } }
            attached = true
        }
        // 与 ChoiceDialog 修复同构：跨帧重试，节点未 attach 时 tryRequestFocus 返回 false
        LaunchedEffect(Unit) {
            repeat(12) {
                val ok = target.tryRequestFocus()
                results.add(ok)
                if (ok) return@LaunchedEffect
                withFrameNanos { }
            }
        }

        Box {
            androidx.compose.material3.Text(
                "目标项",
                Modifier
                    .then(if (attached) Modifier.focusRequester(target) else Modifier)
                    .focusable(),
            )
        }
    }
}
