package com.familyarchive.core.api

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvEndpointsTest {
    private val server = MockWebServer()
    private lateinit var api: ArchiveApi

    @Before fun setUp() {
        server.start()
        api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())
    }

    @After fun tearDown() { server.shutdown() }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun fileMetaReadsVideoFactsAndIgnoresTheRest() = runTest {
        server.enqueue(json("""{"size_bytes":5,"duration":83.5,"video_codec":"h264","width":1920,"height":1080,"audio_codec":"aac","bit_rate":9}"""))

        val meta = api.fileMeta(4)

        assertEquals("/api/v1/files/4/meta", server.takeRequest().path)
        assertEquals(83.5, meta.duration!!, 0.0)
        assertEquals("h264", meta.videoCodec)
        assertEquals("aac", meta.audioCodec)
        assertEquals(1920, meta.width)
    }

    @Test
    fun pdfInfoReadsPageCount() = runTest {
        server.enqueue(json("""{"page_count":3}"""))

        assertEquals(3, api.pdfInfo(7).pageCount)
        assertEquals("/api/v1/files/7/pdf/info", server.takeRequest().path)
    }

    @Test
    fun createPairingSendsNameAndTvKind() = runTest {
        server.enqueue(json(
            """{"pairing_id":"7d1c0a52-1111-4c4c-9a9a-000000000001","code":"482913","poll_secret":"s3cr3t",""" +
                """"expires_at":"2026-12-01T10:10:00.123456Z","poll_interval":3}""",
            201,
        ))

        val created = api.createPairing(PairingCreateDto("Mi TV", DEVICE_KIND_TV))

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/auth/pairings", req.path)
        assertEquals("""{"device_name":"Mi TV","device_kind":"tv"}""", req.body.readUtf8())
        assertNull(req.getHeader("Authorization"))
        assertEquals("7d1c0a52-1111-4c4c-9a9a-000000000001", created.pairingId)
        assertEquals("482913", created.code)
        assertEquals("s3cr3t", created.pollSecret)
        assertEquals("2026-12-01T10:10:00.123456Z", created.expiresAt)
        assertEquals(3, created.pollInterval)
    }

    @Test
    fun pollPairingExposesPendingTokenAndGone() = runTest {
        server.enqueue(json("""{"status":"pending"}""", 202))
        server.enqueue(json("""{"token":"tv-token","device_token_id":7}"""))
        server.enqueue(json("""{"detail":"Pairing expired or already used"}""", 410))

        val pending = api.pollPairing("p1", PairingPollDto("s3cr3t"))
        val confirmed = api.pollPairing("p1", PairingPollDto("s3cr3t"))
        val gone = api.pollPairing("p1", PairingPollDto("s3cr3t"))

        assertEquals(202, pending.code())
        assertNull(pending.body()?.token)
        assertEquals(200, confirmed.code())
        assertEquals("tv-token", confirmed.body()?.token)
        assertEquals(7L, confirmed.body()?.deviceTokenId)
        assertEquals(410, gone.code())
        val req = server.takeRequest()
        assertEquals("/api/v1/auth/pairings/p1/poll", req.path)
        assertEquals("""{"poll_secret":"s3cr3t"}""", req.body.readUtf8())
    }

    @Test
    fun listChildrenSendsCursorAndReadsMediaFields() = runTest {
        val file = """{"id":11,"uuid":"00000000-0000-0000-0000-000000000011","folder_id":1,"name":"beach.jpg",""" +
            """"size_bytes":2048,"content_type":"image/jpeg","has_thumbnail":true,"has_poster":false,""" +
            """"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""
        server.enqueue(json("""{"folders":[],"files":[$file],"next_cursor":"c2"}"""))
        server.enqueue(json("""{"folders":[],"files":[]}"""))

        val first = api.listChildren(1)
        val second = api.listChildren(1, cursor = "c2")

        assertEquals("/api/v1/folders/1/children", server.takeRequest().path)
        assertEquals("/api/v1/folders/1/children?cursor=c2", server.takeRequest().path)
        assertEquals("c2", first.nextCursor)
        assertNull(second.nextCursor)
        val beach = first.files.single()
        assertEquals("image/jpeg", beach.contentType)
        assertTrue(beach.hasThumbnail)
        assertFalse(beach.hasPoster)
        assertEquals("2026-01-02T03:04:05Z", beach.createdAt)
    }

    @Test
    fun streamUrlReturnsPresignedUrl() = runTest {
        server.enqueue(json("""{"url":"https://s3.example/b/k?X-Amz-Signature=abc","expires_at":"2026-12-01T16:00:00Z"}"""))

        val stream = api.streamUrl(11)

        assertEquals("/api/v1/files/11/stream-url", server.takeRequest().path)
        assertEquals("https://s3.example/b/k?X-Amz-Signature=abc", stream.url)
        assertEquals("2026-12-01T16:00:00Z", stream.expiresAt)
    }

    private val beachJson = """{"id":11,"uuid":"00000000-0000-0000-0000-000000000011","folder_id":3,"name":"beach.jpg",""" +
        """"size_bytes":2048,"content_type":"image/jpeg","has_thumbnail":true,"has_poster":false,""" +
        """"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""

    @Test
    fun recentMediaPagesWithTheCursor() = runTest {
        server.enqueue(json("""{"files":[$beachJson],"next_cursor":"c2"}"""))
        server.enqueue(json("""{"files":[],"next_cursor":null}"""))

        val first = api.recentMedia()
        val second = api.recentMedia(cursor = "c2")

        assertEquals("/api/v1/media/recent?limit=60", server.takeRequest().path)
        assertEquals("/api/v1/media/recent?cursor=c2&limit=60", server.takeRequest().path)
        assertEquals(listOf("beach.jpg"), first.files.map { it.name })
        assertEquals(3L, first.files.single().folderId)
        assertEquals("c2", first.nextCursor)
        assertTrue(second.files.isEmpty())
        assertNull(second.nextCursor)
    }

    @Test
    fun randomMediaAsksForFiftyImages() = runTest {
        server.enqueue(json("""{"files":[$beachJson],"next_cursor":null}"""))

        val page = api.randomMedia()

        assertEquals("/api/v1/media/random?count=50", server.takeRequest().path)
        assertEquals(listOf(11L), page.files.map { it.id })
        assertNull(page.nextCursor)
    }
}
