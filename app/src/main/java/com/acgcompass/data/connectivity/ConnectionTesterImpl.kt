package com.acgcompass.data.connectivity

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.asException
import com.acgcompass.core.common.runCatchingApp
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.bangumiTokenRoute
import com.acgcompass.data.remote.ai.AiProviderRegistry
import com.acgcompass.data.remote.ai.AiProviderSelector
import com.acgcompass.data.remote.ai.AiRequest
import com.acgcompass.data.remote.anilist.AniListRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.jikan.JikanRemoteDataSource
import com.acgcompass.data.remote.mal.MalRemoteDataSource
import com.acgcompass.data.remote.tenrai.TenraiRemoteDataSource
import com.acgcompass.data.remote.vndb.VndbRemoteDataSource
import com.acgcompass.domain.connectivity.ConnectionTarget
import com.acgcompass.domain.connectivity.ConnectionTestResult
import com.acgcompass.domain.connectivity.ConnectionTester
import com.acgcompass.domain.connectivity.NetworkCapabilityChecker
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckState
import com.acgcompass.domain.model.WorkMatch
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
@Suppress("LongParameterList", "TooManyFunctions")
class ConnectionTesterImpl @Inject constructor(
    private val bangumi: BangumiRemoteDataSource,
    private val anilist: AniListRemoteDataSource,
    private val jikan: JikanRemoteDataSource,
    private val tenrai: TenraiRemoteDataSource,
    private val mal: MalRemoteDataSource,
    private val vndb: VndbRemoteDataSource,
    private val credentialStore: CredentialStore,
    private val aiRegistry: AiProviderRegistry,
    private val aiSelector: AiProviderSelector,
    private val settingsDataStore: SettingsDataStore,
    private val networkChecker: NetworkCapabilityChecker,
) : ConnectionTester {

    override suspend fun test(target: ConnectionTarget): ConnectionTestResult {
        val docUrl = target.documentationUrl.takeIf(String::isNotBlank)
        val configured = runCatchingCancellable {
            credentialStore.observeStatus().first()[target.toCredentialSource()]?.configured == true
        }.getOrDefault(false)

        val result = when {
            target == ConnectionTarget.BANGUMI -> testBangumi(configured, docUrl)
            target == ConnectionTarget.MAL && !mal.isEnabled() -> ConnectionTestResult(
                success = false,
                message = "未配置：需先填写并保存 Client ID 才能搜索 / 同步，详见官方文档",
                docUrl = docUrl,
            )
            target == ConnectionTarget.AI_PROVIDER -> testAi(configured)
            else -> testPublicSource(target, configured, docUrl)
        }
        // 没配置又没连上（例如还没填 Key）不记：页面上继续显示「未配置」，而不是「连接失败」。
        if (configured || result.success) {
            runCatchingCancellable { credentialStore.recordTestResult(target.toCredentialSource(), result.success) }
        }
        return result
    }

    private suspend fun testAi(configured: Boolean): ConnectionTestResult = if (!configured) {
        ConnectionTestResult(false, "未配置：请先填写 API Key / Base URL / 模型名并保存")
    } else {
        when (val probe = withTimeoutOrNull(TIMEOUT_MS) { aiProbe() }) {
            null -> ConnectionTestResult(
                false,
                "连接超时（超过 $TIMEOUT_SECONDS 秒），请检查 Base URL / 网络",
            )
            is AppResult.Success -> ConnectionTestResult(true, "连接成功，模型可用")
            is AppResult.Failure -> ConnectionTestResult(false, "连接失败：${probe.error.cause}")
        }
    }

    private suspend fun testPublicSource(
        target: ConnectionTarget,
        configured: Boolean,
        docUrl: String?,
    ): ConnectionTestResult {
        val probe: AppResult<List<WorkMatch>>? = withTimeoutOrNull(TIMEOUT_MS) {
            runCatchingCancellable { sourceProbe(target) }.getOrElse { AppResult.Failure(AppError.Network()) }
        }

        return when (probe) {
            null -> ConnectionTestResult(
                success = false,
                message = "连接超时（超过 $TIMEOUT_SECONDS 秒），请检查网络后重试",
                docUrl = docUrl,
            )
            is AppResult.Success -> ConnectionTestResult(
                success = true,
                message = successMessage(target, configured),
                docUrl = docUrl,
            )
            is AppResult.Failure -> ConnectionTestResult(
                success = false,
                message = "连接失败：${probe.error.cause}",
                docUrl = docUrl,
            )
        }
    }

    private suspend fun sourceProbe(target: ConnectionTarget): AppResult<List<WorkMatch>> = when (target) {
        ConnectionTarget.BANGUMI -> bangumi.searchSubjects(keyword = PROBE_KEYWORD, limit = 1)
        ConnectionTarget.ANILIST -> anilist.searchMedia(keyword = PROBE_KEYWORD)
        ConnectionTarget.TENRAI -> tenrai.searchAnime(keyword = PROBE_KEYWORD, limit = 1)
        ConnectionTarget.JIKAN -> jikan.searchAnime(keyword = PROBE_KEYWORD, limit = 1)
        ConnectionTarget.MAL -> mal.searchAnime(keyword = PROBE_KEYWORD, limit = 1)
        ConnectionTarget.VNDB -> vndb.searchVn(keyword = PROBE_KEYWORD)
        ConnectionTarget.AI_PROVIDER -> AppResult.Success(emptyList())
    }

    private suspend fun testBangumi(configured: Boolean, docUrl: String?): ConnectionTestResult {
        val settings = runCatchingCancellable { settingsDataStore.settings.first() }.getOrNull()
        val official = settings?.isBangumiOfficialApi ?: true
        val currentUrl = settings?.bangumiApiBaseUrl.orEmpty()
        val addressType = when {
            official -> "官方 API"
            currentUrl.trimEnd('/') in COMMUNITY_BANGUMI_URLS -> "社区反代"
            else -> "自定义"
        }
        val lines = mutableListOf("当前地址：$addressType（${currentUrl.ifBlank { "?" }}）")

        // 先用最轻的请求（取一个条目的资料，强制走网络）判断地址能不能连上；搜索接口在 Bangumi 忙的时候
        // 会慢上十几秒，用它判断「连不上」会把「只是慢」也算成失败。
        val reach = runCatchingCancellable { networkChecker.check(NetworkCheckItem.PUBLIC) }.getOrNull()
        if (reach?.state != NetworkCheckState.OK) {
            return bangumiPublicFailure(
                lines = lines,
                message = "✗ 地址连不上：${reach?.detail ?: "检测没有完成"}",
                official = official,
                docUrl = docUrl,
            )
        }
        lines += "✓ 地址能连上（${reach.detail}）"
        val search = withTimeoutOrNull(TIMEOUT_MS) {
            runCatchingCancellable { bangumi.searchSubjects(keyword = PROBE_KEYWORD, limit = 1) }
                .getOrElse { AppResult.Failure(AppError.Network()) }
        }
        lines += bangumiSearchLine(search)
        return testBangumiPersonal(configured, settings?.bangumiTokenRoute(), lines, docUrl)
    }

    private fun bangumiPublicFailure(
        lines: MutableList<String>,
        message: String,
        official: Boolean,
        docUrl: String?,
    ): ConnectionTestResult {
        lines += message
        if (official) {
            lines += "提示：当前网络可能无法访问官方 API，可检查网络/代理，或切换到社区反代 / 自定义地址。"
        }
        return ConnectionTestResult(false, lines.joinToString("\n"), docUrl)
    }

    private suspend fun testBangumiPersonal(
        configured: Boolean,
        route: BangumiTokenRoute?,
        lines: MutableList<String>,
        docUrl: String?,
    ): ConnectionTestResult {
        when {
            !configured -> lines += "· 个人同步未配置（未填 Token）"
            route == BangumiTokenRoute.NOT_FORWARDED ->
                lines += "· 这个地址不会把登录凭据转给 Bangumi，个人同步经它用不了（只测了公共搜索）。"
            route == null || route == BangumiTokenRoute.NOT_CONSENTED ->
                lines += "· 非官方地址未确认 Token 风险：个人 Token 不会发送（仅公共搜索）。如需个人同步请在下方确认。"
            else -> appendBangumiPersonalProbe(lines, viaRelay = route == BangumiTokenRoute.RELAY)
        }
        return ConnectionTestResult(true, lines.joinToString("\n"), docUrl)
    }

    private suspend fun appendBangumiPersonalProbe(lines: MutableList<String>, viaRelay: Boolean) {
        // 经登录中转时中转服务还要再等 Bangumi，单个请求最多等 35 秒，这里跟着放宽。
        val wait = if (viaRelay) RELAY_PROBE_TIMEOUT_MS else TIMEOUT_MS
        when (val me = withTimeoutOrNull(wait) { bangumi.getMe() }) {
            null -> lines += personalTimeoutLine("用户信息", wait, viaRelay)
            is AppResult.Failure -> lines += "✗ Token / 用户信息：${me.error.cause}"
            is AppResult.Success -> {
                val username = me.data.username.ifBlank { me.data.nickname }
                lines += "✓ Token 有效，用户信息可读（@$username）"
                val collections = withTimeoutOrNull(wait) {
                    bangumi.getUserCollections(username = username, limit = 1)
                }
                when (collections) {
                    null -> lines += personalTimeoutLine("收藏读取", wait, viaRelay)
                    is AppResult.Failure -> lines += "✗ 收藏读取：${collections.error.cause}"
                    is AppResult.Success -> lines += "✓ 收藏可同步（云端约 ${collections.data.total} 条）"
                }
            }
        }
    }

    private suspend fun aiProbe(): AppResult<Unit> = runCatchingApp {
        val provider = aiRegistry.get(aiSelector.selected())
            ?: throw AppError.Server(cause = "未注册可用的 AI 服务").asException()
        provider.complete(
            AiRequest(
                systemPrompt = "Connectivity check. Reply with: ok",
                userContent = "ping",
                model = "",
                maxTokens = 32,
            ),
        )
        Unit
    }

    private fun successMessage(target: ConnectionTarget, configured: Boolean): String = when (target) {
        ConnectionTarget.TENRAI, ConnectionTarget.JIKAN -> "公共搜索可用，无需 API Key"
        ConnectionTarget.BANGUMI, ConnectionTarget.ANILIST, ConnectionTarget.VNDB ->
            if (configured) "公共搜索可用，个人同步已就绪" else "公共搜索可用；个人同步未配置（可选填 Token 后启用）"
        else -> if (configured) "连接正常" else "公共搜索可用"
    }

    private fun ConnectionTarget.toCredentialSource(): SourceId = when (this) {
        ConnectionTarget.TENRAI -> SourceId.JIKAN
        else -> SourceId.valueOf(name)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val TIMEOUT_SECONDS = 10
        const val RELAY_PROBE_TIMEOUT_MS = 40_000L
        const val PROBE_KEYWORD = "fate"
        val COMMUNITY_BANGUMI_URLS = setOf("https://bgmapi.anibt.net", "https://api.bangumi.one")
    }
}

/**
 * 公共搜索那一行。地址已经确认能连上，所以搜索超时多半是 Bangumi 那边慢（它的搜索接口在忙的时候常要十几秒），
 * 不算连接失败。
 */
internal fun bangumiSearchLine(search: AppResult<*>?): String = when {
    search is AppResult.Success -> "✓ 公共搜索可用"
    search == null || (search as? AppResult.Failure)?.error is AppError.Network ->
        "△ 搜索这会儿很慢（10 秒没有结果）：多半是 Bangumi 那边忙，看详情、封面一般不受影响，稍后再试"
    else -> "△ 搜索没成功：${(search as AppResult.Failure).error.cause}"
}

/** 个人请求等太久的那一行：经登录中转时说明多半是 Bangumi 官方接口慢，不是登录失效。 */
internal fun personalTimeoutLine(what: String, waitedMillis: Long, viaRelay: Boolean): String {
    val seconds = waitedMillis / MILLIS_PER_SECOND
    return if (viaRelay) {
        "✗ $what：等了 $seconds 秒没有结果。多半是 Bangumi 官方接口这会儿很慢，不是登录失效，稍后再试"
    } else {
        "✗ $what：超时（超过 $seconds 秒）"
    }
}

private const val MILLIS_PER_SECOND = 1_000L
