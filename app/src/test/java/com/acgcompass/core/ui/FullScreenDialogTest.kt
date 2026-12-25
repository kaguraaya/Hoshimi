package com.acgcompass.core.ui

import android.app.Application
import android.view.View
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager.LayoutParams
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.window.DialogWindowProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 全屏对话框的窗口铺满整个屏幕、不从状态栏下面开始，底部的按钮才不会被推出去。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class FullScreenDialogTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun windowCoversTheWholeScreenIncludingSystemBars() {
        lateinit var content: View
        rule.setContent {
            FullScreenDialog(onDismissRequest = {}) {
                content = LocalView.current
                Box(Modifier.fillMaxSize())
            }
        }
        rule.waitForIdle()

        val window = (content.parent as DialogWindowProvider).window
        assertEquals(LayoutParams.MATCH_PARENT, window.attributes.width)
        assertEquals(LayoutParams.MATCH_PARENT, window.attributes.height)
        assertEquals("窗口不避让系统栏", 0, window.attributes.fitInsetsTypes)
        val lightStatusBar = window.insetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS
        assertEquals("深色底上用浅色图标", 0, lightStatusBar)
        assertEquals("内容和窗口一样大", window.decorView.width to window.decorView.height, content.width to content.height)
    }
}
