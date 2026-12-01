package com.familyarchive.tv.viewer

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerStateTest {
    private val items = listOf(file(1, "a.jpg"), file(2, "b.mp4", "video/mp4"), file(3, "c.jpg"))

    @Test
    fun nextAndPreviousStopAtTheEnds() {
        val start = ViewerState(items, index = 0)

        assertEquals(0, start.previous().index)
        assertEquals(2, start.next().next().next().index)
        assertEquals("c.jpg", start.next().next().current.name)
    }

    @Test
    fun infoToggleSurvivesNavigationAndLabelCountsFromOne() {
        val state = ViewerState(items, index = 1).toggleInfo().next()

        assertTrue(state.showInfo)
        assertEquals("3 / 3", state.positionLabel)
        assertFalse(state.toggleInfo().showInfo)
    }
}
