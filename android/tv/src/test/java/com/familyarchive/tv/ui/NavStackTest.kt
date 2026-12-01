package com.familyarchive.tv.ui

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NavStackTest {
    private val items = listOf(file(1, "a.jpg"), file(2, "clip.mp4", "video/mp4"), file(3, "b.jpg"))

    @Test
    fun startsOnFoldersAndNeverPopsTheGrid() {
        val stack = NavStack()

        assertEquals(Screen.Grid(Section.Folders), stack.top)
        assertSame(stack, stack.close())
    }

    @Test
    fun openAndCloseWalkTheStack() {
        val viewer = Screen.Viewer(items, 0)
        val stack = NavStack().open(viewer).open(Screen.Player(items[1]))

        assertEquals(Screen.Player(items[1]), stack.top)
        assertEquals(viewer, stack.close().top)
        assertEquals(Screen.Grid(Section.Folders), stack.close().close().top)
    }

    @Test
    fun closingTheSlideshowMovesTheViewerToTheLastSlide() {
        val stack = NavStack().open(Screen.Viewer(items, 0)).open(Screen.Slideshow(items, 0))

        assertEquals(Screen.Viewer(items, 2), stack.close(last = items[2]).top)
        assertEquals(Screen.Viewer(items, 0), stack.close(last = file(99, "gone.jpg")).top)
    }

    @Test
    fun showStartsAFreshStackOnTheSection() {
        val stack = NavStack().open(Screen.Viewer(items, 1)).show(Section.Recent)

        assertEquals(listOf<Screen>(Screen.Grid(Section.Recent)), stack.screens)
        assertEquals(Section.Recent, stack.section)
        assertEquals(Section.Folders, NavStack().open(Screen.PhotoFrame).section)
    }
}
