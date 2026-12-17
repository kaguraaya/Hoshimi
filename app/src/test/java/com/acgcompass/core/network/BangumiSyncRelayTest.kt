package com.acgcompass.core.network

import com.acgcompass.core.common.AppError
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BangumiSyncRelayTest {
    @Test
    fun relayBaseIsSameOriginSyncPath() {
        assertEquals(
            "https://relay.example/sync/",
            BangumiSyncRelay.baseFrom("https://relay.example/oauth/?x=1")?.toString(),
        )
        assertEquals(
            "http://10.0.0.2:8787/sync/",
            BangumiSyncRelay.baseFrom(" http://10.0.0.2:8787/oauth ")?.toString(),
        )
        assertNull(BangumiSyncRelay.baseFrom(""))
        assertNull(BangumiSyncRelay.baseFrom("not a url"))
    }

    @Test
    fun onlyWhitelistedPersonalRequestsAreRelayable() {
        assertTrue(BangumiSyncRelay.isRelayable("GET", "/v0/me"))
        assertTrue(BangumiSyncRelay.isRelayable("GET", "/v0/users/some_user.name/collections"))
        assertTrue(BangumiSyncRelay.isRelayable("GET", "/v0/users/someone/collections/12"))
        assertTrue(BangumiSyncRelay.isRelayable("PATCH", "/v0/users/-/collections/12"))
        assertTrue(BangumiSyncRelay.isRelayable("POST", "/v0/users/-/collections/12"))
        assertTrue(BangumiSyncRelay.isRelayable("PATCH", "/v0/users/-/collections/12/episodes"))

        // 公共数据、其它方法、格式不对的 id 都不走中转。
        assertFalse(BangumiSyncRelay.isRelayable("GET", "/v0/subjects/12"))
        assertFalse(BangumiSyncRelay.isRelayable("POST", "/v0/search/subjects"))
        assertFalse(BangumiSyncRelay.isRelayable("GET", "/v0/episodes"))
        assertFalse(BangumiSyncRelay.isRelayable("DELETE", "/v0/users/-/collections/12"))
        assertFalse(BangumiSyncRelay.isRelayable("POST", "/v0/users/-/collections/12/episodes"))
        assertFalse(BangumiSyncRelay.isRelayable("GET", "/v0/users/-/collections/0"))
        assertFalse(BangumiSyncRelay.isRelayable("GET", "/v0/users/someone/collections/12/episodes"))
        assertFalse(BangumiSyncRelay.isRelayable("GET", "/v0/me/"))
        assertFalse(BangumiSyncRelay.isRelayable("PATCH", "/v0/users/someone/collections/12"))
    }

    @Test
    fun rewriteKeepsPathAndQueryUnderSyncPrefix() {
        val relay = "https://relay.example/sync/".toHttpUrl()
        val rewritten = BangumiSyncRelay.rewrite(
            relay,
            "https://api.bgm.tv/v0/users/u/collections?subject_type=2&limit=50&offset=100".toHttpUrl(),
        )
        assertEquals(
            "https://relay.example/sync/v0/users/u/collections?subject_type=2&limit=50&offset=100",
            rewritten.toString(),
        )
        val withPort = BangumiSyncRelay.rewrite(
            "http://localhost:8787/sync/".toHttpUrl(),
            "https://api.bgm.tv/v0/me".toHttpUrl(),
        )
        assertEquals("http://localhost:8787/sync/v0/me", withPort.toString())
    }

    @Test
    fun sourceHeaderIsCaseInsensitive() {
        assertTrue(BangumiSyncRelay.isRelayResponse("Relay"))
        assertTrue(BangumiSyncRelay.isUpstreamResponse("upstream"))
        assertFalse(BangumiSyncRelay.isRelayResponse(null))
        assertFalse(BangumiSyncRelay.isUpstreamResponse("relay"))
    }

    @Test
    fun relayErrorsMapToReadableReasons() {
        val disabled = relayAppError(503, "sync_proxy_disabled")
        assertTrue(disabled is AppError.Unauthorized)
        assertEquals("登录中转服务没有开启个人同步", disabled.cause)

        assertTrue(relayAppError(429, "rate_limited") is AppError.RateLimited)
        assertTrue(relayAppError(504, "upstream_timeout") is AppError.Network)
        assertTrue(relayAppError(502, "upstream_request_failed") is AppError.Server)
        assertTrue(relayAppError(502, null) is AppError.Server)
        assertTrue(relayAppError(403, "client_not_allowed") is AppError.Unauthorized)

        val unknown = relayAppError(400, "query_not_allowed")
        assertTrue(unknown is AppError.Unauthorized)
        assertTrue(unknown.cause.contains("query_not_allowed"))
        assertTrue(relayAppError(404, null).cause.contains("HTTP 404"))
    }
}
