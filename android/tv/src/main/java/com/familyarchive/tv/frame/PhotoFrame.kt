package com.familyarchive.tv.frame

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto

/** Each photo stays this long. */
const val FRAME_MS = 10_000L

/**
 * Endless queue of random images from `/media/random`. Refills when [refillAt] or fewer are left;
 * photos already queued are not queued twice. Not thread-safe: call from one coroutine.
 */
class PhotoFrame(private val api: ArchiveApi, private val batch: Int = 50, private val refillAt: Int = 5) {
    private val queue = ArrayDeque<FileDto>()

    /**
     * The next photo, or null when the archive has no images. A failed refill is ignored while photos
     * are still queued (retried on the next call) and thrown when the queue is empty.
     */
    suspend fun next(): FileDto? {
        if (queue.size <= refillAt) {
            try {
                refill()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || queue.isEmpty()) throw e
            }
        }
        return queue.removeFirstOrNull()
    }

    private suspend fun refill() {
        val queued = queue.mapTo(HashSet()) { it.id }
        api.randomMedia(count = batch).files.filter { queued.add(it.id) }.forEach(queue::addLast)
    }
}
