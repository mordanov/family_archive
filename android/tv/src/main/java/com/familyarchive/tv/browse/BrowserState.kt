package com.familyarchive.tv.browse

import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.net.RequestError

/** One breadcrumb = one level of the navigation stack. */
data class Crumb(val id: Long, val name: String)

/**
 * The open folder: sub-folders first, then its images/videos/PDFs (other files are hidden on the TV).
 * [focusKey] names the tile to focus once the listing is shown ([folderKey]/[mediaKey]); null = first tile.
 * [path] is empty until the root folder is known.
 */
data class BrowserState(
    val path: List<Crumb> = emptyList(),
    val folders: List<FolderDto> = emptyList(),
    val media: List<FileDto> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val error: RequestError? = null,
    val focusKey: String? = null,
) {
    val current: Crumb get() = path.last()
    val tileCount: Int get() = folders.size + media.size

    /** Grid index of the tile with [key], or -1. */
    fun indexOfKey(key: String): Int {
        val folderIndex = folders.indexOfFirst { folderKey(it.id) == key }
        if (folderIndex >= 0) return folderIndex
        val mediaIndex = media.indexOfFirst { mediaKey(it.id) == key }
        return if (mediaIndex >= 0) folders.size + mediaIndex else -1
    }
}

fun folderKey(id: Long) = "f$id"
fun mediaKey(id: Long) = "m$id"

fun FileDto.isImage() = contentType.startsWith("image/")
fun FileDto.isVideo() = contentType.startsWith("video/")
fun FileDto.isPdf() = contentType.equals("application/pdf", ignoreCase = true)
fun FileDto.isMedia() = isImage() || isVideo()
