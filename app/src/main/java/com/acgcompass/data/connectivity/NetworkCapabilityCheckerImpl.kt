package com.acgcompass.data.connectivity

import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.BangumiSyncRelay
import com.acgcompass.core.network.NetworkActivityRecorder
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.core.network.NetworkConstants
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.core.network.NetworkSource
import com.acgcompass.core.network.di.BaseOkHttpClient
import com.acgcompass.core.network.interceptor.SourceAuth
import com.acgcompass.core.network.interceptor.SourceAuths
import com.acgcompass.core.network.networkProbe
import com.acgcompass.core.network.outcomeOf
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.SettingsState
import com.acgcompass.data.datastore.bangumiTokenRoute
import com.acgcompass.data.remote.anilist.AniListRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiOAuthClient
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.mal.MalRemoteDataSource
import com.acgcompass.data.remote.tenrai.TenraiRemoteDataSource
import com.acgcompass.data.remote.vndb.VndbRemoteDataSource
import com.acgcompass.domain.connectivity.NetworkCapabilityChecker
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 网络状况页的逐项检测。公共资料、Staff、短评、登录页、另一个 API 地址都用强制联网的匿名 GET
 * （不读 HTTP 缓存、不带 Token），走和日常请求同一个 HTTP 客户端，所以地址改写、限速、记录都一样；
 * 个人同步用正式的 getMe 接口。每项单独计时、单独失败。
 */
@Singleton
@Suppress("LongParameterList", "TooManyFunctions")
class NetworkCapabilityCheckerImpl @Inject constructor(
    @BaseOkHttpClient private val client: OkHttpClient,
    private val bangumi: BangumiRemoteDataSource,
    private val oauthClient: BangumiOAuthClient,
    private val anilist: AniListRemoteDataSource,
    private val tenrai: TenraiRemoteDataSource,
    private val mal: MalRemoteDataSource,
    private val vndb: VndbRemoteDataSource,
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
    private val recorder: NetworkActivityRecorder,
    @Named("bangumiOAuthProxyBaseUrl") oauthRelayBaseUrl: String,
) : NetworkCapabilityChecker {

    /** 这个安装包的同步中转地址；没有登录中转服务时为 null，也就不检测这一项。 */
    private val syncRelayBase: HttpUrl? = BangumiSyncRelay.baseFrom(oauthRelayBaseUrl)

    private val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).followSslRedirects(false).cache(null).build()
    }

    override suspend fun items(): List<NetworkCheckItem> = buildList {
        addAll(
            listOf(
                NetworkCheckItem.PUBLIC,
                NetworkCheckItem.STAFF,
                NetworkCheckItem.COMMENTS,
                NetworkCheckItem.LOGIN,
                NetworkCheckItem.ACCOUNT,
            ),
        )
        if (syncRelayBase != null) add(NetworkCheckItem.SYNC_RELAY)
        add(NetworkCheckItem.ALTERNATE)
        if (settingsDataStore.anilistEnabled.first()) add(NetworkCheckItem.ANILIST)
        if (settingsDataStore.jikanEnabled.first()) add(NetworkCheckItem.TENRAI)
        if (mal.isEnabled()) add(NetworkCheckItem.MAL)
        if (settingsDataStore.vndbEnabled.first()) add(NetworkCheckItem.VNDB)
    }

    override suspend fun check(item: NetworkCheckItem): NetworkCheckResult {
        val settings = runCatchingCancellable { settingsDataStore.settings.first() }.getOrElse { SettingsState() }
        // 经登录中转读账号信息时，中转服务还要再等 Bangumi（单个请求最多等 35 秒），这一项跟着放宽。
        val relayedAccount = item == NetworkCheckItem.ACCOUNT && settings.bangumiSyncViaRelay && syncRelayBase != null
        val limit = if (relayedAccount) RELAY_CHECK_TIMEOUT_MS else CHECK_TIMEOUT_MS
        val timeoutText = if (relayedAccount) RELAY_TIMEOUT_TEXT else TIMEOUT_TEXT
        return withTimeoutOrNull(limit) { runCheck(item, settings) }
            ?: NetworkCheckResult(item, NetworkCheckState.FAILED, timeoutText)
    }

    private suspend fun runCheck(item: NetworkCheckItem, settings: SettingsState): NetworkCheckResult = when (item) {
        NetworkCheckItem.PUBLIC -> bangumiGet(item, settings, "v0/subjects/$PROBE_SUBJECT_ID")
        NetworkCheckItem.STAFF -> bangumiGet(item, settings, "v0/subjects/$PROBE_SUBJECT_ID/persons")
        NetworkCheckItem.COMMENTS -> probe(
            item = item,
            url = "${NetworkConstants.BANGUMI_NEXT_BASE_URL}subjects/$PROBE_SUBJECT_ID/comments?limit=1&offset=0",
            route = "Bangumi 官方（固定直连，不跟随 API 地址设置）",
        )
        NetworkCheckItem.LOGIN -> checkLogin()
        NetworkCheckItem.ACCOUNT -> checkAccount(settings)
        NetworkCheckItem.SYNC_RELAY -> checkSyncRelay(settings)
        NetworkCheckItem.ALTERNATE -> checkAlternate(settings)
        NetworkCheckItem.ANILIST -> searchProbe(item) { anilist.searchMedia(keyword = PROBE_KEYWORD) }
        NetworkCheckItem.TENRAI -> searchProbe(item) { tenrai.searchAnime(keyword = PROBE_KEYWORD, limit = 1) }
        NetworkCheckItem.MAL -> searchProbe(item) { mal.searchAnime(keyword = PROBE_KEYWORD, limit = 1) }
        NetworkCheckItem.VNDB -> searchProbe(item) { vndb.searchVn(keyword = PROBE_KEYWORD) }
    }

    /** 走当前 Bangumi API 地址的匿名 GET：带 Bangumi 标记（地址改写、限速照常），但不注入 Token。 */
    private suspend fun bangumiGet(item: NetworkCheckItem, settings: SettingsState, path: String): NetworkCheckResult =
        probe(
            item = item,
            url = NetworkConstants.BANGUMI_BASE_URL + path,
            route = bangumiRoute(settings),
            hostOverride = settings.bangumiApiBaseUrl.toHttpUrlOrNull()?.host,
            sourceAuth = SourceAuths.NoAuth(NetworkSource.BANGUMI),
        )

    /**
     * 登录页：只请求授权地址的第一跳、不跟随跳转。经登录中转服务时，第一跳由中转服务自己回应，
     * 不会去请求 bgm.tv；这个探测请求也不共享应用内浏览器的 Cookie，不影响登录。
     */
    private suspend fun checkLogin(): NetworkCheckResult {
        val url = if (oauthClient.isAvailable()) {
            (oauthClient.buildAuthorizeUrl(state = "network-check") as? AppResult.Success)?.data?.authorizeUrl
        } else {
            null
        }
        return when {
            !oauthClient.isAvailable() -> NetworkCheckResult(
                NetworkCheckItem.LOGIN,
                NetworkCheckState.SKIPPED,
                "这个版本没有内置一键登录，可以在设置里手动填 Token。",
            )
            url == null -> NetworkCheckResult(NetworkCheckItem.LOGIN, NetworkCheckState.SKIPPED, "没能生成登录地址，跳过。")
            else -> probeLogin(url)
        }
    }

    private suspend fun probeLogin(url: String): NetworkCheckResult {
        val viaRelay = oauthClient.usesProxy()
        val result = probe(
            item = NetworkCheckItem.LOGIN,
            url = url,
            route = if (viaRelay) "登录中转服务" else "Bangumi 官方",
            httpClient = noRedirectClient,
            okWhen = { code -> code < HTTP_SERVER_ERROR },
        )
        return if (result.state == NetworkCheckState.OK && viaRelay) {
            result.copy(detail = result.detail + "。登录页由中转服务从 bgm.tv 取回，第一次打开可能要多等几秒。")
        } else {
            result
        }
    }

    private suspend fun checkAccount(settings: SettingsState): NetworkCheckResult {
        val loggedIn = runCatchingCancellable {
            credentialStore.observeStatus().first()[SourceId.BANGUMI]?.configured == true
        }.getOrDefault(false)
        return when {
            !loggedIn -> NetworkCheckResult(
                NetworkCheckItem.ACCOUNT,
                NetworkCheckState.SKIPPED,
                "还没登录 Bangumi，跳过。不登录也能搜索、评分、生成口味画像和看推荐。",
            )
            settings.bangumiTokenRoute() == BangumiTokenRoute.NOT_FORWARDED -> NetworkCheckResult(
                NetworkCheckItem.ACCOUNT,
                NetworkCheckState.SKIPPED,
                "现在用的地址不会把登录凭据转给 Bangumi，个人同步经它用不了，跳过。要同步收藏需要能直连官方地址。",
                route = bangumiRoute(settings),
            )
            settings.bangumiTokenRoute() == BangumiTokenRoute.NOT_CONSENTED -> NetworkCheckResult(
                NetworkCheckItem.ACCOUNT,
                NetworkCheckState.SKIPPED,
                "现在用的是第三方地址，你没有同意经它发送 Token，所以个人同步不会走这个地址，跳过。",
                route = bangumiRoute(settings),
            )
            else -> probeAccount(settings)
        }
    }

    private suspend fun probeAccount(settings: SettingsState): NetworkCheckResult {
        val item = NetworkCheckItem.ACCOUNT
        val started = System.currentTimeMillis()
        val viaRelay = settings.bangumiSyncViaRelay && syncRelayBase != null
        val host = if (viaRelay) syncRelayBase?.host else settings.bangumiApiBaseUrl.toHttpUrlOrNull()?.host
        val route = if (viaRelay) RELAY_ACCOUNT_ROUTE else bangumiRoute(settings)
        return when (val me = bangumi.getMe()) {
            is AppResult.Success -> NetworkCheckResult(
                item,
                NetworkCheckState.OK,
                "Token 有效（@${me.data.username.ifBlank { me.data.nickname }}），${elapsedText(started)}",
                host = host,
                route = route,
                durationMs = System.currentTimeMillis() - started,
            )
            is AppResult.Failure -> NetworkCheckResult(
                item,
                NetworkCheckState.FAILED,
                failureText(NetworkCapability.BANGUMI_ACCOUNT, started, me.error.cause),
                host = host,
                route = route,
            )
        }
    }

    /**
     * 个人同步中转：只问中转服务的 `/health`（不带 Token、不经过 Bangumi），看它在不在线、有没有开启个人同步。
     */
    private suspend fun checkSyncRelay(settings: SettingsState): NetworkCheckResult {
        val item = NetworkCheckItem.SYNC_RELAY
        val base = syncRelayBase
            ?: return NetworkCheckResult(item, NetworkCheckState.SKIPPED, "这个版本没有登录中转服务，跳过。")
        val request = Request.Builder()
            .url(base.resolve("/health") ?: base)
            .get()
            .cacheControl(CacheControl.FORCE_NETWORK)
            .networkProbe()
            .build()
        val started = System.currentTimeMillis()
        val result = try {
            client.await(request).use { response ->
                if (response.isSuccessful) {
                    val health = response.body?.string().orEmpty()
                    syncRelayResult(health, settings.bangumiSyncViaRelay, elapsedText(started))
                        .copy(durationMs = System.currentTimeMillis() - started)
                } else {
                    NetworkCheckResult(item, NetworkCheckState.FAILED, httpFailureText(response.code))
                }
            }
        } catch (error: IOException) {
            NetworkCheckResult(item, NetworkCheckState.FAILED, outcomeOf(error).label)
        }
        return result.copy(host = base.host, route = RELAY_ROUTE)
    }

    /** 另一个 API 地址：当前是官方就试社区反代，反过来试官方。只做匿名 GET，不带 Token，也不自动切换。 */
    private suspend fun checkAlternate(settings: SettingsState): NetworkCheckResult {
        val (base, route) = if (settings.isBangumiOfficialApi) {
            SettingsState.COMMUNITY_PROXY_BANGUMI_API_BASE_URL to "社区反代（第三方）"
        } else {
            NetworkConstants.BANGUMI_BASE_URL to "Bangumi 官方"
        }
        return probe(
            item = NetworkCheckItem.ALTERNATE,
            url = "${base}v0/subjects/$PROBE_SUBJECT_ID",
            route = route,
            markAsProbe = true,
        )
    }

    private suspend fun searchProbe(item: NetworkCheckItem, call: suspend () -> AppResult<*>): NetworkCheckResult {
        val started = System.currentTimeMillis()
        return when (val result = runCatchingCancellable { call() }.getOrNull()) {
            is AppResult.Success -> NetworkCheckResult(
                item,
                NetworkCheckState.OK,
                "用时 ${elapsedText(started)}",
                durationMs = System.currentTimeMillis() - started,
            )
            is AppResult.Failure -> NetworkCheckResult(
                item,
                NetworkCheckState.FAILED,
                failureText(item.capability, started, result.error.cause),
            )
            null -> NetworkCheckResult(item, NetworkCheckState.FAILED, "网络错误")
        }
    }

    @Suppress("LongParameterList")
    private suspend fun probe(
        item: NetworkCheckItem,
        url: String,
        route: String?,
        hostOverride: String? = null,
        sourceAuth: SourceAuth? = null,
        httpClient: OkHttpClient = client,
        markAsProbe: Boolean = false,
        okWhen: (Int) -> Boolean = { code -> code in HTTP_OK_RANGE },
    ): NetworkCheckResult {
        val builder = Request.Builder().url(url).get().cacheControl(CacheControl.FORCE_NETWORK)
        sourceAuth?.let { builder.tag(SourceAuth::class.java, it) }
        if (markAsProbe) builder.networkProbe()
        val request = builder.build()
        val host = hostOverride ?: request.url.host
        val started = System.currentTimeMillis()
        return try {
            httpClient.await(request).use { response ->
                if (okWhen(response.code)) {
                    NetworkCheckResult(
                        item,
                        NetworkCheckState.OK,
                        "用时 ${elapsedText(started)}",
                        host = host,
                        route = route,
                        durationMs = System.currentTimeMillis() - started,
                    )
                } else {
                    NetworkCheckResult(item, NetworkCheckState.FAILED, httpFailureText(response.code), host, route)
                }
            }
        } catch (error: IOException) {
            NetworkCheckResult(item, NetworkCheckState.FAILED, outcomeOf(error).label, host, route)
        }
    }

    /** 失败说明：优先用这次检测期间网络记录里的失败类型（超时 / 连接失败 / 状态码），没有再用错误信息。 */
    private fun failureText(capability: NetworkCapability?, startedAt: Long, fallback: String): String {
        val status = capability?.let { recorder.status.value[it] }
        val recent = status?.takeIf { (it.lastFailureAt ?: 0L) >= startedAt }
        return when {
            recent?.lastFailure == null -> fallback.ifBlank { "连接失败" }
            recent.lastFailureCode != null -> httpFailureText(recent.lastFailureCode)
            else -> recent.lastFailure.label
        }
    }

    private fun httpFailureText(code: Int): String = when (outcomeOf(code)) {
        NetworkOutcome.RATE_LIMITED -> "请求太频繁，服务器让稍后再试（HTTP 429）"
        NetworkOutcome.UNAVAILABLE -> "服务暂时不可用（HTTP 503）"
        NetworkOutcome.UNAUTHORIZED -> "没有权限（HTTP $code）"
        else -> "服务器返回错误（HTTP $code）"
    }

    private fun bangumiRoute(settings: SettingsState): String = when {
        settings.isBangumiOfficialApi -> "Bangumi 官方"
        settings.bangumiApiBaseUrl.trimEnd('/') in COMMUNITY_BANGUMI_URLS -> "社区反代（第三方）"
        else -> "自定义地址"
    }

    private fun elapsedText(started: Long): String = "${System.currentTimeMillis() - started} 毫秒"

    private companion object {
        const val CHECK_TIMEOUT_MS = 12_000L
        const val TIMEOUT_TEXT = "超时（超过 12 秒没有回应）"
        const val RELAY_CHECK_TIMEOUT_MS = 40_000L
        const val RELAY_TIMEOUT_TEXT = "超时（等了 40 秒没有结果，多半是 Bangumi 官方接口这会儿很慢，不是登录失效）"
        const val HTTP_SERVER_ERROR = 500
        val HTTP_OK_RANGE = 200..299

        /** 探测用的条目：一部长期存在、有 Staff 和短评的 TV 动画。 */
        const val PROBE_SUBJECT_ID = 8
        const val PROBE_KEYWORD = "fate"
        val COMMUNITY_BANGUMI_URLS = setOf("https://bgmapi.anibt.net", "https://api.bangumi.one")
        const val RELAY_ROUTE = "登录中转服务"
        const val RELAY_ACCOUNT_ROUTE = "登录中转服务（转交 Bangumi 官方）"
    }
}

/** 异步执行请求，协程取消时同时取消请求。 */
internal suspend fun OkHttpClient.await(request: Request): Response = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        },
    )
}

/**
 * 中转服务 `/health` 的回答 → 检测结果。回答里写着 `sync=on` / `sync=off`；旧版本没有这一段，说明不支持个人同步。
 * [enabled] 是用户有没有打开「经登录中转同步收藏」。
 */
internal fun syncRelayResult(health: String, enabled: Boolean, elapsed: String): NetworkCheckResult {
    val item = NetworkCheckItem.SYNC_RELAY
    return when {
        "sync=on" in health && enabled -> NetworkCheckResult(item, NetworkCheckState.OK, "在线，已开启个人同步（$elapsed）")
        "sync=on" in health -> NetworkCheckResult(
            item,
            NetworkCheckState.OK,
            "在线，可以经它同步收藏（$elapsed）；你还没打开「设置 → 数据源 → Bangumi」里的「经登录中转同步收藏」",
        )
        "sync=off" in health && enabled -> NetworkCheckResult(
            item,
            NetworkCheckState.FAILED,
            "中转服务在线，但它没有开启个人同步，经它同步收藏会失败；可以先关掉「经登录中转同步收藏」",
        )
        "sync=off" in health -> NetworkCheckResult(
            item,
            NetworkCheckState.SKIPPED,
            "中转服务在线，但没有开启个人同步（你也没打开这个选项），跳过。",
        )
        enabled -> NetworkCheckResult(item, NetworkCheckState.FAILED, "中转服务的版本不支持个人同步，经它同步收藏会失败")
        else -> NetworkCheckResult(item, NetworkCheckState.SKIPPED, "中转服务的版本不支持个人同步，跳过。")
    }
}
