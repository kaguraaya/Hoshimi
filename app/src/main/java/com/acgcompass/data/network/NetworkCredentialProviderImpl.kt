package com.acgcompass.data.network

import com.acgcompass.core.network.NetworkCredential
import com.acgcompass.core.network.NetworkCredentialProvider
import com.acgcompass.core.network.NetworkSource
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.SettingsDataStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class NetworkCredentialProviderImpl @Inject constructor(
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
) : NetworkCredentialProvider {
    private val invalidationMutex = Mutex()

    override suspend fun get(source: NetworkSource): NetworkCredential? =
        credentialStore.get(source.toCredentialSource())?.let { secret ->
            NetworkCredential(
                token = secret.token,
                apiKey = secret.apiKey,
                clientId = secret.clientId,
            )
        }

    override suspend fun onUnauthorized(source: NetworkSource) {
        if (source != NetworkSource.BANGUMI) return
        invalidationMutex.withLock {
            if (credentialStore.get(SourceId.BANGUMI) == null) return
            credentialStore.clear(SourceId.BANGUMI)
            settingsDataStore.clearBangumiUsername()
            settingsDataStore.setBangumiAuthNotice("Bangumi 官方接口说你的登录凭据已过期或无效，请重新登录")
        }
    }

    /** 第三方地址没接受登录凭据：不清登录，记下这个地址不转发，之后个人请求不再经它发出。 */
    override suspend fun onTokenNotAccepted(source: NetworkSource, host: String) {
        if (source != NetworkSource.BANGUMI) return
        invalidationMutex.withLock {
            if (settingsDataStore.settings.first().bangumiTokenIgnoredHost == host) return
            settingsDataStore.setBangumiTokenIgnoredHost(host)
            settingsDataStore.setBangumiAuthNotice(
                "$host 没有把你的登录凭据转给 Bangumi，经它不能同步收藏。登录本身没有失效；能直连官方地址时切回官方即可同步",
            )
        }
    }

    private fun NetworkSource.toCredentialSource(): SourceId = when (this) {
        NetworkSource.BANGUMI -> SourceId.BANGUMI
        NetworkSource.ANILIST -> SourceId.ANILIST
        NetworkSource.TENRAI -> SourceId.JIKAN
        NetworkSource.JIKAN -> SourceId.JIKAN
        NetworkSource.MAL -> SourceId.MAL
        NetworkSource.VNDB -> SourceId.VNDB
        NetworkSource.AI_PROVIDER -> SourceId.AI_PROVIDER
    }
}
