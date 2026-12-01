package com.familyarchive.uploader.upload

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadStatus
import retrofit2.HttpException
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

class UploadWorker(
    context: Context,
    params: WorkerParameters,
    private val queue: UploadQueue,
    private val uploaderProvider: () -> Uploader?,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val uploader = uploaderProvider() ?: return Result.failure()
        while (true) {
            val item = queue.next() ?: return Result.success()
            try {
                when (val outcome = uploader.upload(item) { queue.markUploading(item.id, it) }) {
                    is UploadOutcome.Done -> queue.markFinished(item.id, UploadStatus.DONE)
                    is UploadOutcome.Skipped -> queue.markFinished(item.id, UploadStatus.SKIPPED)
                }
            } catch (e: HttpException) {
                when (e.code()) {
                    // Auth problem is not the item's fault: keep the queue intact until re-login.
                    401, 403 -> return Result.failure()
                    408, 429 -> return Result.retry()
                    in 500..599 -> return Result.retry()
                    else -> queue.markFailed(item.id, "HTTP ${e.code()}")
                }
            } catch (e: SourceChangedException) {
                queue.markFailed(item.id, "source changed")
            } catch (e: FileNotFoundException) {
                queue.markFailed(item.id, "source missing")
            } catch (e: IOException) {
                return Result.retry()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                queue.markFailed(item.id, e.toString().take(500))
            }
        }
    }
}

class UploadWorkerFactory(
    private val queue: UploadQueue,
    private val uploaderProvider: () -> Uploader?,
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        if (workerClassName == UploadWorker::class.java.name) UploadWorker(appContext, workerParameters, queue, uploaderProvider)
        else null
}

object UploadScheduler {
    fun kick(context: Context) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("uploads", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
