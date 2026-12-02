package com.familyarchive.uploader.media

import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.SettingsStore

class AutoScanner(
    private val settings: SettingsStore,
    private val media: MediaQuery,
    private val queue: UploadQueue,
) {
    /** Enqueues new photos/videos from enabled albums; returns how many were added. */
    suspend fun scan(): Int {
        if (!settings.autoUploadEnabled) return 0
        val folder = settings.destinationFolder ?: return 0
        var added = 0
        for (album in settings.albums()) {
            val after = maxOf(album.enabledAtSec, album.scannedUpToSec - OVERLAP_SEC)
            val rows = media.addedAfter(album.name, after)
            for (row in rows) {
                val id = queue.enqueue(
                    UploadItem(
                        mediaId = row.id, uri = row.uri, name = row.name, size = row.size, mime = row.mime,
                        source = UploadSource.AUTO, folderId = folder.id, album = album.name,
                    ),
                )
                if (id != -1L) added++
            }
            rows.maxOfOrNull { it.dateAddedSec }?.let { settings.advanceScannedUpTo(album.name, it) }
        }
        return added
    }

    companion object {
        const val OVERLAP_SEC = 24 * 60 * 60L
    }
}
