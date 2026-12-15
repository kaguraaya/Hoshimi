package com.acgcompass.core.network.interceptor

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.CarriesAppError
import java.io.IOException
import okhttp3.Request

/** 登录凭据这次为什么没有随个人请求发出去。 */
enum class TokenWithheldReason {
    /** 第三方地址，用户没同意转发。 */
    NOT_CONSENTED,

    /** 这个地址不会把登录凭据转给 Bangumi（内置反代已实测，或这次实测出来），发过去也没用。 */
    NOT_FORWARDED,
}

/**
 * 现在的 Bangumi API 地址是第三方反代，而登录凭据不能或不该经它发出时，个人请求（账号信息、自己的收藏、写入）不发出。
 * 公共请求照常匿名发给反代；个人请求匿名发过去没有意义，反代只会回 401，还容易被当成登录过期。
 */
class BangumiTokenWithheldException(val reason: TokenWithheldReason = TokenWithheldReason.NOT_CONSENTED) :
    IOException(causeOf(reason)),
    CarriesAppError {
    override val appError: AppError = AppError.Unauthorized(cause = causeOf(reason), nextStep = nextStepOf(reason))
}

/** 没同意转发时，个人同步暂停的原因（设置页、同步失败、网络状况共用同一句）。 */
const val TOKEN_WITHHELD_CAUSE: String =
    "现在用的 Bangumi API 地址是第三方反代，你没有同意把登录凭据发给它，所以个人同步（账号信息、收藏）暂停了"

/** 没同意转发时的两条出路。 */
const val TOKEN_WITHHELD_NEXT_STEP: String =
    "可以切回官方地址，或在「设置 → 数据源 → Bangumi」的「Bangumi API 地址」里同意转发"

/** 地址不转发登录凭据时的原因。 */
const val TOKEN_NOT_FORWARDED_CAUSE: String =
    "现在用的 Bangumi API 地址不会把登录凭据转给 Bangumi，经它只能获取公开内容，个人同步（账号信息、收藏）用不了。登录本身没有失效"

/** 地址不转发登录凭据时的出路。 */
const val TOKEN_NOT_FORWARDED_NEXT_STEP: String =
    "要同步收藏，需要能直连官方地址（在「设置 → 数据源 → Bangumi」切回官方），或改用会转发登录凭据的自建反代"

/** 已实测不把 `Authorization` 转给 Bangumi 的内置社区反代：带无效 Token 请求 `/v0/me` 时回「need Login」，和不带 Token 一样。 */
val BANGUMI_TOKEN_NOT_FORWARDED_HOSTS: Set<String> = setOf("bgmapi.anibt.net")

fun causeOf(reason: TokenWithheldReason): String = when (reason) {
    TokenWithheldReason.NOT_CONSENTED -> TOKEN_WITHHELD_CAUSE
    TokenWithheldReason.NOT_FORWARDED -> TOKEN_NOT_FORWARDED_CAUSE
}

fun nextStepOf(reason: TokenWithheldReason): String = when (reason) {
    TokenWithheldReason.NOT_CONSENTED -> TOKEN_WITHHELD_NEXT_STEP
    TokenWithheldReason.NOT_FORWARDED -> TOKEN_NOT_FORWARDED_NEXT_STEP
}

/** 只有登录后才有意义的请求：账号信息和 `users/-`（自己的收藏、进度，以及所有写入）。 */
internal fun Request.isPersonalBangumiRequest(): Boolean {
    val path = url.encodedPath
    return path.endsWith("/v0/me") || path.contains("/v0/users/-/")
}
