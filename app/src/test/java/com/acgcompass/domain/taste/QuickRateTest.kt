package com.acgcompass.domain.taste

import com.acgcompass.domain.detail.PersonalRecord
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class QuickRateTest : StringSpec({
    fun candidate(id: String, votes: Int) = QuickRateCandidate(workId = id, title = "作品 $id", votes = votes)

    fun record(id: String, status: String?, rating: Int?) = PersonalRecord(
        id = "BANGUMI:$id", source = "BANGUMI", sourceItemId = id, workId = id, status = status, rating = rating,
        progress = null, comment = null, tags = emptyList(), updatedAt = 10L, syncedAt = 10L,
        sourceUpdatedAt = "2026-01-01T00:00:00Z", isPrivate = false,
    )

    "more watched works come first; rated, wished and skipped works are left out" {
        val pool = listOf(
            candidate("1", 100),
            candidate("2", 5000),
            candidate("3", 900),
            candidate("4", 3000),
            candidate("5", 2000),
            candidate("2", 1),
        )
        val records = listOf(record("3", "看过", 8), record("4", "想看", null))

        val ordered = orderQuickRateCandidates(pool, records, skipped = setOf("5"))

        ordered.map { it.workId } shouldContainExactly listOf("2", "1")
    }

    "works marked as seen but not rated come first, with their status" {
        val pool = listOf(candidate("1", 9000), candidate("2", 10), candidate("3", 20))
        val records = listOf(record("2", "抛弃", null), record("3", "在看", 0))

        val ordered = orderQuickRateCandidates(pool, records, skipped = emptySet())

        ordered.map { it.workId } shouldContainExactly listOf("3", "2", "1")
        ordered.first().markedStatus shouldBe "在看"
        ordered.last().markedStatus shouldBe null
    }

    "a new rating becomes an unsynced watched record" {
        val saved = quickRatedRecord("42", 7, existing = null, now = 1000L)

        saved.id shouldBe "BANGUMI:42"
        saved.source shouldBe "BANGUMI"
        saved.sourceItemId shouldBe "42"
        saved.status shouldBe "看过"
        saved.rating shouldBe 7
        saved.updatedAt shouldBe 1000L
        saved.syncedAt shouldBe 0L
    }

    "rating an existing record keeps its status and other fields" {
        val existing = record("42", "搁置", null).copy(comment = "还没看完", progress = 6)

        val saved = quickRatedRecord("42", 6, existing, now = 2000L)

        saved shouldBe existing.copy(rating = 6, updatedAt = 2000L)
        quickRatedRecord("42", 6, existing.copy(status = null), now = 2000L).status shouldBe "看过"
    }

    "progress text and bar follow the prediction and backtest thresholds" {
        quickRateProgressText(0) shouldContain "再评 ${PersonalDivergenceModel.MIN_SAMPLES} 部"
        quickRateProgressText(PersonalDivergenceModel.MIN_SAMPLES) shouldContain
            "再评 ${TasteBacktest.MIN_RATED - PersonalDivergenceModel.MIN_SAMPLES} 部能看到算法准不准"
        quickRateProgressText(TasteBacktest.MIN_RATED) shouldContain "继续评，画像会更准"
        quickRateProgress(0) shouldBe 0f
        quickRateProgress(PersonalDivergenceModel.MIN_SAMPLES / 2) shouldBe 0.5f
        quickRateProgress(PersonalDivergenceModel.MIN_SAMPLES) shouldBe 0f
        quickRateProgress(TasteBacktest.MIN_RATED + 3) shouldBe 1f
    }

    "every score has a Bangumi label" {
        (1..10).map(::bangumiScoreLabel).none { it.isEmpty() } shouldBe true
        bangumiScoreLabel(7) shouldBe "推荐"
    }
})
