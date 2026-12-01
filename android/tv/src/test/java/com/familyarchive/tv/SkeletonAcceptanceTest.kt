package com.familyarchive.tv

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.browse.Browser
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import com.familyarchive.tv.pairing.PairingState
import com.familyarchive.tv.viewer.StreamUrls
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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
        val browser = Browser(session.api)
        browser.reload()
        val url = StreamUrls(session.api).forFile(browser.state.value.media.first().id)

        assertEquals("482913", (states[1] as PairingState.ShowCode).code)
        assertEquals(PairingState.Paired, states.last())
        assertEquals(server.url("/api/v1/").toString(), session.baseUrl)
        assertEquals(listOf("Kids"), browser.state.value.folders.map { it.name })
        assertEquals(listOf("beach.jpg"), browser.state.value.media.map { it.name })
        assertEquals("https://s3.example/b/k?sig=abc", url)

        val expected = listOf(
            "POST /api/v1/auth/pairings" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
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
    fun revokedTokenReturnsToPairing() = runTest {
        tokens.save(server.url("/api/v1/").toString(), "tv-token")
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        server.enqueue(jsonResponse("""{"detail":"Not authenticated"}""", 401))

        Browser(session.api).reload()

        assertTrue(sessions.state.value is AuthState.SignedOut)
        assertNull(tokens.token)
        assertNull(tokens.serverUrl)
    }
}
