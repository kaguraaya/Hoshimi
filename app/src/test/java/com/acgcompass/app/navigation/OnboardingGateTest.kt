package com.acgcompass.app.navigation

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** 首启引导只在导航图就绪后才跳，避免数据库自检期间跳转崩溃。 */
class OnboardingGateTest : StringSpec({
    "waits until the navigation graph has a current page" {
        shouldOpenOnboarding(shouldShow = true, currentRoute = null) shouldBe false
    }

    "opens onboarding once the home page is showing" {
        shouldOpenOnboarding(shouldShow = true, currentRoute = AppDestination.Home.route) shouldBe true
    }

    "does nothing when onboarding is done or already open" {
        shouldOpenOnboarding(shouldShow = false, currentRoute = AppDestination.Home.route) shouldBe false
        shouldOpenOnboarding(shouldShow = true, currentRoute = AppDestination.Onboarding.route) shouldBe false
    }
})
