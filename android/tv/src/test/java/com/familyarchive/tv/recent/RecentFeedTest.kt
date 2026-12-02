package com.familyarchive.tv.recent

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.mediaPageJson
import com.familyarchive.tv.net.RequestError
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RecentFeedTest {
    private val server = MockWebServer().apply { start() }
    private val feed = RecentFeed(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()))

    @After fun tearDown() { server.shutdown() }

    @Test
    fun pagesWithTheCursorNearTheEnd() = runTest {
        val first = (1L..12L).map { fileJson(it, "p$it.jpg", folderId = it % 3 + 1) }
        server.enqueue(jsonResponse(mediaPageJson(first, nextCursor = "c2")))
        server.enqueue(jsonResponse(mediaPageJson(listOf(fileJson(13, "clip.mp4", "video/mp4")))))

        feed.reload()
        feed.onTileFocused(1)
        val beforePrefetch = server.requestCount
        feed.onTileFocused(2)

        val state = feed.state.value
        assertEquals("/api/v1/media/recent?limit=60", server.takeRequest().path)
        assertEquals(1, beforePrefetch)
        assertEquals("/api/v1/media/recent?cursor=c2&limit=60", server.takeRequest().path)
        assertEquals((1L..13L).toList(), state.media.map { it.id })
        assertEquals(listOf(RECENT), state.path)
        assertNull(state.nextCursor)
        assertFalse(state.loading)
    }

    @Test
    fun errorIsShownAndReloadKeepsTheFocusedTile() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))
        server.enqueue(jsonResponse(mediaPageJson(listOf(fileJson(5, "a.jpg")))))

        feed.reload()
        val failed = feed.state.value
        feed.focus(mediaKey(5))
        feed.reload()

        assertEquals(RequestError.Server(500), failed.error)
        assertNull(feed.state.value.error)
        assertEquals(mediaKey(5), feed.state.value.focusKey)
        assertEquals(listOf(5L), feed.state.value.media.map { it.id })
    }
}
