package com.acgcompass.core.network.interceptor

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.toAppError
import com.acgcompass.core.network.BangumiNetworkConfig
import com.acgcompass.core.network.BangumiNetworkConfigProvider
import com.acgcompass.core.network.NetworkCredential
import com.acgcompass.core.network.NetworkCredentialProvider
import com.acgcompass.core.network.NetworkSource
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
 * 第三方地址、用户没同意转发登录凭据时：公共请求拿掉 Token 后照常发出，回来的 401 不能把登录清掉；
 * 已登录时的个人请求不发出，给出明确原因。官方地址上的真 401 仍然按登录过期处理。
 */
class BangumiTokenWithheldTest {
    private lateinit var server: MockWebServer
    private val unauthorizedCalls = AtomicInteger()
    private val notAcceptedHosts = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun strippedTokenUnauthorizedDoesNotClearLogin() {
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED))

        val code = client(official = false, token = "secret").call("/v0/subjects/8")

        assertEquals(HTTP_UNAUTHORIZED, code)
        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals(0, unauthorizedCalls.get())
    }

    @Test
    fun personalRequestIsNotSentToThirdPartyWithoutConsent() {
        val thrown = runCatching { client(official = false, token = "secret").call("/v0/me") }.exceptionOrNull()

        assertTrue("应当以明确原因结束：$thrown", thrown is BangumiTokenWithheldException)
        assertEquals(0, server.requestCount)
        assertEquals(0, unauthorizedCalls.get())
        val error = thrown!!.toAppError()
        assertTrue(error is AppError.Unauthorized)
        assertEquals(TOKEN_WITHHELD_CAUSE, error.cause)
    }

    @Test
    fun collectionWriteIsNotSentToThirdPartyWithoutConsent() {
        val thrown = runCatching {
            client(official = false, token = "secret").call("/v0/users/-/collections/8", method = "PATCH")
        }.exceptionOrNull()

        assertTrue(thrown is BangumiTokenWithheldException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun consentSendsPersonalRequestWithToken() {
        server.enqueue(MockResponse().setBody("{}"))

        client(official = false, token = "secret", consent = true).call("/v0/me")

        assertEquals("Bearer secret", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun notLoggedInPersonalRequestStillGoesOut() {
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED))

        val code = client(official = false, token = null).call("/v0/me")

        assertEquals(HTTP_UNAUTHORIZED, code)
        assertEquals(1, server.requestCount)
        assertEquals(0, unauthorizedCalls.get())
    }

    @Test
    fun officialUnauthorizedStillMeansExpiredLogin() {
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED))

        client(official = true, token = "secret", officialHost = server.hostName).call("/v0/me")

        assertEquals(1, unauthorizedCalls.get())
        assertTrue(notAcceptedHosts.isEmpty())
    }

    @Test
    fun forbiddenNeverClearsLogin() {
        server.enqueue(MockResponse().setResponseCode(HTTP_FORBIDDEN))

        client(official = true, token = "secret", officialHost = server.hostName).call("/v0/me")

        assertEquals(0, unauthorizedCalls.get())
    }

    @Test
    fun proxyDroppingTheTokenIsReportedButLoginStays() {
        // 同意转发后 Token 真的发出去了，但反代没转给 Bangumi，回「need Login」。
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAUTHORIZED).setBody(NEED_LOGIN_BODY))

        client(official = false, token = "secret", consent = true).call("/v0/me")

        assertEquals("Bearer secret", server.takeRequest().getHeader("Authorization"))
        assertEquals(0, unauthorizedCalls.get())
        assertEquals(listOf(server.hostName), notAcceptedHosts.toList())
    }

    @Test
    fun knownNonForwardingProxyNeverGetsTheToken() {
        server.enqueue(MockResponse().setBody("{}"))

        val thrown = runCatching {
            client(official = false, token = "secret", consent = true, notForwarded = true).call("/v0/me")
        }.exceptionOrNull()
        client(official = false, token = "secret", consent = true, notForwarded = true).call("/v0/subjects/8")

        assertEquals(TokenWithheldReason.NOT_FORWARDED, (thrown as BangumiTokenWithheldException).reason)
        assertEquals(TOKEN_NOT_FORWARDED_CAUSE, thrown.toAppError().cause)
        assertEquals(1, server.requestCount)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    private fun client(
        official: Boolean,
        token: String?,
        consent: Boolean = false,
        notForwarded: Boolean = false,
        officialHost: String = "api.bgm.tv",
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
                baseUrl = server.url("/").toString(),
                official = official,
                allowTokenOnNonOfficial = consent,
                tokenNotForwarded = notForwarded,
            )
        }
        return OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(credentials, bangumiOfficialHost = officialHost))
            .addInterceptor(BangumiBaseUrlInterceptor(config))
            .build()
    }

    private fun OkHttpClient.call(path: String, method: String = "GET"): Int {
        val body = if (method == "GET") null else "{}".toRequestBody()
        val request = Request.Builder()
            .url(server.url(path))
            .method(method, body)
            .tag(SourceAuth::class.java, SourceAuths.bangumi)
            .build()
        return newCall(request).execute().use { it.code }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val NEED_LOGIN_BODY = "{\"title\":\"Unauthorized\",\"description\":\"need Login\"}"
    }
}
