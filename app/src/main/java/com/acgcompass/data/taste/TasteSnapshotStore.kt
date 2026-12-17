package com.acgcompass.data.taste

import android.content.Context
import android.os.SystemClock
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.domain.taste.AdvancedTasteProfile
import com.acgcompass.domain.taste.BacktestEntry
import com.acgcompass.domain.taste.TasteAlgorithmConfigSource
import com.acgcompass.domain.taste.TasteBacktest
import com.acgcompass.domain.taste.TasteScoringParams
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 口味画像和回测的存档：重启后输入没变就直接读出来用，不再花几秒建画像、几十秒回测。
 *
 * 存档的键（[keyFor]）= 画像输入指纹（收藏、评分、短评、作品资料的更新时间、校准池、标签分类、收藏信号、模型选项）
 * + 算法版本 + 算法参数 + 应用版本号 + 这次安装。其中任何一样变了，存档就不再用，照常重新计算。
 * 读不出来（文件坏了、格式变了）时当作没有存档，同样照常计算；存档只是省时间，不影响结果。
 *
 * 画像存的是建好、还没套上分支和完整评分表的那一份（这两步很快，每次照常做）。回测只存算完的完整结果。
 */
@Singleton
class TasteSnapshotStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val algorithmConfig: TasteAlgorithmConfigSource,
) {
    private val json = Json { allowSpecialFloatingPointValues = true }
    private val dir: File get() = File(context.filesDir, DIR)

    @Volatile
    private var memoryProfile: Pair<String, AdvancedTasteProfile>? = null

    @Volatile
    private var memoryBacktest: Pair<String, TasteBacktest>? = null

    /**
     * 这次安装的标记：每次安装或更新，安装包的位置和修改时间都会变。开发中的安装包常常版本号不变、代码变了，
     * 只看版本号会把旧代码算的存档当成新的。
     */
    private val installStamp: String by lazy {
        runCatchingCancellable {
            val apk = context.applicationInfo.sourceDir.orEmpty()
            "$apk@${File(apk).lastModified()}"
        }.getOrDefault("")
    }

    /** 由画像输入指纹得到存档的键。 */
    fun keyFor(inputsKey: String): String = listOf(
        FORMAT,
        inputsKey,
        TasteScoringParams.ALGORITHM_VERSION,
        algorithmConfig.exportTemplate().hashCode(),
        com.acgcompass.BuildConfig.VERSION_CODE,
        installStamp,
    ).joinToString("|")

    /** 按 [key] 读画像：先看内存，再看磁盘；都没有返回 null，[source] 说明从哪读的。 */
    fun readProfile(key: String): Loaded<AdvancedTasteProfile>? {
        memoryProfile?.takeIf { it.first == key }?.let { return Loaded(it.second, Source.MEMORY) }
        return read(PROFILE_FILE, key, AdvancedTasteProfile.serializer())?.let {
            memoryProfile = key to it
            Loaded(it, Source.DISK)
        }
    }

    fun writeProfile(key: String, profile: AdvancedTasteProfile) {
        memoryProfile = key to profile
        write(PROFILE_FILE, key, AdvancedTasteProfile.serializer(), profile)
    }

    /** 按 [key] 读算完的回测；没有返回 null。 */
    fun readBacktest(key: String): Loaded<TasteBacktest>? {
        memoryBacktest?.takeIf { it.first == key }?.let { return Loaded(it.second, Source.MEMORY) }
        return read(BACKTEST_FILE, key, StoredBacktest.serializer())?.let {
            val backtest = TasteBacktest(it.entries)
            memoryBacktest = key to backtest
            Loaded(backtest, Source.DISK)
        }
    }

    /** 只存算完的回测（还在更新的不存）。 */
    fun writeBacktest(key: String, backtest: TasteBacktest) {
        if (backtest.updating) return
        memoryBacktest = key to backtest
        write(BACKTEST_FILE, key, StoredBacktest.serializer(), StoredBacktest(backtest.entries))
    }

    /** 有存档就用存档，没有就 [build] 并存档；顺带记下画像从哪来、用了多久。 */
    fun profileOrBuild(key: String, build: () -> AdvancedTasteProfile): AdvancedTasteProfile {
        val started = SystemClock.elapsedRealtime()
        val saved = readProfile(key)
        val profile = saved?.value ?: build().also { writeProfile(key, it) }
        timings.profile(saved?.source, SystemClock.elapsedRealtime() - started)
        return profile
    }

    /** 回测算完：存档，并记下从 [startedAt]（`SystemClock.elapsedRealtime`）起用了多久。 */
    fun backtestFinished(key: String, backtest: TasteBacktest, startedAt: Long) {
        writeBacktest(key, backtest)
        timings.backtest(null, SystemClock.elapsedRealtime() - startedAt)
    }

    /** 这次启动以来准备画像和回测的情况（诊断信息里显示）。 */
    val timings = PrepareTimings()

    /** 第一行是键，键对上才解析后面的内容；解析失败就删掉坏文件。 */
    private fun <T> read(name: String, key: String, serializer: KSerializer<T>): T? {
        val file = File(dir, name)
        if (!file.exists()) return null
        val result = runCatchingCancellable {
            file.bufferedReader().use { reader ->
                if (reader.readLine() == key) json.decodeFromString(serializer, reader.readText()) else null
            }
        }
        if (result.isFailure) runCatchingCancellable { file.delete() }
        return result.getOrNull()
    }

    /** 先写临时文件再改名，写到一半被打断也不会留下坏文件。 */
    private fun <T> write(name: String, key: String, serializer: KSerializer<T>, value: T) {
        runCatchingCancellable {
            dir.mkdirs()
            val temp = File(dir, "$name.tmp")
            temp.bufferedWriter().use { writer ->
                writer.write(key)
                writer.write("\n")
                writer.write(json.encodeToString(serializer, value))
            }
            if (!temp.renameTo(File(dir, name))) temp.delete()
        }
    }

    enum class Source { MEMORY, DISK }

    data class Loaded<T>(val value: T, val source: Source)

    /** 一次准备画像的情况；来源为 null 表示重新计算，[backtestMillis] 为 null 表示回测还没完成。 */
    data class Status(
        val profileSource: Source?,
        val profileMillis: Long,
        val backtestSource: Source?,
        val backtestMillis: Long?,
    )

    /** 这次启动以来第一次、最近一次准备画像和回测的情况。 */
    class PrepareTimings {
        @Volatile
        var first: Status? = null
            private set

        @Volatile
        var latest: Status? = null
            private set

        /** 记下这次画像从哪来（[source] 为 null = 重新建的）和用了多久。 */
        fun profile(source: Source?, millis: Long) {
            val status = Status(source, millis, backtestSource = null, backtestMillis = null)
            latest = status
            if (first == null) first = status
        }

        /** 记下这次回测从哪来（[source] 为 null = 重新算的）和用了多久；对应最近一次画像。 */
        fun backtest(source: Source?, millis: Long) {
            val current = latest ?: return
            val updated = current.copy(backtestSource = source, backtestMillis = millis)
            if (first === current) first = updated
            latest = updated
        }
    }

    @Serializable
    private data class StoredBacktest(val entries: Map<String, BacktestEntry>)

    private companion object {
        const val DIR = "taste-snapshot"
        const val PROFILE_FILE = "profile.json"
        const val BACKTEST_FILE = "backtest.json"

        /** 存档格式；改了存的内容就加一，旧存档自动作废。 */
        const val FORMAT = 1
    }
}
