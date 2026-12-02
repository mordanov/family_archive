package com.familyarchive.uploader.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.familyarchive.uploader.queue.UploadError
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadStatus
import retrofit2.HttpException
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Uploads every pending item of one source (input [KEY_SOURCE]) until that queue is empty. */
class UploadWorker(
    context: Context,
    params: WorkerParameters,
    private val deps: UploadDeps,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val source = inputData.getString(KEY_SOURCE) ?: return Result.failure()
        val uploader = deps.uploader() ?: return Result.failure()
        val queue = deps.queue
        var done = 0
        while (true) {
            val item = queue.next(source) ?: return Result.success()
            showProgress(done, done + queue.countRemaining(source))
            try {
                when (uploader.upload(item) { queue.markUploading(item.id, it) }) {
                    is UploadOutcome.Done -> queue.markFinished(item.id, UploadStatus.DONE)
                    is UploadOutcome.Skipped -> queue.markFinished(item.id, UploadStatus.SKIPPED)
                }
                deps.events.onFinished(item)
            } catch (e: HttpException) {
                when (e.code()) {
                    // Auth problem is not the item's fault: keep the queue intact until re-login.
                    401, 403 -> {
                        deps.events.onUnauthorized()
                        return Result.failure()
                    }
                    408, 429, in 500..599 -> if (!giveUp(item, "HTTP ${e.code()}")) return Result.retry()
                    413 -> queue.markFailed(item.id, UploadError.TOO_LARGE)
                    else -> queue.markFailed(item.id, "HTTP ${e.code()}")
                }
            } catch (e: FolderMissingException) {
                // Every queued item targets the same folder: keep them all waiting for a new destination.
                queue.markPending(item.id)
                deps.events.onFolderMissing(source)
                return Result.success()
            } catch (e: SourceChangedException) {
                queue.markFailed(item.id, UploadError.SOURCE_CHANGED)
            } catch (e: FileNotFoundException) {
                queue.markFailed(item.id, UploadError.SOURCE_MISSING)
            } catch (e: IOException) {
                if (!giveUp(item, UploadError.NETWORK)) return Result.retry()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                queue.markFailed(item.id, e.toString().take(500))
            }
            done++
        }
    }

    /** A transient failure. True when the item used up its attempts and was marked FAILED. */
    private suspend fun giveUp(item: UploadItem, error: String): Boolean {
        if (item.attempts + 1 >= MAX_ATTEMPTS) {
            deps.queue.markFailed(item.id, error)
            return true
        }
        deps.queue.recordAttempt(item.id, error)
        return false
    }

    private suspend fun showProgress(done: Int, total: Int) {
        val info = deps.foreground(done, total) ?: return
        try {
            setForeground(info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Foreground start can be refused while the app is in the background; upload anyway.
        }
    }

    companion object {
        const val KEY_SOURCE = "source"
        const val MAX_ATTEMPTS = 5
    }
}

object UploadScheduler {
    private fun name(source: String) = "uploads-$source"

    /**
     * Starts (or appends to) the upload chain for [source]. Use [ExistingWorkPolicy.REPLACE] to apply a new
     * [network] constraint immediately (an interrupted upload resumes from its last part).
     */
    fun kick(
        context: Context,
        source: String,
        network: NetworkType,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
    ) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInputData(workDataOf(UploadWorker.KEY_SOURCE to source))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(source), policy, request)
    }

    fun cancel(context: Context, source: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(source))
    }
}
