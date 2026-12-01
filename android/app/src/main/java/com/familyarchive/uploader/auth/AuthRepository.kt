package com.familyarchive.uploader.auth

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.DeviceTokenCreateDto
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.core.auth.normalizeServerUrl

class AuthRepository(
    private val tokens: TokenStore,
    private val apiFor: (baseUrl: String) -> ArchiveApi,
) {
    val isLoggedIn: Boolean get() = tokens.token != null

    suspend fun login(serverUrl: String, username: String, password: String, deviceName: String) {
        val base = normalizeServerUrl(serverUrl)
        val created = apiFor(base).createDeviceToken(DeviceTokenCreateDto(username, password, deviceName))
        tokens.save(base, created.token)
    }
}
