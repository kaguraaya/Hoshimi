package com.acgcompass.core.network

import javax.inject.Inject
import javax.inject.Singleton

/** 最近一次用 Bangumi 一键登录换令牌时，授权码是怎么核对的。 */
enum class LoginPkceResult(val label: String) {
    /** 登录中转服务核对了 PKCE 校验码。 */
    VERIFIED("登录中转服务核对了 PKCE 校验码"),

    /** 登录中转服务支持 PKCE，但这次没有核对（回跳地址没带绑定值，按旧方式换令牌）。 */
    LEGACY("登录中转服务这次没有核对 PKCE（按旧方式换令牌）"),

    /** 登录中转服务没有回报（旧版中转服务）。 */
    NOT_REPORTED("登录中转服务没有回报核对结果（可能是旧版中转服务）"),

    /** 没经登录中转服务，直接向 Bangumi 换令牌。 */
    DIRECT("没经登录中转服务，直接向 Bangumi 换令牌"),
    ;

    companion object {
        /** 中转服务在令牌响应头 `x-hoshimi-pkce` 里回报的值。 */
        fun fromHeader(value: String?): LoginPkceResult = when (value?.trim()?.lowercase()) {
            "verified" -> VERIFIED
            "legacy" -> LEGACY
            else -> NOT_REPORTED
        }
    }
}

/** 只记在内存里，供诊断信息查看；不落盘，重启应用就没了。 */
@Singleton
class BangumiLoginCheck @Inject constructor() {
    @Volatile
    var last: LoginPkceResult? = null
}
