package com.acgcompass.data.tasks

import android.annotation.SuppressLint
import androidx.work.ListenableWorker
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.local.dao.TaskStopDao
import com.acgcompass.data.local.entity.TaskStopEntity
import com.acgcompass.domain.model.BackgroundWorker
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 记下后台工作被系统停下（省电、没网、到了运行时限等）的原因和时间。记录本身出错只会被忽略，不影响任务。
 */
@Singleton
class TaskStopRecorder @Inject constructor(
    private val dao: TaskStopDao,
    private val runs: TaskRunRecorder,
) {
    suspend fun stopped(worker: BackgroundWorker, reasonCode: Int, now: Long = System.currentTimeMillis()) {
        runCatchingCancellable {
            dao.record(
                TaskStopEntity(worker = worker.key, reasonCode = reasonCode, stoppedAt = now),
            )
        }
        // 停下了就不再「运行中」；上一次的成功 / 失败照常显示。
        worker.kind?.let { runs.paused(it, now) }
    }
}

/**
 * 包住一个后台工作的 doWork：被系统停下时（[ListenableWorker.isStopped]）记下 WorkManager 给的停止原因，
 * 再把取消照常抛给 WorkManager（它会按计划重新安排）。不是系统停的取消（应用内部取消）不记。
 */
suspend fun <T> ListenableWorker.recordingStop(
    recorder: TaskStopRecorder,
    worker: BackgroundWorker,
    block: suspend () -> T,
): T = recordStopOnCancel(recorder, worker, isStopped = { isStopped }, reason = { stopReasonCompat }, block = block)

/**
 * WorkManager 给的停止原因。库里把 `getStopReason` 标成 API 31 起可用，是因为系统只在 Android 12 起提供停止原因；
 * 这个方法本身只是读一个字段，在更低的版本上调用不会出错，那时拿到的是 WorkManager 自己判断的原因（如约束不满足）或「未知」。
 */
@get:SuppressLint("NewApi")
val ListenableWorker.stopReasonCompat: Int get() = stopReason

internal suspend fun <T> recordStopOnCancel(
    recorder: TaskStopRecorder,
    worker: BackgroundWorker,
    isStopped: () -> Boolean,
    reason: () -> Int,
    block: suspend () -> T,
): T = try {
    block()
} catch (e: CancellationException) {
    if (isStopped()) withContext(NonCancellable) { recorder.stopped(worker, reason()) }
    throw e
}
