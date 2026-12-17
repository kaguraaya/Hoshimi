package com.acgcompass.domain.onboarding

import com.acgcompass.domain.taste.PersonalDivergenceModel
import com.acgcompass.domain.taste.TasteBacktest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/** 新手任务：谁会看到、每一步什么时候算完成、说明里的门槛和模型一致。 */
class FirstRunTasksTest : StringSpec({
    "thresholds come from the models" {
        FirstRunTasks.PREDICTION_MIN_RATED shouldBe PersonalDivergenceModel.MIN_SAMPLES
        FirstRunTasks.BACKTEST_MIN_RATED shouldBe TasteBacktest.MIN_RATED
    }

    "a brand new user sees the card with nothing done" {
        val tasks = firstRunTasksOf(FirstRunTasks.MODE_AUTO, emptySet(), ratedAnime = 0, aiConfigured = false)
        tasks.visible shouldBe true
        tasks.requiredDone shouldBe 0
        tasks.hint(FirstRunStep.RATE) shouldContain "已评 0 部"
    }

    "an existing user with many ratings does not get the card after upgrading" {
        val tasks = firstRunTasksOf(FirstRunTasks.MODE_AUTO, emptySet(), ratedAnime = 60, aiConfigured = false)
        tasks.visible shouldBe false
    }

    "opening it from the mine page shows it for anyone, hiding hides it" {
        val shown = firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), ratedAnime = 60, aiConfigured = false)
        val hidden = firstRunTasksOf(FirstRunTasks.MODE_HIDDEN, emptySet(), ratedAnime = 0, aiConfigured = false)
        shown.visible shouldBe true
        hidden.visible shouldBe false
    }

    "steps complete from ratings, visited pages and the AI key" {
        val seen = setOf(FirstRunStep.PROFILE.key, FirstRunStep.BACKUP.key)
        val tasks = firstRunTasksOf(FirstRunTasks.MODE_AUTO, seen, ratedAnime = 8, aiConfigured = true)
        tasks.done shouldContain FirstRunStep.RATE
        tasks.done shouldContain FirstRunStep.PROFILE
        tasks.done shouldContain FirstRunStep.BACKUP
        tasks.done shouldContain FirstRunStep.AI_TAGS
        tasks.done shouldNotContain FirstRunStep.RECOMMEND
        tasks.requiredDone shouldBe 3
    }

    "the card goes away by itself once the required steps are done" {
        val seen = setOf(FirstRunStep.PROFILE.key, FirstRunStep.RECOMMEND.key, FirstRunStep.BACKUP.key)
        val tasks = firstRunTasksOf(FirstRunTasks.MODE_AUTO, seen, ratedAnime = 9, aiConfigured = false)
        tasks.allRequiredDone shouldBe true
        tasks.visible shouldBe false
    }

    "the optional AI step never blocks completion and says it is optional" {
        val tasks = firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), ratedAnime = 0, aiConfigured = false)
        tasks.requiredTotal shouldBe FirstRunStep.entries.size - 1
        tasks.hint(FirstRunStep.AI_TAGS) shouldContain "不开也能用"
    }

    "rating hint moves on as more works are rated" {
        fun hint(n: Int) = firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), n, false).hint(FirstRunStep.RATE)
        hint(3) shouldContain "评满 8 部"
        hint(10) shouldContain "评满 15 部还能看到回测"
        hint(20) shouldContain "预计评分和回测都能看了"
    }

    "the rating step opens quick rating" {
        firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), ratedAnime = 0, aiConfigured = false)
            .destinationOf(FirstRunStep.RATE) shouldBe FirstRunDestination.QUICK_RATE
    }

    "the AI step sends people without a key to the AI settings first" {
        val noKey = firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), ratedAnime = 0, aiConfigured = false)
        val withKey = firstRunTasksOf(FirstRunTasks.MODE_SHOWN, emptySet(), ratedAnime = 0, aiConfigured = true)
        noKey.destinationOf(FirstRunStep.AI_TAGS) shouldBe FirstRunDestination.AI_SETTINGS
        withKey.destinationOf(FirstRunStep.AI_TAGS) shouldBe FirstRunDestination.TASTE_PROFILE
    }

    "next step skips the optional one until the required steps are done" {
        val seen = setOf(FirstRunStep.PROFILE.key)
        firstRunTasksOf(FirstRunTasks.MODE_SHOWN, seen, ratedAnime = 3, aiConfigured = false).nextStep shouldBe
            FirstRunStep.RATE
        val allRequired = setOf(FirstRunStep.PROFILE.key, FirstRunStep.RECOMMEND.key, FirstRunStep.BACKUP.key)
        firstRunTasksOf(FirstRunTasks.MODE_SHOWN, allRequired, ratedAnime = 9, aiConfigured = false).nextStep shouldBe
            FirstRunStep.AI_TAGS
    }

    "the reopen entry only shows when the card was turned off before finishing" {
        fun tasks(mode: String, seen: Set<String> = emptySet(), rated: Int = 0) =
            firstRunTasksOf(mode, seen, ratedAnime = rated, aiConfigured = false)
        tasks(FirstRunTasks.MODE_HIDDEN).offerReopen shouldBe true
        tasks(FirstRunTasks.MODE_AUTO).offerReopen shouldBe false
        tasks(FirstRunTasks.MODE_AUTO, rated = 60).offerReopen shouldBe false
        val allRequired = setOf(FirstRunStep.PROFILE.key, FirstRunStep.RECOMMEND.key, FirstRunStep.BACKUP.key)
        tasks(FirstRunTasks.MODE_HIDDEN, allRequired, rated = 9).offerReopen shouldBe false
    }
})
