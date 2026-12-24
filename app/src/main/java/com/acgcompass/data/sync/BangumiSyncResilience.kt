package com.acgcompass.data.sync

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import kotlinx.coroutines.delay

/** 值得马上再试一次的失败：网络中断、超时、服务端错误、限流。鉴权、404、字段缺失再试也一样。 */
internal fun AppError.isTransient(): Boolean =
    this is AppError.Network || this is AppError.Server || this is AppError.RateLimited

/**
 * 执行 [block]，遇到 [isTransient] 的失败时按 [delaysMillis] 依次等待后重试；成功或遇到非临时失败立即返回。
 * 用于同步里的单个请求：一次网络抖动不至于让整次同步失败。
 */
internal suspend fun <T> retryTransient(
    delaysMillis: List<Long> = SYNC_RETRY_DELAYS_MILLIS,
    block: suspend () -> AppResult<T>,
): AppResult<T> {
    var result = block()
    for (wait in delaysMillis) {
        val failure = result as? AppResult.Failure
        if (failure == null || !failure.error.isTransient()) break
        delay(wait)
        result = block()
    }
    return result
}

/**
 * 网络类失败换成说明原因的提示。其它错误原样返回。
 *
 * - 经登录中转同步：请求不走 API 地址设置，换地址没用；超时多半是 Bangumi 官方接口这会儿慢。
 * - 超时：地址能连上、只是 Bangumi 回得慢（它的接口忙的时候常要十几秒以上），先建议稍后再试。
 * - 其它网络失败：Bangumi 的 API（api.bgm.tv）和网页走不同线路，网页能打开不代表 API 可用，可以换地址。
 */
internal fun AppError.withBangumiApiHint(viaRelay: Boolean = false): AppError = when {
    this !is AppError.Network -> this
    viaRelay -> copy(
        cause = "经登录中转同步没成功（$cause）。多半是 Bangumi 官方接口这会儿很慢或在出故障，和 API 地址设置无关",
        nextStep = "稍后再同步；想看现在的情况，可以在「设置 → 数据源 → Bangumi」点「连接测试」",
    )
    cause == TIMEOUT_CAUSE -> copy(
        cause = "Bangumi API 回得太慢（$cause）。多半是 Bangumi 官方接口这会儿很忙，社区反代也是转给它",
        nextStep = "稍后再同步；一直这样的话，可以在「设置 → 数据源 → Bangumi → API 地址」换个地址",
    )
    else -> copy(
        cause = "无法连接 Bangumi API（$cause）。API 与网页走不同线路，网页能打开不代表 API 可用；" +
            "可在「设置 → 数据源 → Bangumi → API 地址」更换",
        nextStep = "稍后重试，或在「设置 → 数据源 → Bangumi → API 地址」更换地址",
    )
}

/** 网络层把读写超时统一记成这句（见 `toAppError`）。 */
private const val TIMEOUT_CAUSE = "请求超时"

/** 同步里单个请求的重试间隔：2 秒、5 秒。 */
internal val SYNC_RETRY_DELAYS_MILLIS: List<Long> = listOf(FIRST_RETRY_DELAY_MILLIS, SECOND_RETRY_DELAY_MILLIS)

private const val FIRST_RETRY_DELAY_MILLIS = 2_000L
private const val SECOND_RETRY_DELAY_MILLIS = 5_000L
