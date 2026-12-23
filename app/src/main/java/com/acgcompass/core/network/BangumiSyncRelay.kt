package com.acgcompass.core.network

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.CarriesAppError
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * 经登录中转同步：账号信息和收藏的读取、修改改发到登录中转服务的 `/sync/` 路径，由它转交给 Bangumi 官方接口。
 * 中转服务只放行下面这几类请求（和服务端的白名单一致），其它请求照常走 Bangumi API 地址设置。
 */
object BangumiSyncRelay {
    /** 中转服务在每个响应上标明来源的响应头。 */
    const val SOURCE_HEADER: String = "x-hoshimi-sync"

    /** 响应原样来自 Bangumi：这时的 401 才说明登录过期。 */
    const val SOURCE_UPSTREAM: String = "upstream"

    /** 中转服务自己拒绝或出错（没开同步、限流、连不上 Bangumi 等），和登录状态无关。 */
    const val SOURCE_RELAY: String = "relay"

    /**
     * 经中转的请求每段最多等多久。中转服务等 Bangumi 最多 30 秒，这里多留 5 秒：Bangumi 慢的时候，
     * 拿到的是中转服务说的「连 Bangumi 超时」，能看出是哪一段慢，而不是这边先超时。
     */
    const val READ_TIMEOUT_MILLIS: Int = 35_000

    /** 标在改发到中转服务的请求上（OkHttp 请求标签），超时拦截器据此放宽等待时间。 */
    object Relayed

    private const val USERNAME = "[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}"
    private const val SUBJECT_ID = "[1-9][0-9]{0,8}"
    private val ME = Regex("^/v0/me$")
    private val COLLECTIONS = Regex("^/v0/users/$USERNAME/collections$")
    private val COLLECTION = Regex("^/v0/users/$USERNAME/collections/$SUBJECT_ID$")
    private val COLLECTION_WRITE = Regex("^/v0/users/-/collections/$SUBJECT_ID$")
    private val EPISODES_WRITE = Regex("^/v0/users/-/collections/$SUBJECT_ID/episodes$")

    /**
     * 从登录中转地址（例如 `https://example.com/oauth/`）得到同步中转地址（同一域名的 `/sync/`）。
     * 没配置或格式不对时为 null。
     */
    fun baseFrom(oauthRelayBaseUrl: String): HttpUrl? = oauthRelayBaseUrl.trim()
        .takeIf(String::isNotEmpty)
        ?.toHttpUrlOrNull()
        ?.newBuilder()
        ?.encodedPath("/sync/")
        ?.query(null)
        ?.fragment(null)
        ?.build()

    /** 这个请求在中转服务的白名单里（按方法和 Bangumi 路径判断，路径不含 `/sync` 前缀）。 */
    fun isRelayable(method: String, encodedPath: String): Boolean = when (method) {
        "GET" -> ME.matches(encodedPath) || COLLECTIONS.matches(encodedPath) || COLLECTION.matches(encodedPath)
        "POST" -> COLLECTION_WRITE.matches(encodedPath)
        "PATCH" -> COLLECTION_WRITE.matches(encodedPath) || EPISODES_WRITE.matches(encodedPath)
        else -> false
    }

    fun isRelayable(request: Request): Boolean = isRelayable(request.method, request.url.encodedPath)

    /** 把 Bangumi 地址改写成中转地址：`https://api.bgm.tv/v0/me?x=1` → `https://中转/sync/v0/me?x=1`。 */
    fun rewrite(relayBase: HttpUrl, original: HttpUrl): HttpUrl = original.newBuilder()
        .scheme(relayBase.scheme)
        .host(relayBase.host)
        .port(relayBase.port)
        .encodedPath(relayBase.encodedPath.trimEnd('/') + original.encodedPath)
        .build()

    /** 响应来自中转服务本身（而不是 Bangumi）。 */
    fun isRelayResponse(header: String?): Boolean = header.equals(SOURCE_RELAY, ignoreCase = true)

    /** 响应原样来自 Bangumi。 */
    fun isUpstreamResponse(header: String?): Boolean = header.equals(SOURCE_UPSTREAM, ignoreCase = true)
}

/**
 * 中转服务自己拒绝了请求或出错（响应头 `x-hoshimi-sync: relay`）。按原因给出能看懂的说明；
 * 这些都和登录状态无关，不会清掉登录。
 */
class BangumiSyncRelayException(val httpCode: Int, val errorCode: String?) :
    IOException("sync relay rejected: $httpCode ${errorCode.orEmpty()}"),
    CarriesAppError {
    override val appError: AppError = relayAppError(httpCode, errorCode)
}

/** 中转服务错误 → 领域错误。限流、连不上 Bangumi 属于临时问题，可以稍后重试；其它要改设置或等中转服务调整。 */
fun relayAppError(httpCode: Int, errorCode: String?): AppError = when {
    errorCode == "sync_proxy_disabled" -> AppError.Unauthorized(
        cause = "登录中转服务没有开启个人同步",
        nextStep = "可以先在「设置 → 数据源 → Bangumi」关掉「经登录中转同步收藏」；中转服务开启同步后再打开",
    )
    httpCode == HTTP_TOO_MANY_REQUESTS -> AppError.RateLimited(
        cause = "经登录中转同步的请求太频繁，中转服务让稍后再试",
        nextStep = "等一分钟左右再同步",
    )
    errorCode == "upstream_timeout" -> AppError.Network(
        cause = "登录中转服务连 Bangumi 超时",
        nextStep = "稍后重试；Bangumi 官方接口可能暂时很慢",
    )
    httpCode >= HTTP_SERVER_ERROR -> AppError.Server(
        cause = "登录中转服务没能从 Bangumi 拿到结果（${errorCode ?: httpCode}）",
        nextStep = "稍后重试",
    )
    errorCode == "client_not_allowed" -> AppError.Unauthorized(
        cause = "登录中转服务不接受这个应用版本的请求",
        nextStep = "更新到最新版本后再试，或先关掉「经登录中转同步收藏」",
    )
    else -> AppError.Unauthorized(
        cause = "登录中转服务拒绝了这个同步请求（${errorCode ?: "HTTP $httpCode"}）",
        nextStep = "先关掉「设置 → 数据源 → Bangumi」里的「经登录中转同步收藏」；更新应用后再试",
    )
}

private const val HTTP_TOO_MANY_REQUESTS = 429
private const val HTTP_SERVER_ERROR = 500
