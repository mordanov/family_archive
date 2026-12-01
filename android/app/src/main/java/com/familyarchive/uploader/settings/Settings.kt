package com.familyarchive.uploader.settings

import kotlinx.serialization.Serializable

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

    fun albums(): List<AlbumWatermark>

    /** Sets the watermark to now. No-op if the album is already enabled. */
    fun enableAlbum(name: String)

    fun disableAlbum(name: String)

    /** Moves [AlbumWatermark.scannedUpToSec] forward; never backwards. */
    fun advanceScannedUpTo(name: String, sec: Long)
}
