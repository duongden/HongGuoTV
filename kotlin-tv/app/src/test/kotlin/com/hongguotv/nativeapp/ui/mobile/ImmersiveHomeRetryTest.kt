// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.nativeapp.ui.data.StartupCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 推荐频道首屏空结果重试决策的边界测试。
 *
 * 对应现象：冷启动进推荐偶发「无内容」，切到真人剧再切回就好了——根因是首拉空直接锁死错误态，
 * 而 LaunchedEffect 只认 channel，用户手动切频道才重新取数。修法是空结果有限次自愈重试。
 */
class ImmersiveHomeRetryTest {

    private fun retry(
        category: StartupCategory,
        attempt: Int,
        loadedEmpty: Boolean = true,
        poolNonEmpty: Boolean = false,
        stillCurrent: Boolean = true,
    ) = shouldRetryRecommendLoad(category, attempt, loadedEmpty, poolNonEmpty, stillCurrent)

    @Test
    fun `推荐首拉空会重试`() {
        assertTrue(retry(StartupCategory.RECOMMEND, attempt = 1))
    }

    @Test
    fun `推荐第二次仍空会再重试`() {
        assertTrue(retry(StartupCategory.RECOMMEND, attempt = 2))
    }

    @Test
    fun `推荐达到次数上限不再重试`() {
        assertFalse(retry(StartupCategory.RECOMMEND, attempt = RECOMMEND_LOAD_MAX_ATTEMPTS))
        assertFalse(retry(StartupCategory.RECOMMEND, attempt = RECOMMEND_LOAD_MAX_ATTEMPTS + 1))
    }

    @Test
    fun `拿到内容不再重试`() {
        assertFalse(retry(StartupCategory.RECOMMEND, attempt = 1, loadedEmpty = false))
    }

    @Test
    fun `池已被后台填上不再重试`() {
        assertFalse(retry(StartupCategory.RECOMMEND, attempt = 1, poolNonEmpty = true))
    }

    @Test
    fun `用户已切走不再重试`() {
        assertFalse(retry(StartupCategory.RECOMMEND, attempt = 1, stillCurrent = false))
    }

    @Test
    fun `非推荐频道一律不重试`() {
        // 真人/漫剧/AI 走分类页，取数即来；空结果交给原有错误态/重拉逻辑，不做退避重试。
        listOf(StartupCategory.SHORT, StartupCategory.COMIC, StartupCategory.AI).forEach { c ->
            assertFalse(retry(c, attempt = 1))
        }
    }
}
