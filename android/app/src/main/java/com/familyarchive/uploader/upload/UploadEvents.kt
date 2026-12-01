package com.familyarchive.uploader.upload

import androidx.work.ForegroundInfo
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue

/** Side effects the upload worker reports to the app. */
interface UploadEvents {
    /** Server rejected the device token (401/403): sign the device out and tell the user. */
    fun onUnauthorized()

    /** Destination folder no longer exists (404 on init) for an item of [source]. */
    fun onFolderMissing(source: String)

    /** [item] is in the archive now (uploaded or already there). */
    fun onFinished(item: UploadItem) {}

    companion object {
        val NONE: UploadEvents = object : UploadEvents {
            override fun onUnauthorized() {}
            override fun onFolderMissing(source: String) {}
        }
    }
}

/** Everything [UploadWorker] needs; built once in AppGraph, replaced by fakes in tests. */
class UploadDeps(
    val queue: UploadQueue,
    val uploader: () -> Uploader?,
    val events: UploadEvents = UploadEvents.NONE,
    /** Notification for "Uploading done+1 of total"; returning null skips foreground mode (tests). */
    val foreground: (done: Int, total: Int) -> ForegroundInfo? = { _, _ -> null },
)

/** `POST /uploads` returned 404: the destination folder was deleted. */
class FolderMissingException : Exception("folder not found")
