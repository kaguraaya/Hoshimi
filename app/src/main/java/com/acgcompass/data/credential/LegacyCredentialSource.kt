package com.acgcompass.data.credential

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.acgcompass.core.common.runCatchingCancellable
import java.io.File
import java.security.KeyStore

/** 0.57.0 及更早的版本存凭据的地方（EncryptedSharedPreferences），只用来把旧数据迁出来。 */
internal interface LegacyCredentialSource {
    /** 旧文件还在。 */
    fun exists(): Boolean

    /** 读出全部条目（值是 String 或 Long）；读不出来时抛异常。 */
    fun readAll(): Map<String, Any?>

    /** 删掉旧文件和它的主密钥。 */
    fun delete()
}

/**
 * 旧版用 security-crypto 存的凭据文件。只在迁移时打开；文件不存在时绝不调用 [readAll]
 * （那样会新建一个空文件和主密钥）。迁移做完一段时间后，连同 security-crypto 依赖一起删掉。
 */
internal class EncryptedPrefsLegacySource(private val context: Context) : LegacyCredentialSource {

    override fun exists(): Boolean = file().exists()

    override fun readAll(): Map<String, Any?> {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val prefs = EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        return prefs.all
    }

    override fun delete() {
        context.deleteSharedPreferences(FILE_NAME)
        runCatchingCancellable {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .takeIf { it.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS) }
                ?.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
        }
    }

    private fun file(): File = File(File(context.applicationInfo.dataDir, "shared_prefs"), "$FILE_NAME.xml")

    companion object {
        /** 旧凭据文件名（备份排除规则里也有）。 */
        const val FILE_NAME = "acg_compass_credentials"
    }
}
