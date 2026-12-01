package com.familyarchive.uploader.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
class ShareImporterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private lateinit var importer: ShareImporter

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.filesDir, "shared")
        importer = ShareImporter(context.contentResolver, dir, db.uploadQueue())
    }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private fun content(path: String) = Uri.parse("content://com.example.provider/$path")

    @Test
    fun sharedUrisReadsSingleAndMultipleStreamsAndClipData() {
        val a = content("a.jpg")
        val b = content("b.mp4")
        val single = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, a)
        assertEquals(listOf(a), sharedUris(single))

        val multiple = Intent(Intent.ACTION_SEND_MULTIPLE)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a))
            .apply { clipData = ClipData.newRawUri("", a).apply { addItem(ClipData.Item(b)) } }
        assertEquals(listOf(a, b), sharedUris(multiple))
    }

    @Test
    fun sharedUrisRejectsFileUrisAndTextShares() {
        val private = Uri.fromFile(File(context.filesDir, "../databases/uploader.db"))
        assertEquals(emptyList<Uri>(), sharedUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, private)))
        assertEquals(emptyList<Uri>(), sharedUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hi")))
    }

    @Test
    fun importCopiesFilesAndQueuesThemForTheShareFolder() = runTest {
        val uri = content("docs/report.pdf")
        shadowOf(context.contentResolver).registerInputStream(uri, "%PDF-1".byteInputStream())
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("pdf", "application/pdf")

        assertEquals(ShareImporter.Result(queued = 1, failed = 0), importer.import(listOf(uri), folderId = 8))

        val item = db.uploadQueue().observeRecentOnce().single()
        assertEquals("report.pdf", item.name)
        assertEquals(6L, item.size)
        assertEquals("application/pdf", item.mime)
        assertEquals(UploadSource.SHARE, item.source)
        assertEquals(8L, item.folderId)
        val copy = File(Uri.parse(item.uri).path!!)
        assertEquals("%PDF-1", copy.readText())
        assertEquals(dir.canonicalFile, copy.canonicalFile.parentFile!!.parentFile)
    }

    @Test
    fun unreadableFileIsCountedAndLeavesNoCopy() = runTest {
        val good = content("a.txt")
        val bad = content("b.txt")
        shadowOf(context.contentResolver).registerInputStream(good, "a".byteInputStream())
        shadowOf(context.contentResolver).registerInputStream(bad, object : InputStream() {
            override fun read(): Int = throw IOException("gone")
        })

        assertEquals(ShareImporter.Result(queued = 1, failed = 1), importer.import(listOf(good, bad), folderId = 8))
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun deleteRemovesOnlyCopiesInsideTheShareDir() = runTest {
        val uri = content("a.txt")
        shadowOf(context.contentResolver).registerInputStream(uri, "a".byteInputStream())
        importer.import(listOf(uri), folderId = 8)
        val item = db.uploadQueue().observeRecentOnce().single()

        val outside = File(context.filesDir, "keep.txt").apply { writeText("x") }
        importer.delete(item.copy(uri = Uri.fromFile(outside).toString()))
        assertTrue(outside.exists())

        importer.delete(item)
        assertEquals(0, dir.listFiles()!!.size)
        assertFalse(File(Uri.parse(item.uri).path!!).exists())
    }

    @Test
    fun safeFileNameStripsPathsAndKeepsExtension() {
        assertEquals("passwd", safeFileName("../../etc/passwd"))
        assertEquals("a_b.txt", safeFileName("a:b.txt"))
        assertEquals("shared-file", safeFileName(null))
        assertEquals("shared-file", safeFileName(".."))
        val long = safeFileName("x".repeat(300) + ".jpeg")
        assertEquals(200, long.length)
        assertTrue(long.endsWith(".jpeg"))
    }
}

private suspend fun UploadQueue.observeRecentOnce(): List<UploadItem> = observeRecent().first()
