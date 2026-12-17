package com.acgcompass.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.tasks.recordingStop
import com.acgcompass.domain.taste.TasteAnalysisController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Periodically validates the personal-input fingerprint without implicit networking. */
@HiltWorker
class TasteProfileValidationWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val controller: TasteAnalysisController,
    private val stops: com.acgcompass.data.tasks.TaskStopRecorder,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        recordingStop(stops, com.acgcompass.domain.model.BackgroundWorker.TASTE_VALIDATION) { work() }

    private suspend fun work(): Result = runCatchingCancellable {
        controller.ensureCurrentProfile()
        Result.success()
    }.getOrElse { Result.retry() }

    companion object {
        const val UNIQUE_WORK_NAME = "taste_profile_validation"
    }
}
