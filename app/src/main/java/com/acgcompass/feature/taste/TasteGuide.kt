package com.acgcompass.feature.taste

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.domain.onboarding.FirstRunTasks

/** 口味画像页说明里的每一项：名字 + 它回答什么问题、从哪来。 */
internal val TASTE_GUIDE_ITEMS: List<Pair<String, String>> = listOf(
    "评分" to "你给动画打的分是画像的主要依据。口味模型只看动画，游戏和视觉小说不参与。",
    "资料补齐" to "后台会给你评过的作品补齐标签、Staff 等资料；补齐得越全，画像越准。",
    "标签分类" to "社区标签先用本地规则分成题材、风格、年代等几类，这一步不用 AI。" +
        "评过几部带标签的作品，就能生成基础画像。",
    "AI 标签分类（建议用）" to "只把本地规则分不准的那部分社区标签交给 AI 细分，画像和预计评分会更准，建议用一次。" +
        "需要你自己的 AI Key，会产生少量费用，并把这些标签名发给你选的 AI 服务。不开也能用。",
    "画像可信度" to "评的部数越多、类型越广，画像越可信；部数少的时候页面会写「可能」「倾向于」。",
    "预计评分" to "回答「你大概会打几分」。评满 ${FirstRunTasks.PREDICTION_MIN_RATED} 部有社区评分的动画后出现。",
    "口味匹配度" to "回答「这部对不对你的口味」，和预计评分是两件事：很对口味的作品，预计评分也可能一般。",
    "回测" to "评满 ${FirstRunTasks.BACKTEST_MIN_RATED} 部后，已评作品会显示在不知道你评分的情况下算出的匹配度和预计评分，" +
        "用来看算法对你准不准。",
)

/** 口味画像页顶部的说明卡：默认只显示一句话，点开看每一项的意思。 */
@Composable
internal fun TasteGuideCard(modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    PrismCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("口味画像是怎么来的", style = MaterialTheme.typography.titleMedium)
            Text(
                "评分 → 补齐资料 → 标签分类 → 画像 → 预计评分和口味匹配度。不登录 Bangumi 也能用；" +
                    "建议再用 AI 细分一次标签，画像会更准。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expanded) GuideItems()
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "每一项是什么意思") }
        }
    }
}

@Composable
private fun GuideItems() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TASTE_GUIDE_ITEMS.forEach { (title, body) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** 评分样本还不到能看回测的部数时，在画像页顶部给一个快速评分的入口。 */
@Composable
internal fun QuickRateCard(sampleCount: Int, onRateWorks: () -> Unit) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("评分样本还少", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "现在有 $sampleCount 部。评满 ${FirstRunTasks.PREDICTION_MIN_RATED} 部能看到「预计你会打几分」，" +
                    "评满 ${FirstRunTasks.BACKTEST_MIN_RATED} 部能看到算法对你准不准。在快速评分里点分数就行。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onRateWorks, modifier = Modifier.fillMaxWidth()) { Text("快速评分") }
        }
    }
}

/** 还没有画像时：说明怎么开始，两条路都给（自己评分 / 从 Bangumi 导入）。 */
@Composable
internal fun TasteProfileEmpty(onRateWorks: () -> Unit, onImportData: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("还没有口味画像", style = MaterialTheme.typography.titleMedium)
        Text(
            "给几部看过的动画打分就能生成，不需要登录 Bangumi，也不需要 AI Key。" +
                "评满 ${FirstRunTasks.PREDICTION_MIN_RATED} 部能看到「预计你会打几分」。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onRateWorks) { Text("快速给看过的动画打分") }
        FilledTonalButton(onClick = onImportData) { Text("已经在 Bangumi 上记过？导入评分") }
        TasteGuideCard()
    }
}
