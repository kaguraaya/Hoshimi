package com.acgcompass.data.credential

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.acgcompass.core.common.runCatchingCancellable
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * [CredentialStore] 的生产实现：全部条目序列化成一份 JSON，用 Android Keystore 里的 AES-256-GCM 密钥
 * （[KeystoreSecretCipher]）加密后存进专用 prefs 文件 [PREFS_FILE_NAME]。条目名也在密文里，文件里看不出配了哪些来源。
 *
 * 条目：
 * - `secret_<SOURCE>`：序列化后的 [SecretBundle] JSON。
 * - `meta_tested_<SOURCE>`：最后测试时间戳（毫秒）。
 * - `meta_status_<SOURCE>`：状态标识（见 [CredentialStatus.Status]）。
 *
 * **迁移**：0.57.0 及更早的版本用已被弃用的 security-crypto（EncryptedSharedPreferences）存在 `acg_compass_credentials`。
 * 第一次打开时把旧条目搬过来、确认新文件能解开，再删旧文件和旧主密钥。旧文件读不出来，或者新文件解不开
 * （系统清掉了 Keystore 密钥等），就只能清空，并记下 [takeLostNotice] 让应用提示重新登录、重新填 Key。
 *
 * **安全不变式**：明文凭据绝不写入 Room / DataStore / 默认备份 / 日志；新旧两个文件都在备份排除规则里
 * （`data_extraction_rules.xml` / `backup_rules.xml`）；Keystore 密钥本身也不会进备份。
 */
@Singleton
class CredentialStoreImpl internal constructor(
    private val context: Context,
    private val cipher: SecretCipher,
    private val legacy: LegacyCredentialSource,
) : CredentialStore {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context, KeystoreSecretCipher(), EncryptedPrefsLegacySource(context))

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val vaultSerializer = MapSerializer(String.serializer(), String.serializer())

    /** 串行化所有读写。 */
    private val mutex = Mutex()

    private val statusFlow = MutableStateFlow<Map<SourceId, CredentialStatus>>(emptyMap())

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
    }

    /**
     * 解密后的全部条目，只在内存里。第一次用到时读取（必要时迁移旧文件）；只在 IO 线程、持有 [mutex] 时访问，
     * 构造时不读（页面的 ViewModel 在主线程注入本类，Keystore 解密和迁移不能落在主线程）。
     */
    private val entries: MutableMap<String, String> by lazy { load() }

    override suspend fun put(source: SourceId, secret: SecretBundle) {
        edit {
            it[secretKey(source)] = json.encodeToString(SecretBundle.serializer(), secret)
            it[statusMetaKey(source)] = CredentialStatus.Status.CONFIGURED
        }
    }

    override suspend fun get(source: SourceId): SecretBundle? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val payload = entries[secretKey(source)] ?: return@withLock null
            runCatchingCancellable { json.decodeFromString(SecretBundle.serializer(), payload) }.getOrNull()
        }
    }

    override suspend fun clear(source: SourceId) {
        edit {
            it.remove(secretKey(source))
            it.remove(testedMetaKey(source))
            it[statusMetaKey(source)] = CredentialStatus.Status.NOT_CONFIGURED
        }
    }

    override suspend fun clearAll() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                entries.clear()
                prefs.edit().clear().commit()
                runCatchingCancellable { cipher.deleteKey() }
                if (legacy.exists()) legacy.delete()
                refreshStatus()
            }
        }
    }

    override fun observeStatus(): Flow<Map<SourceId, CredentialStatus>> =
        statusFlow.asStateFlow().onStart { loadStatus() }

    override suspend fun recordTestResult(source: SourceId, success: Boolean, at: Long) {
        edit {
            it[testedMetaKey(source)] = at.toString()
            it[statusMetaKey(source)] =
                if (success) CredentialStatus.Status.TEST_SUCCESS else CredentialStatus.Status.TEST_FAILED
        }
    }

    override suspend fun exportRedacted(): RedactedCredentials = withContext(Dispatchers.IO) {
        mutex.withLock {
            val redacted = SourceId.entries.mapNotNull { source ->
                val payload = entries[secretKey(source)] ?: return@mapNotNull null
                val bundle = runCatchingCancellable {
                    json.decodeFromString(SecretBundle.serializer(), payload)
                }.getOrNull() ?: return@mapNotNull null
                source to bundle.toRedacted()
            }.toMap()
            RedactedCredentials(redacted)
        }
    }

    override suspend fun takeLostNotice(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            refreshStatus() // 先读取凭据文件（必要时迁移），丢失标记在这一步写下。
            val lost = prefs.getBoolean(LOST_FLAG, false)
            if (lost) prefs.edit().remove(LOST_FLAG).commit()
            lost
        }
    }

    /** 改条目并立刻加密写盘；写盘失败时内存里的改动也撤回，抛给调用方。 */
    private suspend fun edit(change: (MutableMap<String, String>) -> Unit) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val before = entries.toMap()
                change(entries)
                runCatchingCancellable { persist(entries) }.onFailure { error ->
                    entries.clear()
                    entries.putAll(before)
                    throw error
                }
                refreshStatus()
            }
        }
    }

    private fun persist(values: Map<String, String>) {
        val plain = json.encodeToString(vaultSerializer, values).toByteArray(Charsets.UTF_8)
        val blob = Base64.encodeToString(cipher.encrypt(plain), Base64.NO_WRAP)
        check(prefs.edit().putString(VAULT_KEY, blob).commit()) { "credential write failed" }
    }

    private fun decrypt(blob: String): MutableMap<String, String> {
        val plain = cipher.decrypt(Base64.decode(blob, Base64.NO_WRAP))
        return json.decodeFromString(vaultSerializer, plain.toString(Charsets.UTF_8)).toMutableMap()
    }

    /** 读新文件；没有新文件时迁移旧文件。只在第一次用到 [entries] 时调用一次。 */
    private fun load(): MutableMap<String, String> {
        val stored = prefs.getString(VAULT_KEY, null)
        return when {
            stored != null -> openVault(stored)
            legacy.exists() -> migrateLegacy()
            else -> mutableMapOf()
        }
    }

    /** 新文件解不开（Keystore 密钥没了等）：凭据已经找不回来，清空并提示重新填写。 */
    private fun openVault(stored: String): MutableMap<String, String> =
        runCatchingCancellable { decrypt(stored) }.getOrElse {
            markLost()
            mutableMapOf()
        }

    /**
     * 把旧文件的条目搬到新文件。新文件写好、确认能解开，才删旧文件；任何一步失败都保留旧文件，下次启动再迁
     * （这次在内存里照常用）。旧文件读不出来（旧主密钥坏了等）：凭据找不回来，清空并提示用户。
     */
    private fun migrateLegacy(): MutableMap<String, String> {
        val migrated = runCatchingCancellable { legacy.readAll() }
            .map { all -> all.mapNotNull { (key, value) -> value?.let { key to it.toString() } }.toMap() }
            .getOrNull()
        if (migrated == null) {
            legacy.delete()
            markLost()
            return mutableMapOf()
        }
        val stored = runCatchingCancellable {
            persist(migrated)
            decrypt(prefs.getString(VAULT_KEY, null).orEmpty()) == migrated
        }.getOrDefault(false)
        if (stored) {
            legacy.delete()
        } else {
            prefs.edit().remove(VAULT_KEY).commit()
        }
        return migrated.toMutableMap()
    }

    private fun markLost() {
        prefs.edit().clear().putBoolean(LOST_FLAG, true).commit()
    }

    /** 第一次收集状态时在 IO 线程读取凭据文件，之后只是重发当前快照。 */
    private suspend fun loadStatus() {
        withContext(Dispatchers.IO) { mutex.withLock { refreshStatus() } }
    }

    /** 重新计算并发射全部源的元数据快照。必须在 IO 线程、持有 [mutex] 时调用。 */
    private fun refreshStatus() {
        statusFlow.value = readAllStatus()
    }

    /** 全部源的非敏感元数据（是否配置 + 状态 / 最后测试时间）。 */
    private fun readAllStatus(): Map<SourceId, CredentialStatus> = SourceId.entries.associateWith { source ->
        val configured = entries.containsKey(secretKey(source))
        val lastTested = entries[testedMetaKey(source)]?.toLongOrNull()?.takeIf { it > 0L }
        val status = entries[statusMetaKey(source)]
            ?: if (configured) CredentialStatus.Status.CONFIGURED else CredentialStatus.Status.NOT_CONFIGURED
        CredentialStatus(configured = configured, lastTestedAt = lastTested, status = status)
    }

    private fun secretKey(source: SourceId): String = "secret_${source.name}"
    private fun statusMetaKey(source: SourceId): String = "meta_status_${source.name}"
    private fun testedMetaKey(source: SourceId): String = "meta_tested_${source.name}"

    companion object {
        /** 凭据文件名。需与备份排除规则中的 `sharedpref` 路径保持一致。 */
        const val PREFS_FILE_NAME = "hoshimi_credentials_v2"

        private const val VAULT_KEY = "vault"
        private const val LOST_FLAG = "lost"
    }
}
