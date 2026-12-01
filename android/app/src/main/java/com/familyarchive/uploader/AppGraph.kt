package com.familyarchive.uploader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room.Room
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.auth.AuthRepository
import com.familyarchive.uploader.auth.EncryptedTokenStore
import com.familyarchive.uploader.auth.TokenStore
import com.familyarchive.uploader.media.AutoScanner
import com.familyarchive.uploader.media.AutoUploadScheduler
import com.familyarchive.uploader.media.MediaQuery
import com.familyarchive.uploader.media.MediaStoreQuery
import com.familyarchive.uploader.media.hasFullMediaAccess
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.FolderRef
import com.familyarchive.uploader.settings.PrefsSettingsStore
import com.familyarchive.uploader.settings.SettingsStore
import com.familyarchive.uploader.ui.Notifications
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadEvents
import com.familyarchive.uploader.upload.UploadScheduler
import com.familyarchive.uploader.upload.Uploader
import java.io.FileNotFoundException

class AppGraph(private val context: Context) {
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "uploader.db").build()
    val queue: UploadQueue = db.uploadQueue()
    val tokenStore: TokenStore = EncryptedTokenStore(context)
    val auth = AuthRepository(tokenStore) { base -> ApiFactory.create(base) { null } }
    val settings: SettingsStore = PrefsSettingsStore(context.getSharedPreferences("settings", Context.MODE_PRIVATE))
    val media: MediaQuery = MediaStoreQuery(context.contentResolver) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    private val scanner = AutoScanner(settings, media, queue)

    /** API authenticated with the device token, or null when signed out. */
    fun api(): ArchiveApi? {
        val base = tokenStore.serverUrl ?: return null
        if (tokenStore.token == null) return null
        return ApiFactory.create(base) { tokenStore.token }
    }

    fun uploader(): Uploader? {
        val api = api() ?: return null
        return Uploader(api) { uri ->
            context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        }
    }

    private val events = object : UploadEvents {
        override fun onUnauthorized() {
            tokenStore.clear()
            Notifications.signInAgain(context)
        }

        override fun onFolderMissing(source: String) {
            // The home screen then shows "choose a folder"; auto-upload pauses until one is chosen.
            if (source == UploadSource.AUTO) settings.destinationFolder = null
        }
    }

    val workerFactory = AppWorkerFactory(
        UploadDeps(queue, ::uploader, events) { done, total -> Notifications.foregroundInfo(context, done, total) },
        ::scanAndUpload,
    )

    /** Run by MediaScanWorker. Returns false when auto-upload is off (stop watching MediaStore). */
    suspend fun scanAndUpload(): Boolean {
        if (!settings.autoUploadEnabled) return false
        // Access reduced to "Select photos" (or revoked): keep watching, the home screen asks for it again.
        if (!hasFullMediaAccess(context)) return true
        scanner.scan()
        if (queue.countRemaining(UploadSource.AUTO) > 0) kickAuto()
        return true
    }

    /**
     * Starts or stops background work to match the settings. Call after any settings change and on app start.
     * [restartUploads] re-applies the network constraint to a running AUTO upload (mobile data toggled).
     */
    fun applySettings(restartUploads: Boolean = false) {
        if (settings.autoUploadEnabled && settings.destinationFolder != null && auth.isLoggedIn) {
            AutoUploadScheduler.start(context)
            kickAuto(if (restartUploads) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE)
        } else {
            AutoUploadScheduler.stop(context)
            UploadScheduler.cancel(context, UploadSource.AUTO)
        }
    }

    /** New auto-upload destination: items still waiting (or failed, e.g. on a deleted folder) go there instead. */
    suspend fun chooseAutoFolder(folder: FolderRef) {
        settings.destinationFolder = folder
        queue.retargetAuto(folder.id)
        applySettings()
    }

    suspend fun retry(item: UploadItem) {
        queue.retry(item.id)
        if (item.source == UploadSource.AUTO) kickAuto()
        else UploadScheduler.kick(context, UploadSource.SHARE, NetworkType.CONNECTED)
    }

    private fun kickAuto(policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val network = if (settings.allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        UploadScheduler.kick(context, UploadSource.AUTO, network, policy)
    }

    companion object {
        const val ROOT_FOLDER_ID = 1L
    }
}
