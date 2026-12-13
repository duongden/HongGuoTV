// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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

/** 完整复刻 ComponentLicenseDialog 结构：LazyColumn(weight) + 底部关闭按钮，看焦点落点。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class LazyDialogFocusProbe {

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
                val firstItem = remember { FocusRequester() }
                val close = remember { FocusRequester() }
                Column {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        itemsIndexed(listOf("首项AAA", "第二项", "第三项", "第四项")) { i, text ->
                            Text(
                                text,
                                Modifier.fillMaxWidth()
                                    .then(if (i == 0) Modifier.focusRequester(firstItem) else Modifier)
                                    .focusable(),
                            )
                        }
                    }
                    Text("关闭", Modifier.focusRequester(close).focusable())
                }
                LaunchedEffect(Unit) {
                    if (useRetry) {
                        repeat(12) {
                            val ok = runCatching { firstItem.requestFocus() }.getOrDefault(false)
                            results.add(ok)
                            if (ok) return@LaunchedEffect
                            withFrameNanos { }
                        }
                    } else {
                        results.add(runCatching { firstItem.requestFocus() }.getOrDefault(false))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.waitForIdle()
        val focused = mutableListOf<String>()
        compose.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
            .forEach { collectFocused(it, focused) }
        println("LAZY_DIALOG_PROBE $tag | requestFocus()=$results | 获焦=$focused")
    }

    @Test fun singleShot() { run(false, "单次") }
    @Test fun withRetry() { run(true, "跨帧重试") }
}
