package com.acgcompass.data.sync

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import com.acgcompass.data.datastore.BangumiSyncMark
import com.acgcompass.data.remote.bangumi.BangumiPagedUserCollectionDto
import com.acgcompass.data.remote.bangumi.BangumiUserSubjectCollectionDto
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 后台增量同步：按更新时间倒序翻页，翻到上次见过的就停；顺序不可靠时退回完整拉取。 */
class IncrementalSyncTest {
    private fun item(id: Int, minute: Long?) = BangumiUserSubjectCollectionDto(
        subjectId = id,
        updatedAt = minute?.let { Instant.ofEpochMilli(at(it)).toString() },
    )

    private fun at(minute: Long) = BASE + minute * MINUTE

    /** 把 [all] 按页切给加载函数，并记下请求了哪些偏移。 */
    private fun pager(all: List<BangumiUserSubjectCollectionDto>, offsets: MutableList<Int>) = { offset: Int ->
        offsets += offset
        AppResult.Success(
            BangumiPagedUserCollectionDto(
                total = all.size,
                offset = offset,
                data = all.drop(offset).take(PAGE),
            ),
        )
    }

    @Test
    fun stopsAtThePageThatReachesTheHighWaterMark() = runBlocking {
        // 7 条，更新时间从新到旧；上次同步看到的最新是第 50 分钟。
        val all = listOf(90L, 80L, 70L, 60L, 50L, 40L, 30L).mapIndexed { i, m -> item(i + 1, m) }
        val offsets = mutableListOf<Int>()

        val result = fetchCollectionsSince(at(55), maxPages = 10, loadPage = pager(all, offsets))

        val fetched = (result as AppResult.Success).data
        assertEquals(listOf(0, PAGE), offsets) // 第 2 页最后一条 60 > 55 还没到，第 2 页含 50 → 停
        assertEquals(listOf(1, 2, 3, 4, 5, 6), fetched.items.map { it.subjectId })
        assertTrue(fetched.partial)
        assertFalse("增量结果不能用来判断删除", fetched.complete)
    }

    @Test
    fun anEmptyLocalLibraryIgnoresTheLastMark() {
        // 从系统备份恢复时数据库不跟着回来，进度却可能还在：本机没有收藏就完整拉取。
        val mark = BangumiSyncMark("alice", highWaterMillis = at(50), lastFullSyncAt = at(0))
        assertNull(usableSyncMark(mark, localCollections = 0))
        assertEquals(mark, usableSyncMark(mark, localCollections = 12))
        assertNull(usableSyncMark(null, localCollections = 12))
    }

    @Test
    fun nothingNewFetchesOnePage() = runBlocking {
        val all = listOf(50L, 40L, 30L, 20L).mapIndexed { i, m -> item(i + 1, m) }
        val offsets = mutableListOf<Int>()

        fetchCollectionsSince(at(50), maxPages = 10, loadPage = pager(all, offsets))

        assertEquals(listOf(0), offsets)
    }

    @Test
    fun walksToTheEndWhenEverythingIsNew() = runBlocking {
        val all = listOf(90L, 80L, 70L, 60L, 50L).mapIndexed { i, m -> item(i + 1, m) }
        val offsets = mutableListOf<Int>()

        val fetched = (
            fetchCollectionsSince(
                at(1),
                maxPages = 10,
                loadPage = pager(all, offsets),
            ) as AppResult.Success
            ).data

        assertEquals(listOf(0, 3), offsets)
        assertEquals(5, fetched.items.size)
    }

    @Test
    fun missingUpdateTimeMeansFallBackToFullSync() = runBlocking {
        val all = listOf(item(1, 90), item(2, null), item(3, 70))

        assertNull(fetchCollectionsSince(at(10), maxPages = 10, loadPage = pager(all, mutableListOf())))
    }

    @Test
    fun outOfOrderAcrossPagesMeansFallBackToFullSync() = runBlocking {
        // 第 2 页第一条比第 1 页最后一条还新：列表不是按更新时间排的，增量不可靠。
        val all = listOf(90L, 80L, 70L, 75L, 60L).mapIndexed { i, m -> item(i + 1, m) }

        assertNull(fetchCollectionsSince(at(10), maxPages = 10, loadPage = pager(all, mutableListOf())))
    }

    @Test
    fun pageFailureFailsTheSync() = runBlocking {
        val error = AppError.RateLimited()

        val result = fetchCollectionsSince(at(10), maxPages = 10) { AppResult.Failure(error) }

        assertEquals(error, (result as AppResult.Failure).error)
    }

    @Test
    fun equalTimesCountAsOrdered() {
        assertTrue(isNonIncreasing(Long.MAX_VALUE, listOf(5L, 5L, 3L)))
        assertTrue(isNonIncreasing(5L, listOf(5L, 4L)))
        assertFalse(isNonIncreasing(4L, listOf(5L)))
        assertFalse(isNonIncreasing(Long.MAX_VALUE, listOf(3L, 4L)))
    }

    @Test
    fun fullSyncResetsTheWeeklyClockIncrementalKeepsIt() {
        val previous = BangumiSyncMark(username = "u", highWaterMillis = at(50), lastFullSyncAt = 1_000L)
        val full = FetchedCollections.of(listOf(item(1, 40), item(2, 30)), total = 2, failedPages = 0)
        val partial = FetchedCollections.of(listOf(item(3, 70)), total = 9, failedPages = 0, partial = true)

        val afterFull = nextSyncMark("u", previous, full, now = 9_000L)!!
        // 网页上删掉了最新那条时，完整拉取看到的最新比上次还旧：进度不往回退。
        assertEquals(at(50), afterFull.highWaterMillis)
        assertEquals(9_000L, afterFull.lastFullSyncAt)

        val afterPartial = nextSyncMark("u", previous, partial, now = 9_000L)!!
        assertEquals(at(70), afterPartial.highWaterMillis)
        assertEquals(1_000L, afterPartial.lastFullSyncAt)
    }

    @Test
    fun failedPagesKeepTheOldMark() {
        val fetched = FetchedCollections.of(listOf(item(1, 40)), total = 5, failedPages = 1)

        assertNull(nextSyncMark("u", null, fetched, now = 9_000L))
    }

    @Test
    fun firstFullSyncStartsTheMark() {
        val fetched = FetchedCollections.of(listOf(item(1, 40), item(2, null)), total = 2, failedPages = 0)

        val mark = nextSyncMark("u", null, fetched, now = 9_000L)!!

        assertEquals(at(40), mark.highWaterMillis)
        assertEquals(9_000L, mark.lastFullSyncAt)
    }

    @Test
    fun partialFetchIsNeverComplete() {
        assertFalse(FetchedCollections.of(listOf(item(1, 1)), total = 1, failedPages = 0, partial = true).complete)
        assertTrue(FetchedCollections.of(listOf(item(1, 1)), total = 1, failedPages = 0).complete)
    }

    private companion object {
        const val PAGE = 3
        const val MINUTE = 60_000L
        const val BASE = 1_765_000_000_000L
    }
}
