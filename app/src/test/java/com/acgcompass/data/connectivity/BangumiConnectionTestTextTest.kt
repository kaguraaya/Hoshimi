package com.acgcompass.data.connectivity

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 连接测试里 Bangumi 搜索和个人请求那几行的说法：慢不等于连不上，经中转超时不等于登录失效。 */
class BangumiConnectionTestTextTest {
    @Test
    fun searchSuccess() {
        assertEquals("✓ 公共搜索可用", bangumiSearchLine(AppResult.Success(emptyList<Any>())))
    }

    @Test
    fun slowSearchIsNotCalledUnreachable() {
        listOf(null, AppResult.Failure(AppError.Network(cause = "请求超时"))).forEach { search ->
            val line = bangumiSearchLine(search)
            assertTrue(line, line.startsWith("△ 搜索这会儿很慢"))
            assertFalse(line, line.contains("不可访问"))
        }
    }

    @Test
    fun otherSearchFailureShowsTheCause() {
        val line = bangumiSearchLine(AppResult.Failure(AppError.Server(cause = "HTTP 500")))
        assertEquals("△ 搜索没成功：HTTP 500", line)
    }

    @Test
    fun relayTimeoutSaysItIsNotALoginProblem() {
        val line = personalTimeoutLine("用户信息", waitedMillis = 40_000L, viaRelay = true)
        assertTrue(line, line.contains("等了 40 秒"))
        assertTrue(line, line.contains("不是登录失效"))
    }

    @Test
    fun directTimeoutKeepsTheShortForm() {
        assertEquals("✗ 收藏读取：超时（超过 10 秒）", personalTimeoutLine("收藏读取", 10_000L, viaRelay = false))
    }
}
