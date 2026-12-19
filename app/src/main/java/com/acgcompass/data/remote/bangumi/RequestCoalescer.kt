package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.AppExceptionHandler
import com.acgcompass.core.common.AppResult
import com.acgcompass.core.network.RequestPriority
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * 合并同一时间对同一资源的重复请求，并在 [ttlMillis] 内复用成功结果。
 *
 * 详情页打开时，口味特征和「角色 · Staff」会同时请求同一部作品的人物、角色列表（大番一份就有两百多 KB）；
 * 合并后只下载一次。后台请求还在排队时来了前台请求，前台不等它，自己按前台优先级发出。
 * 它挂在单例上、活到进程结束，所以每存一次结果都顺手删掉已经过期的，不让看过的作品详情一直占着内存。
 */
internal class RequestCoalescer<T>(
    private val ttlMillis: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class InFlight<T>(val deferred: Deferred<AppResult<T>>, val priority: RequestPriority)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + AppExceptionHandler)
    private val inFlight = ConcurrentHashMap<String, InFlight<T>>()
    private val recent = ConcurrentHashMap<String, Pair<Long, T>>()

    /** [fresh] 为 true 时不复用 [ttlMillis] 内的结果（用户下拉刷新），正在进行的同一请求仍然合并。 */
    suspend fun get(
        key: String,
        priority: RequestPriority,
        fresh: Boolean = false,
        fetch: suspend () -> AppResult<T>,
    ): AppResult<T> {
        if (!fresh) {
            recent[key]?.let { cached ->
                if (clock() - cached.first <= ttlMillis) return AppResult.Success(cached.second)
                recent.remove(key, cached)
            }
        }
        val running = inFlight[key]
        val reuse = running != null &&
            (running.priority == RequestPriority.FOREGROUND || priority == RequestPriority.BACKGROUND)
        val deferred = if (reuse) {
            running!!.deferred
        } else {
            scope.async { fetch() }.also { started ->
                inFlight[key] = InFlight(started, priority)
                started.invokeOnCompletion { inFlight.remove(key, inFlight[key]?.takeIf { it.deferred === started }) }
            }
        }
        val result = deferred.await()
        if (result is AppResult.Success) remember(key, result.data)
        return result
    }

    /** 现在还存着的结果数（含刚过期、还没被删的）。 */
    internal val cachedCount: Int get() = recent.size

    private fun remember(key: String, data: T) {
        val now = clock()
        recent.entries.removeAll { now - it.value.first > ttlMillis }
        recent[key] = now to data
    }
}
