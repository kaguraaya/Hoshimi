package com.acgcompass.data.network

import com.acgcompass.core.network.BangumiNetworkConfig
import com.acgcompass.core.network.BangumiNetworkConfigProvider
import com.acgcompass.core.network.BangumiSyncRelay
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.SettingsState
import com.acgcompass.data.datastore.bangumiApiTokenRoute
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

@Singleton
class BangumiNetworkConfigProviderImpl @Inject constructor(
    private val settingsDataStore: SettingsDataStore,
    @Named("bangumiOAuthProxyBaseUrl") oauthRelayBaseUrl: String,
) : BangumiNetworkConfigProvider {
    /** 这个安装包的同步中转地址；没有登录中转服务时为 null，开关打开也不起作用。 */
    private val syncRelayBase: String? = BangumiSyncRelay.baseFrom(oauthRelayBaseUrl)?.toString()

    override suspend fun get(): BangumiNetworkConfig {
        val settings = settingsDataStore.settings.first()
        val baseUrl = settings.bangumiApiBaseUrl.ifBlank { SettingsState.DEFAULT_BANGUMI_API_BASE_URL }
        return BangumiNetworkConfig(
            baseUrl = baseUrl,
            official = settings.isBangumiOfficialApi,
            allowTokenOnNonOfficial = settings.bangumiNonOfficialTokenConsent,
            // 按 API 地址本身判断（不看中转开关）：公共请求照常发往这个地址，它不转发凭据时仍要拿掉 Token。
            tokenNotForwarded = settings.bangumiApiTokenRoute() == BangumiTokenRoute.NOT_FORWARDED,
            syncRelayBaseUrl = syncRelayBase?.takeIf { settings.bangumiSyncViaRelay },
        )
    }
}
