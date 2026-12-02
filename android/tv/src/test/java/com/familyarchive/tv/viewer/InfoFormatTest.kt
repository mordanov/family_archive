package com.familyarchive.tv.viewer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class InfoFormatTest {
    @Test
    fun sizesUseBinaryUnitsWithOneDecimal() {
        assertEquals("512 B", formatSize(512, Locale.US))
        assertEquals("2.0 KB", formatSize(2048, Locale.US))
        assertEquals("5.1 MB", formatSize(5_400_000, Locale.US))
        assertEquals("3.0 GB", formatSize(3L * 1024 * 1024 * 1024, Locale.US))
    }

    @Test
    fun datesAreShownInTheGivenZoneAndBadInputIsBlank() {
        assertEquals("2 Jan 2026, 03:04", formatDate("2026-01-02T03:04:05Z", ZoneOffset.UTC, Locale.ENGLISH))
        assertEquals("2 Jan 2026, 06:04", formatDate("2026-01-02T03:04:05.123456+00:00", ZoneOffset.ofHours(3), Locale.ENGLISH))
        assertEquals("", formatDate(null, ZoneOffset.UTC, Locale.ENGLISH))
        assertEquals("", formatDate("yesterday", ZoneOffset.UTC, Locale.ENGLISH))
    }

    @Test
    fun sizesAndDatesFollowTheLocale() {
        val ru = Locale.forLanguageTag("ru")
        assertEquals("2,0 КБ", formatSize(2048, ru, listOf("Б", "КБ", "МБ", "ГБ")))
        assertEquals("2 янв. 2026, 03:04", formatDate("2026-01-02T03:04:05Z", ZoneOffset.UTC, ru))
    }

    @Test
    fun durationsAreMinutesSecondsOrHours() {
        assertEquals("0:07", formatDuration(7_900))
        assertEquals("12:34", formatDuration(754_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
        assertEquals("0:00", formatDuration(-1))
    }
}
