package com.familyarchive.tv.viewer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class InfoFormatTest {
    @Test
    fun sizesUseBinaryUnitsWithOneDecimal() {
        assertEquals("512 B", formatSize(512))
        assertEquals("2.0 KB", formatSize(2048))
        assertEquals("5.1 MB", formatSize(5_400_000))
        assertEquals("3.0 GB", formatSize(3L * 1024 * 1024 * 1024))
    }

    @Test
    fun datesAreShownInTheGivenZoneAndBadInputIsBlank() {
        assertEquals("2 Jan 2026, 03:04", formatDate("2026-01-02T03:04:05Z", ZoneOffset.UTC))
        assertEquals("2 Jan 2026, 06:04", formatDate("2026-01-02T03:04:05.123456+00:00", ZoneOffset.ofHours(3)))
        assertEquals("", formatDate(null, ZoneOffset.UTC))
        assertEquals("", formatDate("yesterday", ZoneOffset.UTC))
    }
}
