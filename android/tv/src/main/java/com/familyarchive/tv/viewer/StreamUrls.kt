package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ArchiveApi
import java.util.concurrent.ConcurrentHashMap

/** Presigned URLs (valid 6 h) cached for one viewer session, so ◀ ▶ back and forth re-uses them. */
class StreamUrls(private val api: ArchiveApi) {
    private val cache = ConcurrentHashMap<Long, String>()

    suspend fun forFile(fileId: Long): String =
        cache[fileId] ?: api.streamUrl(fileId).url.also { cache[fileId] = it }
}
