package com.familyarchive.tv.ui

import com.familyarchive.core.api.FileDto

/** The signed-in back stack; the bottom entry is always a [Screen.Grid]. Immutable: each move returns a new stack. */
data class NavStack(val screens: List<Screen> = listOf(Screen.Grid(Section.Folders))) {
    val top: Screen get() = screens.last()

    /** The grid at the bottom of the stack (what the top navigation highlights). */
    val section: Section get() = (screens.first() as Screen.Grid).section

    fun open(screen: Screen): NavStack = NavStack(screens + screen)

    /** Top navigation: starts a fresh stack on [section]'s grid. */
    fun show(section: Section): NavStack = NavStack(listOf(Screen.Grid(section)))

    /**
     * Back: drops the top screen. [last] = the file it ended on (viewer, slideshow); a viewer underneath
     * moves to it, so Back returns to the photo the user last saw. Never pops the grid.
     */
    fun close(last: FileDto? = null): NavStack {
        if (screens.size <= 1) return this
        val rest = screens.dropLast(1)
        val below = rest.last()
        if (last == null || below !is Screen.Viewer) return NavStack(rest)
        val index = below.items.indexOfFirst { it.id == last.id }
        return if (index < 0) NavStack(rest) else NavStack(rest.dropLast(1) + below.copy(index = index))
    }
}
