package com.acgcompass.core.network.interceptor

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.toAppError
import com.acgcompass.core.network.BangumiNetworkConfig
import com.acgcompass.core.network.BangumiNetworkConfigProvider
import com.acgcompass.core.network.BangumiSyncRelay
import com.acgcompass.core.network.BangumiSyncRelayException
import com.acgcompass.core.network.NetworkCredential
import com.acgcompass.core.network.NetworkCredentialProvider
import com.acgcompass.core.network.NetworkSource
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 开启「经登录中转同步收藏」时：带登录凭据的账号 / 收藏请求改发到中转服务的 `/sync/`，凭据照常带上；
 * 公共请求仍走 API 地址设置（第三方反代、没同意转发时不带 Token）。中转服务自己的错误给出原因、不清登录；
 * 只有中转标明来自 Bangumi 的 401 才算登录过期。
 */
class BangumiSyncRelayRoutingTest {
    private lateinit var api: MockWebServer
    private lateinit var relay: MockWebServer
    private val unauthorizedCalls = AtomicInteger()
    private val notAcceptedHosts = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        api = MockWebServer().apply { start() }
        relay = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        api.shutdown()
        relay.shutdown()
    }

    @Test
    fun personalReadGoesToRelayWithToken() {
        relay.enqueue(MockResponse().setBody("{}"))

        val code = client().call("/v0/me")

        assertEquals(HTTP_OK, code)
        val sent = relay.takeRequest()
        assertEquals("/sync/v0/me", sent.path)
        assertEquals("Bearer secret", sent.getHeader("Authorization"))
        assertEquals(0, api.requestCount)
    }

    @Test
    fun relayedRequestsWaitLongerThanOtherRequests() {
        relay.enqueue(MockResponse().setBody("{}"))
        api.enqueue(MockResponse().setBody("{}"))
        val readTimeouts = CopyOnWriteArrayList<Int>()

        val client = client(readTimeouts = readTimeouts)
        client.call("/v0/me")
        client.call("/v0/subjects/8")

        val expected = listOf(BangumiSyncRelay.READ_TIMEOUT_MILLIS, TimeoutInterceptor.DEFAULT_TIMEOUT_MILLIS)
        assertEquals(expected, readTimeouts)
    }

    @Test
    fun collectionQueryIsKept() {
        relay.enqueue(MockResponse().setBody("{}"))

        client().call("/v0/users/someone/collections?subject_type=2&limit=50&offset=50")

        assertEquals("/sync/v0/users/someone/collections?subject_type=2&limit=50&offset=50", relay.takeRequest().path)
    }

    @Test
    fun writesGoToRelay() {
        relay.enqueue(MockResponse().setResponseCode(HTTP_NO_CONTENT))
        relay.enqueue(MockResponse().setResponseCode(HTTP_NO_CONTENT))

        client().call("/v0/users/-/collections/8", method = "PATCH")
        client().call("/v0/users/-/collections/8/episodes", method = "PATCH")

        assertEquals("/sync/v0/users/-/collections/8", relay.takeRequest().path)
        assertEquals("/sync/v0/users/-/collections/8/episodes", relay.takeRequest().path)
        assertEquals(0, api.requestCount)
    }

    @Test
    fun publicRequestStaysOnConfiguredApiWithoutToken() {
        api.enqueue(MockResponse().setBody("{}"))

        client().call("/v0/subjects/8")

        val sent = api.takeRequest()
        assertEquals("/v0/subjects/8", sent.path)
        assertNull(sent.getHeader("Authorization"))
        assertEquals(0, relay.requestCount)
    }

    @Test
    fun relayOffKeepsOldBehaviour() {
        val thrown = runCatching { client(relayOn = false).call("/v0/me") }.exceptionOrNull()

        assertTrue(thrown is BangumiTokenWithheldException)
        assertEquals(0, relay.requestCount)
        assertEquals(0, api.requestCount)
    }

    @Test
    fun notLoggedInRequestIsNotRelayed() {
        api.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED))

        client(token = null).call("/v0/me")

        assertEquals(1, api.requestCount)
        assertEquals(0, relay.requestCount)
    }

    @Test
    fun relayRejectionCarriesReasonAndKeepsLogin() {
        relay.enqueue(relayError(HTTP_UNAVAILABLE, "sync_proxy_disabled"))

        val thrown = runCatching { client().call("/v0/me") }.exceptionOrNull()

        assertTrue("应当带着中转服务的原因结束：$thrown", thrown is BangumiSyncRelayException)
        assertEquals("sync_proxy_disabled", (thrown as BangumiSyncRelayException).errorCode)
        val error = thrown.toAppError()
        assertTrue(error is AppError.Unauthorized)
        assertEquals("登录中转服务没有开启个人同步", error.cause)
        assertEquals(0, unauthorizedCalls.get())
        assertTrue(notAcceptedHosts.isEmpty())
    }

    @Test
    fun relayOwnUnauthorizedDoesNotClearLogin() {
        relay.enqueue(relayError(HTTP_UNAUTHORIZED, "missing_bearer_token"))

        val thrown = runCatching { client().call("/v0/me") }.exceptionOrNull()

        assertTrue(thrown is BangumiSyncRelayException)
        assertEquals(0, unauthorizedCalls.get())
        assertTrue(notAcceptedHosts.isEmpty())
    }

    @Test
    fun relayRateLimitIsTransient() {
        relay.enqueue(relayError(HTTP_TOO_MANY_REQUESTS, "rate_limited"))

        val thrown = runCatching { client().call("/v0/users/someone/collections") }.exceptionOrNull()

        assertTrue(thrown!!.toAppError() is AppError.RateLimited)
    }

    @Test
    fun upstreamUnauthorizedMeansExpiredLogin() {
        relay.enqueue(
            MockResponse().setResponseCode(HTTP_UNAUTHORIZED)
                .setHeader(BangumiSyncRelay.SOURCE_HEADER, BangumiSyncRelay.SOURCE_UPSTREAM)
                .setBody("{\"title\":\"Unauthorized\"}"),
        )

        val code = client().call("/v0/me")

        assertEquals(HTTP_UNAUTHORIZED, code)
        assertEquals(1, unauthorizedCalls.get())
        assertTrue(notAcceptedHosts.isEmpty())
    }

    @Test
    fun upstreamNotFoundPassesThrough() {
        // 收藏不存在时 Bangumi 回 404，调用方据此改用 POST 新建，不能被当成中转错误。
        relay.enqueue(
            MockResponse().setResponseCode(HTTP_NOT_FOUND)
                .setHeader(BangumiSyncRelay.SOURCE_HEADER, BangumiSyncRelay.SOURCE_UPSTREAM),
        )

        assertEquals(HTTP_NOT_FOUND, client().call("/v0/users/-/collections/8", method = "PATCH"))
    }

    @Test
    fun unlabeledErrorsAreRelayErrors() {
        // 没有来源标记（旧版中转服务、Cloudflare 错误页）：不能当成 Bangumi 的回应。
        // 404 不能被当成「这部没收藏」，401 不能清登录、也不能把中转地址记成「不转发凭据」。
        relay.enqueue(MockResponse().setResponseCode(HTTP_NOT_FOUND))
        relay.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED))
        relay.enqueue(MockResponse().setResponseCode(HTTP_BAD_GATEWAY).setBody("<html>error code: 502</html>"))

        val notFound = runCatching { client().call("/v0/users/someone/collections/8") }.exceptionOrNull()
        val unauthorized = runCatching { client().call("/v0/me") }.exceptionOrNull()
        val badGateway = runCatching { client().call("/v0/me") }.exceptionOrNull()

        assertTrue(notFound is BangumiSyncRelayException)
        assertTrue(notFound!!.toAppError().cause.contains("HTTP 404"))
        assertTrue(unauthorized is BangumiSyncRelayException)
        assertTrue(badGateway!!.toAppError() is AppError.Server)
        assertEquals(0, unauthorizedCalls.get())
        assertTrue(notAcceptedHosts.isEmpty())
    }

    private fun relayError(code: Int, error: String) = MockResponse().setResponseCode(code)
        .setHeader(BangumiSyncRelay.SOURCE_HEADER, BangumiSyncRelay.SOURCE_RELAY)
        .setHeader("Content-Type", "application/json")
        .setBody("{\"error\":\"$error\"}")

    private fun client(
        token: String? = "secret",
        relayOn: Boolean = true,
        readTimeouts: MutableList<Int>? = null,
    ): OkHttpClient {
        val credentials = object : NetworkCredentialProvider {
            override suspend fun get(source: NetworkSource): NetworkCredential? =
                token?.let { NetworkCredential(token = it) }

            override suspend fun onUnauthorized(source: NetworkSource) {
                unauthorizedCalls.incrementAndGet()
            }

            override suspend fun onTokenNotAccepted(source: NetworkSource, host: String) {
                notAcceptedHosts += host
            }
        }
        val config = object : BangumiNetworkConfigProvider {
            override suspend fun get() = BangumiNetworkConfig(
                baseUrl = api.url("/").toString(),
                official = false,
                allowTokenOnNonOfficial = false,
                syncRelayBaseUrl = relay.url("/sync/").toString().takeIf { relayOn },
            )
        }
        val builder = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(credentials, bangumiOfficialHost = "api.bgm.tv"))
            .addInterceptor(BangumiBaseUrlInterceptor(config))
        if (readTimeouts != null) {
            builder.addInterceptor(TimeoutInterceptor())
            builder.addInterceptor { chain ->
                readTimeouts += chain.readTimeoutMillis()
                chain.proceed(chain.request())
            }
        }
        return builder.build()
    }

    private fun OkHttpClient.call(path: String, method: String = "GET"): Int {
        val body = if (method == "GET") null else "{}".toRequestBody()
        val request = Request.Builder()
            .url("https://api.bgm.tv$path")
            .method(method, body)
            .tag(SourceAuth::class.java, SourceAuths.bangumi)
            .build()
        return newCall(request).execute().use { it.code }
    }

    private companion object {
        const val HTTP_OK = 200
        const val HTTP_NO_CONTENT = 204
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_BAD_GATEWAY = 502
        const val HTTP_UNAVAILABLE = 503
    }
}
