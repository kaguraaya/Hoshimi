package com.acgcompass.feature.auth

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.webkit.WebView
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 登录页的定时检查：页面还在时按时提示「有点慢」；离开页面后全部撤掉，不再拉着浏览器。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OAuthLoginPageClientTest {
    private val slow = mutableListOf<Boolean>()
    private val errors = mutableListOf<String?>()
    private var rendererGone = 0

    private val client = OAuthLoginPageClient(
        authorizeUrl = "https://bgm.tv/oauth/authorize",
        page = OAuthPageCallbacks(
            isRedirect = { false },
            isAllowedNavigation = { true },
            onBlockedNavigation = {},
            onRedirect = {},
            onPageRequest = {},
            onPageResult = { _, _, _ -> },
            onRendererGone = { rendererGone++ },
        ),
        onError = { errors += it },
        onNotice = {},
        onSlow = { slow += it },
    )

    /** 记下排上去和撤掉的定时任务。 */
    private class RecordingWebView(context: Context) : WebView(context) {
        val posted = mutableListOf<Runnable>()
        val removed = mutableListOf<Runnable>()

        override fun postDelayed(action: Runnable, delayMillis: Long): Boolean {
            posted += action
            return super.postDelayed(action, delayMillis)
        }

        override fun removeCallbacks(action: Runnable): Boolean {
            removed += action
            return super.removeCallbacks(action)
        }
    }

    private fun attachedWebView(): RecordingWebView {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return RecordingWebView(activity).also(activity::setContentView)
    }

    @Test
    fun slowHintFiresWhilePageIsOpen() {
        client.open(attachedWebView())
        assertEquals(2, client.pendingChecks)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9))

        assertEquals(listOf(true), slow)
        assertEquals(1, client.pendingChecks)
    }

    @Test
    fun leavingPageRemovesScheduledChecks() {
        val view = attachedWebView()
        client.open(view)
        client.dispose()

        assertEquals(0, client.pendingChecks)
        assertEquals(2, view.posted.size)
        assertEquals(view.posted, view.removed)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        assertTrue(slow.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun rendererCrashIsHandledWithoutTakingTheAppDown() {
        val view = attachedWebView()
        client.open(view)

        val handled = client.onRenderProcessGone(view, null)

        assertTrue(handled)
        assertEquals(1, rendererGone)
        assertEquals(0, client.pendingChecks)
        assertEquals(null, view.parent)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        assertTrue(errors.isEmpty())
    }
}
