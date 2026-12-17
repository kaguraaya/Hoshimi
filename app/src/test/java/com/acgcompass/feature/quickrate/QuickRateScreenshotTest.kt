package com.acgcompass.feature.quickrate

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.acgcompass.domain.taste.LedgerReconciliation
import com.acgcompass.domain.taste.PoolExpansion
import com.acgcompass.domain.taste.QuickRateCandidate
import com.acgcompass.feature.detail.ChanceBucketUi
import com.acgcompass.feature.detail.PredictionDetails
import com.acgcompass.feature.detail.RatingPredictionUi
import com.acgcompass.feature.detail.TasteMatchBlock
import com.acgcompass.feature.detail.TasteMatchReasonUi
import com.acgcompass.feature.detail.TasteMatchUiModel
import com.acgcompass.feature.taste.PredictionReconciliationSection
import com.acgcompass.feature.taste.QuickRateCard
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 快速评分页、详情页收起的预计评分、画像页的对账卡和快速评分入口，只供人工检查。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h900dp-420dpi")
class QuickRateScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val ready = QuickRateUiState(
        loading = false,
        current = QuickRateCandidate(
            workId = "253",
            title = "星际牛仔",
            year = 1998,
            episodes = 26,
            tags = listOf("科幻", "原创", "渡边信一郎", "SUNRISE"),
            votes = 30000,
            markedStatus = "看过",
        ),
        remaining = 312,
        ratedAnime = 5,
        ratedHere = 2,
        last = QuickRateLast(workId = "265", title = "新世纪福音战士", rating = 8),
    )

    @Test
    fun readyLight() {
        var rated: Int? = null
        show(ready, dark = false, onRate = { rated = it })
        compose.onNodeWithText("已评 5 部，再评 3 部就能看到「预计你会打几分」。").assertIsDisplayed()
        compose.onNodeWithText("你在收藏里标了「看过」，还没打分").assertIsDisplayed()
        compose.onNodeWithText("力荐").performClick()
        assertEquals(8, rated)
        shot("quick-rate-light")
    }

    @Test
    fun readyDark() {
        show(ready.copy(current = ready.current?.copy(markedStatus = null)), dark = true)
        shot("quick-rate-dark")
    }

    @Test
    fun emptyWhileExpanding() {
        val state = QuickRateUiState(
            loading = false,
            ratedAnime = 9,
            expansion = PoolExpansion(startRank = 1, done = 60, total = 200, running = true),
        )
        show(state, dark = false)
        compose.onNodeWithText("正在补充：60 / 200").assertIsDisplayed()
        shot("quick-rate-empty")
    }

    @Test
    fun detailPredictionCollapsed() {
        var toggled = false
        block(expanded = false, onToggle = { toggled = true })
        compose.onNodeWithText("展开依据：分数区间、加减分").assertIsDisplayed()
        compose.onNodeWithText("平均 8.5 · 大概率在 7–10 分之间").assertDoesNotExist()
        compose.onNodeWithText("+ 命中「群像」").assertDoesNotExist()
        compose.onNodeWithText("展开依据：分数区间、加减分").performClick()
        assertEquals(true, toggled)
        shot("detail-prediction-collapsed")
    }

    @Test
    fun detailPredictionExpanded() {
        block(expanded = true)
        compose.onNodeWithText("收起依据").assertIsDisplayed()
        compose.onNodeWithText("平均 8.5 · 大概率在 7–10 分之间").assertIsDisplayed()
        shot("detail-prediction-expanded")
    }

    @Test
    fun reconciliationCards() {
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        PredictionReconciliationSection(LedgerReconciliation(count = 14, withinOne = 10, mae = 0.86))
                        PredictionReconciliationSection(LedgerReconciliation(count = 4, withinOne = 3, mae = 0.5))
                        QuickRateCard(sampleCount = 6, onRateWorks = {})
                    }
                }
            }
        }
        compose.onNodeWithText("71%").assertIsDisplayed()
        compose.onNodeWithText("现在有 4 部", substring = true).assertIsDisplayed()
        shot("taste-reconciliation")
    }

    private fun show(state: QuickRateUiState, dark: Boolean, onRate: (Int) -> Unit = {}) {
        compose.setContent {
            AcgCompassTheme(darkTheme = dark, dynamicColor = false) {
                QuickRateScreen(state = state, actions = QuickRateActions(onRate = onRate))
            }
        }
    }

    private fun block(expanded: Boolean, onToggle: () -> Unit = {}) {
        val match = TasteMatchUiModel.Available(
            percentText = "82%",
            qualitativeText = "很可能合你口味",
            fraction = 0.82f,
            reason = "你常给高分的群像剧",
            reasons = listOf(TasteMatchReasonUi("命中「群像」", true), TasteMatchReasonUi("「机战」拉低", false)),
            confidenceText = "置信度中等",
            prediction = prediction(),
        )
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        TasteMatchBlock(match, details = PredictionDetails(expanded, onToggle))
                    }
                }
            }
        }
    }

    private fun prediction() = RatingPredictionUi(
        predictedText = "9",
        communityText = "9.1",
        userMeanText = "7.4",
        selfSummary = "在你的评分里算高分",
        communitySummary = "和社区评分基本一致",
        factors = emptyList(),
        intervalText = "大概率在 7–10 分之间",
        highChanceText = "很可能打 9 分以上（约 55%）",
        meanText = "平均 8.5",
        likelyText = "最可能 9 分（43%）",
        readingGuide = listOf("预计你会打 9 分：落在中间的分数，打得比它高、比它低的可能都不超过一半。"),
        highChanceStrong = true,
        chanceBuckets = listOf(
            ChanceBucketUi("10 分", 13, 0.13),
            ChanceBucketUi("9 分", 43, 0.43),
            ChanceBucketUi("8 分", 29, 0.29),
            ChanceBucketUi("7 分", 12, 0.12),
            ChanceBucketUi("6 分及以下", 3, 0.03),
        ),
    )

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
}
