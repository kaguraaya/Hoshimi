package com.acgcompass.feature.tasteranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.domain.taste.LocalPoolStatus
import com.acgcompass.domain.taste.NearScoreSpread
import com.acgcompass.domain.taste.PoolExpansion
import com.acgcompass.domain.taste.TasteRankItem
import com.acgcompass.domain.taste.TasteRanking
import com.acgcompass.domain.taste.TasteRankingRepository
import com.acgcompass.domain.taste.WorkFormat
import com.acgcompass.domain.taste.foldFranchises
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 年代筛选。 */
@Suppress("MagicNumber") // 年代分界
enum class EraFilter(val label: String, val years: IntRange?) {
    ALL("全部年代", null),
    RECENT("2020 年起", 2020..Int.MAX_VALUE),
    TEENS("2010 年代", 2010..2019),
    NOUGHTS("2000 年代", 2000..2009),
    OLDER("更早", Int.MIN_VALUE..1999),
}

/** 口味排行的筛选条件。[formats] 为空表示不限形式。 */
data class TasteRankingFilter(
    val formats: Set<WorkFormat> = emptySet(),
    val era: EraFilter = EraFilter.ALL,
    val finishedOnly: Boolean = false,
    val hideOwned: Boolean = true,
) {
    /** 和默认值不同的筛选项数，显示在「筛选」按钮上。 */
    val activeCount: Int
        get() = listOf(formats.isNotEmpty(), era != EraFilter.ALL, finishedOnly, !hideOwned).count { it }

    fun accepts(item: TasteRankItem): Boolean = (formats.isEmpty() || item.format in formats) &&
        (era.years == null || (item.year != null && item.year in era.years)) &&
        (!finishedOnly || item.finished == true) &&
        (!hideOwned || item.ownership == null)
}

data class TasteRankingUiState(
    val loading: Boolean = true,
    /** 还没有可用的口味画像。 */
    val unavailable: Boolean = false,
    val refreshing: Boolean = false,
    /** 正在显示上次的结果，后台重新计算中。 */
    val updating: Boolean = false,
    val ranking: TasteRanking? = null,
    val filter: TasteRankingFilter = TasteRankingFilter(),
    /** 「补充作品库」的进度（应用级任务，离开页面也继续）。 */
    val expansion: PoolExpansion? = null,
    /** 作品库现状：能参与排行的部数、还缺资料的部数。 */
    val pool: LocalPoolStatus? = null,
    /** 筛选面板是否展开（默认收起）。 */
    val filtersExpanded: Boolean = false,
    /** 作品库说明卡是否已被关掉。 */
    val hintDismissed: Boolean = false,
    /** 一次性提示；显示后调用 onMessageShown。 */
    val message: String? = null,
    /** 现在显示前几部；滑到底时加一页。 */
    val visibleLimit: Int = PAGE,
    /** 正在往下多排一批。 */
    val loadingMore: Boolean = false,
) {
    /** 按筛选条件留下的全部作品；同一系列只留排得最靠前的一部；匹配度差 1 分以内的作品之间按题材错开（[NearScoreSpread]）。 */
    private val filtered: List<TasteRankItem> by lazy { FilteredRanking.of(ranking?.items.orEmpty(), filter) }

    /** 现在显示的部分。 */
    val visible: List<TasteRankItem> get() = filtered.take(visibleLimit)

    /** 已经排好、还没显示出来的作品。 */
    val hasHidden: Boolean get() = filtered.size > visibleLimit

    /** 排好的都显示了，作品库里还有没排的：滑到底要往下多排一批。 */
    val needsMore: Boolean get() = !hasHidden && ranking?.hasMore == true

    /** 作品库里没评过分的作品都排完、也都显示出来了：再往下只能补充作品库。 */
    val reachedEnd: Boolean get() = !hasHidden && ranking?.hasMore == false

    companion object {
        /** 一页显示多少部。 */
        const val PAGE = 50

        /** 「扩充作品库」一次取 Bangumi 排行前多少部。 */
        const val EXPAND_TARGET = 1000
    }
}

/** 同一份排行、同一组筛选只排一次：界面状态每次更新都是新对象，排行和筛选都没变时直接用上次排好的。 */
private object FilteredRanking {
    private var items: List<TasteRankItem>? = null
    private var filter: TasteRankingFilter? = null
    private var result: List<TasteRankItem> = emptyList()

    @Synchronized
    fun of(items: List<TasteRankItem>, filter: TasteRankingFilter): List<TasteRankItem> {
        if (items !== this.items || filter != this.filter) {
            result = NearScoreSpread.spread(items.filter(filter::accepts).foldFranchises())
            this.items = items
            this.filter = filter
        }
        return result
    }
}

/**
 * 口味排行：打开时先显示上次的结果，后台按需重算（画像和作品库都没变就不重算），下拉重新计算；
 * 筛选只在已算好的结果上进行，不重算。
 */
@HiltViewModel
@Suppress("TooManyFunctions") // 每个筛选项、补充作品库各一个操作
class TasteRankingViewModel @Inject constructor(
    private val repository: TasteRankingRepository,
    private val settings: SettingsDataStore,
) : ViewModel() {

    private val _state = MutableStateFlow(TasteRankingUiState())
    private val refreshGate = com.acgcompass.core.common.RefreshGate(minIntervalMillis = 0L)
    val state: StateFlow<TasteRankingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // 先显示上次的结果，再在后台重算；算完有变化就整列换掉。
            runCatchingCancellable { repository.lastResult() }.getOrNull()?.let { last ->
                _state.update { it.copy(loading = false, ranking = last, updating = true) }
            }
            load(force = false)
            refreshPoolStatus()
        }
        viewModelScope.launch {
            // 画像重建完、换了分支：页面开着就重算；连续变化时只算最后一次。
            repository.profileChanges.debounce(PROFILE_DEBOUNCE_MS).collectLatest {
                _state.update { it.copy(updating = true) }
                load(force = false)
            }
        }
        viewModelScope.launch {
            settings.tasteRankHintDismissed.collect { dismissed ->
                _state.update {
                    it.copy(
                        hintDismissed = dismissed,
                    )
                }
            }
        }
        viewModelScope.launch {
            var wasRunning = false
            repository.expansion.collect { expansion ->
                _state.update { it.copy(expansion = expansion) }
                val finished = wasRunning && expansion?.running == false
                wasRunning = expansion?.running == true
                if (finished) onExpansionFinished(expansion)
            }
        }
    }

    /**
     * 下拉重新计算（只用本地作品库，不联网）。指示器最多转 3 秒；算得久时头部显示「正在更新」，
     * 算完提示一次，用户知道有没有重新算过。
     */
    fun onRefresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true, updating = true) }
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val job = viewModelScope.async { runCatchingCancellable { repository.load(force = true) }.getOrNull() }
            refreshGate.awaitIndicator(job, startedAt)
            _state.update { it.copy(refreshing = false) }
            val ranking = job.await()
            _state.update {
                it.copy(
                    loading = false,
                    updating = false,
                    unavailable = ranking == null && it.ranking == null,
                    ranking = ranking ?: it.ranking,
                    message = if (ranking != null) {
                        "已按你的口味重新排序（本地作品库 ${ranking.poolSize} 部，不联网）"
                    } else {
                        "这次没算出来，稍后再试"
                    },
                )
            }
            refreshPoolStatus()
        }
    }

    fun onToggleFormat(format: WorkFormat) = _state.update { state ->
        val formats = state.filter.formats.let { if (format in it) it - format else it + format }
        state.copy(filter = state.filter.copy(formats = formats))
    }

    fun onEraChange(era: EraFilter) = _state.update { it.copy(filter = it.filter.copy(era = era)) }

    fun onToggleFinishedOnly() = _state.update {
        it.copy(
            filter = it.filter.copy(finishedOnly = !it.filter.finishedOnly),
        )
    }

    fun onToggleHideOwned() = _state.update { it.copy(filter = it.filter.copy(hideOwned = !it.filter.hideOwned)) }

    /** 按 Bangumi 排行从上次补到的位置往后取 [TasteRankingUiState.EXPAND_TARGET] 部存进作品库。 */
    fun onExpandPool() = repository.startExpansion(TasteRankingUiState.EXPAND_TARGET)

    fun onToggleFilters() = _state.update { it.copy(filtersExpanded = !it.filtersExpanded) }

    /**
     * 滑到接近底部：已经排好的先多显示一页；都显示完了就让仓库往下多排一批（不联网）。
     * 筛得很严时多排一批也可能加不出几部，就接着排，直到多出一页或作品库排完。
     */
    fun onLoadMore() {
        val current = _state.value
        when {
            current.loadingMore || current.loading || current.ranking == null -> Unit
            current.hasHidden -> _state.update { it.copy(visibleLimit = it.visibleLimit + TasteRankingUiState.PAGE) }
            current.needsMore -> {
                _state.update { it.copy(loadingMore = true) }
                viewModelScope.launch {
                    loadUntilMore()
                    _state.update {
                        it.copy(loadingMore = false, visibleLimit = it.visibleLimit + TasteRankingUiState.PAGE)
                    }
                }
            }
        }
    }

    /** 一批批往下排，直到有还没显示的作品、作品库排完、某一批没排出新作品，或排满 [MAX_LOAD_ROUNDS] 批。 */
    private suspend fun loadUntilMore() {
        var rounds = 0
        var progressed = true
        while (progressed && rounds < MAX_LOAD_ROUNDS && _state.value.needsMore) {
            rounds += 1
            val before = _state.value.ranking?.items?.size ?: 0
            val more = runCatchingCancellable { repository.loadMore() }.getOrNull()
            progressed = more != null && more.items.size > before
            if (more != null) _state.update { it.copy(ranking = more) }
        }
    }

    fun onDismissHint() {
        viewModelScope.launch { settings.setTasteRankHintDismissed(true) }
    }

    private suspend fun onExpansionFinished(expansion: PoolExpansion) {
        load(force = false)
        refreshPoolStatus()
        val added = expansion.added ?: 0
        val message = when {
            expansion.failed -> "补充没完成，可能是网络问题，稍后再试"
            added > 0 -> "作品库新增 $added 部，已重新排序"
            else -> "排行第 ${expansion.startRank} 名起的作品已经都在作品库里了"
        }
        _state.update { it.copy(message = message) }
    }

    private suspend fun refreshPoolStatus() {
        val status = runCatchingCancellable { repository.poolStatus() }.getOrNull()
        _state.update { it.copy(pool = status) }
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private suspend fun load(force: Boolean) {
        val ranking = runCatchingCancellable { repository.load(force) }.getOrNull()
        _state.update {
            it.copy(
                loading = false,
                refreshing = false,
                updating = false,
                unavailable = ranking == null && it.ranking == null,
                ranking = ranking ?: it.ranking,
            )
        }
    }

    private companion object {
        const val PROFILE_DEBOUNCE_MS = 500L

        /** 一次滑到底最多连着排几批（每批至少翻倍，几批就能排完整个作品库）。 */
        const val MAX_LOAD_ROUNDS = 8
    }
}
