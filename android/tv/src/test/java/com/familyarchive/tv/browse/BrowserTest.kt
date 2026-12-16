package com.familyarchive.tv.browse

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.file
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.folderJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.listingJson
import com.familyarchive.tv.net.RequestError
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowserTest {
    private val server = MockWebServer()
    private lateinit var browser: Browser
    private val home = Crumb(1, "Home")

    @Before fun setUp() {
        server.start()
        browser = Browser(api()) { home }
    }

    private fun api() = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())

    @After fun tearDown() { server.shutdown() }

    @Test
    fun rootShowsFoldersThenImagesVideosAndPdfsOnly() = runTest {
        server.enqueue(jsonResponse(listingJson(
            folders = listOf(folderJson(2, "Kids")),
            files = listOf(fileJson(11, "beach.jpg"), fileJson(12, "clip.mp4", "video/mp4"), fileJson(13, "notes.pdf", "application/pdf"), fileJson(14, "readme.txt", "text/plain")),
        )))

        browser.reload()

        val state = browser.state.value
        assertEquals("/api/v1/folders/1/children", server.takeRequest().path)
        assertEquals(listOf(home), state.path)
        assertEquals(listOf("Kids"), state.folders.map { it.name })
        assertEquals(listOf("beach.jpg", "clip.mp4", "notes.pdf"), state.media.map { it.name })
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test
    fun openAndUpWalkTheStackAndRefocusTheFolder() = runTest {
        server.enqueue(jsonResponse(listingJson(folders = listOf(folderJson(2, "Kids")))))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(21, "cake.jpg", folderId = 2)))))
        server.enqueue(jsonResponse(listingJson(folders = listOf(folderJson(2, "Kids")))))

        browser.reload()
        browser.open(FolderDto(id = 2, parentId = 1, name = "Kids"))
        val inKids = browser.state.value
        val wentUp = browser.up()
        val atRoot = browser.state.value
        val wentUpAgain = browser.up()

        assertEquals(listOf("Home", "Kids"), inKids.path.map { it.name })
        assertEquals(listOf("cake.jpg"), inKids.media.map { it.name })
        assertNull(inKids.focusKey)
        assertTrue(wentUp)
        assertEquals(listOf(home), atRoot.path)
        assertEquals("f2", atRoot.focusKey)
        assertEquals(0, atRoot.indexOfKey(atRoot.focusKey!!))
        assertFalse(wentUpAgain)
        listOf("/api/v1/folders/1/children", "/api/v1/folders/2/children", "/api/v1/folders/1/children")
            .forEach { assertEquals(it, server.takeRequest().path) }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun nextPageLoadsWhenFocusNearsTheEnd() = runTest {
        val firstPage = (1L..12L).map { fileJson(100 + it, "p$it.jpg") }
        server.enqueue(jsonResponse(listingJson(files = firstPage, nextCursor = "c2")))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(200, "last.jpg")))))

        browser.reload()
        browser.onTileFocused(1)
        val beforeThreshold = server.requestCount
        browser.onTileFocused(2)

        assertEquals(1, beforeThreshold)
        server.takeRequest()
        assertEquals("/api/v1/folders/1/children?cursor=c2", server.takeRequest().path)
        val state = browser.state.value
        assertEquals(13, state.media.size)
        assertEquals("last.jpg", state.media.last().name)
        assertNull(state.nextCursor)
        browser.onTileFocused(12)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun failureIsShownAndRetryClearsIt() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(11, "beach.jpg")))))

        browser.reload()
        val failed = browser.state.value
        browser.reload()

        assertEquals(RequestError.Server(500), failed.error)
        assertFalse(failed.loading)
        assertNull(browser.state.value.error)
        assertEquals(1, browser.state.value.media.size)
    }

    @Test
    fun startsAtTheResolvedRoot() = runTest {
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(11, "guest.jpg", folderId = 337)))))
        val guest = Browser(api()) { Crumb(337, "Guest") }

        guest.reload()

        assertEquals("/api/v1/folders/337/children", server.takeRequest().path)
        assertEquals(listOf(Crumb(337, "Guest")), guest.state.value.path)
        assertFalse(guest.up())
    }

    @Test
    fun unknownRootShowsTheErrorAndRetryResolvesItAgain() = runTest {
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(11, "beach.jpg")))))
        var attempts = 0
        val browser = Browser(api()) {
            if (++attempts == 1) throw java.io.IOException("offline")
            home
        }

        browser.reload()
        val failed = browser.state.value
        browser.reload()

        assertEquals(RequestError.Offline, failed.error)
        assertFalse(failed.loading)
        assertEquals(emptyList<Crumb>(), failed.path)
        assertEquals(listOf(home), browser.state.value.path)
        assertEquals(1, browser.state.value.media.size)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun forbiddenIsShownAsNotAllowed() = runTest {
        server.enqueue(jsonResponse("""{"detail":"Not allowed for guest devices"}""", 403))

        browser.reload()

        assertEquals(RequestError.Forbidden, browser.state.value.error)
    }

    @Test
    fun indexOfKeyCountsFoldersBeforeMedia() {
        val state = BrowserState(
            folders = listOf(FolderDto(id = 2, parentId = 1, name = "Kids")),
            media = listOf(file(11, "beach.jpg")),
        )

        assertEquals(0, state.indexOfKey(folderKey(2)))
        assertEquals(1, state.indexOfKey(mediaKey(11)))
        assertEquals(-1, state.indexOfKey(mediaKey(99)))
    }
}
