package com.acgcompass.feature.onboarding

import androidx.annotation.VisibleForTesting
import com.acgcompass.feature.settings.AiProviderOption

/**
 * 首次启动引导（Onboarding）的 UI 契约。
 *
 * 引导只承载**纯静态、可安全展示**的说明文案和用户在引导里做的选择；凭据只在完成时交给加密存储，绝不写进这里的常量。
 */

/** 欢迎页每一条说明前面的图标。 */
enum class OnboardingIcon { TASTE, DEVICE, SOURCES, AI, NO_STREAMING }

/**
 * 单条引导说明项。
 *
 * @property title 说明标题（用户可读）。
 * @property description 说明正文。
 * @property icon 前面的图标。
 */
data class OnboardingHighlight(
    val title: String,
    val description: String,
    val icon: OnboardingIcon,
)

/** 引导页静态文案：标题、副标题、欢迎页说明项与完成按钮文案。 */
data class OnboardingUiState(
    val title: String,
    val subtitle: String,
    val highlights: List<OnboardingHighlight>,
    val confirmLabel: String,
) {
    companion object {
        /** 默认引导文案：产品定位、数据存放、资料来源与社区 API、AI 可选、不提供播放下载。 */
        val DEFAULT: OnboardingUiState = OnboardingUiState(
            title = "欢迎使用 Hoshimi",
            subtitle = "个人动画口味推荐与 ACG 作品资料助手 · 数据存在本机",
            highlights = listOf(
                OnboardingHighlight(
                    title = "按你的口味推荐动画",
                    description = "评几部看过的动画，就能生成口味画像、预计评分和口味匹配度（只针对动画），不需要 AI。",
                    icon = OnboardingIcon.TASTE,
                ),
                OnboardingHighlight(
                    title = "数据存在这台设备上",
                    description = "收藏、评分和口味画像存在这台手机上。登录 Bangumi 后，收藏和评分会和你的账号同步，" +
                        "换手机时重新登录就能拉回来；也可以在「我的 → 备份与导出」里导出一份。",
                    icon = OnboardingIcon.DEVICE,
                ),
                OnboardingHighlight(
                    title = "资料来自 Bangumi 等平台",
                    description = "作品资料主要来自 Bangumi；国内网络连不上官方地址，所以默认经社区 API（第三方反代）获取。" +
                        "AniList、Tenrai（MAL 评分）、VNDB 不用填 Key 就能补充评分。",
                    icon = OnboardingIcon.SOURCES,
                ),
                OnboardingHighlight(
                    title = "AI 是可选的增强",
                    description = "填上你自己的 AI 服务 API Key，可以细分社区标签（画像会更准）、生成无剧透评价；不填也能用。",
                    icon = OnboardingIcon.AI,
                ),
                OnboardingHighlight(
                    title = "不提供播放和下载",
                    description = "Hoshimi 只整理作品资料、帮你挑作品，不提供在线播放、下载或任何盗版资源。",
                    icon = OnboardingIcon.NO_STREAMING,
                ),
            ),
            confirmLabel = "开始使用",
        )
    }
}

/**
 * 引导里的选择和填写，完成时一次性保存。Token 和 API Key 只交给加密存储，绝不写进 DataStore 或日志。
 *
 * @property useCommunityProxy Bangumi 公开资料是否经社区 API 获取。
 * @property oauthViaRelay 一键登录是否经登录中转服务。
 * @property bangumiToken 手动填的 Bangumi Access Token（可留空）。
 * @property aiProvider 选的 AI 服务商。
 * @property aiApiKey AI 服务 API Key（可留空，留空就不配置 AI）。
 * @property aiBaseUrl OpenAI 兼容端点（跟着服务商预设，可改）。
 * @property aiModel 模型名（跟着服务商预设，可改）。
 * @property anilistEnabled / tenraiEnabled / vndbEnabled 补充评分的平台。
 */
data class OnboardingSetup(
    val useCommunityProxy: Boolean = true,
    val oauthViaRelay: Boolean = true,
    val bangumiToken: String = "",
    val aiProvider: AiProviderOption = AiProviderOption.DEEPSEEK,
    val aiApiKey: String = "",
    val aiBaseUrl: String = OnboardingDefaults.AI_BASE_URL,
    val aiModel: String = OnboardingDefaults.AI_MODEL,
    val anilistEnabled: Boolean = true,
    val tenraiEnabled: Boolean = true,
    val vndbEnabled: Boolean = true,
) {
    /** 换服务商时，地址和模型名跟着换成它的预设。 */
    fun withProvider(provider: AiProviderOption): OnboardingSetup =
        copy(aiProvider = provider, aiBaseUrl = provider.defaultBaseUrl, aiModel = provider.defaultModel)
}

/** 引导页快速配置的可编辑默认值（DeepSeek 预设）。 */
object OnboardingDefaults {
    val AI_BASE_URL: String = AiProviderOption.DEEPSEEK.defaultBaseUrl
    val AI_MODEL: String = AiProviderOption.DEEPSEEK.defaultModel
}

/** 引导的几页。 */
enum class OnboardingPage(val title: String, val optional: Boolean = false) {
    WELCOME("欢迎"),
    NETWORK("网络"),
    LOGIN("登录 Bangumi", optional = true),
    AI("AI 增强", optional = true),
    FINISH("完成"),
}

/**
 * 根据「引导是否已展示」的持久化标志，判断是否需要展示首启引导。
 *
 * 纯函数，便于单元测试：仅当 [onboardingShown] 为 `false`（即从未展示过）时返回 `true`。
 */
@VisibleForTesting
internal fun shouldShowOnboarding(onboardingShown: Boolean): Boolean = !onboardingShown
