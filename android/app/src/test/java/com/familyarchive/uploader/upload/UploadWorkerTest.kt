package com.familyarchive.uploader.upload

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.familyarchive.uploader.AppWorkerFactory
import com.familyarchive.core.api.ApiFactory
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

private class RecordingEvents : UploadEvents {
    var unauthorized = 0
    val folderMissing = mutableListOf<String>()
    val finished = mutableListOf<Long>()
    override fun onUnauthorized() { unauthorized++ }
    override fun onFolderMissing(source: String) { folderMissing += source }
    override fun onFinished(item: UploadItem) { finished += item.id }
}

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

    private suspend fun enqueueFile(
        content: String,
        declaredSize: Long? = null,
        source: String = UploadSource.SHARE,
        attempts: Int = 0,
    ): Long {
        val file = File.createTempFile("skel", ".txt").apply { writeText(content) }
        return db.uploadQueue().enqueue(
            UploadItem(uri = file.toURI().toString(), name = "skel.txt", size = declaredSize ?: file.length(),
                mime = "text/plain", source = source, folderId = 1, attempts = attempts),
        )
    }

    private fun worker(source: String = UploadSource.SHARE, events: UploadEvents = UploadEvents.NONE): UploadWorker {
        val api = ApiFactory.create(server.url("/api/v1/").toString()) { "tok123" }
        val uploader = Uploader(api) { uri -> File(URI(uri)).inputStream() }
        return TestListenableWorkerBuilder<UploadWorker>(context)
            .setWorkerFactory(AppWorkerFactory(UploadDeps(db.uploadQueue(), { uploader }, events)) { false })
            .setInputData(workDataOf(UploadWorker.KEY_SOURCE to source))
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
    fun reportsFinishedOnlyForItemsThatReachedTheArchive() = runTest {
        val skipped = enqueueFile("hello")
        val failed = enqueueFile("hello")
        server.enqueue(json(INIT_SKIPPED))
        server.enqueue(MockResponse().setResponseCode(400))
        val events = RecordingEvents()

        assertEquals(ListenableWorker.Result.success(), worker(events = events).doWork())
        assertEquals(listOf(skipped), events.finished)
        assertEquals(UploadStatus.FAILED, db.uploadQueue().get(failed)!!.status)
    }

    @Test
    fun clientErrorMarksItemFailed() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"detail":"bad request"}"""))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val item = db.uploadQueue().get(id)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("HTTP 400", item.error)
    }

    @Test
    fun serverErrorRequestsRetry() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(503))

        assertEquals(ListenableWorker.Result.retry(), worker().doWork())
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(id)!!.status)
        assertEquals(1, db.uploadQueue().get(id)!!.attempts)
        assertEquals("HTTP 503", db.uploadQueue().get(id)!!.error)
    }

    @Test
    fun unauthorizedStopsWithoutFailingQueuedItemsAndNotifies() = runTest {
        val first = enqueueFile("hello")
        val second = enqueueFile("world")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"Invalid device token"}"""))
        val events = RecordingEvents()

        assertEquals(ListenableWorker.Result.failure(), worker(events = events).doWork())
        assertEquals(1, server.requestCount)
        assertEquals(1, events.unauthorized)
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

    @Test
    fun fifthTransientFailureMarksItemFailedAndContinues() = runTest {
        val tired = enqueueFile("hello", attempts = 4)
        val next = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val item = db.uploadQueue().get(tired)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("HTTP 503", item.error)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(next)!!.status)
    }

    @Test
    fun missingFolderKeepsItemPendingStopsRunAndNotifies() = runTest {
        val id = enqueueFile("hello", source = UploadSource.AUTO)
        val second = enqueueFile("world", source = UploadSource.AUTO)
        db.uploadQueue().markUploading(id, "stale-upload")
        server.enqueue(MockResponse().setResponseCode(404)) // GET stale upload: gone
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Folder not found"}"""))
        val events = RecordingEvents()

        assertEquals(ListenableWorker.Result.success(), worker(UploadSource.AUTO, events).doWork())
        assertEquals(2, server.requestCount)
        val item = db.uploadQueue().get(id)!!
        assertEquals(UploadStatus.PENDING, item.status)
        assertEquals(0, item.attempts)
        assertEquals(null, item.uploadId)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(second)!!.status)
        assertEquals(listOf(UploadSource.AUTO), events.folderMissing)
    }

    @Test
    fun retargetMovesPendingAndFailedItemsOfOneSourceToNewFolder() = runTest {
        val queue = db.uploadQueue()
        val pending = enqueueFile("a", source = UploadSource.AUTO)
        val failed = enqueueFile("b", source = UploadSource.AUTO)
        queue.markFailed(failed, "folder not found")
        val done = enqueueFile("c", source = UploadSource.AUTO)
        queue.markFinished(done, UploadStatus.DONE)
        val shared = enqueueFile("d", source = UploadSource.SHARE)

        queue.retarget(UploadSource.AUTO, 9)

        with(queue.get(pending)!!) {
            assertEquals(9L, folderId); assertEquals(null, uploadId); assertEquals(UploadStatus.PENDING, status)
        }
        with(queue.get(failed)!!) {
            assertEquals(9L, folderId); assertEquals(UploadStatus.PENDING, status)
            assertEquals(0, attempts); assertEquals(null, error)
        }
        assertEquals(1L, queue.get(done)!!.folderId)
        assertEquals(UploadStatus.DONE, queue.get(done)!!.status)
        assertEquals(1L, queue.get(shared)!!.folderId)
    }

    @Test
    fun tooLargeFailsItem() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(413))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals("too large", db.uploadQueue().get(id)!!.error)
    }

    @Test
    fun processesOnlyItsOwnSource() = runTest {
        val auto = enqueueFile("hello", source = UploadSource.AUTO)
        val shared = enqueueFile("hello", source = UploadSource.SHARE)
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker(UploadSource.SHARE).doWork())
        assertEquals(1, server.requestCount)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(shared)!!.status)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(auto)!!.status)
    }

    @Test
    fun manualRetryClearsUploadIdSoNextRunStartsFreshInit() = runTest {
        val id = enqueueFile("hello")
        val queue = db.uploadQueue()
        queue.markUploading(id, "stale-upload")
        queue.markFailed(id, "boom")

        queue.retry(id)

        val item = queue.get(id)!!
        assertEquals(UploadStatus.PENDING, item.status)
        assertEquals(null, item.uploadId)
    }
}
