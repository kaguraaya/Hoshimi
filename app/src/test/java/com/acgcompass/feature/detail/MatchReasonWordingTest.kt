package com.acgcompass.feature.detail

import com.acgcompass.domain.taste.RatingPrediction
import com.acgcompass.domain.taste.TasteCategory
import com.acgcompass.domain.taste.TasteMatchResult
import com.acgcompass.domain.taste.TasteReason
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf

/** 匹配度说明显示在预计评分块和加减分列表的下面，指向它们时不能说「下方」。 */
class MatchReasonWordingTest : StringSpec({
    val prediction = RatingPrediction(
        rating = 7.8,
        baseline = 7.4,
        divergence = 0.4,
        factors = emptyList(),
        community = 7.6,
        userMean = 7.0,
        userStd = 1.2,
        low = 6.8,
        high = 8.9,
    )

    fun unrated(reasons: List<TasteReason>, predicted: RatingPrediction? = prediction) = TasteMatchResult(
        score = 74,
        confidence = 0.8,
        rawZ = 0.6,
        probability = 0.7,
        isRated = false,
        reasons = reasons,
        fromRatingModel = true,
        prediction = predicted,
        modelSamples = 120,
    )

    val reasons = listOf(
        TasteReason(TasteCategory.TOPIC, "题材·治愈", 0.4),
        TasteReason(TasteCategory.TOPIC, "题材·日常", -0.2),
    )

    "with a prediction block the text points up to the reasons and names the prediction without a position" {
        val ui = unrated(reasons).toTasteMatchUi()
        ui.shouldBeInstanceOf<TasteMatchUiModel.Available>()
        ui.reason shouldContain "加减分最多的几项列在上面"
        ui.reason shouldContain "它和预计评分是两回事"
        ui.reason shouldNotContain "下方"
        ui.reason shouldNotContain "下面"
    }

    "without reasons there is nothing to point at" {
        val ui = unrated(emptyList()).toTasteMatchUi()
        ui.shouldBeInstanceOf<TasteMatchUiModel.Available>()
        ui.reason shouldNotContain "列在上面"
        ui.reason shouldNotContain "下方"
    }

    "the fallback lines refer to the reasons above" {
        val positive = unrated(reasons, predicted = null).copy(fromRatingModel = false)
        val negative = unrated(listOf(reasons[1]), predicted = null).copy(fromRatingModel = false)
        listOf(positive, negative).forEach { result ->
            val ui = result.toTasteMatchUi()
            ui.shouldBeInstanceOf<TasteMatchUiModel.Available>()
            ui.reason shouldNotContain "下方"
        }
    }

    "the disagreement note points at the chance bar only when it is shown above" {
        val low = prediction.copy(rating = 4.4, community = 4.1, userMean = 7.4, low = 3.3, high = 5.5)
        val withChances = low.copy(atLeast = listOf(0.9, 0.6, 0.3, 0.1, 0.02))
        disagreementNote(73, withChances, circleZ = 1.5, pointToChances = true) shouldContain "上面「可能打几分」"
        disagreementNote(73, withChances, circleZ = 1.5) shouldNotContain "可能打几分"
        disagreementNote(73, low, circleZ = 1.5, pointToChances = true) shouldNotContain "可能打几分"
        disagreementNote(73, withChances, circleZ = 1.5, pointToChances = true).contains("下方") shouldBe false
    }
})
