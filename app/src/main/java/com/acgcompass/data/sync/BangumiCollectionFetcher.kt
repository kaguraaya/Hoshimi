package com.acgcompass.data.sync

import com.acgcompass.core.common.AppResult
import com.acgcompass.data.datastore.BangumiSyncMark
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.remote.bangumi.BangumiPagedUserCollectionDto
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.data.remote.bangumi.BangumiUserSubjectCollectionDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * 同步时从 Bangumi 读账号和收藏：用户名尽量用存着的，收藏按 [SyncMode] 完整拉取或只拉有变化的部分。
 * 经登录中转同步时每个请求都算在中转服务上，这里尽量少发。
 */
@Singleton
class BangumiCollectionFetcher @Inject constructor(
    private val bangumi: BangumiRemoteDataSource,
    private val settingsDataStore: SettingsDataStore,
) {
    /**
     * 当前账号的用户名：登录时已经读过、存着就直接用，省掉每次同步都请求一次账号信息。
     * 登录、换 Token、退出登录、登录失效都会清掉存的用户名，所以换账号后这里一定会重新读。
     */
    suspend fun currentUsername(): AppResult<String> {
        settingsDataStore.bangumiUsername.first()?.let { return AppResult.Success(it) }
        return when (val me = retryTransient { bangumi.getMe() }) {
            is AppResult.Failure -> AppResult.Failure(me.error)
            is AppResult.Success -> AppResult.Success(me.data.username.ifBlank { me.data.nickname })
        }
    }

    /** 按 [mode] 和上次的进度决定增量还是完整拉取；增量拉取发现顺序不对时退回完整拉取。 */
    internal suspend fun fetch(
        username: String,
        mode: SyncMode,
        mark: BangumiSyncMark?,
        now: Long,
    ): AppResult<FetchedCollections> {
        val sinceMark = mark?.takeIf { mode == SyncMode.AUTO && now - it.lastFullSyncAt < FULL_SYNC_INTERVAL_MILLIS }
        val since = sinceMark?.let { fetchSince(username, it.highWaterMillis) }
        return since ?: fetchAll(username)
    }

    /** 增量拉取（见 [fetchCollectionsSince]）；返回 null 时由调用方改成完整拉取。 */
    private suspend fun fetchSince(username: String, highWaterMillis: Long): AppResult<FetchedCollections>? =
        fetchCollectionsSince(highWaterMillis, MAX_PAGES) { offset ->
            retryTransient { bangumi.getUserCollections(username = username, limit = PAGE_SIZE, offset = offset) }
        }

    private suspend fun fetchAll(username: String): AppResult<FetchedCollections> {
        val items = mutableListOf<BangumiUserSubjectCollectionDto>()
        var total = 0
        var failedPages = 0
        var pages = 0
        while (pages < MAX_PAGES) {
            val page = retryTransient {
                bangumi.getUserCollections(username = username, limit = PAGE_SIZE, offset = items.size)
            }
            when (page) {
                is AppResult.Failure -> {
                    // 首页就失败 → 整体失败；后续页失败 → 记下并停止（这次不处理删除）。
                    if (items.isEmpty()) return AppResult.Failure(page.error)
                    failedPages += 1
                    break
                }
                is AppResult.Success -> {
                    total = page.data.total
                    if (page.data.data.isEmpty()) break
                    items += page.data.data
                    pages += 1
                    if (items.size >= total) break
                }
            }
        }
        if (pages >= MAX_PAGES && items.size < total) failedPages += 1
        return AppResult.Success(FetchedCollections.of(items, total, failedPages))
    }

    private companion object {
        const val PAGE_SIZE = 50

        /** 最多 200 页（1 万条收藏）。 */
        const val MAX_PAGES = 200

        /** 后台增量同步之外，至少每 7 天完整拉取一次，发现网页上删掉的收藏。 */
        const val FULL_SYNC_INTERVAL_MILLIS = 7L * 24 * 60 * 60 * 1_000
    }
}

/**
 * 增量拉取：Bangumi 的收藏列表按更新时间倒序，一页页往后翻，翻到更新时间不晚于 [highWaterMillis] 的就停。
 * 有条目没有更新时间、或者顺序不是倒序时返回 null（这种情况下增量不可靠，由调用方改成完整拉取）。
 * 任何一页失败都算这次同步失败。增量结果不完整，不用来判断「Bangumi 上已删除」。
 */
@Suppress("ReturnCount") // 失败、不可靠、翻完三种出口
internal suspend fun fetchCollectionsSince(
    highWaterMillis: Long,
    maxPages: Int,
    loadPage: suspend (offset: Int) -> AppResult<BangumiPagedUserCollectionDto>,
): AppResult<FetchedCollections>? {
    val items = mutableListOf<BangumiUserSubjectCollectionDto>()
    var total = 0
    var previous = Long.MAX_VALUE
    var pages = 0
    var done = false
    while (!done && pages < maxPages) {
        val data = when (val page = loadPage(items.size)) {
            is AppResult.Failure -> return AppResult.Failure(page.error)
            is AppResult.Success -> page.data.also { total = it.total }.data
        }
        val times = data.map { parseBangumiTime(it.updatedAt) ?: return null }
        if (!isNonIncreasing(previous, times)) return null
        items += data
        pages += 1
        previous = times.lastOrNull() ?: previous
        done = data.isEmpty() || previous <= highWaterMillis || items.size >= total
    }
    return AppResult.Success(FetchedCollections.of(items, total, failedPages = 0, partial = true))
}

/** 一页的更新时间接着上一页（最后一条是 [previous]）仍是倒序（允许相等）。 */
internal fun isNonIncreasing(previous: Long, times: List<Long>): Boolean {
    var last = previous
    for (t in times) {
        if (t > last) return false
        last = t
    }
    return true
}

/**
 * 上次同步的进度能不能拿来做增量拉取。本机一条收藏都没有时（从系统备份恢复、删库重来）不能用：
 * 增量只拉上次之后改过的条目，更早的收藏要等下一次完整拉取才回来。
 */
internal fun usableSyncMark(mark: BangumiSyncMark?, localCollections: Int): BangumiSyncMark? =
    mark?.takeIf { localCollections > 0 }
