package com.familyarchive.tv.ui

import com.familyarchive.core.api.FileDto

/** The grids reachable from the top navigation. */
enum class Section { Folders, Recent }

/** One entry of the signed-in back stack ([NavStack]); only the top one is on screen. */
sealed interface Screen {
    data class Grid(val section: Section) : Screen

    /** Photo viewer over a grid's loaded images and videos, opened at [index]. */
    data class Viewer(val items: List<FileDto>, val index: Int) : Screen

    /** A PDF read page by page. */
    data class Pdf(val file: FileDto) : Screen

    data class Player(val file: FileDto) : Screen

    /** Slideshow over the images of [items], starting at [start] (or the first image after it). */
    data class Slideshow(val items: List<FileDto>, val start: Int) : Screen

    data object PhotoFrame : Screen
}
