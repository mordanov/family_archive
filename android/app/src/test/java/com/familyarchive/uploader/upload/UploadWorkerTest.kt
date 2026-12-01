package com.familyarchive.uploader.upload

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.queue.UploadStatus
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.URI

private const val UPLOAD_ID = "6f1c2c1e-0000-4000-8000-000000000001"

private val INIT_UPLOADING = """
    {"action":"uploading","upload":{"id":"$UPLOAD_ID","folder_id":1,"filename":"skel.txt","size_bytes":5,
     "content_type":"text/plain","chunk_size":8388608,"total_parts":1,"status":"init","parts":[]}}
""".trimIndent()

private val INIT_SKIPPED = """
    {"action":"skipped","file":{"id":7,"uuid":"x","folder_id":1,"name":"skel.txt","size_bytes":5}}
""".trimIndent()

private val COMPLETE = """
    {"file":{"id":42,"uuid":"x","folder_id":1,"name":"skel.txt","size_bytes":5,"content_type":"text/plain",
     "has_thumbnail":false,"has_poster":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z","tags":[]}}
""".trimIndent()

@RunWith(RobolectricTestRunner::class)
class UploadWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private suspend fun enqueueFile(content: String, declaredSize: Long? = null): Long {
        val file = File.createTempFile("skel", ".txt").apply { writeText(content) }
        return db.uploadQueue().enqueue(
            UploadItem(uri = file.toURI().toString(), name = "skel.txt", size = declaredSize ?: file.length(),
                mime = "text/plain", source = UploadSource.SHARE, folderId = 1),
        )
    }

    private fun worker(): UploadWorker {
        val api = ApiFactory.create(server.url("/api/v1/").toString()) { "tok123" }
        val uploader = Uploader(api) { uri -> File(URI(uri)).inputStream() }
        return TestListenableWorkerBuilder<UploadWorker>(context)
            .setWorkerFactory(UploadWorkerFactory(db.uploadQueue()) { uploader })
            .build()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun uploadsPendingItemThroughInitPartComplete() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(json(INIT_UPLOADING))
        server.enqueue(json("""{"part_number":1,"size":5,"etag":"e"}"""))
        server.enqueue(json(COMPLETE))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())

        val init = server.takeRequest()
        assertEquals("POST", init.method)
        assertEquals("/api/v1/uploads", init.path)
        assertEquals("Bearer tok123", init.getHeader("Authorization"))
        val part = server.takeRequest()
        assertEquals("PUT", part.method)
        assertEquals("/api/v1/uploads/$UPLOAD_ID/parts/1", part.path)
        assertEquals("hello", part.body.readUtf8())
        assertEquals("/api/v1/uploads/$UPLOAD_ID/complete", server.takeRequest().path)
        assertEquals(UploadStatus.DONE, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun skippedByServerMarksItemSkipped() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(1, server.requestCount)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun clientErrorMarksItemFailed() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Folder not found"}"""))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val item = db.uploadQueue().get(id)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("HTTP 404", item.error)
    }

    @Test
    fun serverErrorRequestsRetry() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(503))

        assertEquals(ListenableWorker.Result.retry(), worker().doWork())
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun unauthorizedStopsWithoutFailingQueuedItems() = runTest {
        val first = enqueueFile("hello")
        val second = enqueueFile("world")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"Invalid device token"}"""))

        assertEquals(ListenableWorker.Result.failure(), worker().doWork())
        assertEquals(1, server.requestCount)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(first)!!.status)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(second)!!.status)
    }

    @Test
    fun rateLimitedRequestsRetry() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(429))

        assertEquals(ListenableWorker.Result.retry(), worker().doWork())
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun unexpectedErrorFailsItemAndQueueContinues() = runTest {
        val broken = enqueueFile("hello")
        val next = enqueueFile("hello")
        server.enqueue(json("<html>proxy error</html>"))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(UploadStatus.FAILED, db.uploadQueue().get(broken)!!.status)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(next)!!.status)
    }

    @Test
    fun sourceLargerThanDeclaredFailsWithoutCompleting() = runTest {
        val id = enqueueFile("hello world", declaredSize = 5)
        server.enqueue(json(INIT_UPLOADING))
        server.enqueue(json("""{"part_number":1,"size":5,"etag":"e"}"""))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        server.takeRequest()
        assertEquals("hello", server.takeRequest().body.readUtf8())
        assertEquals(2, server.requestCount)
        val item = db.uploadQueue().get(id)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("source changed", item.error)
    }
}
