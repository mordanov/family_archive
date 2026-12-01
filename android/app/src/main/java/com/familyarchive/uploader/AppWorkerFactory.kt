package com.familyarchive.uploader

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.familyarchive.uploader.media.MediaScanWorker
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadWorker

class AppWorkerFactory(
    private val uploads: UploadDeps,
    private val scan: suspend () -> Boolean,
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        when (workerClassName) {
            UploadWorker::class.java.name -> UploadWorker(appContext, workerParameters, uploads)
            MediaScanWorker::class.java.name -> MediaScanWorker(appContext, workerParameters, scan)
            else -> null
        }
}
