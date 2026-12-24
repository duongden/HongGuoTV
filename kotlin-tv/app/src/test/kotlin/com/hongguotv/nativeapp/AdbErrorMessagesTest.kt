package com.hongguotv.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADB 页面底部提示不得直出英文底层异常，必须给出可行动的中文说明。 */
class AdbErrorMessagesTest {

    private val fallback = "无法连接电视，请确认电视已开启 ADB / 无线调试"
    private val rawKeywords = listOf(
        "failed", "exception", "socket", "connect", "timeout", "refused", "abort",
        "unreachable", "pairing", "broken pipe", "install_failed", "exit=",
    )

    private fun assertNoRawEnglish(text: String) {
        val lower = text.lowercase()
        for (word in rawKeywords) {
            assertFalse("不应直出底层英文「$word」：$text", lower.contains(word))
        }
    }

    @Test
    fun `底层连接异常翻译为中文`() {
        val e = IllegalStateException(
            "failed to connect to /192.168.1.3 (port 5555) from /10.88.62.250 (port 41234) after 2500ms",
        )
        val text = AdbLink.friendlyAdbError(e, fallback)
        assertTrue(text.contains("拒绝") || text.contains("超时"))
        assertNoRawEnglish(text)
    }

    @Test
    fun `常见Socket异常各自对应中文提示`() {
        val cases = mapOf(
            "java.net.SocketTimeoutException: Read timed out" to "超时",
            "java.net.ConnectException: Connection refused" to "拒绝",
            "java.net.SocketException: Connection reset" to "中断",
            "java.net.SocketException: Network is unreachable" to "局域网",
            "java.io.IOException: broken pipe" to "中断",
            "ADB pairing failed with code 1" to "配对",
            "ECONNABORTED" to "中断",
        )
        for ((raw, expected) in cases) {
            val text = AdbLink.friendlyAdbError(IllegalStateException(raw), fallback)
            assertTrue("期望包含「$expected」，实际：$text", text.contains(expected))
            assertNoRawEnglish(text)
        }
    }

    @Test
    fun `本模块中文提示原样保留且未知异常回退中文`() {
        assertEquals(
            "请输入同一局域网的 IPv4 地址，如 192.168.1.3",
            AdbLink.friendlyAdbError(IllegalArgumentException("请输入同一局域网的 IPv4 地址，如 192.168.1.3"), fallback),
        )
        assertEquals(fallback, AdbLink.friendlyAdbError(IllegalStateException("weird internal state"), fallback))
    }

    @Test
    fun `安装失败码翻译为中文`() {
        assertEquals("电视系统拦截了安装校验", AdbLink.friendlyInstallReason("INSTALL_FAILED_VERIFICATION_FAILURE"))
        assertEquals("电视存储空间不足", AdbLink.friendlyInstallReason("INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        assertEquals("电视拒绝执行安装", AdbLink.friendlyInstallReason("exit=1"))
        assertTrue(AdbLink.friendlyInstallReason("some unknown failure").none { it in 'a'..'z' || it in 'A'..'Z' })
    }
}
