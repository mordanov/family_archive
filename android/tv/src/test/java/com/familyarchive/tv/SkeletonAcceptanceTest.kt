package com.familyarchive.tv

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.DeviceProfile
import com.familyarchive.tv.auth.InMemoryProfileStore
import com.familyarchive.tv.auth.Role
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.browse.Browser
import com.familyarchive.tv.browse.Crumb
import com.familyarchive.tv.net.RequestError
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import com.familyarchive.tv.pairing.PairingState
import com.familyarchive.tv.viewer.StreamUrls
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SkeletonAcceptanceTest {
    private val server = MockWebServer()
    private val tokens = FakeTokenStore()
    private lateinit var sessions: SessionManager
    private lateinit var http: OkHttpClient

    @Before fun setUp() {
        server.start()
        http = tvHttpClient(tokens) { sessions.signOut() }
        sessions = SessionManager(tokens) { ApiFactory.create(it, http) }
    }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun pairedTvListsTheRootAndOpensAnImage() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(code = "482913"), 201))
        server.enqueue(jsonResponse("""{"status":"pending"}""", 202))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":7}"""))
        server.enqueue(jsonResponse(meJson()))
        server.enqueue(jsonResponse(listingJson(
            folders = listOf(folderJson(2, "Kids")),
            files = listOf(fileJson(11, "beach.jpg"), fileJson(13, "notes.pdf", "application/pdf")),
        )))
        server.enqueue(jsonResponse("""{"url":"https://s3.example/b/k?sig=abc","expires_at":"2026-12-01T16:00:00Z"}"""))
        assertTrue(sessions.state.value is AuthState.SignedOut)

        val states = mutableListOf<PairingState>()
        PairingFlow(tokens, { ApiFactory.create(it, http) }, "Mi TV").run(server.url("/").toString()) { states += it }
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        val browser = browserFor(session)
        browser.reload()
        val url = StreamUrls(session.api).forFile(browser.state.value.media.first().id)

        assertEquals("482913", (states[1] as PairingState.ShowCode).code)
        assertEquals(PairingState.Paired, states.last())
        assertEquals(server.url("/api/v1/").toString(), session.baseUrl)
        assertEquals(listOf(Crumb(1, "Home")), browser.state.value.path)
        assertEquals(listOf("Kids"), browser.state.value.folders.map { it.name })
        assertEquals(listOf("beach.jpg", "notes.pdf"), browser.state.value.media.map { it.name })
        assertEquals("https://s3.example/b/k?sig=abc", url)

        val expected = listOf(
            "POST /api/v1/auth/pairings" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
            "GET /api/v1/auth/me" to "Bearer tv-token",
            "GET /api/v1/folders/1/children" to "Bearer tv-token",
            "GET /api/v1/files/11/stream-url" to "Bearer tv-token",
        )
        val actual = List(expected.size) {
            val req = server.takeRequest()
            "${req.method} ${req.path}" to req.getHeader("Authorization")
        }
        assertEquals(expected, actual)
    }

    @Test
    fun tvPairedAsGuestBrowsesOnlyItsFolder() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(), 201))
        server.enqueue(jsonResponse("""{"token":"guest-token","device_token_id":8}"""))
        server.enqueue(jsonResponse(meJson("guest", 337)))
        server.enqueue(jsonResponse(folderDetailJson(337, "Guest")))
        server.enqueue(jsonResponse(listingJson(
            folders = listOf(folderJson(338, "Trip", parentId = 337)),
            files = listOf(fileJson(41, "lake.jpg", folderId = 337)),
        )))
        server.enqueue(jsonResponse("""{"detail":"Not allowed for guest devices"}""", 403))

        PairingFlow(tokens, { ApiFactory.create(it, http) }, "Mi TV").run(server.url("/").toString()) {}
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        val browser = browserFor(session)
        browser.reload()
        val atRoot = browser.state.value
        val wentUp = browser.up()
        browser.open(atRoot.folders.first())

        assertEquals(listOf(Crumb(337, "Guest")), atRoot.path)
        assertEquals(listOf("Trip"), atRoot.folders.map { it.name })
        assertEquals(listOf("lake.jpg"), atRoot.media.map { it.name })
        assertFalse(wentUp)
        assertTrue(session.profiles.current.value!!.isGuest)
        // A 403 is a refusal, not a revoked token: the TV stays paired.
        assertEquals(RequestError.Forbidden, browser.state.value.error)
        assertTrue(sessions.state.value is AuthState.SignedIn)
        assertEquals("guest-token", tokens.token)

        val expected = listOf(
            "POST /api/v1/auth/pairings",
            "POST /api/v1/auth/pairings/p1/poll",
            "GET /api/v1/auth/me",
            "GET /api/v1/folders/337",
            "GET /api/v1/folders/337/children",
            "GET /api/v1/folders/338/children",
        )
        assertEquals(expected, List(expected.size) { server.takeRequest().let { "${it.method} ${it.path}" } })
    }

    @Test
    fun restartedTvOfflineStartsAtTheCachedRoot() = runTest {
        val profiles = InMemoryProfileStore().apply { save(DeviceProfile(Role.Guest, 337, "Guest")) }
        tokens.save(server.url("/api/v1/").toString(), "guest-token")
        sessions = SessionManager(tokens, profiles) { ApiFactory.create(it, http) }
        val session = (sessions.state.value as AuthState.SignedIn).session
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(41, "lake.jpg", folderId = 337)))))

        val browser = browserFor(session)
        browser.reload()

        assertEquals(listOf(Crumb(337, "Guest")), browser.state.value.path)
        assertEquals(listOf("lake.jpg"), browser.state.value.media.map { it.name })
        server.takeRequest() // the /auth/me whose connection dropped
        assertEquals("/api/v1/folders/337/children", server.takeRequest().path)
    }

    /** As in the app: Browse starts at the root that `/auth/me` reports for the session's token. */
    private fun browserFor(session: Session) = Browser(session.api) { session.profiles.refresh().rootCrumb }

    @Test
    fun revokedTokenReturnsToPairing() = runTest {
        tokens.save(server.url("/api/v1/").toString(), "tv-token")
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        server.enqueue(jsonResponse("""{"detail":"Not authenticated"}""", 401))

        Browser(session.api) { Crumb(1, "Home") }.reload()

        assertTrue(sessions.state.value is AuthState.SignedOut)
        assertNull(tokens.token)
        assertNull(tokens.serverUrl)
    }
}
