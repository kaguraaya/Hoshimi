package com.acgcompass.feature.tasteranking

import com.acgcompass.domain.taste.TasteRankItem
import com.acgcompass.domain.taste.TasteRanking
import com.acgcompass.domain.taste.WorkFormat
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** 「为你推荐」往下滑：先显示已经排好的，排好的都显示完再往下排，作品库排完才算到底。 */
class TasteRankingPagingTest : StringSpec({
    fun item(i: Int, rated: Boolean = false) = TasteRankItem(
        subjectId = "$i",
        title = "作品" + ('A' + i % 26) + ('A' + i / 26 % 26) + ('A' + i / 676),
        coverUrl = null,
        year = 2020,
        format = WorkFormat.TV,
        finished = true,
        score = 90 - i % 80,
        predictedRating = null,
        reason = null,
        ownership = if (rated) com.acgcompass.domain.taste.RankOwnership.RATED else null,
        myRating = if (rated) 8 else null,
    )

    fun state(listed: Int, unratedInPool: Int, limit: Int = TasteRankingUiState.PAGE) = TasteRankingUiState(
        loading = false,
        ranking = TasteRanking((1..listed).map { item(it) } + item(9999, rated = true), 5000, 0, unratedInPool),
        visibleLimit = limit,
    )

    "only the first page shows; the rest of what is ranked waits for scrolling" {
        val s = state(listed = 120, unratedInPool = 3000)
        s.visible.size shouldBe TasteRankingUiState.PAGE
        s.hasHidden shouldBe true
        s.needsMore shouldBe false
        s.reachedEnd shouldBe false
    }

    "when everything ranked is shown and the pool has more, the next batch is needed" {
        val s = state(listed = 120, unratedInPool = 3000, limit = 150)
        s.visible.size shouldBe 120
        s.hasHidden shouldBe false
        s.needsMore shouldBe true
    }

    "the end is reached only when the whole pool is ranked and shown" {
        state(listed = 120, unratedInPool = 120, limit = 150).reachedEnd shouldBe true
        state(listed = 120, unratedInPool = 120, limit = 100).reachedEnd shouldBe false
    }

    "rated works do not count towards what is left in the pool" {
        TasteRanking(listOf(item(1), item(2, rated = true)), 10, 0, unratedCount = 1).hasMore shouldBe false
        TasteRanking(listOf(item(1), item(2, rated = true)), 10, 0, unratedCount = 2).hasMore shouldBe true
    }

    "匹配度相同时按题材错开，往下滑时前面的顺序不变" {
        fun genreItem(id: String, score: Int, genre: String) = item(id.hashCode() and 0xffff).copy(
            subjectId = id,
            title = "作品$id",
            score = score,
            genres = setOf(genre),
        )
        val ranking = TasteRanking(
            listOf(
                genreItem("a", 90, "异世界"),
                genreItem("b", 90, "异世界"),
                genreItem("c", 90, "日常"),
                genreItem("d", 80, "日常"),
            ),
            4,
            0,
            0,
        )
        val first = TasteRankingUiState(loading = false, ranking = ranking, visibleLimit = 2)
        first.visible.map { it.subjectId } shouldBe listOf("a", "c")
        first.copy(visibleLimit = 4).visible.map { it.subjectId } shouldBe listOf("a", "c", "b", "d")
    }
})
