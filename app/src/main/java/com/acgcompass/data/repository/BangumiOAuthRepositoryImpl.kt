package com.acgcompass.data.repository

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.map
import com.acgcompass.core.common.runCatchingApp
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SecretBundle
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.BangumiSyncPrefs
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.bangumiTokenRoute
import com.acgcompass.data.remote.bangumi.BangumiOAuthClient
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiTokenResponseDto
import com.acgcompass.data.sync.BangumiRelayOffers
import com.acgcompass.domain.auth.BangumiAuthorization
import com.acgcompass.domain.auth.BangumiOAuthRepository
import com.acgcompass.domain.auth.BangumiPkceProof
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Singleton
class BangumiOAuthRepositoryImpl @Inject constructor(
    private val oauthClient: BangumiOAuthClient,
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
    private val bangumi: BangumiRemoteDataSource,
    private val relayOffers: BangumiRelayOffers,
    private val syncPrefs: BangumiSyncPrefs,
) : BangumiOAuthRepository {
    override fun isAvailable(): Boolean = oauthClient.isAvailable()

    override suspend fun buildAuthorization(state: String): AppResult<BangumiAuthorization> =
        oauthClient.buildAuthorizeUrl(state).map { request ->
            BangumiAuthorization(request.authorizeUrl, request.state, request.codeVerifier)
        }

    override suspend fun exchangeCodeAndPersist(code: String, state: String, pkce: BangumiPkceProof?): AppResult<Unit> =
        when (val result = oauthClient.exchangeCode(code, state, pkce)) {
            is AppResult.Failure -> result
            // 令牌已经换到：保存令牌、启用 Bangumi、读账号信息要一起做完。在登录页按返回会取消这次协程，
            // 不能停在「存了令牌、Bangumi 还没启用」的半路。
            is AppResult.Success -> withContext(NonCancellable) { runCatchingApp { persistLogin(result.data) } }
        }

    private suspend fun persistLogin(dto: BangumiTokenResponseDto) {
        persistToken(dto)
        settingsDataStore.setBangumiEnabled(true)
        // 可能换了账号：旧用户名和增量同步的进度都作废，用户名重新从账号信息读，下次同步完整拉取。
        settingsDataStore.clearBangumiUsername()
        syncPrefs.clearSyncMark()
        val settings = settingsDataStore.settings.first()
        val route = settings.bangumiTokenRoute()
        // 第三方反代、没同意转发或它不转发：登录凭据照常保存，只是先不读账号信息，并告诉用户个人同步为什么暂停。
        val readsAccount = route.readsAccountOnLogin()
        val accountError = if (readsAccount) fetchAndStoreUsername() else null
        val offerReason = when (route) {
            BangumiTokenRoute.RELAY -> {
                accountError?.let { settingsDataStore.setBangumiAuthNotice(relayLoginNotice(it)) }
                null
            }
            BangumiTokenRoute.OFFICIAL, BangumiTokenRoute.PROXY_CONSENTED -> accountError?.let { error ->
                // 反代收下了凭据却没转给 Bangumi 时，这次请求已经把它记成「不转发」，按这个原因问。
                val now = settingsDataStore.settings.first()
                if (now.bangumiTokenRoute() == BangumiTokenRoute.NOT_FORWARDED) {
                    BangumiRelayOffers.PROXY_NOT_FORWARDED_REASON
                } else {
                    BangumiRelayOffers.relayFixableReason(error, now)
                }
            }
            BangumiTokenRoute.NOT_CONSENTED -> BangumiRelayOffers.PROXY_WITHHELD_REASON
            BangumiTokenRoute.NOT_FORWARDED -> BangumiRelayOffers.PROXY_NOT_FORWARDED_REASON
        }
        // 同步不了而经登录中转能解决时，弹出提示问要不要开启；不问的时候照旧用一句提示说明原因。
        if (relayOffers.onLoggedIn(offerReason)) return
        showLoginNotice(route, accountRead = readsAccount && accountError == null)
    }

    /** 不弹「要不要开启中转」时，在底部用一句话说明登录结果。 */
    private suspend fun showLoginNotice(route: BangumiTokenRoute, accountRead: Boolean) {
        when (route) {
            BangumiTokenRoute.NOT_CONSENTED -> settingsDataStore.setBangumiAuthNotice(LOGGED_IN_BUT_WITHHELD)
            BangumiTokenRoute.NOT_FORWARDED -> settingsDataStore.setBangumiAuthNotice(LOGGED_IN_NOT_FORWARDED)
            // 账号信息读到了：和上面几种情况一样在底部提示一句，告诉用户登录成功、用的是哪个账号。
            else -> if (accountRead) {
                val name = settingsDataStore.bangumiUsername.first()
                val viaRelay = route == BangumiTokenRoute.RELAY
                settingsDataStore.setBangumiAuthNotice(bangumiLoggedInNotice(name, viaRelay))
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

    /** 读账号信息并记下用户名；失败时返回原因（不影响登录本身）。 */
    private suspend fun fetchAndStoreUsername(): AppError? = runCatchingCancellable {
        when (val me = bangumi.getMe()) {
            is AppResult.Success -> {
                val name = me.data.username.ifBlank { me.data.nickname }
                if (name.isNotBlank()) settingsDataStore.setBangumiUsername(name)
                null
            }
            is AppResult.Failure -> me.error
        }
    }.getOrNull()

    /** 开着经登录中转同步、登录后经中转读账号信息没成功：登录本身照常，告诉用户同步可能也会失败的原因。 */
    private fun relayLoginNotice(error: AppError): String =
        "已经登录 Bangumi，但经登录中转读取账号信息没成功：${error.cause}。${error.nextStep}"

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val LOGGED_IN_BUT_WITHHELD = "已登录 Bangumi。现在用的是第三方反代，登录凭据默认不发给它，" +
            "所以收藏同步先暂停：可以切回官方地址，或在「Bangumi API 地址」里同意转发。"
        const val LOGGED_IN_NOT_FORWARDED = "已登录 Bangumi。现在用的社区 API 不会把登录凭据转给 Bangumi，" +
            "所以收藏同步先暂停；能直连官方地址时切回官方即可同步。搜索、评分、口味画像和推荐都不受影响。"
    }
}

/** 登录时会去读账号信息的几条路线（其余路线不把凭据发出去）。 */
private fun BangumiTokenRoute.readsAccountOnLogin(): Boolean =
    this == BangumiTokenRoute.RELAY || this == BangumiTokenRoute.OFFICIAL || this == BangumiTokenRoute.PROXY_CONSENTED

/** 登录成功、账号信息也读到时底部提示的一句话；经登录中转同步时顺带说明收藏走哪条路。 */
internal fun bangumiLoggedInNotice(username: String?, viaRelay: Boolean): String {
    val who = username?.takeIf { it.isNotBlank() }?.let { "已登录 Bangumi（$it）" } ?: "已登录 Bangumi"
    return if (viaRelay) "$who，收藏会经登录中转同步。" else "$who。"
}
