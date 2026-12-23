package com.familyarchive.tv.net

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class) // not TvApp: its graph needs encrypted storage
class ImageLoadersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun diskCacheIsOneGigabyteUnderCacheDir() {
        val cache = archiveImageLoader(context, OkHttpClient()).diskCache!!

        assertEquals(1_073_741_824L, cache.maxSize)
        assertTrue(cache.directory.toString().startsWith(context.cacheDir.path))
    }

    @Test
    fun cacheIsWipedOnlyWhenPreviousStartDidNotFinish() {
        val dir = context.cacheDir.resolve("image_cache").apply { mkdirs() }
        val file = dir.resolve("x").apply { writeText("data") }
        val marker = context.filesDir.resolve("image_cache.starting").apply { delete() }

        resetCacheIfLastStartCrashed(context) // clean previous run: keep
        assertTrue(file.exists())

        resetCacheIfLastStartCrashed(context) // marker left behind: wipe
        assertTrue(!file.exists())
        marker.delete()
    }
}
