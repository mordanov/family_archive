package com.familyarchive.core.update

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateControllerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val update = AppUpdate(40, "https://a.ru/android/x.apk")

    private inner class FakeDevice : UpdateDevice {
        override val currentVersion = 34L
        override val apkFile: File get() = tmp.root.resolve("update.apk")
        var valid = true
        var allowed = true
        override fun isNewerBuildOfThisApp(apk: File, version: Long) = valid && apk.exists() && version == 40L
        override fun canInstall() = allowed
    }

    private fun TestScope.controller(
        device: UpdateDevice,
        published: AppUpdate? = update,
        download: (AppUpdate, File, (Float) -> Unit) -> Unit = { _, f, p -> p(0.5f); f.writeText("apk"); p(1f) },
    ): UpdateController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return UpdateController({ _, current -> published?.takeIf { it.versionCode > current } }, download, device, this, dispatcher)
    }

    @Test
    fun offerDownloadThenInstallRightAway() = runTest {
        val device = FakeDevice()
        tmp.root.resolve("update.apk").writeText("leftover")
        val c = controller(device)
        c.check("https://a.ru/api/v1/")
        advanceUntilIdle()
        assertEquals(UpdateState.Available(update), c.state.value)
        assertFalse("leftover from an earlier update is removed", device.apkFile.exists())

        c.accept()
        advanceUntilIdle()
        assertEquals(UpdateState.Ready(update), c.state.value)
        assertEquals(InstallStep.LaunchInstaller(device.apkFile), c.install())
        assertEquals(UpdateState.Ready(update, autoInstall = false), c.state.value)
    }

    @Test
    fun noServerOrNoNewerReleaseOffersNothing() = runTest {
        val c = controller(FakeDevice(), published = AppUpdate(34, "u"))
        c.check(null)
        c.check("https://a.ru/")
        advanceUntilIdle()
        assertEquals(UpdateState.None, c.state.value)
    }

    @Test
    fun withoutInstallPermissionAsksForItAndInstallsWhenRetried() = runTest {
        val device = FakeDevice().apply { allowed = false }
        val c = controller(device)
        c.check("https://a.ru/"); advanceUntilIdle()
        c.accept(); advanceUntilIdle()
        assertEquals(InstallStep.AskPermission, c.install())
        assertEquals(UpdateState.Ready(update, autoInstall = false, needsPermission = true), c.state.value)
        device.allowed = true
        assertTrue(c.install() is InstallStep.LaunchInstaller)
    }

    @Test
    fun brokenOrForeignDownloadFailsAndCanBeRetried() = runTest {
        val device = FakeDevice().apply { valid = false }
        var attempts = 0
        val c = controller(device, download = { _, f, _ -> if (++attempts == 1) throw IOException("reset") else f.writeText("apk") })
        c.check("https://a.ru/"); advanceUntilIdle()
        c.accept(); advanceUntilIdle()
        assertEquals(UpdateState.Failed(update, "Download failed: reset"), c.state.value)
        c.accept(); advanceUntilIdle()
        assertEquals(UpdateState.Failed(update, "The downloaded file is not an update of this app"), c.state.value)
        device.valid = true
        c.accept(); advanceUntilIdle()
        assertEquals(UpdateState.Ready(update), c.state.value)
    }

    @Test
    fun laterHidesTheOfferUntilTheNextCheck() = runTest {
        val c = controller(FakeDevice())
        c.check("https://a.ru/"); advanceUntilIdle()
        c.later()
        assertEquals(UpdateState.None, c.state.value)
        c.check("https://a.ru/"); advanceUntilIdle()
        assertEquals(UpdateState.Available(update), c.state.value)
    }
}
