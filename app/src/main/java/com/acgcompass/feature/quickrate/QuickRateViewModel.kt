package com.acgcompass.feature.quickrate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.onboarding.FirstRunTasksRepository
import com.acgcompass.data.taste.QuickRatePool
import com.acgcompass.domain.detail.PersonalRecord
import com.acgcompass.domain.model.RecommendationExposure
import com.acgcompass.domain.repository.DetailInteractionRepository
import com.acgcompass.domain.repository.PersonalCollectionRepository
import com.acgcompass.domain.repository.RecommendationExposureRepository
import com.acgcompass.domain.taste.QUICK_RATE_SCORES
import com.acgcompass.domain.taste.QuickRateCandidate
import com.acgcompass.domain.taste.TasteRankingRepository
import com.acgcompass.domain.taste.orderQuickRateCandidates
import com.acgcompass.domain.taste.quickRatedRecord
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 快速评分：一部接一部地给看过的动画打分，攒够口味画像要的评分样本。
 *
 * - 作品按「收藏里标了看过但没打分 → Bangumi 评分人数多」排（[orderQuickRateCandidates]），不显示社区分和预计评分；
 * - 打分立即写进本地收藏（没有记录时记为「看过」），口味画像在后台跟着更新；离开页面时把这些评分排进待推送队列，
 *   登录了 Bangumi 就同步上去；
 * - 「没看过」记一条跳过，半年内不再出现；
 * - 本地没有可评的作品时可以「补充作品库」，补完自动重新排。
 */
@HiltViewModel
class QuickRateViewModel @Inject constructor(
    private val pool: QuickRatePool,
    private val collections: PersonalCollectionRepository,
    private val records: DetailInteractionRepository,
    private val exposures: RecommendationExposureRepository,
    private val firstRunTasks: FirstRunTasksRepository,
    private val ranking: TasteRankingRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(QuickRateUiState())
    val state: StateFlow<QuickRateUiState> = _state.asStateFlow()

    private var queue: List<QuickRateCandidate> = emptyList()
    private var undo: Undo? = null
    private var rated = false

    init {
        reload()
        viewModelScope.launch {
            firstRunTasks.tasks.map { it.ratedAnime }.distinctUntilChanged().collect { count ->
                _state.update { it.copy(ratedAnime = count) }
            }
        }
        viewModelScope.launch {
            var wasRunning = false
            ranking.expansion.collect { expansion ->
                _state.update { it.copy(expansion = expansion) }
                val running = expansion?.running == true
                if (wasRunning && !running) reload()
                wasRunning = running
            }
        }
    }

    fun onRate(score: Int) {
        val card = queue.firstOrNull()
        if (card == null || score !in QUICK_RATE_SCORES || _state.value.loading) return
        advance()
        viewModelScope.launch {
            val existing = runCatchingCancellable { records.personalRecord(card.workId) }.getOrNull()
            val saved = runCatchingCancellable {
                records.savePersonalRecord(quickRatedRecord(card.workId, score, existing, System.currentTimeMillis()))
            }
            if (saved.isFailure) {
                putBack(card)
                return@launch
            }
            rated = true
            undo = Undo(card, existing)
            _state.update {
                it.copy(ratedHere = it.ratedHere + 1, last = QuickRateLast(card.workId, card.title, score))
            }
            // 作品表里还没有这部（只在作品资料池里）时补一条，收藏列表才有标题和封面；失败不影响评分本身。
            card.workId.toIntOrNull()?.let { id -> runCatchingCancellable { records.ensureBangumiWork(id) } }
        }
    }

    fun onSkip() {
        val card = queue.firstOrNull() ?: return
        if (_state.value.loading) return
        advance()
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            runCatchingCancellable {
                exposures.upsert(
                    RecommendationExposure(
                        id = "$QUICK_RATE_CONTEXT:${card.workId}",
                        subjectId = card.workId,
                        context = QUICK_RATE_CONTEXT,
                        exposedAt = now,
                        clickedAt = null,
                        dismissedAt = now,
                    ),
                )
            }
        }
    }

    /** 撤销刚才那一次评分：记录恢复原样（原来没有就删掉），作品回到队首。 */
    fun onUndo() {
        val last = undo ?: return
        undo = null
        viewModelScope.launch {
            runCatchingCancellable {
                if (last.previous == null) {
                    records.deletePersonalRecord(last.card.workId)
                } else {
                    records.savePersonalRecord(last.previous)
                }
            }
            _state.update { it.copy(ratedHere = (it.ratedHere - 1).coerceAtLeast(0), last = null) }
            putBack(last.card)
        }
    }

    fun onExpandPool() = ranking.startExpansion(EXPAND_TARGET)

    private fun reload() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val since = System.currentTimeMillis() - SKIP_WINDOW_MS
            queue = runCatchingCancellable {
                val skipped = exposures.exposuresInContextSince(QUICK_RATE_CONTEXT, since)
                    .filter { it.dismissedAt != null }
                    .mapTo(HashSet()) { it.subjectId }
                orderQuickRateCandidates(pool.load(), collections.getAll(), skipped)
            }.getOrDefault(emptyList())
            publish()
        }
    }

    private fun advance() {
        queue = queue.drop(1)
        publish()
    }

    private fun putBack(card: QuickRateCandidate) {
        queue = listOf(card) + queue.filter { it.workId != card.workId }
        publish()
    }

    private fun publish() = _state.update {
        it.copy(loading = false, current = queue.firstOrNull(), remaining = (queue.size - 1).coerceAtLeast(0))
    }

    override fun onCleared() {
        // 离开页面时统一排进待推送队列，不每评一部推一次，页面里撤销的评分也就不会先被推上去。
        if (rated) records.schedulePendingPush()
    }

    private class Undo(val card: QuickRateCandidate, val previous: PersonalRecord?)

    companion object {
        const val QUICK_RATE_CONTEXT = "quick_rate"
        const val EXPAND_TARGET = 200
        private const val SKIP_WINDOW_MS = 180L * 24 * 60 * 60 * 1000
    }
}
