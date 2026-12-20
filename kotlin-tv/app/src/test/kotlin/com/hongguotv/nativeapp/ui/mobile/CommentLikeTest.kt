// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.core.OfficialComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 点赞状态翻转纯函数回归：点亮 +1、取消 -1、likes 不为负，且不改动原条目其它字段。
 */
class CommentLikeTest {

    private fun c(likes: Int, liked: Boolean) =
        OfficialComment(id = "c1", text = "你好", author = "张三", likes = likes, liked = liked)

    @Test
    fun likeFromZeroTurnsOnAndIncrements() {
        val original = c(likes = 0, liked = false)
        val toggled = toggleCommentLike(original)
        assertTrue(toggled.liked)
        assertEquals(1, toggled.likes)
        // 原对象不变
        assertFalse(original.liked)
        assertEquals(0, original.likes)
    }

    @Test
    fun likeFromExistingTurnsOn() {
        val toggled = toggleCommentLike(c(likes = 1555, liked = false))
        assertTrue(toggled.liked)
        assertEquals(1556, toggled.likes)
    }

    @Test
    fun unlikeTurnsOffAndDecrements() {
        val toggled = toggleCommentLike(c(likes = 9, liked = true))
        assertFalse(toggled.liked)
        assertEquals(8, toggled.likes)
    }

    @Test
    fun unlikeNeverGoesNegative() {
        // 脏数据：liked=true 但 likes=0，取消时不能变负
        val toggled = toggleCommentLike(c(likes = 0, liked = true))
        assertFalse(toggled.liked)
        assertEquals(0, toggled.likes)
    }

    @Test
    fun doubleToggleReturnsToOriginal() {
        val original = c(likes = 42, liked = false)
        val twice = toggleCommentLike(toggleCommentLike(original))
        assertEquals(original, twice)
    }

    @Test
    fun otherFieldsPreserved() {
        val toggled = toggleCommentLike(c(likes = 3, liked = false))
        assertEquals("c1", toggled.id)
        assertEquals("你好", toggled.text)
        assertEquals("张三", toggled.author)
    }
}
