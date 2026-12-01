package com.familyarchive.tv.viewer

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

fun formatSize(bytes: Long): String {
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < kb * kb -> "%.1f KB".format(Locale.US, bytes / kb)
        bytes < kb * kb * kb -> "%.1f MB".format(Locale.US, bytes / (kb * kb))
        else -> "%.1f GB".format(Locale.US, bytes / (kb * kb * kb))
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

/** ISO-8601 timestamp from the API → "2 Jan 2026, 03:04" in [zone]; "" when missing or unparsable. */
fun formatDate(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
    if (iso == null) return ""
    return try {
        DATE.format(OffsetDateTime.parse(iso).atZoneSameInstant(zone))
    } catch (e: DateTimeParseException) {
        ""
    }
}

/** Playback position → "0:07", "12:34" or "1:02:03"; negative (unknown) → "0:00". */
fun formatDuration(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%d:%02d".format(Locale.US, m, s)
}
