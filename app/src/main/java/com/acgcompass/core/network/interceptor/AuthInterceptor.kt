package com.acgcompass.core.network.interceptor

import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.NetworkConstants
import com.acgcompass.core.network.NetworkCredential
import com.acgcompass.core.network.NetworkCredentialProvider
import com.acgcompass.core.network.NetworkSource
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 鉴权注入拦截器。
 *
 * 流程：从请求上标注的 [SourceAuth]（见 [networkSource]）识别目标源 → 从 [NetworkCredentialProvider]
 * 读取该源的明文凭据 → 由 [SourceAuth] 策略注入对应鉴权头/参数。
 *
 * 行为约束：
 * - **无标注**：请求未标注 [SourceAuth] 时原样透传（公共请求 / 未接入源）。
 * - **无凭据**：该源未配置或读取失败时原样透传（「公共查询免鉴权」）。
 * - **安全**：凭据仅在内存中用于注入，**绝不**记录日志或缓存于本类。
 *
 * 实现说明：OkHttp 拦截器是同步 API，而 [NetworkCredentialProvider.get] 是挂起函数；拦截器运行在
 * OkHttp 的后台分发线程，这里用 [runBlocking] 在该线程上等待读取凭据是可接受的，不阻塞主线程。
 */
class AuthInterceptor(
    private val credentialProvider: NetworkCredentialProvider,
    private val bangumiOfficialHost: String = BANGUMI_OFFICIAL_HOST,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val auth = request.sourceAuth() ?: return chain.proceed(request)

        val secret: NetworkCredential? = readSecret(auth.sourceId)
        val authenticated = auth.authenticate(request, secret)
        val response = chain.proceed(authenticated)
        // 看实际发出的请求：后面的拦截器可能按设置拿掉了 Token（第三方反代、用户没同意），
        // 那时的 401 说明不了登录过期，不能据此清掉凭据。
        val tokenSent = secret != null && !response.request.header("Authorization").isNullOrBlank()
        if (tokenSent && response.code == HTTP_UNAUTHORIZED) {
            val host = response.request.url.host
            runCatchingCancellable {
                runBlocking {
                    // Bangumi 的第三方反代可能不转发登录凭据（回「need Login」），只有官方地址的 401 才说明登录过期。
                    if (auth.sourceId == NetworkSource.BANGUMI && host != bangumiOfficialHost) {
                        credentialProvider.onTokenNotAccepted(auth.sourceId, host)
                    } else {
                        credentialProvider.onUnauthorized(auth.sourceId)
                    }
                }
            }
        }
        return response
    }

    /** 读取指定源凭据；任何异常都降级为「无凭据」以保证不崩溃。 */
    private fun readSecret(sourceId: NetworkSource): NetworkCredential? =
        runCatchingCancellable { runBlocking { credentialProvider.get(sourceId) } }.getOrNull()

    private companion object {
        // 403 是「这个凭据没有权限做这件事」，不说明凭据失效，所以只看 401。
        const val HTTP_UNAUTHORIZED = 401
        val BANGUMI_OFFICIAL_HOST: String = NetworkConstants.BANGUMI_BASE_URL.toHttpUrl().host
    }
}
