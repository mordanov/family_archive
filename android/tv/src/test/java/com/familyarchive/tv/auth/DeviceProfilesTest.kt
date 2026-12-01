package com.familyarchive.tv.auth

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.folderDetailJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.meJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

class DeviceProfilesTest {
    private val server = MockWebServer()
    private val store = InMemoryProfileStore()
    private lateinit var profiles: DeviceProfiles

    @Before fun setUp() {
        server.start()
        profiles = DeviceProfiles(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()), store)
    }

    @After fun tearDown() { server.shutdown() }

    private fun goOffline() = server.shutdown()

    @Test
    fun familyRootIsHomeWithoutAskingForTheFolder() = runTest {
        server.enqueue(jsonResponse(meJson()))

        val profile = profiles.refresh()

        assertEquals(DeviceProfile(Role.Family, 1, "Home"), profile)
        assertEquals("/api/v1/auth/me", server.takeRequest().path)
        assertEquals(1, server.requestCount)
        assertEquals(profile, store.profile)
        assertEquals(profile, profiles.current.value)
    }

    @Test
    fun guestRootIsLabelledWithTheFolderName() = runTest {
        server.enqueue(jsonResponse(meJson("guest", 337)))
        server.enqueue(jsonResponse(folderDetailJson(337, "Guest")))

        val profile = profiles.refresh()

        assertEquals(DeviceProfile(Role.Guest, 337, "Guest"), profile)
        assertTrue(profile.isGuest)
        server.takeRequest()
        assertEquals("/api/v1/folders/337", server.takeRequest().path)
        assertEquals(profile, store.profile)
    }

    @Test
    fun offlineUsesTheCachedProfile() = runTest {
        val cached = DeviceProfile(Role.Guest, 337, "Guest")
        store.save(cached)
        profiles = DeviceProfiles(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()), store)
        assertEquals(cached, profiles.current.value)
        goOffline()

        assertEquals(cached, profiles.refresh())
        assertEquals(cached, profiles.current.value)
    }

    @Test
    fun offlineWithoutACacheFails() = runTest {
        goOffline()

        try {
            profiles.refresh()
            fail("expected IOException")
        } catch (e: IOException) {
            assertNull(store.profile)
            assertNull(profiles.current.value)
        }
    }
}
