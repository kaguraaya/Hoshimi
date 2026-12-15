package com.acgcompass.core.network

import com.acgcompass.core.network.interceptor.requestPriority
import com.acgcompass.core.network.interceptor.sourceAuth
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * 按「用户能感知的能力」划分的网络用途。同一个数据源的不同端点可能走不同地址、受不同限制
 * （例如 Bangumi 的条目资料跟随 API 地址设置，短评固定直连 next.bgm.tv，登录走 OAuth 中转），
 * 所以分开记录、分开检测。
 */
enum class NetworkCapability(val label: String) {
    BANGUMI_PUBLIC("公共作品资料"),
    BANGUMI_STAFF("Staff 与角色"),
    BANGUMI_COMMENTS("公共短评"),
    BANGUMI_ACCOUNT("个人同步"),
    BANGUMI_LOGIN("登录"),
    ANILIST("AniList"),
    TENRAI("Tenrai"),
    JIKAN("Jikan"),
    MAL("MyAnimeList"),
    VNDB("VNDB"),
    AI("AI 服务"),
    IMAGES("封面图片"),
    OTHER("其它"),
}

/** 一次请求的结果类型。 */
enum class NetworkOutcome(val label: String) {
    SUCCESS("成功"),
    HTTP_ERROR("服务器返回错误"),
    UNAUTHORIZED("未授权"),
    RATE_LIMITED("请求太频繁（429）"),
    UNAVAILABLE("服务暂时不可用（503）"),
    SERVER_ERROR("服务器出错"),
    TIMEOUT("超时"),
    DNS_FAILED("域名解析失败"),
    CONNECT_FAILED("连接失败"),
    TLS_FAILED("安全连接失败"),
    CANCELED("已取消"),
    OTHER_IO("网络错误"),
    ;

    /** 是否说明「这项能力现在用不了」；取消、普通 4xx（如 404）不算。 */
    val isFailure: Boolean
        get() = this != SUCCESS && this != HTTP_ERROR && this != CANCELED
}

/** 响应从哪里来：本地 HTTP 缓存、带条件的重新验证、真正的网络请求，或应用内浏览器（登录页）。 */
enum class NetworkDelivery { CACHE, REVALIDATED, NETWORK, WEB_PAGE }

/**
 * 一次请求的记录。只在内存里保存，不落盘；不含请求头、正文和查询参数原文
 * （查询参数只留散列，用于发现重复请求）。
 */
data class NetworkEvent(
    val at: Long,
    val capability: NetworkCapability,
    val source: NetworkSource?,
    val host: String,
    val method: String,
    val path: String,
    val queryHash: Int,
    val outcome: NetworkOutcome,
    val httpCode: Int?,
    val delivery: NetworkDelivery,
    val durationMs: Long,
    val queueWaitMs: Long,
    /** 只计入请求统计、不改变各能力「最近状态」的记录：连接测试的对照请求、登录页里的子资源请求、图片。 */
    val countOnly: Boolean = false,
    /** 后台任务发出的请求（补资料、补评分、自动同步）；排队等限速额度时给前台让路。 */
    val background: Boolean = false,
    /** 响应正文的字节数（服务器给了长度时才有）。 */
    val responseBytes: Long? = null,
)

/** 某项能力本次打开应用以来最近一次成功 / 出错的情况。 */
data class CapabilityStatus(
    val lastSuccessAt: Long? = null,
    val lastSuccessHost: String? = null,
    val lastFailureAt: Long? = null,
    val lastFailure: NetworkOutcome? = null,
    val lastFailureCode: Int? = null,
    val lastFailureHost: String? = null,
)

/** 挂在请求上的计量容器：限速拦截器把排队时间写进来，应用层拦截器在请求结束时读出。 */
class CallMetrics {
    @Volatile
    var queueWaitMs: Long = 0L
}

/** 标记连接测试发出的探测请求。 */
object NetworkProbeTag

fun Request.Builder.networkProbe(): Request.Builder = tag(NetworkProbeTag::class.java, NetworkProbeTag)

fun Request.callMetrics(): CallMetrics? = tag(CallMetrics::class.java)

/**
 * 网络活动记录：维护每项能力的最近状态（网络状况页显示），并把每次请求作为事件广播出去。
 * 只在内存里，应用重启后清空。
 */
@Singleton
class NetworkActivityRecorder @Inject constructor() {
    private val mutableEvents = MutableSharedFlow<NetworkEvent>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<NetworkEvent> = mutableEvents.asSharedFlow()

    private val mutableStatus = MutableStateFlow<Map<NetworkCapability, CapabilityStatus>>(emptyMap())
    val status: StateFlow<Map<NetworkCapability, CapabilityStatus>> = mutableStatus.asStateFlow()

    fun record(event: NetworkEvent) {
        mutableEvents.tryEmit(event)
        if (event.countOnly || event.outcome == NetworkOutcome.CANCELED) return
        mutableStatus.update { current ->
            val previous = current[event.capability] ?: CapabilityStatus()
            val next = if (event.outcome.isFailure) {
                previous.copy(
                    lastFailureAt = event.at,
                    lastFailure = event.outcome,
                    lastFailureCode = event.httpCode,
                    lastFailureHost = event.host,
                )
            } else {
                previous.copy(lastSuccessAt = event.at, lastSuccessHost = event.host)
            }
            current + (event.capability to next)
        }
    }

    private companion object {
        const val EVENT_BUFFER = 512
    }
}

/**
 * 应用层拦截器：给请求挂上 [CallMetrics]，请求结束后按能力记一条 [NetworkEvent]。
 * 放在 HTTP 缓存之前，所以能区分缓存命中和真正的网络请求。
 * 图片客户端用 [capabilityOverride] 把请求都记成「封面图片」，并且只计数（[countAll]）。
 */
class NetworkActivityInterceptor(
    private val recorder: NetworkActivityRecorder,
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val elapsedNanos: () -> Long = System::nanoTime,
    private val capabilityOverride: NetworkCapability? = null,
    private val countAll: Boolean = false,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val metrics = CallMetrics()
        val request = chain.request().newBuilder().tag(CallMetrics::class.java, metrics).build()
        val startedAt = wallClock()
        val started = elapsedNanos()
        val response = try {
            chain.proceed(request)
        } catch (error: IOException) {
            recorder.record(
                eventFor(request, startedAt, started, metrics, outcomeOf(error), null, NetworkDelivery.NETWORK, null),
            )
            throw error
        }
        val delivery = when {
            response.networkResponse == null && response.cacheResponse != null -> NetworkDelivery.CACHE
            response.networkResponse != null && response.cacheResponse != null -> NetworkDelivery.REVALIDATED
            else -> NetworkDelivery.NETWORK
        }
        val bytes = response.body?.contentLength()?.takeIf { it >= 0 }
        recorder.record(
            eventFor(request, startedAt, started, metrics, outcomeOf(response.code), response.code, delivery, bytes),
        )
        return response
    }

    @Suppress("LongParameterList")
    private fun eventFor(
        request: Request,
        startedAt: Long,
        started: Long,
        metrics: CallMetrics,
        outcome: NetworkOutcome,
        code: Int?,
        delivery: NetworkDelivery,
        bytes: Long?,
    ) = NetworkEvent(
        at = startedAt,
        capability = capabilityOverride ?: classifyCapability(request),
        source = request.sourceAuth()?.sourceId,
        host = request.url.host,
        method = request.method,
        path = request.url.encodedPath,
        queryHash = request.url.encodedQuery?.hashCode() ?: 0,
        outcome = outcome,
        httpCode = code,
        delivery = delivery,
        durationMs = (elapsedNanos() - started) / NANOS_PER_MILLI,
        queueWaitMs = metrics.queueWaitMs,
        countOnly = countAll || request.tag(NetworkProbeTag::class.java) != null,
        background = request.requestPriority() == RequestPriority.BACKGROUND,
        responseBytes = bytes,
    )

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val HTTP_BAD_REQUEST = 400
private const val HTTP_SERVER_ERROR = 500
private const val HTTP_SERVICE_UNAVAILABLE = 503

/**
 * 应用内浏览器（登录页）的一次请求记录。浏览器的请求不经过 OkHttp，只能记下地址和结果，
 * 没有排队和耗时；查询参数只留散列。
 */
fun webPageEvent(
    url: String,
    outcome: NetworkOutcome,
    httpCode: Int? = null,
    countOnly: Boolean = false,
    at: Long = System.currentTimeMillis(),
): NetworkEvent? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    return NetworkEvent(
        at = at,
        capability = NetworkCapability.BANGUMI_LOGIN,
        source = null,
        host = parsed.host,
        method = "GET",
        path = parsed.encodedPath,
        queryHash = parsed.encodedQuery?.hashCode() ?: 0,
        outcome = outcome,
        httpCode = httpCode,
        delivery = NetworkDelivery.WEB_PAGE,
        durationMs = 0L,
        queueWaitMs = 0L,
        countOnly = countOnly,
    )
}

/** HTTP 状态码 → 结果类型。 */
fun outcomeOf(code: Int): NetworkOutcome = when {
    code == HTTP_TOO_MANY_REQUESTS -> NetworkOutcome.RATE_LIMITED
    code == HTTP_SERVICE_UNAVAILABLE -> NetworkOutcome.UNAVAILABLE
    code >= HTTP_SERVER_ERROR -> NetworkOutcome.SERVER_ERROR
    code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN -> NetworkOutcome.UNAUTHORIZED
    code >= HTTP_BAD_REQUEST -> NetworkOutcome.HTTP_ERROR
    else -> NetworkOutcome.SUCCESS
}

/** 网络异常 → 结果类型。 */
fun outcomeOf(error: Throwable): NetworkOutcome = when (error) {
    is UnknownHostException -> NetworkOutcome.DNS_FAILED
    is SocketTimeoutException -> NetworkOutcome.TIMEOUT
    is ConnectException, is NoRouteToHostException -> NetworkOutcome.CONNECT_FAILED
    is SSLException -> NetworkOutcome.TLS_FAILED
    is InterruptedIOException -> if (error.mentions("timeout")) NetworkOutcome.TIMEOUT else NetworkOutcome.CANCELED
    is IOException -> if (error.mentions("Canceled")) NetworkOutcome.CANCELED else NetworkOutcome.OTHER_IO
    else -> NetworkOutcome.OTHER_IO
}

private fun Throwable.mentions(word: String): Boolean = message?.contains(word, ignoreCase = true) == true

private val STAFF_PATH = Regex("/v0/subjects/\\d+/(persons|characters)$")

/** 按数据源标记和地址判断请求属于哪项能力。 */
fun classifyCapability(request: Request): NetworkCapability {
    val path = request.url.encodedPath
    return when (request.sourceAuth()?.sourceId) {
        NetworkSource.BANGUMI -> when {
            path.contains("/v0/me") || path.contains("/v0/users/") -> NetworkCapability.BANGUMI_ACCOUNT
            STAFF_PATH.containsMatchIn(path) -> NetworkCapability.BANGUMI_STAFF
            else -> NetworkCapability.BANGUMI_PUBLIC
        }
        NetworkSource.ANILIST -> NetworkCapability.ANILIST
        NetworkSource.TENRAI -> NetworkCapability.TENRAI
        NetworkSource.JIKAN -> NetworkCapability.JIKAN
        NetworkSource.MAL -> NetworkCapability.MAL
        NetworkSource.VNDB -> NetworkCapability.VNDB
        NetworkSource.AI_PROVIDER -> NetworkCapability.AI
        null -> classifyUntagged(request.url.host, path)
    }
}

/** 没有数据源标记的请求：短评、OAuth 令牌、连接测试的探测请求。 */
fun classifyUntagged(host: String, path: String): NetworkCapability = when {
    path.startsWith("/p1/") -> NetworkCapability.BANGUMI_COMMENTS
    path.contains("/oauth/") || path.endsWith("/oauth") -> NetworkCapability.BANGUMI_LOGIN
    host in BANGUMI_API_HOSTS -> NetworkCapability.BANGUMI_PUBLIC
    else -> NetworkCapability.OTHER
}

/** 已知的 Bangumi API 地址（官方与内置社区反代）。 */
val BANGUMI_API_HOSTS: Set<String> = setOf("api.bgm.tv", "bgmapi.anibt.net", "api.bangumi.one")
