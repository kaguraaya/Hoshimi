package com.acgcompass.feature.settings

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.acgcompass.app.navigation.AccountSwitchDialog
import com.acgcompass.app.navigation.RelaySyncOfferDialog
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.acgcompass.data.sync.BangumiRelayOffers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 经登录中转同步：设置里的开关和登录后弹出的提示（浅色 / 深色），以及换账号提示，只供人工检查。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h900dp-420dpi")
class RelaySyncScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun loginCardLight() = card(dark = false, name = "relay-sync-card-light")

    @Test
    fun loginCardDark() = card(dark = true, name = "relay-sync-card-dark")

    @Test
    fun offerDialogLight() = dialog(dark = false, name = "relay-sync-offer-light")

    @Test
    fun offerDialogDark() = dialog(dark = true, name = "relay-sync-offer-dark")

    @Test
    fun accountSwitchDialogLight() {
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                AccountSwitchDialog(from = "old_user", to = "new_user", onChoose = {})
            }
        }
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/account-switch-light.png")
    }

    private fun card(dark: Boolean, name: String) {
        compose.setContent {
            AcgCompassTheme(darkTheme = dark, dynamicColor = false) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    BangumiOAuthLoginCard(
                        relay = BangumiRelayToggles(
                            loginViaRelay = true,
                            syncViaRelay = false,
                            onLoginRelayChange = {},
                            onSyncRelayChange = {},
                        ),
                        onLogin = {},
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun dialog(dark: Boolean, name: String) {
        compose.setContent {
            AcgCompassTheme(darkTheme = dark, dynamicColor = false) {
                RelaySyncOfferDialog(reason = BangumiRelayOffers.PROXY_NOT_FORWARDED_REASON, onAnswer = {})
            }
        }
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
