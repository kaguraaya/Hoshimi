package com.acgcompass.feature.network

import com.acgcompass.core.network.CapabilityStatus
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import com.acgcompass.feature.tasks.relativeTime

/** 网络状况页的状态。 */
data class NetworkStatusUiState(
    val items: List<NetworkCheckItem> = emptyList(),
    val results: Map<NetworkCheckItem, NetworkCheckResult> = emptyMap(),
    val running: Boolean = false,
    val lastCheckedAt: Long? = null,
    val recent: Map<NetworkCapability, CapabilityStatus> = emptyMap(),
) {
    /** 根据检测结果给一句下一步建议；没有需要说的就是 `null`。 */
    val suggestion: String?
        get() = networkSuggestion(results)
}

internal fun networkSuggestion(results: Map<NetworkCheckItem, NetworkCheckResult>): String? {
    fun state(item: NetworkCheckItem) = results[item]?.state
    val publicFailed = state(NetworkCheckItem.PUBLIC) == NetworkCheckState.FAILED
    val alternateOk = state(NetworkCheckItem.ALTERNATE) == NetworkCheckState.OK
    return when {
        publicFailed && alternateOk -> {
            val other = results[NetworkCheckItem.ALTERNATE]?.route ?: "另一个地址"
            "现在用的 API 地址连不上，但${other}能连上。可以到「设置 → 数据源 → Bangumi」里手动切换；" +
                "切到第三方地址时，你的 Token 默认不会发过去。"
        }
        publicFailed -> "公共作品资料连不上：已经存在本机的资料、收藏和评分仍然能看，网络恢复后会自动补上。"
        state(NetworkCheckItem.COMMENTS) == NetworkCheckState.FAILED ->
            "只有短评连不上：短评只能从 next.bgm.tv 获取（社区反代不提供短评），换 API 地址也没用，不影响其它功能。"
        state(NetworkCheckItem.LOGIN) == NetworkCheckState.FAILED ->
            "登录页打不开时可以先不登录：搜索、评分、口味画像和推荐都不需要登录。"
        else -> null
    }
}

/** 「平时」那一行：本次打开应用以来这项能力最近一次成功和出错的时间。 */
internal fun recentLine(status: CapabilityStatus?, now: Long): String? {
    if (status == null) return null
    val parts = buildList {
        status.lastSuccessAt?.let { add("最近成功 ${relativeTime(it, now)}") }
        status.lastFailureAt?.let { at ->
            val reason = status.lastFailureCode?.let { "HTTP $it" } ?: status.lastFailure?.label.orEmpty()
            add("最近出错 ${relativeTime(at, now)}（$reason）")
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "平时：")
}

internal fun NetworkCheckState.badgeText(): String = when (this) {
    NetworkCheckState.RUNNING -> "检测中"
    NetworkCheckState.OK -> "能连上"
    NetworkCheckState.FAILED -> "连不上"
    NetworkCheckState.SKIPPED -> "跳过"
}
