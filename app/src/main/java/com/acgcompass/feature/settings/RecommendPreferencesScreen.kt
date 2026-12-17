package com.acgcompass.feature.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.designsystem.FlatDivider
import com.acgcompass.core.designsystem.FlatFilterChip
import com.acgcompass.core.ui.AcgScreenScaffold
import com.acgcompass.core.ui.ScreenContentPadding
import com.acgcompass.domain.recommend.RecommendPreferences

@Composable
fun RecommendPreferencesRoute(onBack: () -> Unit, viewModel: RecommendPreferencesViewModel = hiltViewModel()) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    RecommendPreferencesScreen(
        prefs = prefs ?: RecommendPreferences.DEFAULT,
        onBack = onBack,
        onChange = viewModel::update,
        onReset = viewModel::reset,
    )
}

/**
 * 设置 → 推荐偏好：探索队列和「今晚看什么」在平常的排序（预计满意度）之上额外看重什么。
 * 预设一键切换；口味契合、社区口碑（含「被低估」）、新番、冷门四项按档位（不看 / 低 / 中 / 高）加权；探索队列的跨界名额。
 * 全部默认时排序不变。组合方式见 [com.acgcompass.domain.recommend.PreferenceRanking]。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RecommendPreferencesScreen(
    prefs: RecommendPreferences,
    onBack: () -> Unit,
    onChange: ((RecommendPreferences) -> RecommendPreferences) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AcgScreenScaffold(
        title = "推荐偏好",
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = ScreenContentPadding.lazyList(innerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Text(
                    "调整「探索队列」和「今晚看什么」的推荐方向，下次刷新推荐时生效。都选「不看」就是默认推荐。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "presets") { PresetCard(prefs, onChange) }
            item(key = "weights") { WeightCard(prefs, onChange) }
            item(key = "how") { HowCard() }
            item(key = "discovery") { DiscoveryCard(prefs, onChange) }
            item(key = "reset") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(onClick = onReset, enabled = !prefs.isDefault) { Text("恢复默认") }
                }
            }
        }
    }
}

@Composable
private fun PresetCard(
    prefs: RecommendPreferences,
    onChange: ((RecommendPreferences) -> RecommendPreferences) -> Unit,
) {
    // 预设只管排序的几项；跨界名额是单独的设置，切预设不动它。
    val current = RecommendPreferences.PRESETS.firstOrNull { (_, p) -> p.sameRanking(prefs) }?.first
    SettingsGroupCard("快速选择") {
        ChipRow {
            RecommendPreferences.PRESETS.forEach { (label, preset) ->
                FlatFilterChip(
                    selected = label == current,
                    onClick = { onChange { it.withRankingOf(preset) } },
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
        Text(
            text = (current?.let { "当前：$it。" } ?: "当前：自定义。") + (PRESET_NOTES[current] ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WeightCard(
    prefs: RecommendPreferences,
    onChange: ((RecommendPreferences) -> RecommendPreferences) -> Unit,
) {
    SettingsGroupCard("看重什么") {
        LevelRow(
            label = "口味契合",
            description = "越高越贴合你的口味，公认的经典名作会少一些。想多找心头好，先调这一项。",
            labels = LEVEL_LABELS,
            selected = prefs.taste,
            onSelect = { level -> onChange { it.copy(taste = level) } },
        )
        FlatDivider()
        LevelRow(
            label = "社区口碑",
            description = "越高越偏向口碑好的作品，更不容易踩雷。" +
                "选「被低估」则反过来，专找社区评分不高、但可能合你口味的作品。",
            labels = COMMUNITY_LABELS,
            selected = prefs.community - RecommendPreferences.UNDERRATED,
            onSelect = { index -> onChange { it.copy(community = index + RecommendPreferences.UNDERRATED) } },
        )
        if (prefs.underrated) UnderratedThreshold(prefs, onChange)
        FlatDivider()
        LevelRow(
            label = "新番",
            description = "越高越偏向最近开播的作品。",
            labels = LEVEL_LABELS,
            selected = prefs.freshness,
            onSelect = { level -> onChange { it.copy(freshness = level) } },
        )
        FlatDivider()
        LevelRow(
            label = "冷门",
            description = "越高越偏向看的人少的作品。看过的人少，推荐也没那么有把握。",
            labels = LEVEL_LABELS,
            selected = prefs.obscurity,
            onSelect = { level -> onChange { it.copy(obscurity = level) } },
        )
    }
}

@Composable
private fun UnderratedThreshold(
    prefs: RecommendPreferences,
    onChange: ((RecommendPreferences) -> RecommendPreferences) -> Unit,
) {
    Text(text = "社区分低于", style = MaterialTheme.typography.bodyMedium)
    ChipRow {
        RecommendPreferences.UNDERRATED_THRESHOLDS.forEach { below ->
            FlatFilterChip(
                selected = prefs.underratedBelow == below,
                onClick = { onChange { it.copy(underratedBelow = below) } },
                label = { Text("%.1f 分".format(below / TENTHS), maxLines = 1) },
            )
        }
    }
    Text(
        text = "只推社区评分低于这个分数的作品；评分人数不到 ${RecommendPreferences.UNDERRATED_MIN_VOTES} 的作品不算。" +
            "开着「被低估」时，「今晚看什么」的最低社区分暂不生效。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun HowCard() {
    SettingsGroupCard("同时调几项") {
        Text(
            text = "几项可以一起调，效果会叠加。「低」只是稍微往前挪一点，「中」比较明显，「高」会大幅改变推荐顺序；" +
                "「冷门」的力度是其它几项的一半。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DiscoveryCard(
    prefs: RecommendPreferences,
    onChange: ((RecommendPreferences) -> RecommendPreferences) -> Unit,
) {
    SettingsGroupCard("探索队列的跨界名额") {
        Text(
            text = "每批留几张给口碑好、但不在你常看题材里的作品，帮你发现新口味。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChipRow {
            DISCOVERY_LABELS.forEachIndexed { level, label ->
                FlatFilterChip(
                    selected = prefs.discovery == level,
                    onClick = { onChange { it.copy(discovery = level) } },
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun LevelRow(label: String, description: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChipRow {
            labels.forEachIndexed { value, text ->
                FlatFilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(text, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) { content() }
}

/** 各项 0–3 档。 */
private val LEVEL_LABELS = listOf("不看", "低", "中", "高")

/** 社区口碑：被低估 + 0–3 档。 */
private val COMMUNITY_LABELS = listOf("被低估") + LEVEL_LABELS

/** 跨界名额 0–3 的叫法。 */
private val DISCOVERY_LABELS = listOf("不留", "少", "默认", "多")

private const val TENTHS = 10.0

/** 预设的一句说明。 */
private val PRESET_NOTES = mapOf(
    "均衡（默认）" to "默认推荐。",
    "更合口味" to "更贴合你的口味，经典名作少一些。",
    "社区低估" to "专找社区评分不到 7 分、但可能合你口味的作品。",
    "口碑稳妥" to "优先口碑好的作品，不容易踩雷。",
    "新番优先" to "优先最近开播的作品。",
    "冷门但对口" to "优先看的人少、又合你口味的作品。",
)
