package com.familyarchive.tv.viewer

import com.familyarchive.core.api.FileDto

/** Position in the folder's images/videos; ◀ ▶ do not wrap around. */
data class ViewerState(val items: List<FileDto>, val index: Int, val showInfo: Boolean = false) {
    val current: FileDto get() = items[index]
    val positionLabel: String get() = "${index + 1} / ${items.size}"

    fun next() = if (index < items.lastIndex) copy(index = index + 1) else this
    fun previous() = if (index > 0) copy(index = index - 1) else this
    fun toggleInfo() = copy(showInfo = !showInfo)
}
