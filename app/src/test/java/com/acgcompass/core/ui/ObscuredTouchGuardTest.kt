package com.acgcompass.core.ui

import android.app.Application
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 登录、授权页面上：被别的应用的悬浮窗盖住时不接收点击，离开页面后恢复。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ObscuredTouchGuardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun plainView() = View(ApplicationProvider.getApplicationContext())

    @Test
    fun guardFiltersObscuredTouchesAndRestoresAfterwards() {
        val view = plainView()
        ObscuredTouchGuard.acquire(view)
        assertTrue(view.filterTouchesWhenObscured)
        assertFalse(view.onFilterTouchEventForSecurity(touch(MotionEvent.FLAG_WINDOW_IS_OBSCURED)))
        assertTrue(view.onFilterTouchEventForSecurity(touch(0)))

        ObscuredTouchGuard.release(view)
        assertFalse(view.filterTouchesWhenObscured)
    }

    @Test
    fun nestedGuardsRestoreOnlyWhenTheLastOneLeaves() {
        val view = plainView()
        ObscuredTouchGuard.acquire(view)
        ObscuredTouchGuard.acquire(view)
        ObscuredTouchGuard.release(view)
        assertTrue(view.filterTouchesWhenObscured)
        ObscuredTouchGuard.release(view)
        assertFalse(view.filterTouchesWhenObscured)
    }

    @Test
    fun aViewThatAlreadyFilteredKeepsFiltering() {
        val view = plainView().apply { filterTouchesWhenObscured = true }
        ObscuredTouchGuard.acquire(view)
        ObscuredTouchGuard.release(view)
        assertTrue(view.filterTouchesWhenObscured)
    }

    @Test
    fun composableGuardsItsWindowWhileShown() {
        var shown by mutableStateOf(true)
        var root: View? = null
        composeRule.setContent {
            root = LocalView.current
            if (shown) BlockObscuredTouches()
        }
        composeRule.waitForIdle()
        assertNotNull(root)
        assertTrue(root!!.filterTouchesWhenObscured)

        shown = false
        composeRule.waitForIdle()
        assertFalse(root!!.filterTouchesWhenObscured)
    }

    private fun touch(flags: Int): MotionEvent {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = 1f
                y = 1f
            },
        )
        return MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, flags)
    }
}
