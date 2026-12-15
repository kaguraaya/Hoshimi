package com.acgcompass.core.network

import com.acgcompass.core.network.interceptor.RateLimitInterceptor
import com.acgcompass.core.network.interceptor.RateLimiterRegistry
import com.acgcompass.core.network.interceptor.SourceAuth
import com.acgcompass.core.network.interceptor.SourceAuths
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 网络活动记录：用模拟服务器注入成功、缓存命中、429、503、超时、连接失败和限速排队，
 * 检查每次请求记下的结果类型、来源（缓存 / 网络）、能力分类和各能力的最近状态。不访问任何真实服务。
 */
class NetworkActivityInterceptorTest {
    private lateinit var server: MockWebServer
    private val recorder = NetworkActivityRecorder()
    private val events = CopyOnWriteArrayList<NetworkEvent>()
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope.launch { recorder.events.collect { events += it } }
    }

    @After
    fun tearDown() {
        scope.cancel()
        runCatching { server.shutdown() }
    }

    @Test
    fun successIsNetworkAndUpdatesStatus() {
        server.enqueue(MockResponse().setBody("{}"))

        call(client(), "/v0/subjects/8", SourceAuths.bangumi)

        val event = events.single()
        assertEquals(NetworkOutcome.SUCCESS, event.outcome)
        assertEquals(NetworkDelivery.NETWORK, event.delivery)
        assertEquals(NetworkCapability.BANGUMI_PUBLIC, event.capability)
        assertNotNull(recorder.status.value[NetworkCapability.BANGUMI_PUBLIC]?.lastSuccessAt)
    }

    @Test
    fun secondCallServedFromCacheIsMarkedAsCache() {
        server.enqueue(MockResponse().setBody("{}").setHeader("Cache-Control", "max-age=600"))
        val cacheDir = Files.createTempDirectory("http-cache").toFile()
        val cached = client(cache = Cache(cacheDir, CACHE_BYTES))

        call(cached, "/v0/subjects/8", SourceAuths.bangumi)
        call(cached, "/v0/subjects/8", SourceAuths.bangumi)

        assertEquals(listOf(NetworkDelivery.NETWORK, NetworkDelivery.CACHE), events.map { it.delivery })
        assertEquals(1, server.requestCount)
        cacheDir.deleteRecursively()
    }

    @Test
    fun rateLimitedAndUnavailableAreFailures() {
        server.enqueue(MockResponse().setResponseCode(HTTP_TOO_MANY))
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAVAILABLE))

        call(client(), "/anime", SourceAuths.tenrai)
        call(client(), "/anime", SourceAuths.tenrai)

        assertEquals(listOf(NetworkOutcome.RATE_LIMITED, NetworkOutcome.UNAVAILABLE), events.map { it.outcome })
        val status = recorder.status.value[NetworkCapability.TENRAI]
        assertEquals(NetworkOutcome.UNAVAILABLE, status?.lastFailure)
        assertEquals(HTTP_UNAVAILABLE, status?.lastFailureCode)
        assertNull(status?.lastSuccessAt)
    }

    @Test
    fun notFoundIsReachableNotFailure() {
        server.enqueue(MockResponse().setResponseCode(HTTP_NOT_FOUND))

        call(client(), "/v0/subjects/1", SourceAuths.bangumi)

        assertEquals(NetworkOutcome.HTTP_ERROR, events.single().outcome)
        assertNull(recorder.status.value[NetworkCapability.BANGUMI_PUBLIC]?.lastFailureAt)
    }

    @Test
    fun readTimeoutIsRecordedAndRethrown() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val slow = client().newBuilder().readTimeout(SHORT_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

        val thrown = runCatching { call(slow, "/p1/subjects/8/comments", sourceAuth = null) }.exceptionOrNull()
        assertTrue("应当抛出网络异常：$thrown", thrown is IOException)

        val event = events.single()
        assertEquals(NetworkOutcome.TIMEOUT, event.outcome)
        assertEquals(NetworkCapability.BANGUMI_COMMENTS, event.capability)
        assertEquals(NetworkOutcome.TIMEOUT, recorder.status.value[NetworkCapability.BANGUMI_COMMENTS]?.lastFailure)
    }

    @Test
    fun refusedConnectionIsConnectFailure() {
        val url = server.url("/oauth/access_token")
        server.shutdown()

        runCatching { client().newCall(Request.Builder().url(url).build()).execute().close() }

        assertEquals(NetworkOutcome.CONNECT_FAILED, events.single().outcome)
        assertEquals(NetworkCapability.BANGUMI_LOGIN, events.single().capability)
    }

    @Test
    fun rateLimiterQueueTimeIsRecorded() {
        repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
        val registry = RateLimiterRegistry.fromPolicies(
            listOf(RateLimitPolicy(NetworkSource.VNDB, listOf(RateLimiter.Rule(1, QUEUE_WINDOW_MS)))),
        )
        val limited = client(networkInterceptor = RateLimitInterceptor(registry))

        call(limited, "/vn", SourceAuths.NoAuth(NetworkSource.VNDB))
        call(limited, "/vn", SourceAuths.NoAuth(NetworkSource.VNDB))

        assertTrue("第一个请求不用排队：${events[0].queueWaitMs}", events[0].queueWaitMs < QUEUE_WINDOW_MS / 2)
        assertTrue("第二个请求要等限速窗口：${events[1].queueWaitMs}", events[1].queueWaitMs >= QUEUE_WINDOW_MS / 2)
    }

    @Test
    fun probeRequestsCountButDoNotChangeStatus() {
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAVAILABLE))
        val request = Request.Builder().url(server.url("/v0/subjects/8")).networkProbe().build()

        client().newCall(request).execute().close()

        assertTrue(events.single().countOnly)
        assertFalse(recorder.status.value.containsKey(NetworkCapability.BANGUMI_PUBLIC))
    }

    @Test
    fun capabilityClassification() {
        fun tagged(path: String, auth: SourceAuth?): NetworkCapability {
            val builder = Request.Builder().url("https://api.bgm.tv$path")
            auth?.let { builder.tag(SourceAuth::class.java, it) }
            return classifyCapability(builder.build())
        }
        assertEquals(NetworkCapability.BANGUMI_STAFF, tagged("/v0/subjects/8/persons", SourceAuths.bangumi))
        assertEquals(NetworkCapability.BANGUMI_STAFF, tagged("/v0/subjects/8/characters", SourceAuths.bangumi))
        assertEquals(NetworkCapability.BANGUMI_ACCOUNT, tagged("/v0/me", SourceAuths.bangumi))
        assertEquals(NetworkCapability.BANGUMI_ACCOUNT, tagged("/v0/users/-/collections/8", SourceAuths.bangumi))
        assertEquals(NetworkCapability.BANGUMI_PUBLIC, tagged("/v0/search/subjects", SourceAuths.bangumi))
        assertEquals(NetworkCapability.BANGUMI_PUBLIC, tagged("/v0/subjects/8", null))
        assertEquals(NetworkCapability.BANGUMI_COMMENTS, classifyUntagged("next.bgm.tv", "/p1/subjects/8/comments"))
        assertEquals(NetworkCapability.BANGUMI_LOGIN, classifyUntagged("worker.example", "/oauth/authorize"))
        assertEquals(NetworkCapability.OTHER, classifyUntagged("example.com", "/x"))
    }

    @Test
    fun webPageEventsKeepOnlyHostPathAndQueryHash() {
        val event = webPageEvent("https://worker.example/oauth/proxy?code=secret", NetworkOutcome.SUCCESS)

        assertEquals("worker.example", event?.host)
        assertEquals("/oauth/proxy", event?.path)
        assertFalse(event.toString().contains("secret"))
        assertEquals(NetworkDelivery.WEB_PAGE, event?.delivery)
    }

    private fun client(cache: Cache? = null, networkInterceptor: okhttp3.Interceptor? = null): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .addInterceptor(NetworkActivityInterceptor(recorder))
            .retryOnConnectionFailure(false)
        cache?.let(builder::cache)
        networkInterceptor?.let(builder::addNetworkInterceptor)
        return builder.build()
    }

    private fun call(client: OkHttpClient, path: String, sourceAuth: SourceAuth?) = runBlocking {
        val builder = Request.Builder().url(server.url(path))
        sourceAuth?.let { builder.tag(SourceAuth::class.java, it) }
        client.newCall(builder.build()).execute().use { it.body?.string() }
    }

    private companion object {
        const val HTTP_TOO_MANY = 429
        const val HTTP_UNAVAILABLE = 503
        const val HTTP_NOT_FOUND = 404
        const val SHORT_TIMEOUT_MS = 300L
        const val QUEUE_WINDOW_MS = 600L
        const val CACHE_BYTES = 1024L * 1024L
    }
}
