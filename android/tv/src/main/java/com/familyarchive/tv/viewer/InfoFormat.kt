package com.familyarchive.tv.viewer

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** [units] = the localized names of B, KB, MB and GB (`R.array.size_units`); the number follows [locale]. */
fun formatSize(bytes: Long, locale: Locale = Locale.getDefault(), units: List<String> = listOf("B", "KB", "MB", "GB")): String {
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes ${units[0]}"
        bytes < kb * kb -> "%.1f %s".format(locale, bytes / kb, units[1])
        bytes < kb * kb * kb -> "%.1f %s".format(locale, bytes / (kb * kb), units[2])
        else -> "%.1f %s".format(locale, bytes / (kb * kb * kb), units[3])
    }
}

/** ISO-8601 timestamp from the API → "2 Jan 2026, 03:04" in [zone] and [locale]; "" when missing or unparsable. */
fun formatDate(iso: String?, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    if (iso == null) return ""
    return try {
        DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", locale).format(OffsetDateTime.parse(iso).atZoneSameInstant(zone))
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
