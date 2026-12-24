package com.acgcompass.core.network.interceptor

import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.BangumiNetworkConfig
import com.acgcompass.core.network.BangumiNetworkConfigProvider
import com.acgcompass.core.network.BangumiSyncRelay
import com.acgcompass.core.network.BangumiSyncRelayException
import com.acgcompass.core.network.NetworkSource
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Bangumi API 地址动态改写拦截器，并负责非官方地址的 Token 隐私保护。
 *
 * Retrofit 的 baseUrl 在构建期固定为官方地址；本拦截器在请求期对**标注为 Bangumi 源**的请求，
 * 按 [BangumiNetworkConfigProvider] 提供的 API Base URL（官方 / 社区反代 / 自定义）
 * 改写 scheme/host/port，从而让**所有** Bangumi 功能（搜索 / 详情 / getMe / 收藏同步 / 连接测试 …）
 * 统一使用同一个配置地址。
 *
 * 当目标为非官方地址且用户未确认风险时，移除请求的 `Authorization` 头，
 * 确保个人 Token 绝不在未同意的情况下发往第三方（公共搜索仍可匿名工作）；已登录时的个人请求
 * （账号信息、自己的收藏、写入）直接以 [BangumiTokenWithheldException] 结束，不发出。因此本拦截器需排在
 * [AuthInterceptor] **之后**（先注入再按需移除）。
 *
 * 开启「经登录中转同步收藏」时，带登录凭据的账号 / 收藏请求（中转服务白名单里的那几类）改发到中转服务，
 * 优先于上面的地址改写和 Token 保护：中转服务直接把请求交给 Bangumi 官方，不经第三方反代。
 *
 * 读取配置用 `runBlocking`（运行在 OkHttp 后台分发线程，不阻塞主线程，与 [AuthInterceptor] 同模式）。
 */
class BangumiBaseUrlInterceptor(
    private val configProvider: BangumiNetworkConfigProvider,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // 仅作用于 Bangumi 源请求。
        if (request.sourceAuth()?.sourceId != NetworkSource.BANGUMI) {
            return chain.proceed(request)
        }
        val config = runCatchingCancellable {
            runBlocking { configProvider.get() }
        }.getOrNull() ?: return chain.proceed(request)

        // 经登录中转同步：带着登录凭据的账号 / 收藏请求改发到中转服务，不受 API 地址设置影响。
        val relay = config.syncRelayBaseUrl?.toHttpUrlOrNull()
        if (relay != null && request.header("Authorization") != null && BangumiSyncRelay.isRelayable(request)) {
            return proceedViaRelay(chain, request, relay)
        }
        val configured = config.baseUrl.takeIf { it.isNotBlank() }
            ?: return chain.proceed(request)
        val base = configured.toHttpUrlOrNull() ?: return chain.proceed(request)

        var builder = request.newBuilder()
        val original = request.url
        val needsRewrite = original.host != base.host ||
            original.scheme != base.scheme ||
            original.port != base.port
        if (needsRewrite) {
            builder = builder.url(
                original.newBuilder()
                    .scheme(base.scheme)
                    .host(base.host)
                    .port(base.port)
                    .build(),
            )
        }
        // 非官方地址且未确认风险，或这个地址不转发登录凭据 → 移除 Authorization（不向第三方发送个人 Token）。
        // 已登录时的个人请求干脆不发：拿掉 Token 后反代只会回 401，调用方看到的应当是真正的原因。
        val withheld = withheldReason(config)
        if (withheld != null) {
            if (request.header("Authorization") != null && request.isPersonalBangumiRequest()) {
                throw BangumiTokenWithheldException(withheld)
            }
            builder = builder.removeHeader("Authorization")
        }
        return chain.proceed(builder.build())
    }

    /**
     * 发给中转服务。只有成功的响应和中转标明「Bangumi 原样返回」的错误照常交回（例如收藏不存在的 404、登录过期的 401）；
     * 其它错误都换成带原因的 [BangumiSyncRelayException]：中转自己拒绝或出错（响应头标明 `relay`），或者根本没有来源标记
     * （旧版中转服务、Cloudflare 的错误页）。这样调用方看到的是「中转没开启」「太频繁」之类的真实原因，
     * 也不会把中转的 404 误当成「这部没收藏」。
     */
    private fun proceedViaRelay(chain: Interceptor.Chain, request: Request, relay: HttpUrl): Response {
        val relayed = request.newBuilder()
            .url(BangumiSyncRelay.rewrite(relay, request.url))
            .tag(BangumiSyncRelay.Relayed::class.java, BangumiSyncRelay.Relayed)
            .build()
        val response = chain.proceed(relayed)
        val source = response.header(BangumiSyncRelay.SOURCE_HEADER)
        if (response.isSuccessful || BangumiSyncRelay.isUpstreamResponse(source)) return response
        val errorCode = runCatchingCancellable { response.peekBody(ERROR_PEEK_BYTES).string() }.getOrNull()
            ?.let { RELAY_ERROR_CODE.find(it)?.groupValues?.get(1) }
        val code = response.code
        response.close()
        throw BangumiSyncRelayException(code, errorCode)
    }

    /** 登录凭据这次为什么不能发给当前地址；能发时为 null。 */
    private fun withheldReason(config: BangumiNetworkConfig): TokenWithheldReason? = when {
        config.official -> null
        config.tokenNotForwarded -> TokenWithheldReason.NOT_FORWARDED
        !config.allowTokenOnNonOfficial -> TokenWithheldReason.NOT_CONSENTED
        else -> null
    }

    private companion object {
        const val ERROR_PEEK_BYTES = 1_024L
        val RELAY_ERROR_CODE = Regex("\"error\"\\s*:\\s*\"([a-z_]{1,64})\"")
    }
}
