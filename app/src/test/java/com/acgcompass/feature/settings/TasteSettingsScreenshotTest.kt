package com.acgcompass.feature.settings

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.acgcompass.domain.taste.BacktestEntry
import com.acgcompass.domain.taste.BranchChange
import com.acgcompass.domain.taste.BranchExample
import com.acgcompass.domain.taste.BranchShifts
import com.acgcompass.domain.taste.LedgerReconciliation
import com.acgcompass.domain.taste.RatingPrediction
import com.acgcompass.domain.taste.TasteBacktest
import com.acgcompass.domain.taste.TasteFit
import com.acgcompass.domain.taste.TasteMatchBranch
import com.acgcompass.feature.taste.PredictionReconciliationSection
import com.acgcompass.feature.taste.TasteBacktestSection
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 切换口味匹配度算法时的对比弹窗、画像页的回测和对账卡，只供人工检查。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h900dp-420dpi")
class TasteSettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val shifts = BranchShifts(
        current = TasteMatchBranch.STANDARD,
        total = 500,
        changes = mapOf(
            TasteMatchBranch.CONSERVATIVE to BranchChange(
                changed = 111,
                examples = listOf(
                    BranchExample("葬送的芙莉莲", before = "9", after = "8"),
                    BranchExample("孤独摇滚！", before = "8", after = "7"),
                    BranchExample("赛马娘 Pretty Derby 第三季", before = "≤5", after = "6"),
                ),
            ),
            TasteMatchBranch.AGGRESSIVE to BranchChange(changed = 0, examples = emptyList()),
        ),
    )

    @Test
    fun branchSwitchDialogLight() = dialog(dark = false, TasteMatchBranch.CONSERVATIVE, "branch-switch-light")

    @Test
    fun branchSwitchDialogDark() = dialog(dark = true, TasteMatchBranch.CONSERVATIVE, "branch-switch-dark")

    @Test
    fun branchSwitchDialogNoChange() {
        dialog(dark = false, TasteMatchBranch.AGGRESSIVE, "branch-switch-nochange")
        compose.onNodeWithText("「为你推荐」前 500 部的预计评分都不会变。").assertIsDisplayed()
    }

    @Test
    fun backtestAndReconciliation() {
        compose.setContent {
            AcgCompassTheme(darkTheme = true, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        TasteBacktestSection(TasteMatchBranch.STANDARD, backtest())
                        PredictionReconciliationSection(LedgerReconciliation(count = 0, withinOne = 0, mae = null))
                        PredictionReconciliationSection(LedgerReconciliation(count = 14, withinOne = 10, mae = 0.86))
                    }
                }
            }
        }
        compose.onNodeWithText("你的评分和口味匹配度的关联").assertIsDisplayed()
        compose.onNodeWithText("预计评分和你的评分平均差").assertIsDisplayed()
        compose.onNodeWithText("还没有可以对比的作品。").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/taste-backtest-cards.png")
    }

    private fun dialog(dark: Boolean, target: TasteMatchBranch, name: String) {
        compose.setContent {
            AcgCompassTheme(darkTheme = dark, dynamicColor = false) {
                BranchSwitchDialog(shifts = shifts, target = target, onConfirm = {}, onDismiss = {})
            }
        }
        compose.onNodeWithText("切换到「${target.label}」？").assertIsDisplayed()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /**
     * 十部作品：匹配度分量大体随评分升高、但有出入（关联中等），预计评分和实际评分各差 0.5–1 分。
     * 分量依次是大众基线、类比、相似度、圈子；刻度由六十部作品库样本算出。
     */
    private fun backtest(): TasteBacktest {
        fun parts(quality: Double) = doubleArrayOf(quality, 0.0, 50.0, 0.5)
        val pool = (0 until 60).map { i -> parts(6.0 + (i % 30) / 10.0) }
        val scale = requireNotNull(TasteFit.scaleOf(pool, pool.takeLast(20)))
        val noise = listOf(0.6, -0.5, 0.3, -0.7, 0.4, -0.2, 0.7, -0.6, 0.1, -0.3)
        return TasteBacktest(
            (1..10).associate { i ->
                val rating = 5 + i % 5
                val predicted = rating + if (i % 2 == 0) 0.5 else -1.0
                "$i" to BacktestEntry(
                    subjectId = "$i",
                    rating = rating,
                    components = parts(5.5 + rating * 0.3 + noise[i - 1]),
                    scale = scale,
                    prediction = RatingPrediction(
                        rating = predicted,
                        baseline = 7.0,
                        divergence = 0.0,
                        factors = emptyList(),
                    ),
                )
            },
        )
    }
}
