package com.acgcompass.data.taste

import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.domain.model.MediaType
import com.acgcompass.domain.model.SourceId
import com.acgcompass.domain.model.Work
import com.acgcompass.domain.model.displayTitle
import com.acgcompass.domain.repository.WorkRepository
import com.acgcompass.domain.taste.QuickRateCandidate
import com.acgcompass.domain.taste.WorkFeature
import com.acgcompass.domain.taste.WorkFeatureRepository
import com.acgcompass.domain.taste.isAnimeForTaste
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/**
 * 快速评分的作品来源：本地作品资料池（「补充作品库」存下的排行条目）和作品表里的 Bangumi 动画，按作品合并。
 * 只读本地，不联网。
 */
class QuickRatePool @Inject constructor(
    private val works: WorkRepository,
    private val features: WorkFeatureRepository,
) {
    suspend fun load(): List<QuickRateCandidate> {
        val pool = runCatchingCancellable { features.getCachedPool(POOL_LIMIT) }.getOrDefault(emptyList())
            .filter { it.isAnimeForTaste && it.subjectId.isBangumiId() }
        val animeWorks = runCatchingCancellable { works.observeWorks().first() }.getOrDefault(emptyList())
            .filter { it.mediaType == MediaType.ANIME && it.id.isBangumiId() }
            .associateBy { it.id }
        val fromPool = pool.map { it.toCandidate(animeWorks[it.subjectId]) }
        val pooled = pool.mapTo(HashSet()) { it.subjectId }
        val worksOnly = animeWorks.values.filter { it.id !in pooled }
        val votes = runCatchingCancellable { works.aggregateRatingsCached(worksOnly.map { it.id }) }
            .getOrDefault(emptyMap())
            .mapValues { (_, aggregate) -> aggregate.perSource[SourceId.BANGUMI]?.voteCount ?: 0 }
        return fromPool + worksOnly.map { it.toCandidate(votes[it.id] ?: 0) }
    }

    private companion object {
        const val POOL_LIMIT = 3000
    }
}

private fun String.isBangumiId(): Boolean = isNotEmpty() && all { it.isDigit() }

private fun WorkFeature.toCandidate(work: Work?): QuickRateCandidate = QuickRateCandidate(
    workId = subjectId,
    title = work?.displayTitle() ?: titleVariants.firstOrNull() ?: "条目 $subjectId",
    coverUrl = work?.coverUrl ?: coverUrl,
    year = work?.year ?: airDate?.take(YEAR_LENGTH)?.toIntOrNull(),
    episodes = work?.units?.episodes ?: eps.takeIf { it > 0 },
    tags = tagCounts.sortedByDescending { it.count }.map { it.name }.take(TAG_LIMIT),
    votes = bangumiVotes,
)

private fun Work.toCandidate(votes: Int): QuickRateCandidate = QuickRateCandidate(
    workId = id,
    title = displayTitle(),
    coverUrl = coverUrl,
    year = year,
    episodes = units.episodes,
    tags = tags.map { it.name }.take(TAG_LIMIT),
    votes = votes,
)

private const val TAG_LIMIT = 4
private const val YEAR_LENGTH = 4
