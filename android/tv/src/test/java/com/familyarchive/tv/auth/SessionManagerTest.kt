package com.familyarchive.tv.auth

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.FakeTokenStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest {
    private val base = "https://archive.example/api/v1/"
    private val apiFor = { url: String -> ApiFactory.create(url, OkHttpClient()) }

    @Test
    fun startsSignedOutWithoutAToken() {
        val sessions = SessionManager(FakeTokenStore(), apiFor = apiFor)

        assertTrue(sessions.state.value is AuthState.SignedOut)
    }

    @Test
    fun startsSignedInWithAStoredToken() {
        val sessions = SessionManager(FakeTokenStore(base, "tv-token"), apiFor = apiFor)

        val state = sessions.state.value as AuthState.SignedIn
        assertEquals(base, state.session.baseUrl)
    }

    @Test
    fun pairingThenSignOutChangesStateAndClearsTheToken() {
        val tokens = FakeTokenStore()
        val sessions = SessionManager(tokens, apiFor = apiFor)
        val signedOut = sessions.state.value

        tokens.save(base, "tv-token")
        sessions.onPaired()
        val signedIn = sessions.state.value
        sessions.signOut()
        val afterSignOut = sessions.state.value
        sessions.signOut()

        assertTrue(signedIn is AuthState.SignedIn)
        assertNotEquals(signedOut.id, signedIn.id)
        assertTrue(afterSignOut is AuthState.SignedOut)
        assertNotEquals(signedIn.id, afterSignOut.id)
        assertNull(tokens.token)
        assertNull(tokens.serverUrl)
        // A burst of 401s (many thumbnails) must not restart the pairing screen again and again.
        assertSame(afterSignOut, sessions.state.value)
    }

    @Test
    fun theCachedProfileGoesWithTheToken() {
        val tokens = FakeTokenStore(base, "tv-token")
        val profiles = InMemoryProfileStore()
        val guest = DeviceProfile(Role.Guest, 337, "Guest")
        profiles.save(guest)
        val sessions = SessionManager(tokens, profiles, apiFor)
        val cachedAtStart = (sessions.state.value as AuthState.SignedIn).session.profiles.current.value

        sessions.signOut()
        val afterSignOut = profiles.profile
        profiles.save(guest)
        tokens.save(base, "new-token")
        sessions.onPaired()

        assertEquals(guest, cachedAtStart)
        assertNull(afterSignOut)
        // A new pairing may have another role: its profile must come from the server, not the old cache.
        assertNull(profiles.profile)
        assertNull((sessions.state.value as AuthState.SignedIn).session.profiles.current.value)
    }
}
