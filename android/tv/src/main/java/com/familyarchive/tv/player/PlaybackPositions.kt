package com.familyarchive.tv.player

import java.util.concurrent.TimeUnit

/** Watched this far (fraction of the duration) counts as finished: the position is dropped. */
const val WATCHED_FRACTION = 0.95

/** Closer to the start than this is not worth resuming. */
const val MIN_RESUME_MS = 10_000L

/** Positions not updated for this long are pruned. */
val MAX_POSITION_AGE_MS: Long = TimeUnit.DAYS.toMillis(180)

/** Resume positions stored on this TV. [now] = epoch milliseconds. */
class PlaybackPositions(
    private val dao: PlaybackPositionDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Where to start [fileId], or null for the beginning. */
    suspend fun resumeAt(fileId: Long): Long? = dao.get(fileId)?.positionMs

    /**
     * Records where playback is. At ≥95% of a known duration, or in the first 10 s, the row is removed instead.
     * [durationMs] ≤ 0 means unknown (ExoPlayer's `C.TIME_UNSET` is negative).
     */
    suspend fun save(fileId: Long, positionMs: Long, durationMs: Long) {
        val finished = durationMs > 0 && positionMs >= durationMs * WATCHED_FRACTION
        if (finished || positionMs < MIN_RESUME_MS) dao.delete(fileId)
        else dao.upsert(PlaybackPosition(fileId, positionMs, durationMs.coerceAtLeast(0), now()))
    }

    /** Playback reached the end. */
    suspend fun clear(fileId: Long) = dao.delete(fileId)

    /** Drops positions older than 180 days; returns how many were removed. */
    suspend fun prune(): Int = dao.deleteUpdatedBefore(now() - MAX_POSITION_AGE_MS)
}
