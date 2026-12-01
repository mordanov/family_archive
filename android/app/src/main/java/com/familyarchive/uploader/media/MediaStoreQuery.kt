package com.familyarchive.uploader.media

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns

class MediaStoreQuery(
    private val resolver: ContentResolver,
    /** True when ACCESS_MEDIA_LOCATION is granted: request originals so GPS EXIF is not redacted. */
    private val canReadLocation: () -> Boolean,
) : MediaQuery {
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val photosAndVideos =
        "${FileColumns.MEDIA_TYPE} IN (${FileColumns.MEDIA_TYPE_IMAGE}, ${FileColumns.MEDIA_TYPE_VIDEO})"

    override fun albumNames(): List<String> {
        val names = sortedSetOf<String>()
        resolver.query(files, arrayOf(FileColumns.BUCKET_DISPLAY_NAME), photosAndVideos, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let(names::add)
        }
        return names.toList()
    }

    override fun addedAfter(album: String, afterSec: Long): List<MediaRow> {
        val projection = arrayOf(
            FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.SIZE, FileColumns.MIME_TYPE,
            FileColumns.DATE_ADDED, FileColumns.MEDIA_TYPE,
        )
        val selection = "$photosAndVideos AND ${FileColumns.BUCKET_DISPLAY_NAME} = ? AND " +
            "${FileColumns.DATE_ADDED} > ? AND ${FileColumns.IS_PENDING} = 0"
        val rows = mutableListOf<MediaRow>()
        resolver.query(files, projection, selection, arrayOf(album, afterSec.toString()), "${FileColumns.DATE_ADDED} ASC")
            ?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val size = c.getLong(2)
                    if (size <= 0) continue
                    val isImage = c.getInt(5) == FileColumns.MEDIA_TYPE_IMAGE
                    val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    var uri = ContentUris.withAppendedId(collection, id)
                    if (canReadLocation()) uri = MediaStore.setRequireOriginal(uri)
                    rows += MediaRow(
                        id = id,
                        uri = uri.toString(),
                        name = c.getString(1) ?: "media_$id",
                        size = size,
                        mime = c.getString(3) ?: if (isImage) "image/jpeg" else "video/mp4",
                        dateAddedSec = c.getLong(4),
                    )
                }
            }
        return rows
    }
}
