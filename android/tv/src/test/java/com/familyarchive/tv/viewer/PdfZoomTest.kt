package com.familyarchive.tv.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfZoomTest {
    @Test
    fun zoomInAndOutStopAtTheEnds() {
        assertEquals(1f, PdfZoom().scale, 0f)
        assertEquals(PdfZoom().zoomOut(), PdfZoom())

        var z = PdfZoom()
        repeat(10) { z = z.zoomIn() }
        assertEquals(PdfZoom.LEVELS.last(), z.scale, 0f)
        repeat(10) { z = z.zoomOut() }
        assertEquals(PdfZoom(), z)
    }

    @Test
    fun panIsIgnoredWhenNotZoomed() {
        assertEquals(PdfZoom(), PdfZoom().pan(0.3f, 0.3f))
        assertFalse(PdfZoom().togglePan().panning)
    }

    @Test
    fun panIsClampedToWhatTheScaledPageCovers() {
        val z = PdfZoom().zoomIn().zoomIn() // 2x: the view may move at most half a screen from the centre

        val moved = z.pan(5f, -5f)

        assertEquals(0.5f, moved.panX, 1e-6f)
        assertEquals(-0.5f, moved.panY, 1e-6f)
    }

    @Test
    fun zoomingOutKeepsPanInRangeAndFullyOutResetsEverything() {
        val far = PdfZoom().zoomIn().zoomIn().zoomIn().togglePan().pan(9f, 9f) // 3x -> pan up to 1.0

        val back = far.zoomOut() // 2x -> limit 0.5

        assertEquals(0.5f, back.panX, 1e-6f)
        assertTrue(back.panning)
        assertEquals(PdfZoom(), back.zoomOut().zoomOut())
    }

    @Test
    fun changingPageKeepsTheLevelButCentersAndLeavesPanMode() {
        val z = PdfZoom().zoomIn().togglePan().pan(0.2f, 0.1f).newPage()

        assertEquals(PdfZoom().zoomIn().scale, z.scale, 0f)
        assertEquals(0f, z.panX, 0f)
        assertEquals(0f, z.panY, 0f)
        assertFalse(z.panning)
    }
}
