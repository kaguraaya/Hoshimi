package com.acgcompass.domain.taste

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class BranchShiftsTest : StringSpec({
    fun work(title: String, votes: Int, standard: String?, aggressive: String?, conservative: String?) =
        BranchHeadlines(
            title = title,
            votes = votes,
            headlines = mapOf(
                TasteMatchBranch.STANDARD to standard,
                TasteMatchBranch.AGGRESSIVE to aggressive,
                TasteMatchBranch.CONSERVATIVE to conservative,
            ),
        )

    "counts works whose headline changes; works without a current headline are left out" {
        val works = listOf(
            work("A", 100, "7", "8", "7"),
            work("B", 90, "8", "8", "8"),
            work("C", 80, "6", "≤5", "6"),
            work("D", 70, null, "9", "7"),
        )

        val shifts = countBranchShifts(TasteMatchBranch.STANDARD, works)!!

        shifts.total shouldBe 3
        shifts.changes[TasteMatchBranch.AGGRESSIVE]!!.changed shouldBe 2
        shifts.changes[TasteMatchBranch.CONSERVATIVE]!!.changed shouldBe 0
        shifts.changes.containsKey(TasteMatchBranch.STANDARD) shouldBe false
    }

    "examples include one going up and one going down, then the most watched, ordered by votes" {
        val works = listOf(
            work("热门往上 1", 1000, "7", "8", "7"),
            work("热门往上 2", 900, "7", "8", "7"),
            work("热门往上 3", 800, "8", "9", "8"),
            work("冷门往下", 10, "6", "≤5", "6"),
        )

        val examples = countBranchShifts(TasteMatchBranch.STANDARD, works)!!
            .changes.getValue(TasteMatchBranch.AGGRESSIVE).examples

        examples.map { it.title } shouldContainExactly listOf("热门往上 1", "热门往上 2", "冷门往下")
        examples.last() shouldBe BranchExample("冷门往下", before = "6", after = "≤5")
    }

    "no current headlines means no preview" {
        countBranchShifts(TasteMatchBranch.STANDARD, emptyList()).shouldBeNull()
    }

    "the closing line says how many of the top works change" {
        val shifts = BranchShifts(
            current = TasteMatchBranch.STANDARD,
            total = 500,
            changes = mapOf(
                TasteMatchBranch.CONSERVATIVE to BranchChange(changed = 0, examples = emptyList()),
                TasteMatchBranch.AGGRESSIVE to BranchChange(changed = 84, examples = emptyList()),
            ),
        )

        shifts.changedText(TasteMatchBranch.AGGRESSIVE) shouldBe "「为你推荐」前 500 部里，有 84 部的预计评分会变，其余不变。"
        shifts.changedText(TasteMatchBranch.CONSERVATIVE) shouldBe "「为你推荐」前 500 部的预计评分都不会变。"
        shifts.changedText(TasteMatchBranch.STANDARD).shouldBeNull()
    }
})
