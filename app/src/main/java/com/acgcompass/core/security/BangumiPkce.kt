package com.acgcompass.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 登录中转服务的 PKCE（RFC 7636）：每次登录生成一次性的校验码，授权地址只带它的 SHA-256 摘要，
 * 换令牌时再交出校验码本身。中途被人拿到授权码也换不到令牌。Bangumi 本身不支持 PKCE，由中转服务核对。
 */
object BangumiPkce {
    /** 新的校验码：32 字节随机数，Base64URL 不带填充（43 个字符）。 */
    fun newCodeVerifier(): String {
        val bytes = ByteArray(VERIFIER_BYTE_COUNT)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** `code_challenge = BASE64URL(SHA256(code_verifier))`（S256 方法）。 */
    fun codeChallengeS256(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    /**
     * 中转服务在回跳地址上附带的绑定值（`有效期.签名`）。格式不对就当没有：这次登录照旧方式换令牌。
     */
    fun bindingOrNull(raw: String?): String? = raw?.takeIf { it.length <= MAX_BINDING_LENGTH && BINDING.matches(it) }

    private const val VERIFIER_BYTE_COUNT = 32
    private const val MAX_BINDING_LENGTH = 128
    private val BINDING = Regex("^[0-9]{10}\\.[A-Za-z0-9_-]{43}$")
}
