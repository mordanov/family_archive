package com.familyarchive.tv.slideshow

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideshowStateTest {
    private val items = listOf(
        file(1, "a.jpg"),
        file(2, "clip.mp4", "video/mp4"),
        file(3, "b.jpg"),
        file(4, "end.mp4", "video/mp4"),
    )

    @Test
    fun videosAreSkippedAndTheShowStartsAtTheNextImage() {
        val fromVideo = SlideshowState.from(items, start = 1)!!
        val fromLastVideo = SlideshowState.from(items, start = 3)!!

        assertEquals(listOf(1L, 3L), fromVideo.images.map { it.id })
        assertEquals(3L, fromVideo.current.id)
        assertEquals(1L, fromLastVideo.current.id)
        assertEquals(1L, SlideshowState.from(items, start = 0)!!.current.id)
    }

    @Test
    fun nextAndPreviousWrapAround() {
        val show = SlideshowState.from(items, start = 2)!!

        assertEquals(1L, show.next().current.id)
        assertEquals(3L, show.next().next().current.id)
        assertEquals(1L, show.previous().current.id)
        assertEquals(3L, show.previous().previous().current.id)
    }

    @Test
    fun pauseKeepsTheSlideAndNoImagesMeansNoShow() {
        val paused = SlideshowState.from(items, start = 0)!!.pause()

        assertTrue(paused.paused)
        assertEquals(1L, paused.current.id)
        assertFalse(paused.resume().paused)
        assertNull(SlideshowState.from(listOf(file(2, "clip.mp4", "video/mp4")), start = 0))
        assertNull(SlideshowState.from(emptyList(), start = 0))
    }
}
