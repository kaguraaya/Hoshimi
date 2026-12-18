package com.acgcompass.core.network.interceptor

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * 带登录凭据的个人请求不进 HTTP 磁盘缓存：给请求加上 `Cache-Control: no-store`，缓存既不存也不读。
 *
 * 网站对公共条目回 `public, max-age=…`，带凭据也照样缓存，这是想要的（省请求）。但个人接口（自己的账号、收藏）
 * 如果也回 `public`，就会按网址存在本机，换账号后一段时间内可能读到上一个账号的内容。
 * 所以只对个人请求禁用缓存：Bangumi 的「我」和用户收藏接口；其它数据源只要带了 `Authorization` 就一律不存。
 *
 * 要放在地址改写之后：那里可能按设置拿掉凭据，拿掉了就不算个人请求。
 */
class SignedInNoStoreInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.isSignedInPersonal()) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(CACHE_CONTROL, NO_STORE).build())
    }

    private fun Request.isSignedInPersonal(): Boolean {
        if (header(AUTHORIZATION).isNullOrBlank()) return false
        val path = url.encodedPath
        val bangumiStyle = path.contains("/v0/")
        return !bangumiStyle || path.endsWith("/v0/me") || path.contains("/v0/users/")
    }

    private companion object {
        const val AUTHORIZATION = "Authorization"
        const val CACHE_CONTROL = "Cache-Control"
        const val NO_STORE = "no-store"
    }
}
