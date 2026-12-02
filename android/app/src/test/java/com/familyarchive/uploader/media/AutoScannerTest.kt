package com.familyarchive.uploader.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.FolderRef
import com.familyarchive.uploader.settings.PrefsSettingsStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeMedia : MediaQuery {
    val rows = mutableMapOf<String, MutableList<MediaRow>>()

    fun add(album: String, id: Long, dateAddedSec: Long) {
        rows.getOrPut(album) { mutableListOf() } +=
            MediaRow(id, "content://media/$id", "IMG_$id.jpg", 10 + id, "image/jpeg", dateAddedSec)
    }

    override fun albumNames() = rows.keys.sorted()
    override fun addedAfter(album: String, afterSec: Long) =
        rows[album].orEmpty().filter { it.dateAddedSec > afterSec }.sortedBy { it.dateAddedSec }
}

@RunWith(RobolectricTestRunner::class)
class AutoScannerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val queue = db.uploadQueue()
    private val settings = PrefsSettingsStore(
        context.getSharedPreferences("scanner-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    ) { 1_000 }
    private val media = FakeMedia()
    private val scanner = AutoScanner(settings, media, queue)

    private fun configure() {
        settings.autoUploadEnabled = true
        settings.destinationFolder = FolderRef(5, "Photos")
        settings.enableAlbum("Camera")
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun enqueuesOnlyNewMediaFromEnabledAlbums() = runTest {
        configure()
        media.add("Camera", id = 1, dateAddedSec = 900)
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        media.add("Telegram", id = 3, dateAddedSec = 1_200)

        assertEquals(1, scanner.scan())

        val item = queue.next(UploadSource.AUTO)!!
        assertEquals(2L, item.mediaId)
        assertEquals("content://media/2", item.uri)
        assertEquals("IMG_2.jpg", item.name)
        assertEquals(12L, item.size)
        assertEquals(5L, item.folderId)
        assertEquals("Camera", item.album)
        assertEquals(1_100L, settings.albums().single().scannedUpToSec)
    }

    @Test
    fun rescanDoesNotDuplicate() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)

        assertEquals(1, scanner.scan())
        assertEquals(0, scanner.scan())
        assertEquals(1, queue.countRemaining(UploadSource.AUTO))
    }

    @Test
    fun lateMediaWithinOverlapIsCaught() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        scanner.scan()
        media.add("Camera", id = 4, dateAddedSec = 1_050) // became visible after the first scan

        assertEquals(1, scanner.scan())
        assertEquals(2, queue.countRemaining(UploadSource.AUTO))
        assertEquals(1_100L, settings.albums().single().scannedUpToSec)
    }

    @Test
    fun doesNothingWhenDisabledOrNoFolder() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        settings.autoUploadEnabled = false
        assertEquals(0, scanner.scan())
        settings.autoUploadEnabled = true
        settings.destinationFolder = null
        assertEquals(0, scanner.scan())
        assertEquals(0, queue.countRemaining(UploadSource.AUTO))
    }
}
