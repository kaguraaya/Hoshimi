package com.acgcompass.data.backup

import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.system.exitProcess

/**
 * 清除或替换本机数据时要用到的进程级操作：停掉后台工作、重启应用。
 *
 * 单独拿出来是为了测试时能换掉（真的重启会结束测试进程）。
 */
open class AppProcessControl @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** 取消所有后台工作，最多等几秒。 */
    open fun cancelAllWork() {
        WorkManager.getInstance(context).cancelAllWork().result.get(CANCEL_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    /** 结束当前进程并重新打开应用：内存里的设置、缓存和后台状态都从头来。 */
    open fun restart() = restartApp(context)

    private companion object {
        const val CANCEL_WAIT_SECONDS = 5L
    }
}

/** 重新启动应用（结束当前进程）。 */
internal fun restartApp(context: Context) {
    val component = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
    context.startActivity(Intent.makeRestartActivityTask(component))
    exitProcess(0)
}
