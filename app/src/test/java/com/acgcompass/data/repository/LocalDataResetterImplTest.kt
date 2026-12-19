package com.acgcompass.data.repository

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.core.common.DispatcherProvider
import com.acgcompass.data.backup.AppProcessControl
import com.acgcompass.data.credential.CredentialStatus
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.RedactedCredentials
import com.acgcompass.data.credential.SecretBundle
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.credential.WebLoginSession
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.local.AcgCompassDatabase
import com.acgcompass.domain.repository.LocalDataResetException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 「清除本地数据」要真的删干净：数据库、文件、缓存、设置都清掉后才重启。
 *
 * 数据库不允许主线程查询（和手机上一样），测试本身跑在主线程上：清表要是没切到后台线程，就会抛异常、清除停在一半。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalDataResetterImplTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AcgCompassDatabase::class.java).build()
    private val settings = SettingsDataStore(context)
    private val events = mutableListOf<String>()

    private val process = object : AppProcessControl(context) {
        override fun cancelAllWork() {
            events += "cancel work"
        }

        override fun restart() {
            // 重启时设置应当已经清掉（最后一步才重启）。
            val onboardingShown = runBlocking { settings.onboardingShown.first() }
            events += "restart (onboarding shown: $onboardingShown)"
        }
    }

    private val webLogin = object : WebLoginSession {
        override suspend fun clear() {
            events += "clear web login"
        }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun resetEmptiesDatabaseFilesAndSettingsThenRestarts() = runBlocking {
        seedLocalData()

        resetter(RecordingCredentials()).reset()

        assertEquals(0, taskRunCount())
        assertNoFiles(context.filesDir)
        assertNoFiles(context.cacheDir)
        assertNoFiles(context.noBackupFilesDir)
        assertEquals(
            listOf("cancel work", "clear credentials", "clear web login", "restart (onboarding shown: false)"),
            events,
        )
    }

    @Test
    fun resetFinishesEvenWhenTheCallerIsCancelled() = runBlocking {
        seedLocalData()

        // 清设置后界面会切到引导页、取消发起清除的协程；清除本身不能因此停下。
        val job = launch(start = CoroutineStart.UNDISPATCHED) { resetter(RecordingCredentials()).reset() }
        job.cancel()
        job.join()

        assertEquals(0, taskRunCount())
        assertNoFiles(context.filesDir)
        assertTrue(events.last().startsWith("restart"))
    }

    @Test
    fun failedStepIsReportedAndSettingsStayWithoutRestart() = runBlocking {
        seedLocalData()

        try {
            resetter(RecordingCredentials(fail = true)).reset()
            fail("没删掉的部分应当报出来")
        } catch (e: LocalDataResetException) {
            assertEquals(listOf("登录凭据"), e.parts)
        }

        // 其余部分照样删了，但设置没清、没重启，界面停在原页提示再试。
        assertEquals(0, taskRunCount())
        assertTrue(settings.onboardingShown.first())
        assertFalse(events.any { it.startsWith("restart") })
    }

    private fun resetter(credentials: CredentialStore) = LocalDataResetterImpl(
        context = context,
        database = db,
        credentialStore = credentials,
        settingsDataStore = settings,
        webLoginSession = webLogin,
        process = process,
        dispatchers = RealDispatchers,
    )

    private suspend fun seedLocalData() {
        settings.setOnboardingShown(true)
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO task_runs (taskKey, running, updatedAt) VALUES ('sync', 0, 1)",
            )
        }
        File(context.filesDir, "auto-backups").apply { mkdirs() }.resolve("backup.json").writeText("{}")
        File(context.filesDir, "diagnostics").apply { mkdirs() }.resolve("crash-log.txt").writeText("crash")
        File(context.cacheDir, "http_cache").apply { mkdirs() }.resolve("entry.0").writeText("cached")
        File(context.noBackupFilesDir, "androidx.work.workdb").writeText("work")
        assertEquals(1, taskRunCount())
    }

    private suspend fun taskRunCount(): Int = withContext(Dispatchers.IO) {
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM task_runs").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }
    }

    private fun assertNoFiles(dir: File) {
        assertTrue("${dir.name} 里还有文件", !dir.exists() || dir.walk().none { it.isFile })
    }

    private inner class RecordingCredentials(private val fail: Boolean = false) : CredentialStore {
        override suspend fun put(source: SourceId, secret: SecretBundle) = Unit
        override suspend fun get(source: SourceId): SecretBundle? = null
        override suspend fun clear(source: SourceId) = Unit
        override suspend fun clearAll() {
            if (fail) throw IOException("加密存储打不开")
            events += "clear credentials"
        }

        override fun observeStatus(): Flow<Map<SourceId, CredentialStatus>> = flowOf(emptyMap())
        override suspend fun exportRedacted(): RedactedCredentials = RedactedCredentials()
    }

    private object RealDispatchers : DispatcherProvider {
        override val io = Dispatchers.IO
        override val default = Dispatchers.Default
        override val main = Dispatchers.IO
    }
}
