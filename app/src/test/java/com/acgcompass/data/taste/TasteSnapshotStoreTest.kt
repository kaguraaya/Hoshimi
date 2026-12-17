package com.acgcompass.data.taste

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.domain.taste.AdvancedTasteProfile
import com.acgcompass.domain.taste.BuildTasteProfileUseCase
import com.acgcompass.domain.taste.ComputeTasteMatchUseCase
import com.acgcompass.domain.taste.DivergenceOptions
import com.acgcompass.domain.taste.ImplicitSignal
import com.acgcompass.domain.taste.TagCount
import com.acgcompass.domain.taste.TasteBacktest
import com.acgcompass.domain.taste.TasteBuildInputs
import com.acgcompass.domain.taste.TasteInputsKey
import com.acgcompass.domain.taste.TasteMatchBranch
import com.acgcompass.domain.taste.TasteSample
import com.acgcompass.domain.taste.WorkFeature
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 画像和回测存档：读回来的画像给每部作品、每个分支打的分必须和原来的完全一样；
 * 键不同、文件坏了都当没有存档；还在更新的回测不存。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TasteSnapshotStoreTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private fun newStore() = TasteSnapshotStore(context, BuiltInTasteAlgorithmConfigSource())

    private val random = Random(11)
    private val tags = listOf("日常", "校园", "悬疑", "科幻", "治愈", "运动", "战斗", "恋爱", "音乐", "奇幻", "机战", "百合")
    private val studios = listOf("京都动画", "P.A.WORKS", "MAPPA", "骨头社", "日升")

    private fun feature(id: String, lead: String) = WorkFeature(
        subjectId = id,
        tagCounts = (listOf(lead) + tags.shuffled(random).take(4)).distinct()
            .mapIndexed { k, t -> TagCount(t, 300 - k * 50) },
        staff = listOf(studios[random.nextInt(studios.size)]),
        bangumiScore = 6.0f + random.nextInt(30) / 10f,
        bangumiVotes = 300 + random.nextInt(8000),
        eps = 12,
        platform = if (random.nextBoolean()) "TV" else "剧场版",
        titleVariants = listOf("作品 $id"),
        updatedAt = 1_000L,
        baseDataUpdatedAt = 1_000L,
    )

    private val inputs: TasteBuildInputs by lazy {
        val samples = (0 until 70).map { i ->
            val lead = tags[i % tags.size]
            val f = feature("s$i", lead)
            val c = f.bangumiScore!!.toDouble()
            val rating = when (lead) {
                "治愈", "音乐" -> c + 2.0
                "战斗", "机战" -> c - 2.0
                else -> c + random.nextDouble(-1.0, 1.0)
            }.toInt().coerceIn(1, 10)
            TasteSample("s$i", rating, null, 86_400_000L * i, f)
        }
        val pool = (0 until 260).map { feature("p$it", tags[it % tags.size]) }
        val signals = (0 until 12).map {
            ImplicitSignal(feature("w$it", tags[(it * 5) % tags.size]), ImplicitSignal.Kind.entries[it % 6])
        }
        TasteBuildInputs(samples, 100_000_000_000L, pool, emptyMap(), signals, DivergenceOptions.DEFAULT)
    }

    private fun build(i: TasteBuildInputs): AdvancedTasteProfile = BuildTasteProfileUseCase()(
        i.samples,
        i.now,
        i.calibrationPool,
        i.tagOverrides,
        implicitSignals = i.implicitSignals,
        divergenceOptions = i.options,
        shadowOptions = DivergenceOptions.LEGACY,
    )

    private fun clean() = File(context.filesDir, "taste-snapshot").deleteRecursively()

    @Test
    fun savedProfileScoresEveryWorkExactlyLikeTheOriginal() {
        clean()
        val original = build(inputs)
        assertNotNull(original.divergence)
        assertNotNull(original.shadowDivergence)
        assertNotNull(original.circle)
        assertNotNull(original.tasteFit)
        val key = newStore().keyFor(TasteInputsKey.of(inputs))
        newStore().writeProfile(key, original)

        // 新的实例：内存里没有，只能从磁盘读。
        val loaded = newStore().readProfile(key)
        assertNotNull(loaded)
        assertEquals(TasteSnapshotStore.Source.DISK, loaded!!.source)
        val restored = loaded.value
        assertEquals(original.categories, restored.categories)
        assertEquals(original.combos, restored.combos)
        assertEquals(original.calibration, restored.calibration)
        assertEquals(original.coverage, restored.coverage)
        assertEquals(original.ratedSubjectScores, restored.ratedSubjectScores)
        assertEquals(original.tasteFit, restored.tasteFit)

        val compute = ComputeTasteMatchUseCase()
        val candidates = inputs.calibrationPool + inputs.samples.map { it.feature } +
            (0 until 30).map { feature("n$it", tags[it % tags.size]) }
        for (branch in TasteMatchBranch.entries) {
            val a = original.copy(matchBranch = branch)
            val b = restored.copy(matchBranch = branch)
            for (f in candidates) {
                assertEquals("${f.subjectId} / $branch", compute(f, a), compute(f, b))
            }
        }
        for (f in candidates) {
            assertEquals(original.divergence!!.predict(f), restored.divergence!!.predict(f))
            assertEquals(original.shadowDivergence!!.predict(f), restored.shadowDivergence!!.predict(f))
            assertEquals(original.circle!!.z(f), restored.circle!!.z(f), 0.0)
        }
    }

    @Test
    fun differentKeyOrBrokenFileMeansNoSnapshot() {
        clean()
        val store = newStore()
        val key = store.keyFor(TasteInputsKey.of(inputs))
        val otherKey = store.keyFor(TasteInputsKey.of(inputs.copy(samples = inputs.samples.drop(1))))
        assertNotEquals(key, otherKey)
        val profile = build(inputs)
        store.writeProfile(key, profile)
        assertNull(newStore().readProfile(otherKey))
        // 同一个实例里内存命中。
        assertEquals(TasteSnapshotStore.Source.MEMORY, store.readProfile(key)!!.source)

        val file = File(context.filesDir, "taste-snapshot/profile.json")
        file.writeText("$key\n{not json")
        assertNull(newStore().readProfile(key))
        assertFalse(file.exists())
    }

    @Test
    fun finishedBacktestRoundTripsAndUnfinishedIsNotSaved() {
        clean()
        val backtest = TasteBacktest.run(inputs)
        assertTrue(backtest.entries.size >= TasteBacktest.MIN_RATED)
        val key = newStore().keyFor(TasteInputsKey.of(inputs))
        newStore().writeBacktest(key, backtest.updatingCopy())
        assertNull(newStore().readBacktest(key))

        newStore().writeBacktest(key, backtest)
        val loaded = newStore().readBacktest(key)!!.value
        assertFalse(loaded.updating)
        assertEquals(backtest.entries.keys, loaded.entries.keys)
        for (branch in TasteMatchBranch.entries) {
            for (id in backtest.entries.keys) {
                assertEquals(backtest.view(id, branch), loaded.view(id, branch))
            }
            assertEquals(backtest.coupling(branch), loaded.coupling(branch))
        }
        assertEquals(backtest.ratingMae, loaded.ratingMae)
    }

    @Test
    fun statusRemembersFirstAndLatestPreparation() {
        val store = newStore()
        store.timings.profile(null, 8_000L)
        store.timings.backtest(null, 40_000L)
        store.timings.profile(TasteSnapshotStore.Source.DISK, 50L)
        assertEquals(TasteSnapshotStore.Status(null, 8_000L, null, 40_000L), store.timings.first)
        assertEquals(TasteSnapshotStore.Status(TasteSnapshotStore.Source.DISK, 50L, null, null), store.timings.latest)
    }
}
