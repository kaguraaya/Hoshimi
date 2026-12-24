package com.acgcompass.domain.auth

import com.acgcompass.core.common.AppResult

/**
 * 一次授权请求。[codeVerifier] 只在经登录中转服务登录时有：授权地址里带的是它的摘要，换令牌时再交出它本身。
 */
data class BangumiAuthorization(
    val authorizeUrl: String,
    val state: String,
    val codeVerifier: String? = null,
)

/** 换令牌时交给登录中转服务核对的 PKCE 校验码，和中转服务在回跳地址上附带的绑定值。 */
data class BangumiPkceProof(
    val codeVerifier: String,
    val binding: String,
)

interface BangumiOAuthRepository {
    fun isAvailable(): Boolean

    suspend fun buildAuthorization(state: String): AppResult<BangumiAuthorization>

    suspend fun exchangeCodeAndPersist(code: String, state: String, pkce: BangumiPkceProof? = null): AppResult<Unit>
}
