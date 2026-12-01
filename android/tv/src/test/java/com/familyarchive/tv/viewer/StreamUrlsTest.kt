package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.streamUrlJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class StreamUrlsTest {
    private val server = MockWebServer().apply { start() }
    private val api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())
    private var now = Instant.parse("2026-12-01T10:00:00Z")

    @After fun tearDown() { server.shutdown() }

    @Test
    fun urlIsFetchedOncePerFile() = runTest {
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=1")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/b?sig=2")))
        val urls = StreamUrls(api) { now }

        val first = urls.forFile(11)
        val again = urls.forFile(11)
        val other = urls.forFile(12)

        assertEquals("https://s3.example/a?sig=1", first)
        assertEquals(first, again)
        assertEquals("https://s3.example/b?sig=2", other)
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/files/11/stream-url", server.takeRequest().path)
        assertEquals("/api/v1/files/12/stream-url", server.takeRequest().path)
    }

    @Test
    fun urlIsRefetchedTenMinutesBeforeExpiryOrAfterInvalidate() = runTest {
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=1")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=2", expiresAt = "2026-12-01T22:00:00Z")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=3", expiresAt = "2026-12-01T22:00:00Z")))
        val urls = StreamUrls(api) { now }

        urls.forFile(11)
        now = Instant.parse("2026-12-01T15:49:59Z")
        val stillCached = urls.forFile(11)
        now = Instant.parse("2026-12-01T15:50:00Z")
        val refreshed = urls.forFile(11)
        urls.invalidate(11)
        val afterInvalidate = urls.forFile(11)

        assertEquals("https://s3.example/a?sig=1", stillCached)
        assertEquals("https://s3.example/a?sig=2", refreshed)
        assertEquals("https://s3.example/a?sig=3", afterInvalidate)
        assertEquals(3, server.requestCount)
    }
}
