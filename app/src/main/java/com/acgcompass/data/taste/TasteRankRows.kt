package com.acgcompass.data.taste

import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.local.dao.BacklogDao
import com.acgcompass.data.local.dao.UserCollectionDao
import com.acgcompass.data.local.dao.WorkDao
import com.acgcompass.domain.recommend.RecommendSimilarity
import com.acgcompass.domain.taste.LocalRankedWork
import com.acgcompass.domain.taste.LocalRanking
import com.acgcompass.domain.taste.RankOwnership
import com.acgcompass.domain.taste.RatingPrediction
import com.acgcompass.domain.taste.TasteBacktest
import com.acgcompass.domain.taste.TasteMatchBranch
import com.acgcompass.domain.taste.TasteRankItem
import com.acgcompass.domain.taste.TasteRanking
import com.acgcompass.domain.taste.WorkFormat
import java.time.LocalDate

/**
 * 「为你推荐」的每一行：逐部打分补上标题、年份、形式、是否完结、是否已收藏 / 在待补池，
 * 已评分作品换成回测值。往下加载更多时，已经有的行直接沿用。
 */
internal class TasteRankRows(
    private val engine: TasteEngine,
    private val workDao: WorkDao,
    private val userCollectionDao: UserCollectionDao,
    private val backlogDao: BacklogDao,
) {
    /** 逐部打分 → 页面上的一行；[previous] 里已有的作品直接沿用那一行（不用再查一遍作品表）。 */
    suspend fun build(local: LocalRanking, previous: TasteRanking?): TasteRanking {
        val known = previous?.items.orEmpty().associateBy { it.subjectId }
        val collected = userCollectionDao.getAll().flatMap { listOf(it.sourceItemId, it.localWorkId) }.toSet()
        val backlog = backlogDao.getAll().map { it.workId }.toSet()
        val today = LocalDate.now()
        return TasteRanking(
            // 已评分作品显示回测值后按显示的分数重新排一次：列表从高到低和页面上的数字一致。
            items = local.entries
                .map { known[it.feature.subjectId] ?: toItem(it, collected, backlog, today) }
                .sortedByDescending { it.score },
            poolSize = local.poolSize,
            computedAt = System.currentTimeMillis(),
            unratedCount = local.unratedCount,
        )
    }

    private suspend fun toItem(
        ranked: LocalRankedWork,
        collected: Set<String>,
        backlog: Set<String>,
        today: LocalDate,
    ): TasteRankItem {
        val f = ranked.feature
        val work = workDao.getById(f.subjectId)
        val airDate = (work?.airDate ?: f.airDate)?.let { runCatchingCancellable { LocalDate.parse(it) }.getOrNull() }
        val reason = ranked.match.positiveReasons.maxByOrNull { it.contribution }?.label
        val shown = displayed(ranked)
        return TasteRankItem(
            subjectId = f.subjectId,
            title = work?.titleCn ?: work?.canonicalTitle ?: f.titleVariants.firstOrNull() ?: "条目 ${f.subjectId}",
            coverUrl = work?.coverUrl ?: f.coverUrl,
            year = work?.year ?: airDate?.year,
            format = WorkFormat.of(f.platform),
            finished = finished(work?.status, airDate, f.eps, today),
            score = shown.score,
            predictedRating = shown.prediction?.rating ?: shown.predicted,
            predictedText = shown.prediction?.headline,
            scorePending = shown.pending,
            reason = reason?.let { "命中「$it」" },
            ownership = when {
                ranked.myRating != null -> RankOwnership.RATED
                f.subjectId in backlog -> RankOwnership.BACKLOG
                f.subjectId in collected -> RankOwnership.COLLECTED
                else -> null
            },
            myRating = ranked.myRating,
            genres = RecommendSimilarity.genreFingerprint(f.tagCounts.sortedByDescending { it.count }.map { it.name }),
        )
    }

    /**
     * 显示的匹配度和预计评分：已评分作品用回测值（建画像时不知道这部作品）；刚评分、画像还没重建时当前的分就是盲测值。
     * 回测还没算完、又没有盲测值时标成待定，不显示当前画像下的分（它把这部作品自己的评分也算进去了）。
     */
    private fun displayed(ranked: LocalRankedWork): Shown {
        val id = ranked.feature.subjectId
        val rating = ranked.myRating ?: return Shown(ranked.match.score, ranked.match.prediction, null, false)
        val profile = engine.observeProfile().value
        val branch = profile?.matchBranch ?: TasteMatchBranch.STANDARD
        val state = engine.observeBacktest().value
        val view = state?.view(id, branch, rating) ?: TasteBacktest.beforeRating(id, ranked.match, rating, profile)
        val pending = view == null && TasteBacktest.pending(state, id, rating)
        return Shown(
            score = view?.match ?: ranked.match.score,
            prediction = view?.prediction ?: ranked.match.prediction.takeIf { !pending },
            predicted = view?.predicted,
            pending = pending,
        )
    }

    /** 一行显示的数：[score] 也用来排序；[pending] 时界面不显示分数。 */
    private data class Shown(
        val score: Int,
        val prediction: RatingPrediction?,
        val predicted: Double?,
        val pending: Boolean,
    )
}

/** 优先用作品状态；没有状态时按开播日期 + 集数 × 一周估算。 */
private fun finished(status: String?, airDate: LocalDate?, eps: Int, today: LocalDate): Boolean? = when (status) {
    "FINISHED" -> true
    "RELEASING", "NOT_RELEASED" -> false
    else -> airDate?.let { start ->
        if (eps > 0) start.plusWeeks(eps.toLong()).isBefore(today) else start.plusYears(1).isBefore(today)
    }
}
