package com.acgcompass.data.tasks

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.data.local.AcgCompassDatabase
import com.acgcompass.data.local.dao.TaskStopDao
import com.acgcompass.domain.model.BackgroundTaskKind
import com.acgcompass.domain.model.BackgroundWorker
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 后台工作被系统停下时记下原因；应用内部的取消、正常结束都不记；只留最近 50 条。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskStopRecorderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AcgCompassDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val runs = TaskRunRecorder(db.taskRunDao())
    private val recorder = TaskStopRecorder(db.taskStopDao(), runs)

    @After
    fun close() = db.close()

    private suspend fun cancelled(stopped: Boolean, code: Int, worker: BackgroundWorker) {
        try {
            recordStopOnCancel(recorder, worker, isStopped = { stopped }, reason = { code }) {
                throw CancellationException("stopped")
            }
            fail("取消要照常抛出")
        } catch (_: CancellationException) {
            // 预期：交还给 WorkManager。
        }
    }

    @Test
    fun systemStopIsRecordedWithReasonAndClearsRunning() = runBlocking {
        runs.started(BackgroundTaskKind.FEATURE_ENRICHMENT, now = 5L)
        cancelled(stopped = true, code = 5, worker = BackgroundWorker.FEATURE_ENRICHMENT)
        val stops = db.taskStopDao().recent()
        assertEquals(1, stops.size)
        assertEquals("feature_enrichment", stops.single().worker)
        assertEquals(5, stops.single().reasonCode)
        assertFalse(db.taskRunDao().get("feature_enrichment")!!.running)
    }

    @Test
    fun internalCancelAndNormalRunAreNotRecorded() = runBlocking {
        cancelled(stopped = false, code = 0, worker = BackgroundWorker.SYNC)
        val result = recordStopOnCancel(recorder, BackgroundWorker.SYNC, { true }, { 3 }) { "ok" }
        assertEquals("ok", result)
        assertTrue(db.taskStopDao().recent().isEmpty())
    }

    @Test
    fun workersWithoutACardAreStillRecordedAndOnlyRecentOnesKept() = runBlocking {
        cancelled(stopped = true, code = 7, worker = BackgroundWorker.WISH_SYNC)
        assertEquals("bangumi_wish_sync", db.taskStopDao().recent().single().worker)
        repeat(TaskStopDao.KEEP + 10) { i -> recorder.stopped(BackgroundWorker.OUTBOX, 2, now = 100L + i) }
        val kept = db.taskStopDao().recent(limit = 1_000)
        assertEquals(TaskStopDao.KEEP, kept.size)
        // 共 61 条，删掉最旧的 11 条：想看同步那条是刚记的，留着；推送的从第 12 条起留着。
        assertEquals("bangumi_wish_sync", kept.first().worker)
        assertEquals(100L + 11, kept.minOf { it.stoppedAt })
    }
}
