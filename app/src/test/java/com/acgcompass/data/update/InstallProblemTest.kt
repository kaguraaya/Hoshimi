package com.acgcompass.data.update

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallProblemTest {

    private val installed = ApkFacts("com.kaguraaya.hoshimi", 105, "0.59.0", setOf("aa"))
    private val candidate = UpdateTestData.candidate()
    private val good = ApkFacts("com.kaguraaya.hoshimi", 106, "0.60.0", setOf("aa"))

    private fun assertProblem(apk: ApkFacts?, part: String) {
        val problem = installProblem(apk, installed, candidate)
        assertTrue("应拒绝：$apk", problem != null && problem.contains(part))
    }

    @Test
    fun matchingPackageNewerVersionSameSignerIsInstallable() {
        assertNull(installProblem(good, installed, candidate))
    }

    @Test
    fun rejectsWrongPackageVersionOrSigner() {
        assertProblem(null, "不是有效的安装包")
        assertProblem(good.copy(packageName = "com.kaguraaya.hoshimi.preview"), "不是 Hoshimi")
        assertProblem(good.copy(versionCode = 105), "不比当前")
        assertProblem(good.copy(versionCode = 104), "不比当前")
        assertProblem(good.copy(versionName = "0.61.0"), "版本名")
        assertProblem(good.copy(versionName = null), "版本名")
        assertProblem(good.copy(signers = setOf("bb")), "签名")
        assertProblem(good.copy(signers = setOf("aa", "bb")), "签名")
    }

    @Test
    fun unreadableSignatureIsLeftToTheSystemInstaller() {
        // 读不到签名时交给系统：系统本身不允许签名不同的包覆盖已装应用。
        assertNull(installProblem(good.copy(signers = emptySet()), installed, candidate))
    }
}
