package com.familyarchive.tv.pairing

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.FakeTokenStore
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.pairingCreatedJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import java.time.Instant

class PairingFlowTest {
    private val server = MockWebServer()
    private val tokens = FakeTokenStore()
    private lateinit var flow: PairingFlow

    @Before fun setUp() {
        server.start()
        flow = PairingFlow(tokens, { ApiFactory.create(it, OkHttpClient()) }, deviceName = "Test TV")
    }

    @After fun tearDown() { server.shutdown() }

    private val serverInput get() = server.url("/").toString()

    @Test
    fun pendingThenConfirmedStoresTheToken() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(code = "482913", expiresAt = "2026-12-01T10:10:00.5+00:00"), 201))
        server.enqueue(jsonResponse("""{"status":"pending"}""", 202))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":7}"""))
        val states = mutableListOf<PairingState>()

        assertTrue(flow.run(serverInput) { states += it })

        assertEquals(
            listOf(
                PairingState.Requesting,
                PairingState.ShowCode("482913", Instant.parse("2026-12-01T10:10:00.500Z"), renewed = false),
                PairingState.Paired,
            ),
            states,
        )
        assertEquals(server.url("/api/v1/").toString(), tokens.serverUrl)
        assertEquals("tv-token", tokens.token)
        val create = server.takeRequest()
        assertEquals("/api/v1/auth/pairings", create.path)
        assertEquals("""{"device_name":"Test TV","device_kind":"tv"}""", create.body.readUtf8())
        val poll = server.takeRequest()
        assertEquals("/api/v1/auth/pairings/p1/poll", poll.path)
        assertEquals("""{"poll_secret":"secret-p1"}""", poll.body.readUtf8())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun expiredCodeIsReplacedAutomatically() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p1", code = "111111"), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing expired or already used"}""", 410))
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p2", code = "222222"), 201))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":8}"""))
        val states = mutableListOf<PairingState>()

        flow.run(serverInput) { states += it }

        val codes = states.filterIsInstance<PairingState.ShowCode>()
        assertEquals(listOf("111111" to false, "222222" to true), codes.map { it.code to it.renewed })
        assertEquals(PairingState.Paired, states.last())
        listOf("/api/v1/auth/pairings", "/api/v1/auth/pairings/p1/poll", "/api/v1/auth/pairings", "/api/v1/auth/pairings/p2/poll")
            .forEach { assertEquals(it, server.takeRequest().path) }
    }

    @Test
    fun stopsRenewingAfterMaxCodesAndReportsExpiry() = runTest {
        flow = PairingFlow(tokens, { ApiFactory.create(it, OkHttpClient()) }, deviceName = "Test TV", maxCodes = 2)
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p1", code = "111111"), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing expired or already used"}""", 410))
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p2", code = "222222"), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing expired or already used"}""", 410))
        val states = mutableListOf<PairingState>()

        val paired = flow.run(serverInput) { states += it }

        assertFalse(paired)
        assertEquals(listOf("111111", "222222"), states.filterIsInstance<PairingState.ShowCode>().map { it.code })
        assertEquals(PairingState.CodeExpired, states.last())
        assertEquals(4, server.requestCount)
        assertNull(tokens.token)
    }

    @Test
    fun unexpectedPollStatusIsAnError() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing not found"}""", 404))

        try {
            flow.run(serverInput) {}
            fail("expected HttpException")
        } catch (e: HttpException) {
            assertEquals(404, e.code())
        }
        assertNull(tokens.token)
    }
}
