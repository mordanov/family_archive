package com.familyarchive.tv.auth

import com.familyarchive.core.api.ArchiveApi

/**
 * A signed-in archive connection. [id] changes on every sign-in, so screens keyed by it start fresh.
 * [profiles] knows the token's role and root folder.
 */
data class Session(val id: Long, val baseUrl: String, val api: ArchiveApi, val profiles: DeviceProfiles)

sealed interface AuthState {
    /** Changes on every transition; used as the key of screen-scoped ViewModels. */
    val id: Long

    data class SignedOut(override val id: Long) : AuthState

    data class SignedIn(val session: Session) : AuthState {
        override val id: Long get() = session.id
    }
}
