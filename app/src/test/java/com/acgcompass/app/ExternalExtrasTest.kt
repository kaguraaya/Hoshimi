package com.acgcompass.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 别的应用打开主页面时带的附加参数一律丢掉；口味码链接只靠链接地址，照常能用。 */
@RunWith(RobolectricTestRunner::class)
// 只处理 Intent：用普通 Application，不跑应用自己的启动流程（会排后台任务，测试结束后还在跑）。
@Config(sdk = [34], application = Application::class)
class ExternalExtrasTest {
    @Test
    fun navigationExtrasFromOtherAppsAreDropped() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("hoshimi://taste/HSM1.abc"))
            .putExtra("android-support-nav:controller:deepLinkIds", intArrayOf(1, 2))
            .putExtra("android-support-nav:controller:deepLinkArgs", arrayListOf<android.os.Bundle>())
            .putExtra("anything", "x")

        dropExternalExtras(intent)

        assertNull(intent.extras)
        assertNull(intent.getIntArrayExtra("android-support-nav:controller:deepLinkIds"))
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("hoshimi://taste/HSM1.abc", intent.dataString)
    }

    @Test
    fun launcherIntentStaysUsable() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        dropExternalExtras(intent)
        dropExternalExtras(null)

        assertNull(intent.extras)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(setOf(Intent.CATEGORY_LAUNCHER), intent.categories)
    }
}
