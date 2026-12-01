package com.familyarchive.uploader.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("settings-test", Context.MODE_PRIVATE)
    private var now = 1_000L
    private val store = PrefsSettingsStore(prefs) { now }

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    @Test
    fun defaultsAreOff() {
        assertFalse(store.autoUploadEnabled)
        assertFalse(store.allowMobileData)
        assertNull(store.destinationFolder)
        assertTrue(store.albums().isEmpty())
    }

    @Test
    fun enablingAlbumSetsWatermarkToNow() {
        store.enableAlbum("Camera")
        assertEquals(listOf(AlbumWatermark("Camera", 1_000, 1_000)), store.albums())
    }

    @Test
    fun reEnablingKeepsOriginalWatermark() {
        store.enableAlbum("Camera")
        now = 2_000
        store.enableAlbum("Camera")
        assertEquals(1_000L, store.albums().single().enabledAtSec)
    }

    @Test
    fun disablingRemovesAlbum() {
        store.enableAlbum("Camera")
        store.enableAlbum("Telegram")
        store.disableAlbum("Camera")
        assertEquals(listOf("Telegram"), store.albums().map { it.name })
    }

    @Test
    fun scannedUpToOnlyMovesForward() {
        store.enableAlbum("Camera")
        store.advanceScannedUpTo("Camera", 1_500)
        store.advanceScannedUpTo("Camera", 1_200)
        assertEquals(1_500L, store.albums().single().scannedUpToSec)
    }

    @Test
    fun valuesRoundTrip() {
        store.autoUploadEnabled = true
        store.allowMobileData = true
        store.destinationFolder = FolderRef(5, "Photos/Phone")
        store.shareFolder = FolderRef(8, "Archive/Shared")
        val reread = PrefsSettingsStore(prefs) { now }
        assertTrue(reread.autoUploadEnabled)
        assertTrue(reread.allowMobileData)
        assertEquals(FolderRef(5, "Photos/Phone"), reread.destinationFolder)
        assertEquals(FolderRef(8, "Archive/Shared"), reread.shareFolder)
        reread.destinationFolder = null
        assertNull(store.destinationFolder)
        assertEquals(FolderRef(8, "Archive/Shared"), store.shareFolder)
    }
}
