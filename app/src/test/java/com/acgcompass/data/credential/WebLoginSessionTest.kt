package com.acgcompass.data.credential

import android.app.Application
import android.webkit.CookieManager
import com.acgcompass.core.common.DispatcherProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebLoginSessionTest {

    private object ImmediateDispatchers : DispatcherProvider {
        override val io = Dispatchers.Unconfined
        override val default = Dispatchers.Unconfined
        override val main = Dispatchers.Unconfined
    }

    @Test
    fun clearRemovesTheLoginPageCookies() = runBlocking {
        val cookies = CookieManager.getInstance()
        cookies.setCookie("https://bgm.tv", "chii_auth=signed-in")
        cookies.setCookie("https://oauth.example.org", "session=abc")
        assertTrue(cookies.hasCookies())

        AndroidWebLoginSession(ImmediateDispatchers).clear()

        assertNull(cookies.getCookie("https://bgm.tv"))
        assertNull(cookies.getCookie("https://oauth.example.org"))
    }

    @Test
    fun clearingWhenNothingIsStoredIsHarmless() = runBlocking {
        AndroidWebLoginSession(ImmediateDispatchers).clear()
        AndroidWebLoginSession(ImmediateDispatchers).clear()

        assertNull(CookieManager.getInstance().getCookie("https://bgm.tv"))
    }
}
