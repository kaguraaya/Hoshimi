package com.acgcompass.data.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** 一个安装包（或已安装应用）的身份：包名、版本和签名证书（SHA-256，小写十六进制）。 */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    /** 读不到签名时为空集合。 */
    val signers: Set<String>,
)

/** 读安装包和当前应用的身份；单元测试里换成假的。 */
interface ApkInspector {
    /** 解析下载的安装包；不是有效的安装包时返回 null。 */
    fun inspect(apk: File): ApkFacts?

    /** 当前安装的这个应用。 */
    fun installed(): ApkFacts
}

/**
 * 下载的安装包能不能装：包名一致、版本号更高、版本名和发布标签一致、签名和当前应用相同。
 * 返回 null 表示可以装，否则是给用户看的原因。
 *
 * 签名读不到时（个别系统解析安装包时不返回签名）不在这里拦：系统安装器本身不允许签名不同的包覆盖已装应用，
 * 这里提前查只是为了给出清楚的提示。
 */
fun installProblem(apk: ApkFacts?, installed: ApkFacts, candidate: UpdateCandidate): String? = when {
    apk == null -> "下载的文件不是有效的安装包"
    apk.packageName != installed.packageName -> "安装包不是 Hoshimi（${apk.packageName}）"
    apk.versionCode <= installed.versionCode -> "安装包的版本号（${apk.versionCode}）不比当前（${installed.versionCode}）新"
    apk.versionName?.let(AppVersion::parseName) != candidate.version -> "安装包的版本名（${apk.versionName}）和发布标签不一致"
    apk.signers.isNotEmpty() && installed.signers.isNotEmpty() && apk.signers != installed.signers ->
        "安装包的签名和当前应用不同，已拒绝安装"
    else -> null
}

@Singleton
class AndroidApkInspector @Inject constructor(
    @ApplicationContext private val context: Context,
) : ApkInspector {

    override fun inspect(apk: File): ApkFacts? {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(signatureFlag().toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.path, signatureFlag())
        }
        return info?.toFacts()
    }

    override fun installed(): ApkFacts {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(signatureFlag().toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, signatureFlag())
        }
        return info.toFacts()
    }

    @SuppressLint("PackageManagerGetSignatures") // 只用来比较两个包的签名是否相同，不拿签名做别的判断
    private fun signatureFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun PackageInfo.toFacts() = ApkFacts(
        packageName = packageName,
        versionCode = PackageInfoCompat.getLongVersionCode(this),
        versionName = versionName,
        signers = currentSigners().mapTo(mutableSetOf()) { it.sha256() },
    )

    /** 当前的签名证书：多签名时取全部，单签名（可能带轮换历史）时取最新一张。 */
    private fun PackageInfo.currentSigners(): List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val info = signingInfo
        when {
            info == null -> emptyList()
            info.hasMultipleSigners() -> info.apkContentsSigners.orEmpty().toList()
            else -> listOfNotNull(info.signingCertificateHistory?.lastOrNull())
        }
    } else {
        @Suppress("DEPRECATION")
        signatures.orEmpty().toList()
    }

    private fun Signature.sha256(): String =
        MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString("") { "%02x".format(it) }
}
