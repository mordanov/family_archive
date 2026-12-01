package com.familyarchive.tv.data

import androidx.room.Database
import androidx.room.RoomDatabase
import com.familyarchive.tv.player.PlaybackPosition
import com.familyarchive.tv.player.PlaybackPositionDao

/** The TV's local database (file `tv.db`). */
@Database(entities = [PlaybackPosition::class], version = 1, exportSchema = false)
abstract class TvDatabase : RoomDatabase() {
    abstract fun playbackPositions(): PlaybackPositionDao
}
