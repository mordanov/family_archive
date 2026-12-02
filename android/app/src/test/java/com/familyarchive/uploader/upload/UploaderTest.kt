package com.familyarchive.uploader.upload

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadSource
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import java.io.File
import java.net.URI

private const val UID = "6f1c2c1e-0000-4000-8000-000000000002"

/** Upload of 10 bytes in 4-byte chunks: parts 1..3. */
private fun uploadJson(status: String, partNumbers: List<Int>): String {
    val parts = partNumbers.joinToString(",") { "{\"part_number\":$it,\"size\":4,\"etag\":\"e$it\"}" }
    return "{\"id\":\"$UID\",\"folder_id\":1,\"filename\":\"a.bin\",\"size_bytes\":10,\"chunk_size\":4," +
        "\"total_parts\":3,\"status\":\"$status\",\"parts\":[$parts]}"
}

private val INIT_NEW = "{\"action\":\"uploading\",\"upload\":" + uploadJson("uploading", emptyList()) + "}"
private const val INIT_SKIPPED = "{\"action\":\"skipped\",\"file\":{\"id\":7,\"folder_id\":1,\"name\":\"a.bin\",\"size_bytes\":10}}"
private const val PART_OK = "{\"part_number\":1,\"size\":4,\"etag\":\"e\"}"
private const val COMPLETE = "{\"file\":{\"id\":42,\"folder_id\":1,\"name\":\"a.bin\",\"size_bytes\":10}}"

class UploaderTest {
    private val server = MockWebServer().apply { start() }
    private val uploader = Uploader(ApiFactory.create(server.url("/api/v1/").toString()) { "t" }) { uri ->
        File(URI(uri)).inputStream()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun item(content: String = "0123456789", uploadId: String? = null, size: Long = 10, album: String? = null): UploadItem {
        val file = File.createTempFile("upl", ".bin").apply { deleteOnExit(); writeText(content) }
        return UploadItem(uri = file.toURI().toString(), name = "a.bin", size = size, mime = "application/octet-stream",
            source = UploadSource.AUTO, folderId = 1, uploadId = uploadId, album = album)
    }

    @Test
    fun newUploadAsksServerToRenameOnConflict() = runTest {
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(UploadOutcome.Skipped(7), uploader.upload(item()))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"on_conflict\":\"rename\""))
    }

    @Test
    fun resumeSendsOnlyMissingParts() = runTest {
        server.enqueue(json(uploadJson("uploading", listOf(1, 3))))
        server.enqueue(json(PART_OK))
        server.enqueue(json(COMPLETE))
        var started: String? = null

        assertEquals(UploadOutcome.Done(42), uploader.upload(item(uploadId = UID)) { started = it })

        assertEquals("/api/v1/uploads/$UID", server.takeRequest().path)
        val part = server.takeRequest()
        assertEquals("/api/v1/uploads/$UID/parts/2", part.path)
        assertEquals("4567", part.body.readUtf8())
        assertEquals("/api/v1/uploads/$UID/complete", server.takeRequest().path)
        assertEquals(null, started)
    }

    @Test
    fun unknownUploadStartsOver() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(json(INIT_NEW))
        repeat(3) { server.enqueue(json(PART_OK)) }
        server.enqueue(json(COMPLETE))
        var started: String? = null

        assertEquals(UploadOutcome.Done(42), uploader.upload(item(uploadId = "gone")) { started = it })

        assertEquals("/api/v1/uploads/gone", server.takeRequest().path)
        assertEquals("/api/v1/uploads", server.takeRequest().path)
        assertEquals(listOf("0123", "4567", "89"), List(3) { server.takeRequest().body.readUtf8() })
        assertEquals(UID, started)
    }

    @Test
    fun completedUploadReInitsAndIsSkipped() = runTest {
        server.enqueue(json(uploadJson("completed", listOf(1, 2, 3))))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(UploadOutcome.Skipped(7), uploader.upload(item(uploadId = UID)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun completeConflictOnFinishedUploadReInitsAndIsSkipped() = runTest {
        server.enqueue(json(uploadJson("uploading", listOf(1, 2, 3))))
        server.enqueue(MockResponse().setResponseCode(409).setBody("{\"detail\":\"Upload is completed\"}"))
        server.enqueue(json(uploadJson("completed", listOf(1, 2, 3))))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(UploadOutcome.Skipped(7), uploader.upload(item(uploadId = UID)))
        assertEquals(
            listOf("GET /api/v1/uploads/$UID", "POST /api/v1/uploads/$UID/complete", "GET /api/v1/uploads/$UID",
                "POST /api/v1/uploads"),
            List(4) { server.takeRequest().let { "${it.method} ${it.path}" } },
        )
    }

    @Test
    fun completeConflictOnUnfinishedUploadIsRethrown() = runTest {
        server.enqueue(json(uploadJson("uploading", listOf(1, 2, 3))))
        server.enqueue(MockResponse().setResponseCode(409))
        server.enqueue(json(uploadJson("uploading", listOf(1, 2, 3))))
        try {
            uploader.upload(item(uploadId = UID))
            fail("expected HttpException")
        } catch (e: HttpException) {
            assertEquals(409, e.code())
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun missingFolderIsReported() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{\"detail\":\"Folder not found\"}"))
        try {
            uploader.upload(item())
            fail("expected FolderMissingException")
        } catch (e: FolderMissingException) {
            // expected
        }
    }

    @Test
    fun shrunkSourceFailsBeforeSendingShortPart() = runTest {
        server.enqueue(json(INIT_NEW))
        server.enqueue(json(PART_OK))
        server.enqueue(json(PART_OK))
        try {
            uploader.upload(item(content = "01234567"))
            fail("expected SourceChangedException")
        } catch (e: SourceChangedException) {
            // expected
        }
        assertEquals(3, server.requestCount) // init + parts 1, 2; part 3 never sent
    }

    private val albumUploader = Uploader(ApiFactory.create(server.url("/api/v1/").toString()) { "t" }, { true }) { uri ->
        File(URI(uri)).inputStream()
    }

    private fun listing(vararg folders: Pair<Long, String>) = json(
        "{\"folders\":[" + folders.joinToString(",") { "{\"id\":${it.first},\"parent_id\":1,\"name\":\"${it.second}\"}" } +
            "],\"files\":[]}",
    )

    private fun initFolder(): Long {
        val init = server.takeRequest()
        assertEquals("/api/v1/uploads", init.path)
        return Regex("\"folder_id\":(\\d+)").find(init.body.readUtf8())!!.groupValues[1].toLong()
    }

    @Test
    fun albumGoesIntoTheExistingSubfolderLookedUpOnce() = runTest {
        server.enqueue(listing(8L to "Camera", 9L to "screenshots"))
        server.enqueue(json(INIT_SKIPPED))
        server.enqueue(json(INIT_SKIPPED))

        albumUploader.upload(item(album = "Screenshots"))
        albumUploader.upload(item(album = "Screenshots"))

        assertEquals("/api/v1/folders/1/children", server.takeRequest().path)
        assertEquals(9L, initFolder())
        assertEquals(9L, initFolder())
    }

    @Test
    fun missingAlbumFolderIsCreated() = runTest {
        server.enqueue(listing())
        server.enqueue(json("{\"id\":12,\"parent_id\":1,\"name\":\"Screenshots\"}").setResponseCode(201))
        server.enqueue(json(INIT_SKIPPED))

        albumUploader.upload(item(album = "Screenshots"))

        server.takeRequest()
        val create = server.takeRequest()
        assertEquals("/api/v1/folders", create.path)
        assertEquals("{\"parent_id\":1,\"name\":\"Screenshots\"}", create.body.readUtf8())
        assertEquals(12L, initFolder())
    }

    @Test
    fun albumFolderDeletedMeanwhileIsCreatedAgain() = runTest {
        server.enqueue(listing(9L to "Screenshots"))
        server.enqueue(json(INIT_SKIPPED))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(listing())
        server.enqueue(json("{\"id\":13,\"parent_id\":1,\"name\":\"Screenshots\"}").setResponseCode(201))
        server.enqueue(json(INIT_SKIPPED))

        albumUploader.upload(item(album = "Screenshots"))
        albumUploader.upload(item(album = "Screenshots"))

        server.takeRequest(); assertEquals(9L, initFolder())
        assertEquals(9L, initFolder())
        server.takeRequest(); server.takeRequest()
        assertEquals(13L, initFolder())
    }

    @Test
    fun withAlbumFoldersOffTheAlbumIsIgnored() = runTest {
        server.enqueue(json(INIT_SKIPPED))
        uploader.upload(item(album = "Screenshots"))
        assertEquals(1L, initFolder())
    }

    @Test
    fun albumNamesAreMadeServerSafe() {
        assertEquals("a_b_c", albumFolderName(" a/b\\c "))
        assertEquals(null, albumFolderName(".."))
        assertEquals(null, albumFolderName("\u0001 "))
    }
}
