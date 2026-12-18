package com.acgcompass.domain.taste

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.random.Random

class NearScoreSpreadTest : StringSpec({

    fun item(id: String, score: Int, vararg genres: String) =
        TasteRankItem(id, "作品$id", null, null, WorkFormat.TV, true, score, null, null, null, genres = genres.toSet())

    /** 排在后面的比排在前面的最多高几分。 */
    fun maxInversion(list: List<TasteRankItem>): Int {
        var best = 0
        var low = Int.MAX_VALUE
        for (it in list) {
            if (low != Int.MAX_VALUE) best = maxOf(best, it.score - low)
            low = minOf(low, it.score)
        }
        return best
    }

    "同分时把同类题材错开" {
        val out = NearScoreSpread.spread(
            listOf(item("a", 90, "异世界", "奇幻"), item("b", 90, "异世界", "奇幻"), item("c", 90, "恋爱", "校园")),
        )
        out.map { it.subjectId } shouldBe listOf("a", "c", "b")
    }

    "差 1 分可以换位置，差 2 分不行" {
        val near = NearScoreSpread.spread(
            listOf(item("a", 90, "异世界"), item("b", 90, "异世界"), item("c", 89, "恋爱")),
        )
        near.map { it.subjectId } shouldBe listOf("a", "c", "b")
        val far = NearScoreSpread.spread(
            listOf(item("a", 90, "异世界"), item("b", 90, "异世界"), item("c", 88, "恋爱")),
        )
        far.map { it.subjectId } shouldBe listOf("a", "b", "c")
    }

    "没有题材指纹时和按匹配度排完全一样，同分保持原来的先后" {
        val items = listOf(item("a", 80), item("b", 92), item("c", 80), item("d", 85), item("e", 92))
        NearScoreSpread.spread(items).map { it.subjectId } shouldBe listOf("b", "e", "d", "a", "c")
        NearScoreSpread.spread(items) shouldBe items.sortedByDescending { it.score }
    }

    "随机列表：不丢不重，倒挂不超过 1 分，结果固定" {
        val genres = listOf("热血", "战斗", "异世界", "恋爱", "校园", "日常", "治愈", "科幻", "悬疑", "搞笑")
        val rnd = Random(7)
        val items = (1..400).map { k ->
            val g = genres.shuffled(rnd).take(rnd.nextInt(0, 4)).toTypedArray()
            item("w$k", rnd.nextInt(60, 96), *g)
        }
        val out = NearScoreSpread.spread(items)
        out.map { it.subjectId } shouldContainExactlyInAnyOrder items.map { it.subjectId }
        maxInversion(out) shouldBeLessThanOrEqual NearScoreSpread.BAND
        NearScoreSpread.spread(items) shouldBe out
    }

    "相邻扎堆变少：前 20 部里题材完全相同的相邻对" {
        val rnd = Random(11)
        // 一半作品都是「异世界 + 奇幻」，分数挤在一起。
        val items = (1..200).map { k ->
            val score = rnd.nextInt(85, 90)
            if (k % 2 == 0) item("w$k", score, "异世界", "奇幻") else item("w$k", score, "日常", "搞笑")
        }
        fun sameNeighbours(list: List<TasteRankItem>) =
            list.take(20).zipWithNext().count { (x, y) -> x.genres == y.genres }
        val before = sameNeighbours(items.sortedByDescending { it.score })
        val after = sameNeighbours(NearScoreSpread.spread(items))
        (after < before) shouldBe true
    }

    "几千部也很快" {
        val genres = (1..60).map { "题材$it" }
        val rnd = Random(3)
        val items = (1..4000).map { k -> item("w$k", rnd.nextInt(5, 96), *genres.shuffled(rnd).take(5).toTypedArray()) }
        val start = System.nanoTime()
        val out = NearScoreSpread.spread(items)
        val ms = (System.nanoTime() - start) / 1_000_000
        out.size shouldBe items.size
        ms shouldBeLessThan 2_000L
    }
})
