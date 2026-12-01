package com.familyarchive.tv.slideshow

import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.isImage

/** Each slide stays this long. */
const val SLIDE_MS = 5_000L

/** Images only (videos are skipped); wraps around at both ends. */
data class SlideshowState(val images: List<FileDto>, val index: Int, val paused: Boolean = false) {
    val current: FileDto get() = images[index]

    fun next(): SlideshowState = copy(index = (index + 1) % images.size)

    fun previous(): SlideshowState = copy(index = (index - 1 + images.size) % images.size)

    fun pause(): SlideshowState = copy(paused = true)

    fun resume(): SlideshowState = copy(paused = false)

    companion object {
        /** Starts at items[start] if it is an image, else at the next image after it (wrapping); null without images. */
        fun from(items: List<FileDto>, start: Int): SlideshowState? {
            if (items.none { it.isImage() }) return null
            val first = items.indices
                .map { (start.coerceIn(0, items.lastIndex) + it) % items.size }
                .first { items[it].isImage() }
            val images = items.filter { it.isImage() }
            return SlideshowState(images, images.indexOf(items[first]))
        }
    }
}
