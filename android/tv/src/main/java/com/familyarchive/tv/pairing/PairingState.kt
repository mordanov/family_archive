package com.familyarchive.tv.pairing

import com.familyarchive.tv.net.RequestError
import java.time.Instant

const val DEFAULT_SERVER_URL = "https://archive.miveralta.ru"

sealed interface PairingState {
    data class EnterServer(val serverUrl: String) : PairingState
    data object Requesting : PairingState

    /** [renewed] = the previous code expired and this one replaced it automatically. */
    data class ShowCode(val code: String, val expiresAt: Instant, val renewed: Boolean) : PairingState

    /** Automatic renewals are used up; a new code is requested only when the user asks. */
    data object CodeExpired : PairingState
    data class Failed(val error: RequestError) : PairingState
    data object Paired : PairingState
}
