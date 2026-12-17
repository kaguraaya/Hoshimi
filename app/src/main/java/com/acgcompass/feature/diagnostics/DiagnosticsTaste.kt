package com.acgcompass.feature.diagnostics

import com.acgcompass.data.taste.TasteEngine
import com.acgcompass.data.taste.TasteSnapshotStore

/** 从口味引擎取统计数字：只有数量、指标和分布，不取作品名、作品编号和逐部评分。没有画像时为 null。 */
internal fun tasteStats(engine: TasteEngine, snapshots: TasteSnapshotStore): TasteStats? {
    val profile = engine.currentProfile ?: return null
    val backtest = engine.observeBacktest().value
    val predicted = backtest?.entries?.values?.mapNotNull { it.predicted }.orEmpty()
    return TasteStats(
        algorithmVersion = profile.algorithmVersion,
        branch = profile.matchBranch.label,
        ratedCount = profile.ratedSubjectScores.size,
        sampleCount = profile.sampleCount,
        averageRating = profile.userAvgRating.takeIf { it > 0.0 },
        ratingModel = profile.divergence?.let { "${it.modelVersion}，用了 ${it.sampleCount} 部" },
        backtestCount = backtest?.entries?.size ?: 0,
        backtestUpdating = backtest?.updating ?: true,
        backtestMae = backtest?.ratingMae,
        backtestSpearman = backtest?.ratingSpearman,
        backtestCoupling = backtest?.coupling(profile.matchBranch),
        predictedSpread = spread(predicted),
        firstPrepare = snapshots.timings.first?.describe(),
        latestPrepare = snapshots.timings.latest?.describe(),
    )
}

/** 平均、10% / 50% / 90% 分位（就近取）；少于 [MIN_SPREAD] 个值时为 null。 */
internal fun spread(values: List<Double>): Spread? {
    if (values.size < MIN_SPREAD) return null
    val sorted = values.sorted()
    fun q(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
    return Spread(sorted.average(), q(P10), q(P50), q(P90))
}

/** 「画像从存档读取 42 毫秒；回测从存档读取」这样的一句话。 */
internal fun TasteSnapshotStore.Status.describe(): String {
    val profile = when (profileSource) {
        null -> "重新计算"
        TasteSnapshotStore.Source.MEMORY -> "沿用内存里的"
        TasteSnapshotStore.Source.DISK -> "从存档读取"
    }
    val backtest = when {
        backtestMillis == null -> "回测还没完成"
        backtestSource == null -> "回测重新计算 ${"%.1f".format(backtestMillis / MS_PER_SECOND)} 秒"
        else -> "回测从存档读取"
    }
    return "画像$profile $profileMillis 毫秒；$backtest"
}

private const val MIN_SPREAD = 5
private const val P10 = 0.1
private const val P50 = 0.5
private const val P90 = 0.9
private const val MS_PER_SECOND = 1000.0
