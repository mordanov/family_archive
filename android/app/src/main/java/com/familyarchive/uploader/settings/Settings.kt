package com.familyarchive.uploader.settings

import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Archive folder chosen in settings; [label] is a human-readable path like `Photos/Phone`. */
@Serializable
data class FolderRef(val id: Long, val label: String)

/**
 * An album enabled for auto-upload. [enabledAtSec] is the watermark (MediaStore DATE_ADDED seconds):
 * only media added after it is uploaded. [scannedUpToSec] is the newest DATE_ADDED seen by a scan.
 */
@Serializable
data class AlbumWatermark(val name: String, val enabledAtSec: Long, val scannedUpToSec: Long)

interface SettingsStore {
    var autoUploadEnabled: Boolean
    var allowMobileData: Boolean
    var destinationFolder: FolderRef?

    /** Auto-upload puts each album's files into a subfolder named after it (`Backups/Screenshots`). */
    var keepAlbumFolders: Boolean

    /** Where files sent via Android "Share" go; null until chosen. */
    var shareFolder: FolderRef?

    fun albums(): List<AlbumWatermark>

    /** Sets the watermark to now. No-op if the album is already enabled. */
    fun enableAlbum(name: String)

    fun disableAlbum(name: String)

    /** Moves [AlbumWatermark.scannedUpToSec] forward; never backwards. */
    fun advanceScannedUpTo(name: String, sec: Long)
}

class PrefsSettingsStore(
    private val prefs: SharedPreferences,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) : SettingsStore {
    private val json = Json { ignoreUnknownKeys = true }

    override var autoUploadEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO, value).apply()

    override var allowMobileData: Boolean
        get() = prefs.getBoolean(KEY_MOBILE, false)
        set(value) = prefs.edit().putBoolean(KEY_MOBILE, value).apply()

    override var keepAlbumFolders: Boolean
        get() = prefs.getBoolean(KEY_ALBUM_FOLDERS, false)
        set(value) = prefs.edit().putBoolean(KEY_ALBUM_FOLDERS, value).apply()

    override var destinationFolder: FolderRef?
        get() = folder(KEY_FOLDER)
        set(value) = setFolder(KEY_FOLDER, value)

    override var shareFolder: FolderRef?
        get() = folder(KEY_SHARE_FOLDER)
        set(value) = setFolder(KEY_SHARE_FOLDER, value)

    private fun folder(key: String): FolderRef? =
        prefs.getString(key, null)?.let { json.decodeFromString<FolderRef>(it) }

    private fun setFolder(key: String, value: FolderRef?) {
        val edit = prefs.edit()
        if (value == null) edit.remove(key) else edit.putString(key, json.encodeToString(value))
        edit.apply()
    }

    override fun albums(): List<AlbumWatermark> =
        prefs.getString(KEY_ALBUMS, null)?.let { json.decodeFromString<List<AlbumWatermark>>(it) } ?: emptyList()

    override fun enableAlbum(name: String) {
        val current = albums()
        if (current.any { it.name == name }) return
        val now = nowSec()
        saveAlbums(current + AlbumWatermark(name, now, now))
    }

    override fun disableAlbum(name: String) = saveAlbums(albums().filterNot { it.name == name })

    override fun advanceScannedUpTo(name: String, sec: Long) = saveAlbums(
        albums().map { if (it.name == name && sec > it.scannedUpToSec) it.copy(scannedUpToSec = sec) else it },
    )

    private fun saveAlbums(list: List<AlbumWatermark>) =
        prefs.edit().putString(KEY_ALBUMS, json.encodeToString(list)).apply()

    private companion object {
        const val KEY_AUTO = "auto_upload_enabled"
        const val KEY_MOBILE = "allow_mobile_data"
        const val KEY_FOLDER = "destination_folder"
        const val KEY_ALBUM_FOLDERS = "keep_album_folders"
        const val KEY_SHARE_FOLDER = "share_folder"
        const val KEY_ALBUMS = "albums"
    }
}
