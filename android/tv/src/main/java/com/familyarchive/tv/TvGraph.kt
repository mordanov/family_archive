package com.familyarchive.tv

import android.content.Context
import android.os.Build
import androidx.room.Room
import coil.ImageLoader
import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.auth.EncryptedTokenStore
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.core.update.AppKind
import com.familyarchive.core.update.updateController
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.auth.SharedPrefsProfileStore
import com.familyarchive.tv.data.TvDatabase
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import com.familyarchive.tv.player.PlaybackPositions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** App-wide singletons (manual DI, like the phone's AppGraph). */
class TvGraph(context: Context) {
    val tokens: TokenStore = EncryptedTokenStore(context)

    // `sessions` is lazy because the client's 401 callback and the session's API factory refer to each other.
    val http: OkHttpClient = tvHttpClient(tokens) { sessions.signOut() }
    val sessions: SessionManager by lazy { SessionManager(tokens, SharedPrefsProfileStore(context)) { ApiFactory.create(it, http) } }

    /** Thumbnails and photos share [http], so they carry the token (archive only) and notice revocation. */
    val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .okHttpClient(http)
        .crossfade(true)
        .build()

    /** Work that must finish even when its screen is gone (saving a resume position on Back). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Newer app releases published next to the archive. */
    val updates = updateController(context, AppKind.TV, appScope)

    private val db = Room.databaseBuilder(context.applicationContext, TvDatabase::class.java, "tv.db").build()
    val positions = PlaybackPositions(db.playbackPositions())

    init {
        appScope.launch { positions.prune() }
    }

    fun pairingFlow() = PairingFlow(tokens, { ApiFactory.create(it, http) }, deviceName())

    private fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
}
