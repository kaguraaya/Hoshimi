package com.acgcompass.data.connectivity

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.core.network.NetworkActivityInterceptor
import com.acgcompass.core.network.NetworkActivityRecorder
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.core.network.RetrofitFactory
import com.acgcompass.core.network.graphql.GraphQlClient
import com.acgcompass.data.credential.CredentialStatus
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.RedactedCredentials
import com.acgcompass.data.credential.SecretBundle
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.remote.anilist.AniListApi
import com.acgcompass.data.remote.anilist.AniListRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiApi
import com.acgcompass.data.remote.bangumi.BangumiNextApi
import com.acgcompass.data.remote.bangumi.BangumiOAuthApi
import com.acgcompass.data.remote.bangumi.BangumiOAuthClient
import com.acgcompass.data.remote.bangumi.BangumiOAuthRelaySwitch
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.mal.MalApi
import com.acgcompass.data.remote.mal.MalRemoteDataSource
import com.acgcompass.data.remote.tenrai.TenraiApi
import com.acgcompass.data.remote.tenrai.TenraiRemoteDataSource
import com.acgcompass.data.remote.vndb.VndbApi
import com.acgcompass.data.remote.vndb.VndbRemoteDataSource
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckState
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 网络状况逐项检测：模拟服务器按域名分别返回正常、503、302，检查每项单独成功 / 失败、
 * 登录页只请求第一跳、对照请求不带 Token、未登录时跳过个人同步。所有请求都被转到本地模拟服务器。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkCapabilityCheckerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    private val recorder = NetworkActivityRecorder()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val host = request.getHeader(ORIGINAL_HOST)
                val path = request.path.orEmpty()
                return when {
                    host == "next.bgm.tv" -> MockResponse().setResponseCode(HTTP_UNAVAILABLE)
                    host == "worker.example" ->
                        MockResponse().setResponseCode(HTTP_FOUND).setHeader("Location", "https://worker.example$path")
                    path.startsWith("/v0/subjects/8") -> MockResponse().setBody("{}")
                    else -> MockResponse().setResponseCode(HTTP_NOT_FOUND)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun eachCapabilityPassesOrFailsOnItsOwn() = runBlocking {
        val checker = checker()

        val public = checker.check(NetworkCheckItem.PUBLIC)
        val staff = checker.check(NetworkCheckItem.STAFF)
        val comments = checker.check(NetworkCheckItem.COMMENTS)

        assertEquals(NetworkCheckState.OK, public.state)
        assertEquals("Bangumi 官方", public.route)
        assertEquals(NetworkCheckState.OK, staff.state)
        assertEquals(NetworkCheckState.FAILED, comments.state)
        assertTrue(comments.detail, comments.detail.contains("503"))
        assertEquals("next.bgm.tv", comments.host)
        assertEquals(NetworkOutcome.UNAVAILABLE, recorder.status.value[NetworkCapability.BANGUMI_COMMENTS]?.lastFailure)
        assertTrue(recorder.status.value[NetworkCapability.BANGUMI_PUBLIC]?.lastSuccessAt != null)
    }

    @Test
    fun loginCheckOnlyRequestsTheFirstHop() = runBlocking {
        val result = checker().check(NetworkCheckItem.LOGIN)

        assertEquals(NetworkCheckState.OK, result.state)
        assertEquals("登录中转服务", result.route)
        val workerRequests = seen.filter { it.getHeader(ORIGINAL_HOST) == "worker.example" }
        assertEquals(1, workerRequests.size)
        assertTrue(workerRequests.single().path.orEmpty().startsWith("/oauth/authorize"))
    }

    @Test
    fun alternateAddressIsAnonymousAndCountOnly() = runBlocking {
        val result = checker().check(NetworkCheckItem.ALTERNATE)

        assertEquals(NetworkCheckState.OK, result.state)
        assertEquals("社区反代（第三方）", result.route)
        val request = seen.single()
        assertEquals("bgmapi.anibt.net", request.getHeader(ORIGINAL_HOST))
        assertNull(request.getHeader("Authorization"))
        assertTrue(recorder.status.value.isEmpty())
    }

    @Test
    fun accountIsSkippedWhenNotLoggedIn() = runBlocking {
        val result = checker().check(NetworkCheckItem.ACCOUNT)

        assertEquals(NetworkCheckState.SKIPPED, result.state)
        assertTrue(seen.isEmpty())
    }

    private fun checker(): NetworkCapabilityCheckerImpl {
        val client = OkHttpClient.Builder()
            .addInterceptor(RouteToMockServer(server))
            .addInterceptor(NetworkActivityInterceptor(recorder))
            .build()
        fun retrofit(path: String) = RetrofitFactory.create(server.url(path).toString(), client)
        val settings = SettingsDataStore(context)
        val bangumi = BangumiRemoteDataSource(
            retrofit("/").create(BangumiApi::class.java),
            retrofit("/p1/").create(BangumiNextApi::class.java),
        )
        val oauth = BangumiOAuthClient(
            oauthApi = retrofit("/").create(BangumiOAuthApi::class.java),
            defaultClientId = "client",
            defaultClientSecret = "",
            oauthProxyBaseUrl = "https://worker.example/",
            relaySwitch = BangumiOAuthRelaySwitch.ALWAYS_ON,
        )
        return NetworkCapabilityCheckerImpl(
            client = client,
            bangumi = bangumi,
            oauthClient = oauth,
            anilist = AniListRemoteDataSource(AniListApi(GraphQlClient(client, server.url("/anilist").toString()))),
            tenrai = TenraiRemoteDataSource(retrofit("/tenrai/").create(TenraiApi::class.java)),
            mal = MalRemoteDataSource(retrofit("/mal/").create(MalApi::class.java), NoCredentials),
            vndb = VndbRemoteDataSource(retrofit("/vndb/").create(VndbApi::class.java), settings),
            credentialStore = NoCredentials,
            settingsDataStore = settings,
            recorder = recorder,
            oauthRelayBaseUrl = "https://worker.example/oauth/",
        )
    }

    /** 把所有请求（包括写死的官方地址）转到模拟服务器，原域名放进请求头。 */
    private class RouteToMockServer(private val server: MockWebServer) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val original = chain.request()
            val target = original.url.newBuilder()
                .scheme("http")
                .host(server.hostName)
                .port(server.port)
                .build()
            return chain.proceed(
                original.newBuilder().url(target).header(ORIGINAL_HOST, original.url.host).build(),
            )
        }
    }

    private object NoCredentials : CredentialStore {
        override suspend fun put(source: SourceId, secret: SecretBundle) = Unit
        override suspend fun get(source: SourceId): SecretBundle? = null
        override suspend fun clear(source: SourceId) = Unit
        override suspend fun clearAll() = Unit
        override fun observeStatus(): Flow<Map<SourceId, CredentialStatus>> = flowOf(emptyMap())
        override suspend fun exportRedacted(): RedactedCredentials = RedactedCredentials()
    }

    private companion object {
        const val ORIGINAL_HOST = "X-Original-Host"
        const val HTTP_UNAVAILABLE = 503
        const val HTTP_FOUND = 302
        const val HTTP_NOT_FOUND = 404
    }
}
