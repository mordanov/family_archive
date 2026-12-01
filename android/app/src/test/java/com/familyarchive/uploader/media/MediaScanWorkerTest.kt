package com.familyarchive.uploader.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.familyarchive.uploader.AppWorkerFactory
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.upload.UploadDeps
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaScanWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @After
    fun tearDown() = db.close()

    private fun worker(scan: suspend () -> Boolean) = TestListenableWorkerBuilder<MediaScanWorker>(context)
        .setWorkerFactory(AppWorkerFactory(UploadDeps(db.uploadQueue(), { null }), scan))
        .build()

    @Test
    fun runsScan() = runTest {
        var scans = 0
        assertEquals(ListenableWorker.Result.success(), worker { scans++; true }.doWork())
        assertEquals(1, scans)
    }

    @Test
    fun scanErrorDoesNotFailTheWorker() = runTest {
        // e.g. SecurityException after the user revoked photo access
        assertEquals(ListenableWorker.Result.success(), worker { throw SecurityException("revoked") }.doWork())
    }
}
