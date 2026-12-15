package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.asException
import com.acgcompass.core.common.runCatchingApp
import com.acgcompass.core.network.HttpErrorMapper
import com.acgcompass.core.network.NetworkConstants
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Response

/**
 * Bangumi OAuth2 授权码流程客户端。Bangumi 不支持 PKCE，必须提供 `client_id` 和 `client_secret`。
 * 应用凭据仅来自 BuildConfig，由本地或 CI 构建配置注入。
 *
 * 职责：
 * 1. [buildAuthorizeUrl]：使用构建时注入的 App ID（`clientId`），
 *    拼接授权 URL（在应用内 WebView 打开，回调地址固定 [NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI]）。
 * 2. [exchangeCode] / [refreshToken]：调用 [BangumiOAuthApi] 令牌端点换取 / 续期 token。
 *
 * **启用门控**：未配置 App ID / Secret 时直接以 [AppError.Unauthorized] 短路，**不发请求**。
 *
 * **安全约束**：本类不持久化任何凭据；token 交换结果由调用方写回加密凭据存储，
 * 绝不记录日志 / 写入 Room / 默认备份。`state` 校验、token 落盘由更高层（授权流程）负责。
 */
@Singleton
class BangumiOAuthClient @Inject constructor(
    private val oauthApi: BangumiOAuthApi,
    @Named("bangumiDefaultClientId") private val defaultClientId: String,
    @Named("bangumiDefaultClientSecret") private val defaultClientSecret: String,
    @Named("bangumiOAuthProxyBaseUrl") private val oauthProxyBaseUrl: String,
    private val relaySwitch: BangumiOAuthRelaySwitch,
) {

    /** 一键登录现在能不能用：有 App ID，并且（中转服务可用且用户允许）或者构建带了密钥。 */
    fun isAvailable(): Boolean =
        defaultClientId.isNotBlank() && (proxyUrl(relaySwitch.enabled()) != null || defaultClientSecret.isNotBlank())

    /** 构建里配置的登录中转服务地址（HTTPS 才算）；用户是否允许使用另看 [BangumiOAuthRelaySwitch]。 */
    private val configuredRelay: HttpUrl? = oauthProxyBaseUrl.trim().takeIf(String::isNotEmpty)
        ?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps }
        ?.let { parsed ->
            val path = parsed.encodedPath.trimEnd('/')
            if (path.isEmpty() || path == "/") parsed.newBuilder().addPathSegment("oauth").build() else parsed
        }

    /** 构建里配置了登录中转服务。 */
    val relayConfigured: Boolean get() = configuredRelay != null

    /** 续期能不能做：和 [isAvailable] 一样按用户当前的选择判断，不能做时调用方直接跳过，不当成凭据失效。 */
    suspend fun canRefresh(): Boolean =
        defaultClientId.isNotBlank() && (proxyUrl(relaySwitch.current()) != null || defaultClientSecret.isNotBlank())

    /** 一次授权请求的非敏感产物：授权 URL + 防 CSRF `state`（调用方在回调时校验）。 */
    data class AuthorizationRequest(
        val authorizeUrl: String,
        val state: String,
    )

    /**
     * 构造授权 URL（`GET {oauthBase}authorize?...`），由调用方在 WebView 打开。
     *
     * @param state 防 CSRF 随机串（调用方生成并在回调时校验）。
     * @return [AppResult.Success] 携带 [AuthorizationRequest]；未配置 App ID 时
     *   [AppResult.Failure] 携带 [AppError.Unauthorized]（引导用户到设置页填写）。
     */
    suspend fun buildAuthorizeUrl(state: String): AppResult<AuthorizationRequest> = runCatchingApp {
        val clientId = requireClientId()
        val relay = proxyUrl(relaySwitch.current())
        if (relay == null && defaultClientSecret.isBlank()) {
            throw AppError.Unauthorized(
                cause = "一键登录没有经登录中转服务，这个安装包里也不带登录用的应用密钥，所以用不了",
                nextStep = "在「设置 → 数据源 → Bangumi」打开「经登录中转服务登录」，或改用手动填 Token",
            ).asException()
        }
        val url = (relay ?: NetworkConstants.BANGUMI_OAUTH_BASE_URL.toHttpUrl()).newBuilder()
            .addPathSegment("authorize")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI)
            .addQueryParameter("state", state)
            .build()
            .toString()
        AuthorizationRequest(authorizeUrl = url, state = state)
    }

    /** 用授权码换取 token（`grant_type=authorization_code`）。 */
    suspend fun exchangeCode(code: String, state: String): AppResult<BangumiTokenResponseDto> = runCatchingApp {
        val relayOn = relaySwitch.current()
        oauthApi.exchangeCode(
            endpoint = tokenEndpoint(relayOn),
            clientId = requireClientId(),
            clientSecret = configuredClientSecret(relayOn),
            code = code,
            redirectUri = NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI,
            state = state,
        ).tokenOrThrow()
    }

    /** 用 Refresh Token 续期 Access Token（`grant_type=refresh_token`）。 */
    suspend fun refreshToken(refreshToken: String): AppResult<BangumiTokenResponseDto> = runCatchingApp {
        val relayOn = relaySwitch.current()
        oauthApi.refreshToken(
            endpoint = tokenEndpoint(relayOn),
            clientId = requireClientId(),
            clientSecret = configuredClientSecret(relayOn),
            refreshToken = refreshToken,
            redirectUri = NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI,
        ).tokenOrThrow()
    }

    /** Build credentials are mandatory for one-click OAuth; missing values never reach the network. */
    private fun requireClientId(): String {
        return defaultClientId.takeIf { it.isNotBlank() }
            ?: throw AppError.Unauthorized(cause = "此构建未启用 Bangumi 一键登录").asException()
    }

    private fun configuredClientSecret(relayOn: Boolean): String? {
        if (proxyUrl(relayOn) != null) return null
        return defaultClientSecret.takeIf { it.isNotBlank() }
            ?: throw AppError.Unauthorized(cause = "此构建未启用 Bangumi 一键登录").asException()
    }

    /** 授权页和令牌是否经登录中转服务（构建时配置、用户允许），而不是直接访问 bangumi.tv。 */
    fun usesProxy(): Boolean = proxyUrl(relaySwitch.enabled()) != null

    internal fun tokenEndpoint(relayOn: Boolean = true): String {
        val base = proxyUrl(relayOn) ?: NetworkConstants.BANGUMI_OAUTH_BASE_URL.toHttpUrl()
        return base.newBuilder().addPathSegment("access_token").build().toString()
    }

    private fun proxyUrl(relayOn: Boolean): HttpUrl? = configuredRelay?.takeIf { relayOn }
}

/**
 * 解析令牌响应：非 2xx 经 [HttpErrorMapper.mapStatusCode] 抛出领域错误（如 `400` 参数错误 /
 * `401` 凭据无效）；2xx 但缺 `access_token` 抛出 [AppError.FieldMissing]。
 */
private fun Response<BangumiTokenResponseDto>.tokenOrThrow(): BangumiTokenResponseDto {
    val token = body()?.takeIf { isSuccessful && !it.accessToken.isNullOrBlank() }
    val error = if (isSuccessful) AppError.FieldMissing() else HttpErrorMapper.mapStatusCode(code())
    return token ?: throw error.asException()
}
