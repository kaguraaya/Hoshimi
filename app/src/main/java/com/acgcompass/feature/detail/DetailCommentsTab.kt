package com.acgcompass.feature.detail

import com.acgcompass.domain.ai.SpoilerRadarResult

/**
 * 评论摘要：短评固定从 next.bgm.tv 获取，和其它资料分开降级。区分「正在加载」「这次没连上（可重试）」
 * 「显示的是之前存下的短评」「还没有人写短评」；短评没拿到不影响简介、标签、Staff 等其它内容。
 */
internal fun commentsTab(extras: DetailExtras, radar: SpoilerRadarResult?, now: Long): DetailTabUiModel {
    val title = "评论摘要"
    val body = reviewSummaryWithComments(extras.comments, radar)
    val hasComments = extras.comments.any { it.isNotBlank() }
    return when {
        extras.commentsFailed && hasComments ->
            DetailTabUiModel(title, staleCommentsNote(extras.commentsCachedAt, now) + "\n\n" + body, TabStatus.FAILED)
        extras.commentsFailed && body != NO_DATA ->
            DetailTabUiModel(title, "短评这次没连上 next.bgm.tv，下面只有口碑摘要。\n\n$body", TabStatus.FAILED)
        body != NO_DATA -> DetailTabUiModel(title, body)
        extras.bangumiLoad == ExtrasLoad.LOADING -> DetailTabUiModel(title, "正在加载短评…", TabStatus.LOADING)
        extras.commentsFailed -> DetailTabUiModel(title, commentsFailureText(extras.failure), TabStatus.FAILED)
        extras.bangumiLoad == ExtrasLoad.NO_SOURCE ->
            DetailTabUiModel(title, "这部作品没有对应的 Bangumi 条目，暂无短评。")
        extras.bangumiLoad == ExtrasLoad.LOADED -> DetailTabUiModel(title, "Bangumi 上还没有这部作品的短评。")
        else -> DetailTabUiModel(title, NO_DATA)
    }
}

internal fun staleCommentsNote(cachedAt: Long?, now: Long): String {
    val age = cachedAt?.let { savedAgoText(now - it) }
    return if (age == null) {
        "短评这次没连上 next.bgm.tv，下面是之前存下的短评。"
    } else {
        "短评这次没连上 next.bgm.tv，下面是${age}存下的短评。"
    }
}

private fun savedAgoText(deltaMillis: Long): String {
    val minutes = (deltaMillis / MILLIS_PER_MINUTE).coerceAtLeast(0)
    return when {
        minutes < MINUTES_PER_HOUR -> "刚才"
        minutes < MINUTES_PER_DAY -> "${minutes / MINUTES_PER_HOUR} 小时前"
        else -> "${minutes / MINUTES_PER_DAY} 天前"
    }
}

internal fun commentsFailureText(failure: com.acgcompass.domain.detail.ExtrasFailure?): String = when (failure) {
    com.acgcompass.domain.detail.ExtrasFailure.RATE_LIMITED ->
        "短评暂时拿不到：Bangumi 说请求太频繁了，等一会儿再点重新加载。"
    else ->
        "短评这次没连上 next.bgm.tv。简介、标签、Staff 等其它内容不受影响，可以点重新加载再试。"
}

private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 1_440L
