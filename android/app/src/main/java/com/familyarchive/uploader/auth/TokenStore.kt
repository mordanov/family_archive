package com.familyarchive.uploader.auth

/** Persists the server base URL (`.../api/v1/`) and the device token. */
interface TokenStore {
    val serverUrl: String?
    val token: String?
    fun save(serverUrl: String, token: String)
    fun clear()
}
