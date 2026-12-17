package com.acgcompass.domain.taste

import com.acgcompass.domain.detail.PersonalRecord

/**
 * 快速评分页上的一部作品。只放认出作品要用的信息，不放社区分和预计评分，免得打分时被带着走。
 *
 * @property votes Bangumi 评分人数，用来把看过的人多的作品排在前面。
 * @property markedStatus 收藏里已经标了「看过 / 在看 / 搁置 / 抛弃」、还没打分时的那个状态。
 */
data class QuickRateCandidate(
    val workId: String,
    val title: String,
    val coverUrl: String? = null,
    val year: Int? = null,
    val episodes: Int? = null,
    val tags: List<String> = emptyList(),
    val votes: Int = 0,
    val markedStatus: String? = null,
)

/** 收藏里这些状态说明看过（至少看过一部分），可以直接打分。 */
val QUICK_RATE_SEEN_STATUSES: Set<String> = setOf("看过", "在看", "搁置", "抛弃")

/**
 * 排出快速评分的顺序：
 * - 已经打过分的、标了「想看」的（还没看过）、跳过过的不出现；
 * - 收藏里标了看过但没打分的排最前；
 * - 其余按 Bangumi 评分人数从多到少，看过的人越多越可能看过。
 */
fun orderQuickRateCandidates(
    pool: List<QuickRateCandidate>,
    records: List<PersonalRecord>,
    skipped: Set<String>,
): List<QuickRateCandidate> {
    val byWork = records.associateBy { it.workId }
    return pool.asSequence()
        .distinctBy { it.workId }
        .filter { it.workId !in skipped }
        .mapNotNull { candidate ->
            val record = byWork[candidate.workId]
            when {
                record == null -> candidate
                (record.rating ?: 0) > 0 -> null
                record.status in QUICK_RATE_SEEN_STATUSES -> candidate.copy(markedStatus = record.status)
                record.status == null -> candidate
                else -> null
            }
        }
        .sortedWith(
            compareByDescending<QuickRateCandidate> { it.markedStatus != null }
                .thenByDescending { it.votes }
                .thenBy { it.workId },
        )
        .toList()
}

/**
 * 给一部作品打分后要写进收藏的记录。已有记录只改评分（没有状态时补成「看过」）；没有记录时新建一条「看过」。
 * 新记录的同步时间记为 0：还没推到 Bangumi，登录后会推上去。
 */
fun quickRatedRecord(workId: String, rating: Int, existing: PersonalRecord?, now: Long): PersonalRecord =
    existing?.copy(rating = rating, status = existing.status ?: QUICK_RATE_STATUS, updatedAt = now)
        ?: PersonalRecord(
            id = "$QUICK_RATE_SOURCE:$workId",
            source = QUICK_RATE_SOURCE,
            sourceItemId = workId,
            workId = workId,
            status = QUICK_RATE_STATUS,
            rating = rating,
            progress = null,
            comment = null,
            tags = emptyList(),
            updatedAt = now,
            syncedAt = 0L,
            sourceUpdatedAt = null,
            isPrivate = false,
        )

/** 进度说明：离「预计你会打几分」和回测还差几部。 */
fun quickRateProgressText(rated: Int): String = when {
    rated >= TasteBacktest.MIN_RATED -> "已评 $rated 部，继续评，画像会更准。"
    rated >= PersonalDivergenceModel.MIN_SAMPLES ->
        "已评 $rated 部，已经能看到「预计你会打几分」；再评 ${TasteBacktest.MIN_RATED - rated} 部能看到算法准不准。"
    else -> "已评 $rated 部，再评 ${PersonalDivergenceModel.MIN_SAMPLES - rated} 部就能看到「预计你会打几分」。"
}

/** 进度条：先朝「预计评分」走，到了以后朝回测走，都到了就是满的。 */
fun quickRateProgress(rated: Int): Float = when {
    rated >= TasteBacktest.MIN_RATED -> 1f
    rated >= PersonalDivergenceModel.MIN_SAMPLES ->
        (rated - PersonalDivergenceModel.MIN_SAMPLES).toFloat() /
            (TasteBacktest.MIN_RATED - PersonalDivergenceModel.MIN_SAMPLES)
    else -> rated.coerceAtLeast(0).toFloat() / PersonalDivergenceModel.MIN_SAMPLES
}

private val BANGUMI_SCORE_LABELS = listOf("不忍直视", "很差", "差", "较差", "不过不失", "还行", "推荐", "力荐", "神作", "超神作")

/** 评分的范围：Bangumi 的 1–10 分。 */
val QUICK_RATE_SCORES: IntRange = 1..BANGUMI_SCORE_LABELS.size

/** Bangumi 评分的文字说明（1–10），范围外为空。 */
fun bangumiScoreLabel(score: Int): String = BANGUMI_SCORE_LABELS.getOrElse(score - 1) { "" }

private const val QUICK_RATE_SOURCE = "BANGUMI"
private const val QUICK_RATE_STATUS = "看过"
