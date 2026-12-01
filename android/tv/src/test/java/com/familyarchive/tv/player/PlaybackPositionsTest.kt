package com.familyarchive.tv.player

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.familyarchive.tv.data.TvDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class PlaybackPositionsTest {
    private lateinit var db: TvDatabase
    private var now = 1_800_000_000_000L
    private lateinit var positions: PlaybackPositions

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TvDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        positions = PlaybackPositions(db.playbackPositions()) { now }
    }

    @After fun tearDown() { db.close() }

    @Test
    fun savedPositionIsResumedAndOverwritten() = runTest {
        assertNull(positions.resumeAt(7))

        positions.save(7, positionMs = 754_000, durationMs = 3_600_000)
        val first = positions.resumeAt(7)
        positions.save(7, positionMs = 900_000, durationMs = 3_600_000)

        assertEquals(754_000L, first)
        assertEquals(900_000L, positions.resumeAt(7))
        assertNull(positions.resumeAt(8))
    }

    @Test
    fun ninetyFivePercentCountsAsWatched() = runTest {
        positions.save(7, positionMs = 949_999, durationMs = 1_000_000)
        val justBefore = positions.resumeAt(7)
        positions.save(7, positionMs = 950_000, durationMs = 1_000_000)

        assertEquals(949_999L, justBefore)
        assertNull(positions.resumeAt(7))
    }

    @Test
    fun theFirstTenSecondsAreNotKeptAndUnknownDurationIsNotFinished() = runTest {
        positions.save(7, positionMs = 754_000, durationMs = 1_000_000)
        positions.save(7, positionMs = 9_999, durationMs = 1_000_000)
        positions.save(8, positionMs = 60_000, durationMs = -1)

        assertNull(positions.resumeAt(7))
        assertEquals(60_000L, positions.resumeAt(8))
    }

    @Test
    fun pruneDropsPositionsOlderThan180DaysAndClearRemovesOne() = runTest {
        positions.save(1, positionMs = 60_000, durationMs = 1_000_000)
        now += TimeUnit.DAYS.toMillis(100)
        positions.save(2, positionMs = 60_000, durationMs = 1_000_000)
        positions.save(3, positionMs = 60_000, durationMs = 1_000_000)
        now += TimeUnit.DAYS.toMillis(81)

        val pruned = positions.prune()
        positions.clear(3)

        assertEquals(1, pruned)
        assertNull(positions.resumeAt(1))
        assertEquals(60_000L, positions.resumeAt(2))
        assertNull(positions.resumeAt(3))
    }
}
