package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ArchiveApi
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

/** A cached URL this close to `expires_at` is fetched again, so a video never starts on an almost-dead URL. */
val STREAM_URL_MARGIN: Duration = Duration.ofMinutes(10)

/** Presigned URLs (valid 6 h) cached per signed-in session, so ◀ ▶ back and forth re-uses them. */
class StreamUrls(private val api: ArchiveApi, private val now: () -> Instant = Instant::now) {
    private class Entry(val url: String, val expiresAt: Instant)

    private val cache = ConcurrentHashMap<Long, Entry>()

    suspend fun forFile(fileId: Long): String {
        cache[fileId]?.takeIf { now() < it.expiresAt - STREAM_URL_MARGIN }?.let { return it.url }
        val dto = api.streamUrl(fileId)
        val expiresAt = runCatching { OffsetDateTime.parse(dto.expiresAt).toInstant() }.getOrNull()
        if (expiresAt != null) cache[fileId] = Entry(dto.url, expiresAt) else cache.remove(fileId)
        return dto.url
    }

    /** S3 rejected the URL (HTTP 403): the next [forFile] fetches a fresh one. */
    fun invalidate(fileId: Long) {
        cache.remove(fileId)
    }
}
