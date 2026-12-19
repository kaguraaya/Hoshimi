package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.AppResult
import com.acgcompass.core.network.RequestPriority
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** 合并请求的结果缓存：有效期内复用，过期后重新请求，过期的结果不会一直留着。 */
class RequestCoalescerTest {
    private var now = 0L
    private var fetches = 0
    private val coalescer = RequestCoalescer<String>(ttlMillis = TTL, clock = { now })

    private suspend fun get(key: String, fresh: Boolean = false): AppResult<String> =
        coalescer.get(key, RequestPriority.FOREGROUND, fresh) {
            fetches++
            AppResult.Success("$key#$fetches")
        }

    @Test
    fun reusesResultWithinTtl() = runBlocking {
        assertEquals(AppResult.Success("a#1"), get("a"))
        now = TTL
        assertEquals(AppResult.Success("a#1"), get("a"))
        assertEquals(1, fetches)
    }

    @Test
    fun refetchesAndDropsExpiredResult() = runBlocking {
        get("a")
        now = TTL + 1
        assertEquals(AppResult.Success("a#2"), get("a"))
        assertEquals(1, coalescer.cachedCount)
    }

    @Test
    fun storingNewResultRemovesOtherExpiredOnes() = runBlocking {
        get("a")
        get("b")
        now = TTL / 2
        get("c")
        assertEquals(3, coalescer.cachedCount)

        now = TTL + 1
        get("d")
        // a、b 已过期被删；c 还在有效期内。
        assertEquals(2, coalescer.cachedCount)
        now = TTL + 2
        assertEquals(AppResult.Success("c#3"), get("c"))
    }

    @Test
    fun freshSkipsCacheButStillStores() = runBlocking {
        get("a")
        assertEquals(AppResult.Success("a#2"), get("a", fresh = true))
        assertEquals(AppResult.Success("a#2"), get("a"))
    }

    private companion object {
        const val TTL = 60_000L
    }
}
