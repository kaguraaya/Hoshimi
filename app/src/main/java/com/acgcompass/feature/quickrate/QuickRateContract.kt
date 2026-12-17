package com.acgcompass.feature.quickrate

import com.acgcompass.domain.taste.PoolExpansion
import com.acgcompass.domain.taste.QuickRateCandidate

/** 快速评分页的路由（无参）。 */
const val QUICK_RATE_ROUTE: String = "quick_rate"

/**
 * 快速评分页的状态。
 *
 * @property current 现在要评的作品；为 null 且不在加载时，本地已经没有可评的作品。
 * @property remaining 排在后面、还能评的部数（不含当前这部）。
 * @property ratedAnime 打过分的动画总数（和新手任务同一口径）。
 * @property ratedHere 这次打开页面以后评了几部。
 * @property last 刚评的那部，可以撤销。
 * @property expansion 「补充作品库」的进度；没在补充时为 null。
 */
data class QuickRateUiState(
    val loading: Boolean = true,
    val current: QuickRateCandidate? = null,
    val remaining: Int = 0,
    val ratedAnime: Int = 0,
    val ratedHere: Int = 0,
    val last: QuickRateLast? = null,
    val expansion: PoolExpansion? = null,
)

/** 刚评的那部作品。 */
data class QuickRateLast(val workId: String, val title: String, val rating: Int)
