package com.acgcompass.data.repository

import android.content.Context
import com.acgcompass.core.common.DispatcherProvider
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.backup.AppProcessControl
import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.WebLoginSession
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.local.AcgCompassDatabase
import com.acgcompass.domain.repository.LocalDataResetException
import com.acgcompass.domain.repository.LocalDataResetter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@Singleton
@Suppress("LongParameterList") // 要清的每一处各是一个依赖
class LocalDataResetterImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AcgCompassDatabase,
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
    private val webLoginSession: WebLoginSession,
    private val process: AppProcessControl,
    private val dispatchers: DispatcherProvider,
) : LocalDataResetter {

    /**
     * 整段在后台线程、不可取消地做完：Room 不许在主线程清表；清设置时「引导已显示」也没了，
     * 界面会马上切到引导页、取消发起清除的协程。这两件事任何一件都会让清除停在一半。
     *
     * 设置最后清。前面有没删掉的就不清设置、不重启，让界面提示再试。
     * 删完重启应用：几个设置存储和缓存在内存里还有旧内容，不重启的话之后可能被写回去。
     */
    override suspend fun reset() = withContext(dispatchers.io + NonCancellable) {
        // 停后台工作只是尽量：没停掉的会随下面的重启一起结束。
        runCatchingCancellable { process.cancelAllWork() }
        val failed = ArrayList<String>()
        suspend fun step(part: String, block: suspend () -> Unit) {
            if (runCatchingCancellable { block() }.isFailure) failed += part
        }
        step("登录凭据") { credentialStore.clearAll() }
        // 登录页的 Cookie 和网页存储不在下面删的目录里，要单独清，否则回到首次使用后仍是上一个账号的网站身份。
        step("登录页的网站登录状态") { webLoginSession.clear() }
        step("收藏、评分等记录") { database.clearAllTables() }
        step("缓存") {
            clearDirectory(context.cacheDir)
            clearDirectory(context.codeCacheDir)
        }
        step("自动备份、闪退记录等文件") { clearDirectory(context.filesDir) }
        step("后台任务记录") { clearDirectory(context.noBackupFilesDir) }
        if (failed.isNotEmpty()) throw LocalDataResetException(failed)
        // 设置文件已经随上面的目录删掉；这里把内存里的也清掉（万一重启没成功，界面也会回到引导页）。
        runCatchingCancellable { settingsDataStore.clearAll() }
        process.restart()
    }

    /** 删掉目录下的所有文件；删完还有文件留着就算失败。 */
    private fun clearDirectory(dir: File) {
        dir.deleteRecursively()
        check(!dir.exists() || dir.walk().none { it.isFile }) { "${dir.name} 里还有文件没删掉" }
    }
}
