package com.acgcompass.data.repository

import com.acgcompass.core.common.AppResult
import com.acgcompass.core.common.ApplicationScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.RequestPriority
import com.acgcompass.data.local.dao.CacheDao
import com.acgcompass.data.local.dao.SourceLinkDao
import com.acgcompass.data.local.entity.SourceLinkEntity
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.domain.model.SourceId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 列表封面所有地址都没取到时，按作品在后台刷新一次 Bangumi 条目资料（和打开详情页时一样），
 * 把作品里存的封面地址换成当前 API 给的地址；列表订阅着作品表，换了地址会自动重新加载。
 *
 * 一次只刷新一部、请求排在前台之后；同一部作品 12 小时内最多一次，10 分钟内最多 20 部。
 */
@Singleton
class CoverRepairQueue @Inject constructor(
    private val cacheDao: CacheDao,
    private val sourceLinkDao: SourceLinkDao,
    private val bangumi: BangumiRemoteDataSource,
    private val rowWriter: WorkRowWriter,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val policy = CoverRepairPolicy()
    private val mutex = Mutex()
    private val pending = mutableSetOf<String>()

    /** 某个封面地址取不到了；可以在任意线程调用，不会阻塞。 */
    fun onCoverFailed(url: String) {
        if (!synchronized(pending) { pending.add(url) }) return
        scope.launch {
            try {
                mutex.withLock { runCatchingCancellable { repair(url) } }
            } finally {
                synchronized(pending) { pending.remove(url) }
            }
        }
    }

    private suspend fun repair(url: String) {
        val owner = cacheDao.findCoverOwner(url)
        val subjectId = owner?.let { bangumiSubjectIdFor(it.workId, it.source, sourceLinkDao.getByWork(it.workId)) }
        if (owner == null || subjectId == null || !policy.admit(owner.workId, System.currentTimeMillis())) return
        val fetched = bangumi.getSubjectBundle(subjectId, RequestPriority.BACKGROUND, fresh = true)
        if (fetched is AppResult.Success) rowWriter.persistBangumiBundle(owner.workId, fetched.data)
    }
}

/** 作品对应的 Bangumi 条目号：Bangumi 主源作品就是作品编号，其它平台的作品看有没有链接到 Bangumi。 */
internal fun bangumiSubjectIdFor(workId: String, primarySource: String, links: List<SourceLinkEntity>): Int? =
    if (primarySource == SourceId.BANGUMI.name) {
        workId.toIntOrNull()
    } else {
        links.firstOrNull { it.sourceId == SourceId.BANGUMI.name }?.sourceItemId?.toIntOrNull()
    }

/** 同一部作品冷却 [cooldownMillis]；任意 [windowMillis] 内最多放行 [maxPerWindow] 部。 */
internal class CoverRepairPolicy(
    private val cooldownMillis: Long = COOLDOWN_MILLIS,
    private val windowMillis: Long = WINDOW_MILLIS,
    private val maxPerWindow: Int = MAX_PER_WINDOW,
) {
    private val lastAdmitted = HashMap<String, Long>()
    private val recent = ArrayDeque<Long>()

    @Synchronized
    fun admit(workId: String, now: Long): Boolean {
        while (recent.isNotEmpty() && now - recent.first() >= windowMillis) recent.removeFirst()
        val coolingDown = lastAdmitted[workId]?.let { now - it < cooldownMillis } == true
        val admitted = !coolingDown && recent.size < maxPerWindow
        if (admitted) {
            lastAdmitted[workId] = now
            recent.addLast(now)
        }
        return admitted
    }

    private companion object {
        const val COOLDOWN_MILLIS = 12L * 60 * 60 * 1_000
        const val WINDOW_MILLIS = 10L * 60 * 1_000
        const val MAX_PER_WINDOW = 20
    }
}
