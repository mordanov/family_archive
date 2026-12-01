package com.familyarchive.tv.auth

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.auth.TokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Signed-in/out state derived from [TokenStore]; [apiFor] builds the client for a stored base URL.
 * The token's cached [DeviceProfile] lives in [profiles] and is dropped whenever the token changes.
 */
class SessionManager(
    private val tokens: TokenStore,
    private val profiles: ProfileStore = InMemoryProfileStore(),
    private val apiFor: (String) -> ArchiveApi,
) {
    private val generation = AtomicLong()
    private val _state = MutableStateFlow(readState())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    /** Call after the pairing flow stored a token. */
    @Synchronized
    fun onPaired() {
        profiles.clear()
        _state.value = readState()
    }

    /** Called from OkHttp threads on a 401; idempotent so parallel failures switch the UI once. */
    @Synchronized
    fun signOut() {
        tokens.clear()
        profiles.clear()
        if (_state.value is AuthState.SignedIn) _state.value = readState()
    }

    private fun readState(): AuthState {
        val id = generation.incrementAndGet()
        val url = tokens.serverUrl
        val token = tokens.token
        if (url == null || token == null) return AuthState.SignedOut(id)
        val api = apiFor(url)
        return AuthState.SignedIn(Session(id, url, api, DeviceProfiles(api, profiles)))
    }
}
