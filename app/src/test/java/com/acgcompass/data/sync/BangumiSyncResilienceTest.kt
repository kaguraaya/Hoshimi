package com.acgcompass.data.sync

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BangumiSyncResilienceTest {
    @Test
    fun retriesTransientFailureUntilSuccess() = runTest {
        var calls = 0
        val result = retryTransient(listOf(10L, 10L)) {
            calls++
            if (calls < 3) AppResult.Failure(AppError.Network()) else AppResult.Success("ok")
        }
        assertEquals(3, calls)
        assertEquals(AppResult.Success("ok"), result)
    }

    @Test
    fun stopsAfterRetriesAreExhausted() = runTest {
        var calls = 0
        val result = retryTransient<String>(listOf(10L, 10L)) {
            calls++
            AppResult.Failure(AppError.Server())
        }
        assertEquals(3, calls)
        assertTrue(result is AppResult.Failure)
    }

    @Test
    fun doesNotRetryAuthFailure() = runTest {
        var calls = 0
        retryTransient<String>(listOf(10L, 10L)) {
            calls++
            AppResult.Failure(AppError.Unauthorized())
        }
        assertEquals(1, calls)
    }

    @Test
    fun classifiesTransientErrors() {
        assertTrue(AppError.Network().isTransient())
        assertTrue(AppError.Server().isTransient())
        assertTrue(AppError.RateLimited().isTransient())
        assertFalse(AppError.Unauthorized().isTransient())
        assertFalse(AppError.NotFound().isTransient())
    }

    @Test
    fun connectionFailureMentionsApiRoute() {
        val hinted = AppError.Network(cause = "无法连接到服务器，请检查网络").withBangumiApiHint()
        assertTrue(hinted.cause.contains("无法连接到服务器"))
        assertTrue(hinted.cause.contains("API 地址"))
        val auth = AppError.Unauthorized()
        assertEquals(auth, auth.withBangumiApiHint())
        assertEquals(auth, auth.withBangumiApiHint(viaRelay = true))
    }

    @Test
    fun timeoutSaysBangumiIsSlowBeforeSuggestingAnotherAddress() {
        val hinted = AppError.Network(cause = "请求超时").withBangumiApiHint()
        assertTrue(hinted.cause.contains("请求超时"))
        assertTrue(hinted.cause.contains("回得太慢"))
        assertFalse(hinted.cause.contains("无法连接"))
        assertTrue(hinted.nextStep.startsWith("稍后再同步"))
        assertTrue(hinted.nextStep.contains("API 地址"))
    }

    @Test
    fun relayFailureDoesNotSuggestChangingTheApiAddress() {
        val hinted = AppError.Network(cause = "请求超时").withBangumiApiHint(viaRelay = true)
        assertTrue(hinted.cause.contains("经登录中转"))
        assertTrue(hinted.cause.contains("和 API 地址设置无关"))
        assertFalse(hinted.nextStep.contains("API 地址"))
    }
}
