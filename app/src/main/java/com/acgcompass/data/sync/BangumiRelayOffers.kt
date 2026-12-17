package com.acgcompass.data.sync

import com.acgcompass.core.common.AppError
import com.acgcompass.core.network.BangumiSyncRelay
import com.acgcompass.core.network.interceptor.TOKEN_NOT_FORWARDED_CAUSE
import com.acgcompass.core.network.interceptor.TOKEN_WITHHELD_CAUSE
import com.acgcompass.data.datastore.BangumiSyncPrefs
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.SettingsState
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * 什么时候问用户「要不要经登录中转同步收藏」。这个开关默认关；只在登录了却同步不了收藏、而经中转能解决时才问：
 * - 刚登录完：API 地址是第三方反代（没同意转发，或它根本不转发登录凭据），或者连不上 Bangumi 官方接口；
 * - 之后某次同步因为同样的原因失败，而这次登录以来用户还没说过「暂不」。
 * 这个安装包没有登录中转服务、或者已经开着时不问。
 */
@Singleton
class BangumiRelayOffers @Inject constructor(
    private val prefs: BangumiSyncPrefs,
    private val settingsDataStore: SettingsDataStore,
    @Named("bangumiOAuthProxyBaseUrl") oauthRelayBaseUrl: String,
) {
    /** 这个安装包带登录中转服务，可以经它同步。 */
    val available: Boolean = BangumiSyncRelay.baseFrom(oauthRelayBaseUrl) != null

    /** 等着问用户的原因（现在为什么同步不了的一句话）；没有要问的时为 null。 */
    val pending: Flow<String?> = prefs.relayOffer

    /** 用户回答了：开启就打开「经登录中转同步收藏」；「暂不」记下来，这次登录内不再问。 */
    suspend fun answer(enable: Boolean) {
        prefs.answerRelayOffer(declined = !enable)
        if (enable) settingsDataStore.setBangumiSyncViaRelay(true)
    }

    /** 刚登录：之前的「暂不」作废；[reason] 不为空（登录了但同步不了）时问一次。返回这次有没有问。 */
    suspend fun onLoggedIn(reason: String?): Boolean {
        prefs.resetRelayOffer()
        if (reason == null || !canOffer()) return false
        prefs.offerRelay(reason)
        return true
    }

    /** 一次同步失败：原因是经中转能解决的，而且这次登录以来没说过「暂不」，就问。 */
    suspend fun onSyncFailed(error: AppError) {
        val settings = settingsDataStore.settings.first()
        val reason = relayFixableReason(error, settings) ?: return
        if (!canOffer() || prefs.relayOfferDeclined()) return
        prefs.offerRelay(reason)
    }

    private suspend fun canOffer(): Boolean = available && !settingsDataStore.settings.first().bangumiSyncViaRelay

    companion object {
        const val OFFLINE_OFFICIAL_REASON =
            "现在连不上 Bangumi 官方接口（国内常见网络大多如此），登录了也同步不了收藏。"
        const val PROXY_WITHHELD_REASON =
            "现在用的 API 地址是第三方反代，登录凭据不会经它发出，所以同步不了收藏。"
        const val PROXY_NOT_FORWARDED_REASON =
            "现在用的 API 地址不会把登录凭据转给 Bangumi，所以同步不了收藏。"

        /** 这次失败经中转能不能解决；能的话给出一句原因，不能时为 null。 */
        fun relayFixableReason(error: AppError, settings: SettingsState): String? = when {
            settings.bangumiSyncViaRelay -> null
            error is AppError.Unauthorized && error.cause == TOKEN_WITHHELD_CAUSE -> PROXY_WITHHELD_REASON
            error is AppError.Unauthorized && error.cause == TOKEN_NOT_FORWARDED_CAUSE -> PROXY_NOT_FORWARDED_REASON
            error is AppError.Network && settings.isBangumiOfficialApi -> OFFLINE_OFFICIAL_REASON
            else -> null
        }
    }
}
