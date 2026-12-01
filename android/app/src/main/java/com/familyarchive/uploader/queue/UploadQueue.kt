package com.familyarchive.uploader.queue

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UploadQueue {
    /** Returns -1 when an item with the same media_id already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(item: UploadItem): Long

    @Query("SELECT * FROM upload_items WHERE status IN ('PENDING','UPLOADING') ORDER BY id LIMIT 1")
    suspend fun next(): UploadItem?

    @Query("SELECT * FROM upload_items WHERE status IN ('PENDING','UPLOADING') AND source = :source ORDER BY id LIMIT 1")
    suspend fun next(source: String): UploadItem?

    @Query("SELECT COUNT(*) FROM upload_items WHERE status IN ('PENDING','UPLOADING') AND source = :source")
    suspend fun countRemaining(source: String): Int

    /** A transient failure: keep the item pending, remember the error. */
    @Query("UPDATE upload_items SET attempts = attempts + 1, error = :error WHERE id = :id")
    suspend fun recordAttempt(id: Long, error: String)

    @Query("UPDATE upload_items SET status = 'PENDING', attempts = 0, error = NULL WHERE id = :id AND status = 'FAILED'")
    suspend fun retry(id: Long)

    @Query("SELECT * FROM upload_items WHERE id = :id")
    suspend fun get(id: Long): UploadItem?

    @Query("UPDATE upload_items SET status = 'UPLOADING', upload_id = :uploadId WHERE id = :id")
    suspend fun markUploading(id: Long, uploadId: String)

    @Query("UPDATE upload_items SET status = :status, error = NULL WHERE id = :id")
    suspend fun markFinished(id: Long, status: String)

    @Query("UPDATE upload_items SET status = 'FAILED', error = :error, attempts = attempts + 1 WHERE id = :id")
    suspend fun markFailed(id: Long, error: String)

    @Query("SELECT * FROM upload_items ORDER BY id DESC LIMIT 50")
    fun observeRecent(): Flow<List<UploadItem>>
}
