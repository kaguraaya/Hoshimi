package com.acgcompass.data.update

import android.app.Application
import android.content.Context
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.data.datastore.SettingsDataStore
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 整条流程：检查 → 提示 → 下载 → 核对 → 交给安装器（GitHub 换成本机模拟服务器，安装器和包解析换成假的）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AppUpdateManagerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = SettingsDataStore(context)
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val apkBytes = ByteArray(50_000) { (it * 7).toByte() }
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
    private lateinit var endpoints: UpdateEndpoints

    private val installed = ApkFacts("com.kaguraaya.hoshimi", 105, "0.59.0", setOf("official"))
    private val inspector = object : ApkInspector {
        var facts: ApkFacts? = ApkFacts("com.kaguraaya.hoshimi", 106, "0.60.0", setOf("official"))
        var inspected: File? = null
        override fun inspect(apk: File): ApkFacts? {
            inspected = apk
            assertTrue("核对时安装包应已下载完", apk.length() == apkBytes.size.toLong())
            return facts
        }
        override fun installed() = this@AppUpdateManagerTest.installed
    }
    private val installer = object : UpdateInstaller {
        var allowed = true
        val installs: MutableList<File> = java.util.concurrent.CopyOnWriteArrayList()
        override fun canInstall() = allowed
        override fun openInstallPermissionSettings(context: Context) = Unit
        override fun install(apk: File) {
            installs += apk
        }
    }

    @Before
    fun setUp() {
        // 设置存储在同一个测试进程里是共用的，先把更新相关的几项恢复成默认。
        runBlocking {
            settings.setAppUpdateAutoCheck(true)
            settings.setAppUpdateSkippedTag("")
            settings.setAppUpdateLastCheck(0L, "")
        }
        server.start()
        endpoints = UpdateEndpoints(
            latestReleaseUrl = server.url("/repos/kaguraaya/Hoshimi/releases/latest").toString(),
            releasePagePrefix = server.url("/kaguraaya/Hoshimi/releases/").toString(),
            downloadPrefix = server.url("/kaguraaya/Hoshimi/releases/download/").toString(),
            allowedHosts = setOf(server.hostName),
            requireHttps = false,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun manager(enabled: Boolean = true, version: String = "0.59.0"): AppUpdateManager {
        val client = OkHttpClient.Builder().followRedirects(false).build()
        return AppUpdateManager(
            context = context,
            settings = settings,
            http = UpdateHttp(client, endpoints, "test"),
            endpoints = endpoints,
            inspector = inspector,
            installer = installer,
            config = UpdateConfig(enabled = enabled, currentVersionName = version),
            scope = scope,
        )
    }

    private fun enqueueRelease(tag: String = "v0.60.0") {
        val name = "Hoshimi-${tag.removePrefix("v")}.apk"
        server.enqueue(
            MockResponse().setBody(
                UpdateTestData.release(
                    tag = tag,
                    size = apkBytes.size.toLong(),
                    digest = "sha256:$apkSha",
                    downloadUrl = "${endpoints.downloadPrefix}$tag/$name",
                    htmlUrl = "${endpoints.releasePagePrefix}tag/$tag",
                ),
            ),
        )
    }

    private fun enqueueApk() = server.enqueue(MockResponse().setBody(Buffer().write(apkBytes)))

    /** 状态先变成「安装中」再交给安装器，所以要等安装器真的收到。 */
    private suspend fun awaitInstalls(count: Int) = withTimeout(10_000) {
        while (installer.installs.size < count) kotlinx.coroutines.delay(20)
    }

    private suspend fun AppUpdateManager.awaitState(predicate: (UpdateState) -> Boolean): UpdateState =
        withTimeout(10_000) { state.first(predicate) }

    @Test
    fun launchCheckFindsNewVersionAndPrompts() = runBlocking {
        enqueueRelease()
        val m = manager()
        m.checkOnLaunch()
        val available = m.awaitState { it is UpdateState.Available } as UpdateState.Available
        assertEquals(AppVersion(0, 60, 0), available.candidate.version)
        assertTrue(m.prompt.value)
        assertEquals("发现新版本 0.60.0", settings.appUpdateLastCheck.first()?.second)
    }

    @Test
    fun upToDateDoesNotPrompt() = runBlocking {
        enqueueRelease(tag = "v0.59.0")
        val m = manager()
        m.checkOnLaunch()
        m.awaitState { it is UpdateState.UpToDate }
        assertFalse(m.prompt.value)
        assertEquals("已是最新（最新发布 0.59.0）", settings.appUpdateLastCheck.first()?.second)
    }

    @Test
    fun everyManualCheckWithoutUpdateTellsTheUser() = runBlocking {
        val m = manager()
        val messages = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val collector = scope.launch { m.manualResult.collect { messages.send(it) } }
        // 打开应用时的自动检查不弹提示。
        enqueueRelease(tag = "v0.59.0")
        m.checkOnLaunch()
        m.awaitState { it is UpdateState.UpToDate }
        repeat(2) {
            enqueueRelease(tag = "v0.59.0")
            m.checkNow()
            assertEquals("已是最新版本", withTimeout(10_000) { messages.receive() })
        }
        // 检查失败也要说一声。
        server.enqueue(MockResponse().setResponseCode(500))
        m.checkNow()
        val failure = withTimeout(10_000) { messages.receive() }
        assertTrue(failure, failure.startsWith("检查失败"))
        // 有新版本时弹更新提示框，不再另外弹提示条。
        enqueueRelease()
        m.checkNow()
        assertTrue(withTimeout(10_000) { m.prompt.first { it } })
        assertTrue(messages.tryReceive().isFailure)
        collector.cancel()
    }

    @Test
    fun skippedVersionOnlyPromptsWhenUserAsks() = runBlocking {
        settings.setAppUpdateSkippedTag("v0.60.0")
        enqueueRelease()
        val m = manager()
        m.checkOnLaunch()
        m.awaitState { it is UpdateState.Available }
        assertFalse(m.prompt.value)
        enqueueRelease()
        m.checkNow()
        assertTrue(withTimeout(10_000) { m.prompt.first { it } })
    }

    @Test
    fun autoCheckOffMakesNoRequest() = runBlocking {
        settings.setAppUpdateAutoCheck(false)
        val m = manager()
        m.checkOnLaunch()
        Thread.sleep(500)
        assertEquals(0, server.requestCount)
        assertEquals(UpdateState.Idle, m.state.value)
    }

    @Test
    fun unsupportedBuildMakesNoRequestEvenWhenAsked() = runBlocking {
        val m = manager(enabled = false)
        m.checkOnLaunch()
        m.checkNow()
        m.onAppResumed()
        Thread.sleep(500)
        assertEquals(0, server.requestCount)
        assertFalse(m.supported)
    }

    @Test
    fun updateDownloadsVerifiesAndHandsToInstaller() = runBlocking {
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        enqueueApk()
        m.startUpdate(candidate)
        m.awaitState { it is UpdateState.Installing }
        awaitInstalls(1)
        assertEquals(apkBytes.size.toLong(), installer.installs.single().length())
        // 用户在系统确认页点了取消。
        m.onInstallStatus(PackageInstaller.STATUS_FAILURE_ABORTED, null)
        assertEquals(UpdateState.Failed("已取消安装", candidate), m.state.value)
    }

    @Test
    fun waitsForInstallPermissionThenContinuesOnResume() = runBlocking {
        installer.allowed = false
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        enqueueApk()
        m.startUpdate(candidate)
        m.awaitState { it is UpdateState.NeedsPermission }
        assertTrue(installer.installs.isEmpty())
        installer.allowed = true
        m.onAppResumed()
        m.awaitState { it is UpdateState.Installing }
        awaitInstalls(1)
    }

    @Test
    fun differentSignerIsRefusedAndFileRemoved() = runBlocking {
        inspector.facts = ApkFacts("com.kaguraaya.hoshimi", 106, "0.60.0", setOf("someone-else"))
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        enqueueApk()
        m.startUpdate(candidate)
        val failed = m.awaitState { it is UpdateState.Failed } as UpdateState.Failed
        assertTrue(failed.message, failed.message.contains("签名"))
        assertTrue(installer.installs.isEmpty())
        assertFalse(inspector.inspected!!.exists())
    }

    @Test
    fun corruptedDownloadIsRefusedBeforeInspection() = runBlocking {
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        server.enqueue(MockResponse().setBody(Buffer().write(apkBytes.copyOf().also { it[0] = 99 })))
        m.startUpdate(candidate)
        val failed = m.awaitState { it is UpdateState.Failed } as UpdateState.Failed
        assertTrue(failed.message, failed.message.contains("SHA-256"))
        assertEquals(null, inspector.inspected)
        assertTrue(installer.installs.isEmpty())
    }

    @Test
    fun cancelDownloadGoesBackToAvailableWithoutInstalling() = runBlocking {
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        // 慢慢传，留出取消的时间。
        server.enqueue(
            MockResponse().setBody(Buffer().write(apkBytes)).throttleBody(1024, 50, TimeUnit.MILLISECONDS),
        )
        m.startUpdate(candidate)
        m.awaitState { it is UpdateState.Downloading && it.done > 0 }
        m.cancelDownload()
        assertEquals(UpdateState.Available(candidate), m.awaitState { it is UpdateState.Available })
        Thread.sleep(300)
        assertEquals(UpdateState.Available(candidate), m.state.value)
        assertTrue(installer.installs.isEmpty())
    }

    @Test
    fun reenteringTheAppKeepsTheApkWaitingForPermission() = runBlocking {
        installer.allowed = false
        enqueueRelease()
        val m = manager()
        m.checkNow()
        val candidate = (m.awaitState { it is UpdateState.Available } as UpdateState.Available).candidate
        enqueueApk()
        m.startUpdate(candidate)
        m.awaitState { it is UpdateState.NeedsPermission }
        // 用户回桌面再从图标进来：又算一次「进入应用」。
        m.checkOnLaunch()
        Thread.sleep(300)
        installer.allowed = true
        m.onAppResumed()
        m.awaitState { it is UpdateState.Installing }
        awaitInstalls(1)
        assertEquals(apkBytes.size.toLong(), installer.installs.single().length())
    }
}
