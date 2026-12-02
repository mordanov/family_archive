package com.familyarchive.uploader.queue

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun version1QueueSurvivesWithoutAlbum() = runTest {
        val file = context.getDatabasePath("migration-test.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE `upload_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `media_id` INTEGER, " +
                    "`uri` TEXT NOT NULL, `name` TEXT NOT NULL, `size` INTEGER NOT NULL, `mime` TEXT NOT NULL, " +
                    "`source` TEXT NOT NULL, `folder_id` INTEGER NOT NULL, `status` TEXT NOT NULL, `upload_id` TEXT, " +
                    "`attempts` INTEGER NOT NULL, `error` TEXT, `created_at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX `index_upload_items_media_id` ON `upload_items` (`media_id`)")
            db.execSQL(
                "INSERT INTO upload_items (media_id, uri, name, size, mime, source, folder_id, status, attempts, created_at) " +
                    "VALUES (3, 'content://m/3', 'a.jpg', 5, 'image/jpeg', 'AUTO', 7, 'PENDING', 0, 0)",
            )
            db.version = 1
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, file.path)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        val item = room.uploadQueue().next(UploadSource.AUTO)!!
        assertEquals(7L, item.folderId)
        assertNull(item.album)
        room.close()
    }
}
