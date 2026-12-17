package com.acgcompass.core.network

enum class NetworkSource {
    BANGUMI,
    ANILIST,
    TENRAI,
    JIKAN,
    MAL,
    VNDB,
    AI_PROVIDER,
}

data class NetworkCredential(
    val token: String? = null,
    val apiKey: String? = null,
    val clientId: String? = null,
)

interface NetworkCredentialProvider {
    suspend fun get(source: NetworkSource): NetworkCredential?

    /** Called only when an authenticated request is rejected by its source. */
    suspend fun onUnauthorized(source: NetworkSource) = Unit

    /**
     * 带着登录凭据发往第三方地址却收到 401：可能是那个地址没把凭据转给源站，不能当成登录过期。
     * [host] 是实际访问的地址。
     */
    suspend fun onTokenNotAccepted(source: NetworkSource, host: String) = Unit
}

data class BangumiNetworkConfig(
    val baseUrl: String,
    val official: Boolean,
    val allowTokenOnNonOfficial: Boolean,
    /** 这个地址不会把登录凭据转给 Bangumi（内置反代已实测，或用户这里实测出来）。 */
    val tokenNotForwarded: Boolean = false,
    /**
     * 开启了「经登录中转同步收藏」时的同步中转地址（`https://…/sync/`）：登录后的账号信息和收藏请求改发到这里，
     * 不管 API 地址设置是什么。没开启或这个安装包没有中转服务时为 null。
     */
    val syncRelayBaseUrl: String? = null,
)

interface BangumiNetworkConfigProvider {
    suspend fun get(): BangumiNetworkConfig
}
