package com.acgcompass.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.acgcompass.feature.onboarding.OnboardingActions
import com.acgcompass.feature.onboarding.OnboardingForm
import com.acgcompass.feature.onboarding.OnboardingLoginStatus
import com.acgcompass.feature.onboarding.OnboardingPage
import com.acgcompass.feature.onboarding.OnboardingScreen
import com.acgcompass.feature.onboarding.OnboardingSetup
import com.acgcompass.feature.onboarding.OnboardingUiState
import com.acgcompass.feature.settings.AiProviderOption
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 首启引导各页：网络页的两个勾选框和说明、登录页的一键登录与 Token 按钮、AI 页按服务商给获取 Key 的按钮、完成页汇总。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h1400dp-420dpi")
class OnboardingWalkthroughTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun show(
        page: OnboardingPage,
        setup: OnboardingSetup = OnboardingSetup(),
        loggedIn: Boolean = false,
        actions: OnboardingActions = OnboardingActions(),
    ) {
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                OnboardingScreen(
                    state = OnboardingUiState.DEFAULT,
                    form = OnboardingForm(
                        setup,
                        page,
                        OnboardingLoginStatus(relayConfigured = true, loggedIn = loggedIn),
                    ),
                    actions = actions,
                )
            }
        }
    }

    @Test
    fun welcomePage() {
        show(OnboardingPage.WELCOME)
        compose.onNodeWithText("欢迎使用 Hoshimi").assertIsDisplayed()
        compose.onNodeWithText("不提供播放和下载").performScrollTo().assertIsDisplayed()
        shot("onboarding-welcome")
    }

    @Test
    fun networkPageExplainsBothChoices() {
        var changed: OnboardingSetup? = null
        show(OnboardingPage.NETWORK, actions = OnboardingActions(onChange = { changed = it }))
        compose.onNodeWithText("使用社区 API（推荐）").assertIsDisplayed()
        compose.onNodeWithText("很可能连不上 Bangumi 服务", substring = true).assertIsDisplayed()
        compose.onNodeWithText("经登录中转服务登录（推荐）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("不能用一键登录", substring = true).assertIsDisplayed()
        shot("onboarding-network")
        compose.onNodeWithText("经登录中转服务登录（推荐）").performClick()
        assertEquals(false, changed?.oauthViaRelay)
    }

    @Test
    fun turningOffTheCommunityApiAsksFirst() {
        var next: OnboardingPage? = null
        show(
            OnboardingPage.NETWORK,
            setup = OnboardingSetup(useCommunityProxy = false),
            actions = OnboardingActions(onShowPage = { next = it }),
        )
        compose.onNodeWithText("下一步").performClick()
        compose.onNodeWithText("不使用社区 API？").assertIsDisplayed()
        compose.onNodeWithText("继续用官方地址").performClick()
        assertEquals(OnboardingPage.LOGIN, next)
    }

    @Test
    fun loginPageOffersOneClickLoginAndTokenLink() {
        var opened = false
        show(OnboardingPage.LOGIN, actions = OnboardingActions(onOpenLogin = { opened = true }))
        compose.onNodeWithText("用 Bangumi 登录").performClick()
        assertTrue(opened)
        compose.onNodeWithText("去 Bangumi 生成 Access Token").performScrollTo().assertIsDisplayed()
        shot("onboarding-login")
    }

    @Test
    fun loginPageWithoutRelayPointsToManualToken() {
        show(OnboardingPage.LOGIN, setup = OnboardingSetup(oauthViaRelay = false))
        compose.onNodeWithText("一键登录用不了", substring = true).assertIsDisplayed()
    }

    @Test
    fun aiPageFollowsTheChosenProvider() {
        show(OnboardingPage.AI, setup = OnboardingSetup().withProvider(AiProviderOption.OPENROUTER))
        compose.onNodeWithText("去 OpenRouter 创建 API Key").performScrollTo().assertIsDisplayed()
        shot("onboarding-ai")
    }

    @Test
    fun finishPageSummarisesChoices() {
        show(OnboardingPage.FINISH, setup = OnboardingSetup(aiApiKey = "k"), loggedIn = true)
        compose.onNodeWithText("已登录").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("DeepSeek").performScrollTo().assertIsDisplayed()
        shot("onboarding-finish")
    }
}
