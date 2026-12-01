package com.familyarchive.tv.frame

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.mediaPageJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class PhotoFrameTest {
    private val server = MockWebServer().apply { start() }
    private val api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())

    @After fun tearDown() { server.shutdown() }

    private fun page(vararg ids: Long) = jsonResponse(mediaPageJson(ids.map { fileJson(it, "p$it.jpg") }))

    @Test
    fun refillsBeforeRunningOutWithoutRepeatingQueuedPhotosAndSurvivesFailedRefills() = runTest {
        server.enqueue(page(1, 2, 3, 4, 5, 6, 7))
        server.enqueue(page(6, 7, 8))
        repeat(5) { server.enqueue(jsonResponse("""{"detail":"boom"}""", 500)) }
        val frame = PhotoFrame(api, batch = 7, refillAt = 5)

        val shown = List(8) { frame.next()!!.id }

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), shown)
        assertEquals("/api/v1/media/random?count=7", server.takeRequest().path)
        assertEquals(7, server.requestCount)
    }

    @Test
    fun emptyArchiveGivesNull() = runTest {
        server.enqueue(page())

        assertNull(PhotoFrame(api).next())
    }

    @Test
    fun failureWithNothingQueuedIsThrown() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))

        val error = runCatching { PhotoFrame(api).next() }.exceptionOrNull()

        assertTrue(error is HttpException)
    }
}
