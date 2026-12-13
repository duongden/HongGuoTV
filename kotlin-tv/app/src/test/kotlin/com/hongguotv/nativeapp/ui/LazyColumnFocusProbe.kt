// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 验证 LazyColumn 首项焦点：单次请求是否落空、跨帧重试是否成功。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class LazyColumnFocusProbe {

    @get:Rule
    val compose = createAndroidComposeRule<PreviewActivity>()

    private fun collectFocused(node: SemanticsNode, out: MutableList<String>) {
        if (node.config.getOrNull(SemanticsProperties.Focused) == true) {
            out.add(node.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text } ?: "")
        }
        node.children.forEach { collectFocused(it, out) }
    }

    private fun run(useRetry: Boolean, tag: String) {
        val results = mutableListOf<Boolean>()
        compose.setContent {
            Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                val first = remember { FocusRequester() }
                Column {
                    LazyColumn(Modifier.fillMaxWidth().height(200.dp)) {
                        itemsIndexed(listOf("首项AAA", "第二项", "第三项")) { i, text ->
                            Text(
                                text,
                                Modifier
                                    .fillMaxWidth()
                                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                                    .focusable(),
                            )
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    if (useRetry) {
                        repeat(12) {
                            val ok = runCatching { first.requestFocus() }.getOrDefault(false)
                            results.add(ok)
                            if (ok) return@LaunchedEffect
                            withFrameNanos { }
                        }
                    } else {
                        results.add(runCatching { first.requestFocus() }.getOrDefault(false))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.waitForIdle()
        val focused = mutableListOf<String>()
        compose.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
            .forEach { collectFocused(it, focused) }
        val firstFocused = try {
            compose.onNodeWithText("首项AAA").assertIsFocused(); true
        } catch (e: Throwable) { false }
        println("LAZY_PROBE $tag | requestFocus()=$results | 全部获焦=$focused | 首项获焦=$firstFocused")
    }

    @Test fun singleShot() { run(false, "单次(修复前)") }
    @Test fun withRetry() { run(true, "跨帧重试") }
}
