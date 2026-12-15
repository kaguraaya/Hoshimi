package com.acgcompass.data.repository

import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.map
import com.acgcompass.core.common.runCatchingApp
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SecretBundle
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.bangumiTokenRoute
import com.acgcompass.data.remote.bangumi.BangumiOAuthClient
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiTokenResponseDto
import com.acgcompass.domain.auth.BangumiAuthorization
import com.acgcompass.domain.auth.BangumiOAuthRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

@Singleton
class BangumiOAuthRepositoryImpl @Inject constructor(
    private val oauthClient: BangumiOAuthClient,
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
    private val bangumi: BangumiRemoteDataSource,
) : BangumiOAuthRepository {
    override fun isAvailable(): Boolean = oauthClient.isAvailable()

    override suspend fun buildAuthorization(state: String): AppResult<BangumiAuthorization> =
        oauthClient.buildAuthorizeUrl(state).map { request ->
            BangumiAuthorization(request.authorizeUrl, request.state)
        }

    override suspend fun exchangeCodeAndPersist(code: String, state: String): AppResult<Unit> =
        when (val result = oauthClient.exchangeCode(code, state)) {
            is AppResult.Failure -> result
            is AppResult.Success -> runCatchingApp {
                persistToken(result.data)
                settingsDataStore.setBangumiEnabled(true)
                // 第三方反代、没同意转发或它不转发：登录凭据照常保存，只是先不读账号信息，并告诉用户个人同步为什么暂停。
                when (settingsDataStore.settings.first().bangumiTokenRoute()) {
                    BangumiTokenRoute.OFFICIAL, BangumiTokenRoute.PROXY_CONSENTED -> fetchAndStoreUsername()
                    BangumiTokenRoute.NOT_CONSENTED -> settingsDataStore.setBangumiAuthNotice(LOGGED_IN_BUT_WITHHELD)
                    BangumiTokenRoute.NOT_FORWARDED -> settingsDataStore.setBangumiAuthNotice(LOGGED_IN_NOT_FORWARDED)
                }
            }
        }

    private suspend fun persistToken(dto: BangumiTokenResponseDto) {
        val existing = runCatchingCancellable { credentialStore.get(SourceId.BANGUMI) }.getOrNull()
        val expiresAt = dto.expiresIn?.let { System.currentTimeMillis() + it * MILLIS_PER_SECOND }
        credentialStore.put(
            SourceId.BANGUMI,
            SecretBundle(
                token = dto.accessToken,
                clientId = existing?.clientId,
                clientSecret = existing?.clientSecret,
                baseUrl = existing?.baseUrl,
                model = existing?.model,
                refreshToken = dto.refreshToken ?: existing?.refreshToken,
                tokenExpiresAt = expiresAt,
            ),
        )
    }

    private suspend fun fetchAndStoreUsername() {
        runCatchingCancellable {
            val me = bangumi.getMe()
            if (me is AppResult.Success) {
                val name = me.data.username.ifBlank { me.data.nickname }
                if (name.isNotBlank()) settingsDataStore.setBangumiUsername(name)
            }
        }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val LOGGED_IN_BUT_WITHHELD = "已登录 Bangumi。现在用的是第三方反代，登录凭据默认不发给它，" +
            "所以收藏同步先暂停：可以切回官方地址，或在「Bangumi API 地址」里同意转发。"
        const val LOGGED_IN_NOT_FORWARDED = "已登录 Bangumi。现在用的社区 API 不会把登录凭据转给 Bangumi，" +
            "所以收藏同步先暂停；能直连官方地址时切回官方即可同步。搜索、评分、口味画像和推荐都不受影响。"
    }
}
