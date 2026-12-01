package com.familyarchive.uploader.media

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MediaAccessTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun partialSelectionIsNotFullAccess() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertFalse(hasFullMediaAccess(app))
    }

    @Test
    fun imagesWithoutVideosIsNotFullAccess() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        assertFalse(hasFullMediaAccess(app))
    }

    @Test
    fun imagesAndVideosIsFullAccess() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        assertTrue(hasFullMediaAccess(app))
    }
}
