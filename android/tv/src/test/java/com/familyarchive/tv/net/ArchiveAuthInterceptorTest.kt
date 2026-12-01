package com.familyarchive.tv.net

import com.familyarchive.tv.FakeTokenStore
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ArchiveAuthInterceptorTest {
    private val archive = MockWebServer()
    private val storage = MockWebServer()
    private val signOuts = AtomicInteger()
    private lateinit var tokens: FakeTokenStore
    private lateinit var client: OkHttpClient

    @Before fun setUp() {
        archive.start()
        storage.start()
        tokens = FakeTokenStore(archive.url("/api/v1/").toString(), "tv-token")
        client = tvHttpClient(tokens) { signOuts.incrementAndGet() }
    }

    @After fun tearDown() {
        archive.shutdown()
        storage.shutdown()
    }

    private fun get(server: MockWebServer, path: String): Int =
        client.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.code }

    @Test
    fun bearerGoesOnlyToTheArchive() {
        archive.enqueue(MockResponse())
        storage.enqueue(MockResponse())

        get(archive, "/api/v1/folders/1/children")
        get(storage, "/bucket/key?X-Amz-Signature=abc")

        assertEquals("Bearer tv-token", archive.takeRequest().getHeader("Authorization"))
        assertNull(storage.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun noBearerWhenSignedOut() {
        tokens.clear()
        archive.enqueue(MockResponse())

        get(archive, "/api/v1/auth/pairings")

        assertNull(archive.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun unauthorizedWithTheStoredTokenSignsOut() {
        archive.enqueue(MockResponse().setResponseCode(401))
        storage.enqueue(MockResponse().setResponseCode(401))

        assertEquals(401, get(archive, "/api/v1/folders/1/children"))
        assertEquals(401, get(storage, "/bucket/key"))

        assertEquals(1, signOuts.get())
    }

    @Test
    fun unauthorizedForAReplacedTokenIsIgnored() {
        archive.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // The TV re-paired while this request (sent with the old token) was in flight.
                tokens.save(tokens.serverUrl!!, "new-token")
                return MockResponse().setResponseCode(401)
            }
        }

        get(archive, "/api/v1/folders/1/children")

        assertEquals(0, signOuts.get())
    }
}
