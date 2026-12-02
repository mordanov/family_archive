package com.familyarchive.uploader.queue

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object UploadStatus {
    const val PENDING = "PENDING"
    const val UPLOADING = "UPLOADING"
    const val DONE = "DONE"
    const val SKIPPED = "SKIPPED"
    const val FAILED = "FAILED"
}

/** Stored [UploadItem.error] codes the UI shows localized; other errors ("HTTP 500", exception text) are shown as-is. */
object UploadError {
    const val TOO_LARGE = "too large"
    const val SOURCE_CHANGED = "source changed"
    const val SOURCE_MISSING = "source missing"
    const val NETWORK = "network error"
}

object UploadSource {
    const val AUTO = "AUTO"
    const val SHARE = "SHARE"
}

@Entity(tableName = "upload_items", indices = [Index(value = ["media_id"], unique = true)])
data class UploadItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long? = null,
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val source: String,
    @ColumnInfo(name = "folder_id") val folderId: Long,
    /** Phone album an AUTO item came from; with "keep album folders" it goes into `folder/album`. */
    val album: String? = null,
    val status: String = UploadStatus.PENDING,
    @ColumnInfo(name = "upload_id") val uploadId: String? = null,
    val attempts: Int = 0,
    val error: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
)
