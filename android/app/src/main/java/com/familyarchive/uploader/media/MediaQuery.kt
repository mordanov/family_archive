package com.familyarchive.uploader.media

/** One photo/video row from MediaStore. [id] is the MediaStore `_ID` (unique across images and videos). */
data class MediaRow(
    val id: Long,
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val dateAddedSec: Long,
)

interface MediaQuery {
    /** Distinct album (bucket) names that contain photos or videos, sorted. */
    fun albumNames(): List<String>

    /** Non-pending photos/videos in [album] with DATE_ADDED > [afterSec], oldest first. */
    fun addedAfter(album: String, afterSec: Long): List<MediaRow>
}
