package com.acgcompass.data.datastore

import com.acgcompass.core.common.AppError
import com.acgcompass.core.network.interceptor.BANGUMI_TOKEN_NOT_FORWARDED_HOSTS
import com.acgcompass.core.network.interceptor.TokenWithheldReason
import com.acgcompass.core.network.interceptor.causeOf
import com.acgcompass.core.network.interceptor.nextStepOf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 登录凭据现在能不能经当前的 Bangumi API 地址发出去。 */
enum class BangumiTokenRoute {
    /** 官方地址，照常带凭据。 */
    OFFICIAL,

    /** 第三方地址，用户同意转发，而且没发现它丢掉凭据。 */
    PROXY_CONSENTED,

    /** 第三方地址，用户没同意转发。 */
    NOT_CONSENTED,

    /** 第三方地址不会把凭据转给 Bangumi（内置反代已实测，或用户这里实测出来）。 */
    NOT_FORWARDED,
}

/** 当前 Bangumi API 地址的域名。 */
val SettingsState.bangumiApiHost: String?
    get() = bangumiApiBaseUrl.toHttpUrlOrNull()?.host

fun SettingsState.bangumiTokenRoute(): BangumiTokenRoute {
    val host = bangumiApiHost
    return when {
        isBangumiOfficialApi -> BangumiTokenRoute.OFFICIAL
        host != null && (host in BANGUMI_TOKEN_NOT_FORWARDED_HOSTS || host == bangumiTokenIgnoredHost) ->
            BangumiTokenRoute.NOT_FORWARDED
        !bangumiNonOfficialTokenConsent -> BangumiTokenRoute.NOT_CONSENTED
        else -> BangumiTokenRoute.PROXY_CONSENTED
    }
}

/** 个人请求（账号信息、收藏同步、写入）现在能不能发。 */
val SettingsState.canSendBangumiToken: Boolean
    get() = bangumiTokenRoute().let { it == BangumiTokenRoute.OFFICIAL || it == BangumiTokenRoute.PROXY_CONSENTED }

/** 个人同步为什么暂停；能发时为 null。 */
fun SettingsState.personalSyncBlocker(): AppError.Unauthorized? {
    val reason = when (bangumiTokenRoute()) {
        BangumiTokenRoute.NOT_CONSENTED -> TokenWithheldReason.NOT_CONSENTED
        BangumiTokenRoute.NOT_FORWARDED -> TokenWithheldReason.NOT_FORWARDED
        else -> return null
    }
    return AppError.Unauthorized(cause = causeOf(reason), nextStep = nextStepOf(reason))
}
