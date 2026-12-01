package com.familyarchive.tv

import android.content.Context
import android.os.Build
import coil.ImageLoader
import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.auth.EncryptedTokenStore
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import okhttp3.OkHttpClient

/** App-wide singletons (manual DI, like the phone's AppGraph). */
class TvGraph(context: Context) {
    val tokens: TokenStore = EncryptedTokenStore(context)

    // `sessions` is lazy because the client's 401 callback and the session's API factory refer to each other.
    val http: OkHttpClient = tvHttpClient(tokens) { sessions.signOut() }
    val sessions: SessionManager by lazy { SessionManager(tokens) { ApiFactory.create(it, http) } }

    /** Thumbnails and photos share [http], so they carry the token (archive only) and notice revocation. */
    val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .okHttpClient(http)
        .crossfade(true)
        .build()

    fun pairingFlow() = PairingFlow(tokens, { ApiFactory.create(it, http) }, deviceName())

    private fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
}
