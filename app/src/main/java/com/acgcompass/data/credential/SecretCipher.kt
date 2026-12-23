package com.acgcompass.data.credential

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 凭据加解密。生产实现是 [KeystoreSecretCipher]；测试用假的。 */
internal interface SecretCipher {
    /** 返回「IV + 密文（含认证标签）」。 */
    fun encrypt(plain: ByteArray): ByteArray

    /** 解不开（密钥没了、数据被改）时抛异常。 */
    fun decrypt(blob: ByteArray): ByteArray

    /** 删掉密钥：清除全部凭据时调用，之后再加密会生成新密钥。 */
    fun deleteKey() = Unit
}

/**
 * 直接用 Android Keystore 里的 AES-256-GCM 密钥（密钥不出 Keystore，不随备份走）。
 * 取代已被官方弃用的 security-crypto（EncryptedSharedPreferences）。IV 由 Keystore 随机生成，每次加密都不同。
 */
internal class KeystoreSecretCipher(private val alias: String = KEY_ALIAS) : SecretCipher {

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(AAD)
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "unexpected IV length" }
        return iv + cipher.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > IV_BYTES) { "ciphertext too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val existing = keyStore().getKey(alias, null) as? SecretKey ?: error("key missing")
        cipher.init(Cipher.DECRYPT_MODE, existing, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
        cipher.updateAAD(AAD)
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    override fun deleteKey() {
        keyStore().takeIf { it.containsAlias(alias) }?.deleteEntry(alias)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hoshimi_credentials_v2"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        val AAD = "hoshimi-credentials-v2".toByteArray(Charsets.US_ASCII)
    }
}
