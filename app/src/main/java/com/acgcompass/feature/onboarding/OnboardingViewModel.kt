package com.acgcompass.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.BuildConfig
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SecretBundle
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.datastore.SettingsState
import com.acgcompass.feature.settings.toProviderStorageId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 首启引导 ViewModel。
 *
 * - [shouldShowOnboarding]：导航层据此决定进入主界面前要不要先显示引导。
 * - 引导里的选择和当前页放在这里（[setup]、[page]），从引导打开一键登录再回来时不会丢。
 * - [onOnboardingComplete]：一次性保存所有选择，再标记引导已展示。
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val settingsDataStore: SettingsDataStore,
    private val credentialStore: CredentialStore,
) : ViewModel() {

    /**
     * 是否需要展示首启引导。初始为 `false`：DataStore 第一次发出值之前不显示，避免老用户闪一下引导页。
     */
    val shouldShowOnboarding: StateFlow<Boolean> =
        settingsDataStore.onboardingShown
            .map { shown -> shouldShowOnboarding(shown) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = false,
            )

    private val mutableSetup = MutableStateFlow(OnboardingSetup())
    val setup: StateFlow<OnboardingSetup> = mutableSetup.asStateFlow()

    private val mutablePage = MutableStateFlow(OnboardingPage.WELCOME)
    val page: StateFlow<OnboardingPage> = mutablePage.asStateFlow()

    /** 是否已经保存了 Bangumi 登录凭据（一键登录回来后显示「已登录」）。 */
    val bangumiLoggedIn: StateFlow<Boolean> = credentialStore.observeStatus()
        .map { it[SourceId.BANGUMI]?.configured == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /** 构建里配置了登录中转服务和 App ID：引导里才显示一键登录相关的选项。 */
    val relayConfigured: Boolean =
        BuildConfig.BANGUMI_OAUTH_PROXY_BASE_URL.isNotBlank() && BuildConfig.BANGUMI_CLIENT_ID.isNotBlank()

    fun update(transform: (OnboardingSetup) -> OnboardingSetup) = mutableSetup.update(transform)

    fun showPage(page: OnboardingPage) {
        mutablePage.value = page
    }

    /** 打开一键登录前，先把网络相关的选择存下来：登录走不走中转、登录后读账号信息走哪个地址都看它们。 */
    fun openBangumiLogin(navigate: () -> Unit) {
        viewModelScope.launch {
            saveNetworkChoices(mutableSetup.value)
            navigate()
        }
    }

    /**
     * 完成引导：保存网络选择、手动 Token、AI 配置和补充评分的平台，最后标记引导已展示。
     * 全部写完才回调 [onPersisted] 离开引导页，免得页面销毁导致写入被取消。
     */
    fun onOnboardingComplete(onPersisted: () -> Unit = {}) {
        val setup = mutableSetup.value
        viewModelScope.launch {
            saveNetworkChoices(setup)
            setup.bangumiToken.trim().takeIf { it.isNotEmpty() }?.let { token ->
                val existing = runCatchingCancellable { credentialStore.get(SourceId.BANGUMI) }.getOrNull()
                credentialStore.put(SourceId.BANGUMI, (existing ?: SecretBundle()).copy(token = token))
                settingsDataStore.clearBangumiUsername()
            }
            setup.aiApiKey.trim().takeIf { it.isNotEmpty() }?.let { key ->
                val existing = runCatchingCancellable { credentialStore.get(SourceId.AI_PROVIDER) }.getOrNull()
                credentialStore.put(
                    SourceId.AI_PROVIDER,
                    (existing ?: SecretBundle()).copy(
                        apiKey = key,
                        baseUrl = setup.aiBaseUrl.trim().takeIf(String::isNotEmpty),
                        model = setup.aiModel.trim().takeIf(String::isNotEmpty),
                    ),
                )
                settingsDataStore.setAiProviderId(setup.aiProvider.toProviderStorageId())
            }
            settingsDataStore.setAnilistEnabled(setup.anilistEnabled)
            settingsDataStore.setJikanEnabled(setup.tenraiEnabled)
            settingsDataStore.setVndbEnabled(setup.vndbEnabled)
            settingsDataStore.setOnboardingShown(true)
            onPersisted()
        }
    }

    private suspend fun saveNetworkChoices(setup: OnboardingSetup) {
        settingsDataStore.setBangumiApiBaseUrl(
            if (setup.useCommunityProxy) {
                SettingsState.COMMUNITY_PROXY_BANGUMI_API_BASE_URL
            } else {
                SettingsState.DEFAULT_BANGUMI_API_BASE_URL
            },
        )
        settingsDataStore.setBangumiOAuthViaRelay(setup.oauthViaRelay)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
