// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.core.OfficialComment
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * buildReplyTree 回归：纯环（A→B→A）没有任何 root 时，旧实现返回空列表导致整组回复全不显示。
 * 修复后从环中提升一个代表为 root，环内其余节点仍能完整显示且不无限递归。
 */
class ReplyTreeTest {

    private fun c(id: String, parent: String = "") =
        OfficialComment(id = id, text = id, replyToReplyId = parent)

    /** 前序展开所有节点 id（含各层 children），用于断言"整组都显示"。 */
    private fun flatten(nodes: List<ReplyNode>): List<String> =
        nodes.flatMap { listOf(it.comment.id) + flatten(it.children) }

    @Test
    fun pureCycleWithoutRootStillShowsAll() {
        val tree = buildReplyTree(listOf(c("A", "B"), c("B", "A")))
        assertEquals(1, tree.size)
        assertEquals(setOf("A", "B"), flatten(tree).toSet())
    }

    @Test
    fun longerCycleWithoutRootStillShowsAll() {
        val tree = buildReplyTree(listOf(c("A", "B"), c("B", "C"), c("C", "A")))
        assertEquals(1, tree.size)
        assertEquals(setOf("A", "B", "C"), flatten(tree).toSet())
    }

    @Test
    fun normalChainKeepsOrderAndDepth() {
        val tree = buildReplyTree(listOf(c("root"), c("a", "root"), c("b", "a")))
        assertEquals(1, tree.size)
        assertEquals(listOf("root", "a", "b"), flatten(tree))
        assertEquals(1, tree[0].children.size)
        assertEquals(1, tree[0].children[0].children.size)
    }

    @Test
    fun multipleDisjointCyclesEachGetRoot() {
        val tree = buildReplyTree(
            listOf(c("A", "B"), c("B", "A"), c("C", "D"), c("D", "C"))
        )
        assertEquals(2, tree.size)
        assertEquals(setOf("A", "B", "C", "D"), flatten(tree).toSet())
    }

    @Test
    fun realRootWithSeparateCycleBothShown() {
        val tree = buildReplyTree(
            listOf(c("root"), c("a", "root"), c("B", "C"), c("C", "B"))
        )
        assertEquals(setOf("root", "a", "B", "C"), flatten(tree).toSet())
    }

    @Test
    fun selfReferenceNotLost() {
        val tree = buildReplyTree(listOf(c("A", "A")))
        assertEquals(1, tree.size)
        assertEquals(listOf("A"), flatten(tree))
    }

    @Test
    fun emptyInputReturnsEmptyTree() {
        assertEquals(emptyList<ReplyNode>(), buildReplyTree(emptyList()))
    }

    // ---- mergeLocalReplies 回归：官方 reply/list 回读新回复丢 reply_to_reply_id / 审核延迟 ----

    @Test
    fun cloudMissingParentGetsFilledFromLocal() {
        // 云端回读"哈哈"时 reply_to_reply_id 为空，本地记录它是在回复 A。
        val cloud = listOf(c("A"), c("哈哈"))
        val local = mapOf("哈哈" to c("哈哈", "A"))
        val merged = mergeLocalReplies(cloud, local)
        assertEquals("A", merged.first { it.id == "哈哈" }.replyToReplyId)
        // 补全后能正确还原成楼中楼。
        val tree = buildReplyTree(merged)
        assertEquals(1, tree.size)
        assertEquals(listOf("A", "哈哈"), flatten(tree))
    }

    @Test
    fun cloudAlreadyHasParentIsNotOverwritten() {
        // 云端已正确回填父子关系时，本地记录不得覆盖（保留云端权威值）。
        val cloud = listOf(c("A"), c("哈哈", "A"))
        val local = mapOf("哈哈" to c("哈哈", "B"))
        val merged = mergeLocalReplies(cloud, local)
        assertEquals("A", merged.first { it.id == "哈哈" }.replyToReplyId)
    }

    @Test
    fun cloudNotYetReturnedKeepsLocalAtFront() {
        // 审核延迟：云端还没返回新回复，本地条目保留并插到最前，避免"回复了当场不显示"。
        val cloud = listOf(c("A"), c("B"))
        val local = mapOf("哈哈" to c("哈哈", "A"))
        val merged = mergeLocalReplies(cloud, local)
        assertEquals("哈哈", merged.first().id)
        assertEquals(listOf("哈哈", "A", "B"), merged.map { it.id })
    }

    @Test
    fun emptyLocalReturnsCloudUnchanged() {
        val cloud = listOf(c("A"), c("B"))
        assertEquals(cloud, mergeLocalReplies(cloud, emptyMap()))
    }

    @Test
    fun cloudContentWinsOverLocalExceptParent() {
        // 云端正文/点赞等权威字段保留，仅补父子关系。
        val cloudRow = OfficialComment(id = "r", text = "云端正文", likes = 9, replyToReplyId = "")
        val localRow = OfficialComment(id = "r", text = "本地正文", likes = 0, replyToReplyId = "A")
        val merged = mergeLocalReplies(listOf(cloudRow), mapOf("r" to localRow))
        assertEquals("云端正文", merged[0].text)
        assertEquals(9, merged[0].likes)
        assertEquals("A", merged[0].replyToReplyId)
    }
}
