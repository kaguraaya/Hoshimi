package com.acgcompass.core.network.interceptor

import com.acgcompass.core.network.BangumiSyncRelay
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 超时强化拦截器。
 *
 * 单次请求的 connect / read / write 三段分别限制为 10 秒，避免某一网络阶段无限等待。
 * REST 总调用超时关闭，使来源限流队列等待与真正的网络阶段超时互不混淆。
 * 改发到登录中转服务的个人请求例外：读取放宽到 [BangumiSyncRelay.READ_TIMEOUT_MILLIS]，
 * 因为中转服务还要再去等 Bangumi 官方接口。
 */
class TimeoutInterceptor(
    private val connectTimeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    private val writeTimeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val relayed = chain.request().tag(BangumiSyncRelay.Relayed::class.java) != null
        val read = if (relayed) BangumiSyncRelay.READ_TIMEOUT_MILLIS else readTimeoutMillis
        return chain
            .withConnectTimeout(connectTimeoutMillis, TimeUnit.MILLISECONDS)
            .withReadTimeout(read, TimeUnit.MILLISECONDS)
            .withWriteTimeout(writeTimeoutMillis, TimeUnit.MILLISECONDS)
            .proceed(chain.request())
    }

    companion object {
        /** REST 默认每段超时：10s。 */
        const val DEFAULT_TIMEOUT_MILLIS: Int = 10_000
    }
}
