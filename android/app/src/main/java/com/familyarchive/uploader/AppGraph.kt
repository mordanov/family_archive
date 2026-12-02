package com.familyarchive.uploader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room.Room
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.uploader.auth.AuthRepository
import com.familyarchive.core.auth.EncryptedTokenStore
import com.familyarchive.core.auth.TokenStore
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
import com.familyarchive.uploader.share.ShareImporter
import com.familyarchive.uploader.ui.Notifications
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadEvents
import com.familyarchive.uploader.upload.UploadScheduler
import com.familyarchive.uploader.upload.Uploader
import com.familyarchive.core.update.AppKind
import com.familyarchive.core.update.updateController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.io.FileNotFoundException

class AppGraph(private val context: Context) {
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "uploader.db")
        .addMigrations(AppDatabase.MIGRATION_1_2)
        .build()
    val queue: UploadQueue = db.uploadQueue()
    val tokenStore: TokenStore = EncryptedTokenStore(context)
    val auth = AuthRepository(tokenStore) { base -> ApiFactory.create(base) { null } }
    val settings: SettingsStore = PrefsSettingsStore(context.getSharedPreferences("settings", Context.MODE_PRIVATE))
    val media: MediaQuery = MediaStoreQuery(context.contentResolver) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    /** Newer app releases published next to the archive (checked while signed in). */
    val updates = updateController(context, AppKind.PHONE, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    private val scanner = AutoScanner(settings, media, queue)
    val shareImporter = ShareImporter(context.contentResolver, File(context.filesDir, "shared"), queue)

    /** Sharing uploads straight away only when signed in with a share folder; otherwise the app opens. */
    val shareFolderIfReady: FolderRef?
        get() = settings.shareFolder?.takeIf { auth.isLoggedIn }

    /** API authenticated with the device token, or null when signed out. */
    fun api(): ArchiveApi? {
        val base = tokenStore.serverUrl ?: return null
        if (tokenStore.token == null) return null
        return ApiFactory.create(base) { tokenStore.token }
    }

    fun uploader(): Uploader? {
        val api = api() ?: return null
        return Uploader(api, { settings.keepAlbumFolders }) { uri ->
            context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        }
    }

    private val events = object : UploadEvents {
        override fun onUnauthorized() {
            tokenStore.clear()
            Notifications.signInAgain(context)
        }

        override fun onFolderMissing(source: String) {
            // The home screen then shows "choose a folder"; uploads of that source wait until one is chosen.
            when (source) {
                UploadSource.AUTO -> settings.destinationFolder = null
                UploadSource.SHARE -> settings.shareFolder = null
            }
        }

        override fun onFinished(item: UploadItem) {
            if (item.source == UploadSource.SHARE) shareImporter.delete(item)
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
        // Shared files left waiting by a sign-out continue after signing in again (no-op when none).
        if (auth.isLoggedIn) kickShare()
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
        queue.retarget(UploadSource.AUTO, folder.id)
        applySettings()
    }

    /** New share folder: shared files still waiting (or failed, e.g. on a deleted folder) go there instead. */
    suspend fun chooseShareFolder(folder: FolderRef) {
        settings.shareFolder = folder
        queue.retarget(UploadSource.SHARE, folder.id)
        if (auth.isLoggedIn) kickShare()
    }

    suspend fun retry(item: UploadItem) {
        queue.retry(item.id)
        if (item.source == UploadSource.AUTO) kickAuto()
        else kickShare()
    }

    /** Share uploads ignore the Wi-Fi-only setting: the user asked for them explicitly. */
    fun kickShare() = UploadScheduler.kick(context, UploadSource.SHARE, NetworkType.CONNECTED)

    private fun kickAuto(policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val network = if (settings.allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        UploadScheduler.kick(context, UploadSource.AUTO, network, policy)
    }

    companion object {
        const val ROOT_FOLDER_ID = 1L
    }
}
