package com.acgcompass.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import com.acgcompass.core.common.runCatchingCancellable
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** 把核对过的安装包交给系统安装器。 */
interface UpdateInstaller {
    /** 用户有没有允许本应用安装应用（「安装未知应用」）。 */
    fun canInstall(): Boolean

    /** 打开系统里允许本应用安装应用的设置页。 */
    fun openInstallPermissionSettings(context: Context)

    /** 提交安装；结果经 [UpdateInstallReceiver] 回到 [AppUpdateManager.onInstallStatus]。 */
    fun install(apk: File)
}

@Singleton
class AndroidUpdateInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
) : UpdateInstaller {

    override fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    override fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Android 12 起，应用更新自己时可以不弹系统确认框（还要求本应用目标版本够新，见设计文档）；
            // 不满足条件时系统照样会要求确认，结果里给出 STATUS_PENDING_USER_ACTION。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                writeApk(session, apk)
                session.commit(resultCallback(sessionId).intentSender)
                committed = true
            }
        } finally {
            if (!committed) installer.abandonSession(sessionId)
        }
    }

    private fun writeApk(session: PackageInstaller.Session, apk: File) {
        session.openWrite("base.apk", 0, apk.length()).use { out ->
            apk.inputStream().use { it.copyTo(out) }
            session.fsync(out)
        }
    }

    /** 系统要往这个 Intent 里填安装结果，所以必须可变；Intent 已指定本应用的接收器，别人拿不走。 */
    private fun resultCallback(sessionId: Int): PendingIntent {
        val callback = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, sessionId, callback, flags)
    }
}

/**
 * 接收系统安装器的结果（不导出，只有系统通过本应用给出的 PendingIntent 能发进来）。需要用户确认时
 * 直接打开系统的确认页：这时用户刚在应用里点了「更新」，应用在前台。
 */
@AndroidEntryPoint
class UpdateInstallReceiver : BroadcastReceiver() {

    @Inject
    lateinit var manager: AppUpdateManager

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatchingCancellable { context.startActivity(confirm) }
                    .onFailure { manager.onInstallStatus(PackageInstaller.STATUS_FAILURE, "打不开系统安装确认页") }
                return
            }
        }
        manager.onInstallStatus(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
