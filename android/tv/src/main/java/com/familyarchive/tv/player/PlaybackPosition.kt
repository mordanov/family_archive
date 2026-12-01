package com.familyarchive.tv.player

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** Resume position of one video on this TV. Times are epoch milliseconds. */
@Entity(tableName = "playback_positions")
data class PlaybackPosition(
    @PrimaryKey @ColumnInfo(name = "file_id") val fileId: Long,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface PlaybackPositionDao {
    @Upsert
    suspend fun upsert(position: PlaybackPosition)

    @Query("SELECT * FROM playback_positions WHERE file_id = :fileId")
    suspend fun get(fileId: Long): PlaybackPosition?

    @Query("DELETE FROM playback_positions WHERE file_id = :fileId")
    suspend fun delete(fileId: Long)

    /** Returns the number of deleted rows. */
    @Query("DELETE FROM playback_positions WHERE updated_at < :before")
    suspend fun deleteUpdatedBefore(before: Long): Int
}
