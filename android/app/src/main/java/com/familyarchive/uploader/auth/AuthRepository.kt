package com.familyarchive.uploader.auth

import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.DeviceTokenCreateDto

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

fun normalizeServerUrl(input: String): String {
    val trimmed = input.trim().trimEnd('/')
    val withApi = if (trimmed.endsWith("/api/v1")) trimmed else "$trimmed/api/v1"
    return "$withApi/"
}
