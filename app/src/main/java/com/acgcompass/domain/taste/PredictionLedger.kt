package com.acgcompass.domain.taste

import kotlin.math.abs
import kotlin.math.sqrt

/** 预测账本的记录场景：用户在哪里看到了这部作品的预测。 */
enum class PredictionContext {
    /** 打开作品详情页。 */
    DETAIL,

    /** 探索队列里这张卡片出现在眼前。 */
    EXPLORE,
}

/** 账本里的模型版本名：配置不同就是不同版本，互不覆盖。 */
object TasteModelVersion {
    fun of(options: DivergenceOptions): String = buildString {
        append(if (options.perUserGate) "gate3" else "legacy1")
        if (options.scale == ScaleMode.QUANTILE) append("-q")
        if (options.recencyHalfLifeDays > 0.0) append("-r")
        if (options.controversyAxis) append("-c")
    }

    /** 匹配度部分的版本：刻度方法 + 分支（`fit4` = 锚定刻度、圈子分封顶、9 分以上可能的上尾；没有匹配度模型时是旧公式）。 */
    fun match(profile: AdvancedTasteProfile): String =
        (if (profile.tasteFit != null) "fit4-" else "formula-") + profile.matchBranch.key

    /**
     * 预测账本里的完整版本：评分模型、匹配度刻度、分支分开写（`gate3|fit4-standard`），换了其中任何一个，
     * 新旧记录都能分开对账。保守 / 激进的预计评分调整了个人偏离和离平均分距离的倍数，评分模型后面再写上这两个倍数（`gate3-x0.6s0.8|…`）。
     * [model] 默认是画像的主评分模型；记对照模型时传对照模型。
     */
    fun ledger(profile: AdvancedTasteProfile, model: PersonalDivergenceModel? = profile.divergence): String? =
        model?.let {
            val b = profile.matchBranch
            val scale = if (b.adjustsRating) "-x${b.ratingScale}s${b.ratingSpread}" else ""
            "${it.modelVersion}$scale|${match(profile)}"
        }
}

/** 一条有了实际评分的事前预测。 */
data class LedgerEntry(
    val workId: String,
    val modelVersion: String,
    val context: PredictionContext?,
    val predicted: Double?,
    val low: Double?,
    val high: Double?,
    val matchScore: Int,
    val actual: Int,
    val profileSize: Int,
    /** 记下这条预测的时间（毫秒）。 */
    val createdAt: Long = 0L,
)

/**
 * 画像页的对账：每部作品取评分前最早记下的那次预计（用户当时在详情页或探索队列看到的），
 * 和后来的实际评分比。之后画像怎么变都不改这些数，所以它们相当于一次天然的盲测。
 *
 * @property count 能对账的作品数（评分前记过预计评分、后来打了分）。
 * @property withinOne 其中预计和实际相差不超过 [TOLERANCE] 分的部数。
 * @property mae 平均差多少分；没有作品时为 `null`。
 */
data class LedgerReconciliation(val count: Int, val withinOne: Int, val mae: Double?) {
    /** 相差在 1 分以内的比例；作品少于 [MIN_SAMPLES] 部时不给（几部作品的比例起伏太大）。 */
    val withinOneShare: Double? get() = if (count >= MIN_SAMPLES) withinOne.toDouble() / count else null

    /** 还差几部才显示比例。 */
    val missing: Int get() = (MIN_SAMPLES - count).coerceAtLeast(0)

    companion object {
        const val MIN_SAMPLES = 10
        const val TOLERANCE = 1.0
    }
}

/** 一个模型版本在账本上的事前表现。 */
data class LedgerVersionStats(
    val modelVersion: String,
    /** 有预计评分、也有实际评分的作品数。 */
    val count: Int,
    val mae: Double?,
    val rmse: Double?,
    /** 实际评分落在预测区间里的比例；这个版本没有区间时为 `null`。 */
    val intervalCoverage: Double?,
    /** 区间平均宽度（10 分制）。 */
    val intervalWidth: Double?,
    /** 预计评分和实际评分的 Spearman；作品太少时为 `null`。 */
    val spearman: Double?,
)

/** 两个版本在同一批作品上的对比（只算两边都有记录的作品）。 */
data class LedgerPairedComparison(
    val baseVersion: String,
    val otherVersion: String,
    val count: Int,
    /** 其它版本 − 基准版本的平均绝对误差：负数表示其它版本更准。 */
    val maeDiff: Double?,
    /** 其它版本误差更小的作品占比。 */
    val otherBetterShare: Double?,
)

/** 账本对账：纯计算，不读数据库。 */
object PredictionLedgerReport {
    private const val MIN_RANK_SAMPLES = 5

    /** 浮点误差：预计 7.0、实际 8 这类刚好差 1 分的也算「1 分以内」。 */
    private const val EPSILON = 1e-9

    fun byVersion(entries: List<LedgerEntry>): List<LedgerVersionStats> =
        entries.groupBy { it.modelVersion }.map { (version, rows) -> stats(version, rows) }
            .sortedByDescending { it.count }

    /**
     * 画像页对账：每部作品只算一次，取最早的那条有预计评分的记录（同一时刻记了主模型和对照模型时，
     * 取先写入的主模型，调用方按写入顺序传入）。
     */
    fun reconcile(entries: List<LedgerEntry>): LedgerReconciliation {
        val first = entries.filter { it.predicted != null }
            .groupBy { it.workId }
            .values.map { rows -> rows.minBy { it.createdAt } }
        if (first.isEmpty()) return LedgerReconciliation(0, 0, null)
        val errors = first.map { abs(it.predicted!! - it.actual) }
        return LedgerReconciliation(
            count = first.size,
            withinOne = errors.count { it <= LedgerReconciliation.TOLERANCE + EPSILON },
            mae = errors.average(),
        )
    }

    fun paired(entries: List<LedgerEntry>, baseVersion: String, otherVersion: String): LedgerPairedComparison {
        val base = entries.filter { it.modelVersion == baseVersion && it.predicted != null }.associateBy { it.workId }
        val other = entries.filter { it.modelVersion == otherVersion && it.predicted != null }.associateBy { it.workId }
        val common = base.keys intersect other.keys
        if (common.isEmpty()) return LedgerPairedComparison(baseVersion, otherVersion, 0, null, null)
        var diffSum = 0.0
        var better = 0
        for (id in common) {
            val b = base.getValue(id)
            val o = other.getValue(id)
            val errB = abs(b.predicted!! - b.actual)
            val errO = abs(o.predicted!! - o.actual)
            diffSum += errO - errB
            if (errO < errB) better++
        }
        return LedgerPairedComparison(
            baseVersion,
            otherVersion,
            common.size,
            diffSum / common.size,
            better.toDouble() / common.size,
        )
    }

    private fun stats(version: String, rows: List<LedgerEntry>): LedgerVersionStats {
        val withPred = rows.filter { it.predicted != null }
        if (withPred.isEmpty()) return LedgerVersionStats(version, 0, null, null, null, null, null)
        val errors = withPred.map { it.predicted!! - it.actual }
        val withInterval = withPred.filter { it.low != null && it.high != null }
        return LedgerVersionStats(
            modelVersion = version,
            count = withPred.size,
            mae = errors.map(::abs).average(),
            rmse = sqrt(errors.map { it * it }.average()),
            intervalCoverage = withInterval.takeIf { it.isNotEmpty() }
                ?.count { it.actual.toDouble() in it.low!!..it.high!! }
                ?.toDouble()?.div(withInterval.size),
            intervalWidth = withInterval.takeIf { it.isNotEmpty() }?.map { it.high!! - it.low!! }?.average(),
            spearman = if (withPred.size >= MIN_RANK_SAMPLES) {
                spearman(withPred.map { it.predicted!! }, withPred.map { it.actual.toDouble() })
            } else {
                null
            },
        )
    }

    internal fun spearman(a: List<Double>, b: List<Double>): Double? {
        val ra = ranks(a)
        val rb = ranks(b)
        val ma = ra.average()
        val mb = rb.average()
        var num = 0.0
        var da = 0.0
        var db = 0.0
        for (i in ra.indices) {
            num += (ra[i] - ma) * (rb[i] - mb)
            da += (ra[i] - ma) * (ra[i] - ma)
            db += (rb[i] - mb) * (rb[i] - mb)
        }
        if (da <= 0.0 || db <= 0.0) return null
        return num / sqrt(da * db)
    }

    /** 平均秩（并列取平均）。 */
    private fun ranks(values: List<Double>): DoubleArray {
        val order = values.indices.sortedBy { values[it] }
        val out = DoubleArray(values.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && values[order[j + 1]] == values[order[i]]) j++
            val rank = (i + j) / 2.0 + 1.0
            for (k in i..j) out[order[k]] = rank
            i = j + 1
        }
        return out
    }
}
