package com.familyarchive.uploader

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.work.NetworkType
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.auth.AuthRepository
import com.familyarchive.uploader.auth.EncryptedTokenStore
import com.familyarchive.uploader.auth.TokenStore
import com.familyarchive.uploader.media.MediaSource
import com.familyarchive.uploader.media.SkeletonMediaSource
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadScheduler
import com.familyarchive.uploader.upload.Uploader
import java.io.FileNotFoundException

class AppGraph(private val context: Context) {
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "uploader.db").build()
    val queue: UploadQueue = db.uploadQueue()
    val tokenStore: TokenStore = EncryptedTokenStore(context)
    val auth = AuthRepository(tokenStore) { base -> ApiFactory.create(base) { null } }
    private val mediaSource: MediaSource = SkeletonMediaSource(context)

    fun uploader(): Uploader? {
        val base = tokenStore.serverUrl ?: return null
        val api = ApiFactory.create(base) { tokenStore.token }
        return Uploader(api) { uri ->
            context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        }
    }

    val workerFactory = AppWorkerFactory(UploadDeps(queue, ::uploader)) { false }

    suspend fun enqueueSkeletonTest() {
        mediaSource.newMedia().forEach {
            queue.enqueue(
                UploadItem(mediaId = it.mediaId, uri = it.uri, name = it.name, size = it.size, mime = it.mime,
                    source = UploadSource.SHARE, folderId = ROOT_FOLDER_ID),
            )
        }
        UploadScheduler.kick(context, UploadSource.SHARE, NetworkType.CONNECTED)
    }

    companion object {
        const val ROOT_FOLDER_ID = 1L
    }
}
