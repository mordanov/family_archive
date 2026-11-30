package com.familyarchive.uploader.auth

import com.familyarchive.uploader.api.ApiFactory
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

class AuthRepositoryTest {
    private lateinit var server: MockWebServer
    private val store = InMemoryTokenStore()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun repo() = AuthRepository(store) { base -> ApiFactory.create(base) { null } }

    @Test
    fun loginStoresTokenAndNormalizedServerUrl() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json")
            .setBody("""{"id":1,"name":"Pixel","token":"secret-token"}"""))
        val serverRoot = server.url("/").toString().trimEnd('/')

        repo().login(serverRoot, "tester", "testpass", "Pixel")

        val req = server.takeRequest()
        assertEquals("/api/v1/auth/device-tokens", req.path)
        assertTrue(req.body.readUtf8().contains("\"device_name\":\"Pixel\""))
        assertEquals("secret-token", store.token)
        assertEquals("$serverRoot/api/v1/", store.serverUrl)
    }

    @Test
    fun badCredentialsStoreNothing() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"Invalid credentials"}"""))
        val result = runCatching { repo().login(server.url("/").toString(), "tester", "wrong", "Pixel") }
        assertTrue(result.exceptionOrNull() is HttpException)
        assertNull(store.token)
    }

    @Test
    fun normalizeServerUrlVariants() {
        assertEquals("https://a.example/api/v1/", normalizeServerUrl(" https://a.example "))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1/"))
    }
}
