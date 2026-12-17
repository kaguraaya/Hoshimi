package com.acgcompass.feature.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 口味匹配度和预计评分的依据要不要展开。默认收起：只显示匹配度、预计评分的大字和横条；
 * 展开后才显示区间、9 分以上的可能、各部分贡献和说明。用户的选择全局记住。
 */
internal data class PredictionDetails(val expanded: Boolean = false, val onToggle: () -> Unit = {})

/** AI 分析完成后：主数值换成 AI 的结果，下面列 AI 的理由，内置算法的数值保留一行。 */
@Composable
internal fun AiMatchSummary(aiMatch: AiMatchUi.Result, tasteMatch: TasteMatchUiModel) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = "AI 评估", style = MaterialTheme.typography.bodyMedium)
        Text(
            text = aiMatch.matchPercentText,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    LinearProgressIndicator(progress = { aiMatch.fraction }, modifier = Modifier.fillMaxWidth())
    AiPredictionExtras(aiMatch)
    aiMatch.likedReasons.forEach { Text(text = "+ $it", style = MaterialTheme.typography.bodySmall) }
    aiMatch.riskReasons.forEach {
        Text(
            text = "- $it",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        text = "${aiMatch.confidenceText} · 由 AI 分析得出",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LocalEstimateLine(tasteMatch)
}

/** 内置算法的匹配度、预计评分和可以展开的依据。 */
@Composable
internal fun LocalMatchContent(tasteMatch: TasteMatchUiModel.Available, details: PredictionDetails) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tasteMatch.qualitativeText,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = tasteMatch.percentText,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    LinearProgressIndicator(
        progress = { tasteMatch.fraction },
        modifier = Modifier.fillMaxWidth(),
    )
    tasteMatch.prediction?.let { RatingPredictionBlock(it, expanded = details.expanded) }
    if (details.expanded) TasteMatchDetails(tasteMatch)
    DetailsToggle(details)
}

/** 展开后的匹配度依据：分维度的加减分理由、一句话说明、回测和置信度。 */
@Composable
private fun TasteMatchDetails(tasteMatch: TasteMatchUiModel.Available) {
    // 分维度贡献理由（+ 命中 / − 拉低），正负分色，逐条展示可解释性。
    tasteMatch.reasons.forEach { r ->
        Text(
            text = (if (r.positive) "+ " else "− ") + r.text,
            style = MaterialTheme.typography.bodySmall,
            color = if (r.positive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (tasteMatch.reason.isNotBlank()) {
        Text(
            text = tasteMatch.reason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    tasteMatch.backtestText?.let {
        Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
    // 置信度文案（独立展示，不塞进理由长句）。
    tasteMatch.confidenceText?.let { conf ->
        Text(
            text = conf,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 整行可点：左边一句话，右边箭头；不用按钮，免得按钮的圆角裁到文字。 */
@Composable
private fun DetailsToggle(details: PredictionDetails) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (details.expanded) "收起" else "展开", onClick = details.onToggle)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (details.expanded) "收起依据" else "展开依据：分数区间、加减分",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (details.expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
