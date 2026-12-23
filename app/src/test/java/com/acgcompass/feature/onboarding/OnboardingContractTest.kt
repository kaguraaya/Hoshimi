package com.acgcompass.feature.onboarding

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/**
 *
 * 覆盖纯 Kotlin 逻辑：是否展示引导的判定与默认文案的合规/隐私要点。
 * [OnboardingViewModel] 依赖 Android Context 的 [com.acgcompass.data.datastore.SettingsDataStore]，
 * 其端到端行为由插桩测试覆盖。
 */
class OnboardingContractTest : StringSpec({

    "未展示过引导时应展示（onboardingShown == false）" {
        shouldShowOnboarding(onboardingShown = false) shouldBe true
    }

    "已展示过引导时不再展示（onboardingShown == true）" {
        shouldShowOnboarding(onboardingShown = true) shouldBe false
    }

    "默认引导包含五条核心说明：口味推荐、本地保存、资料来源与社区 API、AI 可选、不提供播放下载" {
        val state = OnboardingUiState.DEFAULT
        state.highlights shouldHaveSize 5

        val allText = (state.highlights.joinToString { it.title + it.description })
        allText shouldContain "播放"
        allText shouldContain "下载"
        allText shouldContain "这台手机"
        allText shouldContain "和你的账号同步"
        // Hoshimi 没有自己的云端存储，说明里不提「云备份」「云端」，免得让人以为数据还会上传到别处。
        allText shouldNotContain "云备份"
        allText shouldNotContain "云端"
        allText shouldContain "反代"
        allText shouldContain "API Key"
    }

    "默认引导提供主操作按钮文案" {
        OnboardingUiState.DEFAULT.confirmLabel shouldBe "开始使用"
    }

    "DeepSeek 默认使用 v4 flash 模型" {
        OnboardingDefaults.AI_MODEL shouldBe "deepseek-v4-flash"
    }

    "换 AI 服务商时地址和模型名跟着换成它的预设" {
        val setup = OnboardingSetup().withProvider(com.acgcompass.feature.settings.AiProviderOption.OPENROUTER)
        setup.aiBaseUrl shouldBe com.acgcompass.feature.settings.AiProviderOption.OPENROUTER.defaultBaseUrl
        setup.aiModel shouldBe com.acgcompass.feature.settings.AiProviderOption.OPENROUTER.defaultModel
    }
})
