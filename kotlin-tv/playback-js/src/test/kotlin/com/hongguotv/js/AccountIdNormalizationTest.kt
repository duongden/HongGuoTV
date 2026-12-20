package com.hongguotv.js

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 回归：账号写入接口只认裸数字 id。本机 Series.id 带 "hongguo:" 前缀，
 * 过去直接传给脚本被 identity() 洗成空串，官方判「账号剧集编号无效」，
 * 表现为「本机收藏/历史/进度删了改了，云端却没反应」。
 */
class AccountIdNormalizationTest {
    @Test fun `strip hongguo prefix from account write ids`() {
        assertEquals("7504933578539535385", bareAccountId("hongguo:7504933578539535385"))
        assertEquals("7504933578539535385", bareAccountId("7504933578539535385"))
        assertEquals("7504933578539535385", bareAccountId("  7504933578539535385  "))
    }

    @Test fun `compound hongguo id keeps last numeric segment`() {
        // chapter id 形如 "hongguo:<seriesId>:<videoId>"，账号接口要的是单段 videoId。
        assertEquals("7504947103009868862", bareAccountId("hongguo:7504933578539535385:7504947103009868862"))
        assertEquals("7504947103009868862", bareAccountId("7504933578539535385:7504947103009868862"))
    }
}
