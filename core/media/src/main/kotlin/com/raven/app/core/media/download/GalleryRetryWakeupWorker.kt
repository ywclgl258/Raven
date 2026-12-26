package com.raven.app.core.media.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * WorkManager wake-up worker for `RETRY_WAIT` gallery and file downloads after Android Doze
 * or app process termination once network connectivity is available.
 */
class GalleryRetryWakeupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val galleryDownloadEngine: GalleryDownloadEngine by inject()
    private val downloadCoordinator: DownloadCoordinator by inject()

    override suspend fun doWork(): Result {
        val resumed = try {
            val fileId = inputData.getString(FILE_TASK_ID)
            if (fileId != null) {
                downloadCoordinator.resumeFileFromWakeup(fileId)
            } else {
                // Existing gallery requests have no file identifier.
                downloadCoordinator.syncFromDisk()
                galleryDownloadEngine.resumePending()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RavenLog.w("GalleryRetryWakeup", "Unable to resume download", failure)
            false
        }
        val retry = checkNotNull(RustParsers.request(727, {
            text("RESUMED")
            flag(resumed)
        }) { flag() }) { "Rust op 727 unavailable" }
        return if (retry) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME: String = "raven-gallery-retry-wakeup"
        private const val FILE_TASK_ID = "fileTaskId"

        fun schedule(context: Context, taskId: String, delayMs: Long, file: Boolean = false) {
            val (request, policy) = checkNotNull(RustParsers.request(727, {
                text("WAKEUP")
                long(delayMs)
            }) {
                val intervalMs = long()
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.valueOf(text()))
                    .setRequiresBatteryNotLow(flag())
                    .build()
                OneTimeWorkRequestBuilder<GalleryRetryWakeupWorker>()
                    .apply {
                        if (file) setInputData(Data.Builder().putString(FILE_TASK_ID, taskId).build())
                    }
                    .setInitialDelay(intervalMs, TimeUnit.MILLISECONDS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.valueOf(text()), long(), TimeUnit.MILLISECONDS)
                    .build() to ExistingWorkPolicy.valueOf(text())
            }) { "Rust op 727 unavailable" }
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("$UNIQUE_WORK_NAME:$taskId", policy, request)
        }
    }
}
