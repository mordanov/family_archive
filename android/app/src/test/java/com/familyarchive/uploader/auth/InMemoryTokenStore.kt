package com.familyarchive.uploader.auth

import com.familyarchive.core.auth.TokenStore

class InMemoryTokenStore : TokenStore {
    override var serverUrl: String? = null
        private set
    override var token: String? = null
        private set

    override fun save(serverUrl: String, token: String) {
        this.serverUrl = serverUrl
        this.token = token
    }

    override fun clear() {
        serverUrl = null
        token = null
    }
}
