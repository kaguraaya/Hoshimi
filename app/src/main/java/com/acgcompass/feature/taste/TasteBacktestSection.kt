package com.acgcompass.feature.taste

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.domain.taste.LedgerReconciliation
import com.acgcompass.domain.taste.TasteBacktest
import com.acgcompass.domain.taste.TasteMatchBranch
import kotlin.math.roundToInt

/**
 * 评分和口味的关系（回测）：你的评分和口味匹配度的排序关联，以及预计评分的回测平均差。
 * 只描述统计上的关系，不推断「你打分有百分之几看口味」。
 */
@Composable
internal fun TasteBacktestSection(branch: TasteMatchBranch, backtest: TasteBacktest?) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("评分和口味的关系", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            when {
                backtest == null -> Note("正在计算，大约一分钟")
                backtest.entries.isEmpty() -> Note("评满 ${TasteBacktest.MIN_RATED} 部后显示")
                else -> {
                    if (backtest.updating) Note("正在按新的画像重算，先显示上次的结果")
                    BacktestLines(branch, backtest)
                }
            }
            Note("怎么算的：每次拿出一部分你评过的作品，只用其余作品给它们打分，再和你的实际评分比。")
        }
    }
}

@Composable
private fun BacktestLines(branch: TasteMatchBranch, backtest: TasteBacktest) {
    backtest.coupling(branch)?.let { r ->
        Line("你的评分和口味匹配度的关联", "%.2f".format(r))
        Note(couplingMeaning(r))
    }
    backtest.ratingMae?.let { mae ->
        Line("预计评分和你的评分平均差", "%.1f 分".format(mae))
    }
}

/**
 * 打分前的预计准不准：在详情页或探索队列看过预计评分、之后才打分的作品，按当时的预计和实际评分对账。
 * 作品太少时比例起伏太大，只说还差几部。
 */
@Composable
internal fun PredictionReconciliationSection(reconciliation: LedgerReconciliation) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("打分前的预计准不准", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val share = reconciliation.withinOneShare
            val mae = reconciliation.mae
            when {
                share != null && mae != null -> {
                    Line("相差 1 分以内", "${(share * PERCENT).roundToInt()}%")
                    Line("平均差", "%.1f 分".format(mae))
                    Note("共 ${reconciliation.count} 部。")
                }
                reconciliation.count == 0 -> Note("还没有可以对比的作品。")
                else -> Note("现在有 ${reconciliation.count} 部，满 ${LedgerReconciliation.MIN_SAMPLES} 部后显示。")
            }
            Note("看到预计评分以后才打分的作品，会拿当时的预计和你的评分对比。")
        }
    }
}

private const val PERCENT = 100

/** 关联的读法（统计说法）。 */
internal fun couplingMeaning(r: Double): String = when {
    r >= STRONG -> "关联较强：口味越对，你通常打分越高"
    r >= WEAK -> "有一定关联：口味对的作品你常打高分，但你也看剧情、制作等别的方面"
    else -> "关联不大：你打分主要看别的方面，口味很对但分数一般的情况比较常见"
}

private const val STRONG = 0.4
private const val WEAK = 0.15

@Composable
private fun Line(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
