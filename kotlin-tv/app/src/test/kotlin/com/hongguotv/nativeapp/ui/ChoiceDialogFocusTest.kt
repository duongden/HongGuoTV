// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hongguotv.nativeapp.ui.components.Choice
import com.hongguotv.nativeapp.ui.components.ChoiceDialog
import com.hongguotv.nativeapp.ui.theme.HongguoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ChoiceDialog 打开时焦点落点的沙箱复现实验（真实 Compose 组合，非纯逻辑模拟）。
 *
 * 根因假设：BoxWithConstraints 是 SubcomposeLayout，其子节点（选项行）在「测量阶段」才
 * 子组合、焦点节点才 attach；而声明在它外层的 LaunchedEffect 在「组合 apply 后」就执行。
 * 修复前用单次 tryRequestFocus()，此刻目标尚未 attach → 请求返回 false → 落空 → 选择条不显示。
 * 修复后跨帧重试，等节点 attach 后落焦成功。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class ChoiceDialogFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<PreviewActivity>()

    private val choices = listOf(
        Choice("a", "选项一"),
        Choice("b", "选项二"),
        Choice("c", "选项三"),
        Choice("d", "选项四"),
        Choice("e", "选项五"),
    )

    private fun isFocused(label: String): Boolean = try {
        compose.onNodeWithText(label).assertIsFocused()
        true
    } catch (e: Throwable) {
        false
    }

    /**
     * 修复后：真实 ChoiceDialog，选中第 3 项（避开 coerceAtLeast(0) 退化到第一项）。
     * 焦点应一次落到「选项三」，无需按任何方向键。
     */
    @Test
    fun fixedDialog_focusesSelectedItemWithoutAnyKey() {
        compose.setContent {
            HongguoTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ChoiceDialog(
                        title = "画质选择",
                        choices = choices,
                        selected = "c",
                        onSelect = {},
                        onDismiss = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.waitForIdle()

        println("RESULT fixedDialog: 选项三 isFocused = ${isFocused("选项三")}")
        // 打开即显示选择条的直接证据
        compose.onNodeWithText("选项三").assertIsFocused()
    }

    /**
     * 对照·修复前：结构相同（Dialog > BoxWithConstraints > verticalScroll > focusable 选项），
     * 用单次请求。记录 requestFocus() 返回值与最终焦点——预期落空。
     */
    @Test
    fun singleShot_losesFocusInSubcomposition() {
        val results = mutableListOf<Boolean>()
        compose.setContent {
            HongguoTheme { ProbeDialog(useRetry = false, results = results) }
        }
        compose.waitForIdle()
        compose.waitForIdle()
        val focused = isFocused("选项三")
        println("RESULT singleShot(修复前): requestFocus()=$results, 最终焦点在选项三=$focused")
    }

    /** 对照·修复后：同样结构，跨帧重试。记录每次返回值——预期第一次 false、后续某次 true。 */
    @Test
    fun retry_winsFocusInSubcomposition() {
        val results = mutableListOf<Boolean>()
        compose.setContent {
            HongguoTheme { ProbeDialog(useRetry = true, results = results) }
        }
        compose.waitForIdle()
        compose.waitForIdle()
        val focused = isFocused("选项三")
        println("RESULT retry(修复后): requestFocus()=$results, 最终焦点在选项三=$focused")
    }

    /** 与 ChoiceDialog 同构的最小探针：BoxWithConstraints 子组合延迟 + 焦点绑第 3 项。 */
    @Suppress("UnusedBoxWithConstraintsScope") // 刻意用 BoxWithConstraints 复现 SubcomposeLayout 延迟，scope 本就不需要读取
    @Composable
    private fun ProbeDialog(useRetry: Boolean, results: MutableList<Boolean>) {
        val target = remember { FocusRequester() }
        Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            BoxWithConstraints {
                Column(
                    Modifier.fillMaxWidth().height(280.dp).verticalScroll(rememberScrollState())
                ) {
                    listOf("选项一", "选项二", "选项三", "选项四", "选项五").forEachIndexed { i, label ->
                        Text(
                            label,
                            Modifier
                                .fillMaxWidth()
                                .then(if (i == 2) Modifier.focusRequester(target) else Modifier)
                                .focusable(),
                        )
                    }
                }
            }
            LaunchedEffect(Unit) {
                if (useRetry) {
                    repeat(12) {
                        val ok = runCatching { target.requestFocus() }.getOrDefault(false)
                        results.add(ok)
                        if (ok) return@LaunchedEffect
                        withFrameNanos { }
                    }
                } else {
                    val ok = runCatching { target.requestFocus() }.getOrDefault(false)
                    results.add(ok)
                }
            }
        }
    }
}
