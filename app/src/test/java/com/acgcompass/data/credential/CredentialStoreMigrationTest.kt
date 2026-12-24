package com.acgcompass.data.credential

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 凭据从旧文件迁到 Keystore 加密的新文件：成功、失败、密钥丢失、写盘失败几种情况。 */
@RunWith(RobolectricTestRunner::class)
// 只要一个 Context 读写 SharedPreferences：用普通 Application，不跑应用自己的启动流程（会排后台任务，测试结束后还在跑）。
@Config(sdk = [34], application = Application::class)
class CredentialStoreMigrationTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteSharedPreferences(CredentialStoreImpl.PREFS_FILE_NAME)
    }

    private fun vaultText(): String? =
        context.getSharedPreferences(CredentialStoreImpl.PREFS_FILE_NAME, Context.MODE_PRIVATE).getString("vault", null)

    @Test
    fun freshInstallStartsEmptyAndPersistsEncrypted() = runTest {
        val cipher = FakeCipher()
        val store = CredentialStoreImpl(context, cipher, FakeLegacy(null))

        assertNull(store.get(SourceId.BANGUMI))
        store.put(SourceId.BANGUMI, SecretBundle(token = "plain-token-123"))

        assertFalse(vaultText().orEmpty().contains("plain-token-123"))
        val reopened = CredentialStoreImpl(context, cipher, FakeLegacy(null))
        assertEquals("plain-token-123", reopened.get(SourceId.BANGUMI)?.token)
        assertTrue(reopened.observeStatus().first().getValue(SourceId.BANGUMI).configured)
        assertFalse(reopened.takeLostNotice())
    }

    @Test
    fun legacyEntriesMoveOverAndTheOldFileIsDeleted() = runTest {
        val legacy = FakeLegacy(
            mapOf(
                "secret_BANGUMI" to """{"token":"old-token","refreshToken":"old-refresh","tokenExpiresAt":123}""",
                "meta_status_BANGUMI" to CredentialStatus.Status.TEST_SUCCESS,
                "meta_tested_BANGUMI" to 1_700_000_000_000L,
            ),
        )
        val cipher = FakeCipher()
        val store = CredentialStoreImpl(context, cipher, legacy)

        val bundle = store.get(SourceId.BANGUMI)
        assertEquals("old-token", bundle?.token)
        assertEquals("old-refresh", bundle?.refreshToken)
        assertEquals(123L, bundle?.tokenExpiresAt)
        val status = store.observeStatus().first().getValue(SourceId.BANGUMI)
        assertEquals(CredentialStatus.Status.TEST_SUCCESS, status.status)
        assertEquals(1_700_000_000_000L, status.lastTestedAt)
        assertTrue(legacy.deleted)
        assertFalse(store.takeLostNotice())
        // 下次启动只读新文件。
        assertEquals("old-token", CredentialStoreImpl(context, cipher, FakeLegacy(null)).get(SourceId.BANGUMI)?.token)
    }

    @Test
    fun failedWriteKeepsTheOldFileForTheNextLaunch() = runTest {
        val entries = mapOf("secret_BANGUMI" to """{"token":"old-token"}""")
        val legacy = FakeLegacy(entries)
        val broken = CredentialStoreImpl(context, FakeCipher(failEncrypt = true), legacy)

        assertEquals("old-token", broken.get(SourceId.BANGUMI)?.token)
        assertFalse(legacy.deleted)
        assertNull(vaultText())
        assertFalse(broken.takeLostNotice())

        val retry = CredentialStoreImpl(context, FakeCipher(), legacy)
        assertEquals("old-token", retry.get(SourceId.BANGUMI)?.token)
        assertTrue(legacy.deleted)
    }

    @Test
    fun unreadableLegacyFileIsDroppedWithANoticeOnce() = runTest {
        val legacy = FakeLegacy(null, exists = true, failRead = true)
        val store = CredentialStoreImpl(context, FakeCipher(), legacy)

        assertNull(store.get(SourceId.BANGUMI))
        assertTrue(legacy.deleted)
        assertTrue(store.takeLostNotice())
        assertFalse(store.takeLostNotice())
    }

    @Test
    fun undecryptableVaultIsClearedWithANotice() = runTest {
        CredentialStoreImpl(context, FakeCipher(), FakeLegacy(null)).put(SourceId.BANGUMI, SecretBundle(token = "t"))

        val store = CredentialStoreImpl(context, FakeCipher(failDecrypt = true), FakeLegacy(null))

        assertNull(store.get(SourceId.BANGUMI))
        assertFalse(store.observeStatus().first().getValue(SourceId.BANGUMI).configured)
        assertNull(vaultText())
        assertTrue(store.takeLostNotice())
    }

    @Test
    fun aFailedWriteLeavesTheStoredValueUnchanged() = runTest {
        val cipher = FakeCipher()
        val store = CredentialStoreImpl(context, cipher, FakeLegacy(null))
        store.put(SourceId.BANGUMI, SecretBundle(token = "first"))

        cipher.failEncrypt = true
        val failure = runCatching { store.put(SourceId.BANGUMI, SecretBundle(token = "second")) }.exceptionOrNull()

        assertTrue("write failure is reported, got $failure", failure is IllegalStateException)
        assertEquals("memory rolled back", "first", store.get(SourceId.BANGUMI)?.token)
        cipher.failEncrypt = false
        val reopened = CredentialStoreImpl(context, cipher, FakeLegacy(null))
        assertEquals("disk unchanged", "first", reopened.get(SourceId.BANGUMI)?.token)
    }

    @Test
    fun clearAllRemovesTheVaultTheKeyAndAnyOldFile() = runTest {
        val cipher = FakeCipher()
        val legacy = FakeLegacy(null, exists = true, failRead = true)
        val store = CredentialStoreImpl(context, cipher, FakeLegacy(null))
        store.put(SourceId.BANGUMI, SecretBundle(token = "t"))

        CredentialStoreImpl(context, cipher, legacy).clearAll()

        assertNull(vaultText())
        assertTrue(cipher.keyDeleted)
        assertTrue(legacy.deleted)
        assertNull(CredentialStoreImpl(context, FakeCipher(), FakeLegacy(null)).get(SourceId.BANGUMI))
    }
}

/** 可逆的假加密（字节取反再加前缀），能按需失败。 */
private class FakeCipher(
    @Volatile var failEncrypt: Boolean = false,
    private val failDecrypt: Boolean = false,
) : SecretCipher {
    var keyDeleted = false

    override fun encrypt(plain: ByteArray): ByteArray {
        check(!failEncrypt) { "keystore unavailable" }
        return MAGIC + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        check(!failDecrypt) { "key invalidated" }
        check(blob.take(MAGIC.size) == MAGIC.toList()) { "bad blob" }
        return blob.drop(MAGIC.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    override fun deleteKey() {
        keyDeleted = true
    }

    private companion object {
        val MAGIC = byteArrayOf(1, 2, 3)
    }
}

private class FakeLegacy(
    private val entries: Map<String, Any?>?,
    private val exists: Boolean = entries != null,
    private val failRead: Boolean = false,
) : LegacyCredentialSource {
    var deleted = false

    override fun exists(): Boolean = exists && !deleted

    override fun readAll(): Map<String, Any?> {
        check(!failRead) { "legacy master key broken" }
        return checkNotNull(entries)
    }

    override fun delete() {
        deleted = true
    }
}
