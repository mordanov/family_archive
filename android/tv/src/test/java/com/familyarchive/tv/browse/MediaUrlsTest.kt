package com.familyarchive.tv.browse

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUrlsTest {
    @Test
    fun pdfPageUrlIsZeroBased() {
        assertEquals("http://h/api/v1/files/7/pdf/page/0", pdfPageUrl("http://h/api/v1/", 7, 0))
    }

    @Test
    fun isPdfIgnoresCase() {
        assertTrue(file(1, "a.pdf", "Application/PDF").isPdf())
        assertFalse(file(2, "a.jpg").isPdf())
    }
}
