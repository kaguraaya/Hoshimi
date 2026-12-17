package com.acgcompass.data.taste

import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.domain.taste.BranchHeadlines
import com.acgcompass.domain.taste.BranchShifts
import com.acgcompass.domain.taste.TasteRankingRepository
import com.acgcompass.domain.taste.countBranchShifts
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

/**
 * 设置里点别的口味匹配度算法时弹出的对比：「为你推荐」前 [TOP] 部没评过分的作品换过去以后有几部的预计评分会变，
 * 再举几部看过的人多的作品。只用上次的推荐结果和本地资料（不重新排、不联网），画像重建或换了分支后重新算。
 * 算不出来时为 null，点别的算法就直接切换。
 */
@Singleton
class TasteBranchPreview @Inject constructor(
    private val ranking: TasteRankingRepository,
    private val engine: TasteEngine,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<BranchShifts?> = engine.observeProfile()
        .map { profile -> profile?.let { it.generatedAt to it.matchBranch } }
        .distinctUntilChanged()
        .mapLatest { key -> if (key == null) null else estimate() }

    private suspend fun estimate(): BranchShifts? = runCatchingCancellable {
        // 和「为你推荐」默认显示的一样：没评过分、也没收藏或放进待补池的作品，按推荐顺序取前几部。
        val items = ranking.lastResult()?.items.orEmpty()
            .filter { it.myRating == null && it.ownership == null }
            .distinctBy { it.subjectId }
            .take(TOP)
        val features = engine.cachedFeatures(items.map { it.subjectId })
        val (current, headlines) = engine.branchHeadlines(features) ?: return@runCatchingCancellable null
        val works = items.mapNotNull { item ->
            val feature = features[item.subjectId] ?: return@mapNotNull null
            BranchHeadlines(
                title = item.title,
                votes = feature.bangumiVotes,
                headlines = headlines.mapValues { (_, byWork) -> byWork[item.subjectId] },
            )
        }
        countBranchShifts(current, works)
    }.getOrNull()

    private companion object {
        /** 比较「为你推荐」的前几部（每部要按三个分支各算一遍）。 */
        const val TOP = 500
    }
}
