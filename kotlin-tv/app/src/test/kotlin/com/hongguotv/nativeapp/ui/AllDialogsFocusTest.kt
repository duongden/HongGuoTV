// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.hongguotv.nativeapp.ui.components.ApiStatusDialog
import com.hongguotv.nativeapp.ui.components.AppDialog
import com.hongguotv.nativeapp.ui.components.ComponentLicenseDialog
import com.hongguotv.nativeapp.ui.components.Choice
import com.hongguotv.nativeapp.ui.components.ChoiceDialog
import com.hongguotv.nativeapp.ui.components.SoftwareInfoDialog
import com.hongguotv.nativeapp.ui.data.ApiStatusState
import com.hongguotv.nativeapp.ui.theme.HongguoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 全项目弹窗「打开即落焦」沙箱实测（真实 Compose 组合）。
 *
 * 判定方法：遍历整个语义树，找出所有 isFocused=true 的节点并打印其文本——
 * 比 onNodeWithText(...).assertIsFocused() 更严谨，因为焦点可能落在父级 focusable 容器上，
 * 而文本在子节点，按文本匹配会误判为「落空」。
 *
 * 风险结构 = 焦点目标位于 SubcomposeLayout（BoxWithConstraints / LazyColumn）延迟子组合
 *            + 单次 requestFocus（无跨帧重试）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class AllDialogsFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<PreviewActivity>()

    /** 递归收集所有获焦节点的文本。 */
    private fun collectFocused(node: SemanticsNode, out: MutableList<String>) {
        val isFocused = node.config.getOrNull(SemanticsProperties.Focused) == true
        if (isFocused) {
            val text = node.config.getOrNull(SemanticsProperties.Text)
                ?.joinToString("|") { it.text } ?: ""
            out.add(text)
        }
        node.children.forEach { collectFocused(it, out) }
    }

    private fun probe(label: String, expectedHint: String) {
        compose.waitForIdle()
        compose.waitForIdle()
        val focused = mutableListOf<String>()
        // Dialog 会产生多个根窗口：用 isRoot() 匹配所有根；Focused 语义只在 merged tree 上
        val rootNodes = compose.onAllNodes(
            androidx.compose.ui.test.isRoot(),
            useUnmergedTree = false,
        ).fetchSemanticsNodes()
        rootNodes.forEach { collectFocused(it, focused) }
        val hit = if (expectedHint.isEmpty()) focused.isNotEmpty() else focused.any { it.contains(expectedHint, ignoreCase = true) }
        println("DIALOG_FOCUS $label | 根数=${rootNodes.size} | 获焦节点文本=$focused | 命中预期'$expectedHint'=$hit | ${if (focused.isEmpty()) "无任何节点获焦⚠" else if (hit) "OK" else "焦点在别处⚠"}")
    }

    private fun centered(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            HongguoTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
            }
        }
    }

    @Test
    fun choiceDialog() {
        centered {
            ChoiceDialog(
                title = "清晰度",
                choices = listOf(Choice("a", "选项一"), Choice("b", "选项二"), Choice("c", "选项三")),
                selected = "c",
                onSelect = {}, onDismiss = {},
            )
        }
        probe("ChoiceDialog(修复后)", "选项三")
    }

    @Test
    fun componentLicenseDialog() {
        centered { ComponentLicenseDialog(onDismiss = {}) }
        probe("ComponentLicenseDialog", "Jetpack Compose")
    }

    @Test
    fun softwareInfoDialog() {
        centered { SoftwareInfoDialog(onDismiss = {}) }
        probe("SoftwareInfoDialog", "非官方声明")
    }

    @Test
    fun appDialog() {
        centered { AppDialog(title = "提示", message = "内容", onConfirm = {}, onDismiss = {}) }
        probe("AppDialog", "确定")
    }

    @Test
    fun apiStatusDialog() {
        centered { ApiStatusDialog(state = ApiStatusState(), onRefresh = {}, onDismiss = {}) }
        probe("ApiStatusDialog", "")
    }
}
