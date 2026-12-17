@file:Suppress("TooManyFunctions") // 一个页面拆成多个小型私有 Composable。

package com.acgcompass.feature.quickrate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.core.designsystem.PrismCorner
import com.acgcompass.core.designsystem.Surfaces
import com.acgcompass.core.designsystem.TagPillRow
import com.acgcompass.core.ui.AcgScreenScaffold
import com.acgcompass.core.ui.ScreenContentPadding
import com.acgcompass.domain.taste.PoolExpansion
import com.acgcompass.domain.taste.QUICK_RATE_SCORES
import com.acgcompass.domain.taste.QuickRateCandidate
import com.acgcompass.domain.taste.bangumiScoreLabel
import com.acgcompass.domain.taste.quickRateProgress
import com.acgcompass.domain.taste.quickRateProgressText

/** 快速评分页入口：连接 [QuickRateViewModel]。 */
@Composable
fun QuickRateRoute(onBack: () -> Unit, onOpenWork: (String) -> Unit, viewModel: QuickRateViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    QuickRateScreen(
        state = state,
        actions = QuickRateActions(
            onBack = onBack,
            onOpenWork = onOpenWork,
            onRate = viewModel::onRate,
            onSkip = viewModel::onSkip,
            onUndo = viewModel::onUndo,
            onExpandPool = viewModel::onExpandPool,
        ),
    )
}

/** 快速评分页的操作。 */
data class QuickRateActions(
    val onBack: () -> Unit = {},
    val onOpenWork: (String) -> Unit = {},
    val onRate: (Int) -> Unit = {},
    val onSkip: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onExpandPool: () -> Unit = {},
)

/** 快速评分页（无状态）：进度、当前作品、1–10 分、跳过、刚评的那部。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRateScreen(state: QuickRateUiState, actions: QuickRateActions, modifier: Modifier = Modifier) {
    AcgScreenScaffold(
        title = "快速评分",
        largeTitle = false,
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = actions.onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = ScreenContentPadding.Horizontal,
                    end = ScreenContentPadding.Horizontal,
                    top = ScreenContentPadding.top(innerPadding),
                    bottom = ScreenContentPadding.Bottom,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ProgressBlock(state.ratedAnime, state.ratedHere)
            val current = state.current
            when {
                state.loading -> Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), Alignment.Center) {
                    CircularProgressIndicator()
                }
                current != null -> RatePanel(current, state.remaining, actions)
                else -> EmptyPool(state.expansion, actions.onExpandPool)
            }
            state.last?.let { LastRated(it, actions) }
            Text(
                "评分马上存到本机；登录了 Bangumi 的话，离开这一页后会以「看过」同步到收藏。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProgressBlock(rated: Int, ratedHere: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(quickRateProgressText(rated), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            progress = { quickRateProgress(rated) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        if (ratedHere > 0) {
            Text(
                "这次评了 $ratedHere 部",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RatePanel(card: QuickRateCandidate, remaining: Int, actions: QuickRateActions) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            WorkHeader(card)
            Text("看过的话，给它打几分？", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            ScoreGrid(onRate = actions.onRate)
        }
    }
    FilledTonalButton(onClick = actions.onSkip, modifier = Modifier.fillMaxWidth()) {
        Text("没看过 / 记不清，换一部")
    }
    Text(
        if (remaining > 0) "后面还有 $remaining 部；跳过的作品半年内不再出现。" else "这是最后一部了；跳过的作品半年内不再出现。",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WorkHeader(card: QuickRateCandidate) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 128.dp)
                .clip(PrismCorner.Cover)
                .background(Surfaces.raisedColor),
        ) {
            if (card.coverUrl != null) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(card.coverUrl).crossfade(true).build(),
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                card.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            workFacts(card)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            card.markedStatus?.let {
                Text(
                    "你在收藏里标了「$it」，还没打分",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (card.tags.isNotEmpty()) TagPillRow(card.tags)
        }
    }
}

/** 年份和集数，都没有时为 null。 */
internal fun workFacts(card: QuickRateCandidate): String? =
    listOfNotNull(card.year?.let { "$it 年" }, card.episodes?.let { "$it 集" })
        .joinToString(" · ")
        .ifEmpty { null }

@Composable
private fun ScoreGrid(onRate: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SCORE_ROWS.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { score -> ScoreButton(score, onRate, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ScoreButton(score: Int, onRate: (Int) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = { onRate(score) },
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(16.dp),
        color = Surfaces.raisedColor,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("$score", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                bangumiScoreLabel(score),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LastRated(last: QuickRateLast, actions: QuickRateActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { actions.onOpenWork(last.workId) }, modifier = Modifier.weight(1f)) {
            Text(
                "刚才：《${last.title}》${last.rating} 分",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(onClick = actions.onUndo) { Text("撤销") }
    }
}

@Composable
private fun EmptyPool(expansion: PoolExpansion?, onExpandPool: () -> Unit) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("本地作品库里没有可以评的作品了", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "可以从 Bangumi 排行再取 200 部，取完自动接着评（离开这一页也会继续取）。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expansion?.running == true) {
                LinearProgressIndicator(
                    progress = { expansion.done.toFloat() / expansion.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
                Text(
                    "正在补充：${expansion.done} / ${expansion.total}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                expansionResult(expansion)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(onClick = onExpandPool, modifier = Modifier.fillMaxWidth()) { Text("补充作品库") }
            }
        }
    }
}

/** 上次补充的结果，没有时为 null。 */
internal fun expansionResult(expansion: PoolExpansion?): String? = when {
    expansion == null || expansion.running -> null
    expansion.failed -> "上次补充没成功，可能是网络问题，稍后再试。"
    expansion.added == 0 -> "上次补充没有取到新作品，可以再补一次。"
    else -> null
}

/** 1–10 分排成两行。 */
private val SCORE_ROWS = QUICK_RATE_SCORES.chunked((QUICK_RATE_SCORES.count() + 1) / 2)
