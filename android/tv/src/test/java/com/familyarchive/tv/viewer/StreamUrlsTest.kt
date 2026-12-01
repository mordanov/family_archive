package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.jsonResponse
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamUrlsTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun urlIsFetchedOncePerFile() = runTest {
        server.enqueue(jsonResponse("""{"url":"https://s3.example/a?sig=1","expires_at":"2026-12-01T16:00:00Z"}"""))
        server.enqueue(jsonResponse("""{"url":"https://s3.example/b?sig=2","expires_at":"2026-12-01T16:00:00Z"}"""))
        val urls = StreamUrls(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()))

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
}
