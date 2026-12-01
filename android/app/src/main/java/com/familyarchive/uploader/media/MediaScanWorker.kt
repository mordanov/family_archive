package com.familyarchive.uploader.media

import android.content.Context
import android.provider.MediaStore
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [scan] (scan albums + start uploads). [scan] returns false when auto-upload is off; then the
 * content trigger is not re-armed.
 */
class MediaScanWorker(
    context: Context,
    params: WorkerParameters,
    private val scan: suspend () -> Boolean,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val keepWatching = try {
            scan()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "media scan failed", e)
            true
        }
        if (keepWatching && inputData.getBoolean(KEY_FROM_TRIGGER, false)) {
            // A content-URI trigger fires once; queue the next one behind this run.
            AutoUploadScheduler.armTrigger(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        return Result.success()
    }

    companion object {
        const val KEY_FROM_TRIGGER = "from_trigger"
        private const val TAG = "MediaScanWorker"
    }
}

object AutoUploadScheduler {
    private const val TRIGGER = "media-trigger"
    private const val PERIODIC = "media-periodic"

    fun start(context: Context) {
        armTrigger(context, ExistingWorkPolicy.KEEP)
        val periodic = PeriodicWorkRequestBuilder<MediaScanWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
    }

    fun stop(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(TRIGGER)
        wm.cancelUniqueWork(PERIODIC)
    }

    internal fun armTrigger(context: Context, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(10))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build()
        val request = OneTimeWorkRequestBuilder<MediaScanWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(MediaScanWorker.KEY_FROM_TRIGGER to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(TRIGGER, policy, request)
    }
}
