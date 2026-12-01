package com.familyarchive.core.update

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class UpdateSourceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var apiUrl: String

    @Before fun setUp() {
        server.start()
        apiUrl = server.url("/api/v1/").toString()
    }

    @After fun tearDown() { server.shutdown() }

    private fun versions(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun siteRootDropsTheApiPath() {
        assertEquals("https://a.ru/", siteRoot("https://a.ru/api/v1/"))
        assertEquals("https://a.ru/", siteRoot("https://a.ru"))
        assertEquals("http://10.0.2.2:8000/", siteRoot("http://10.0.2.2:8000/api/v1"))
    }

    @Test
    fun newerPublishedVersionIsAnUpdateWithTheAppsApk() {
        versions("""{"version_code": 35, "tv_version_code": 36}""")
        val update = UpdateSource(OkHttpClient(), AppKind.TV).newerThan(apiUrl, 34)
        assertEquals(36L, update!!.versionCode)
        assertEquals(server.url("/android/family-archive-tv.apk").toString(), update.apkUrl)
        assertEquals("/android/version.json", server.takeRequest().path)
    }

    @Test
    fun sameOrOlderVersionOrBrokenAnswerIsNoUpdate() {
        val source = UpdateSource(OkHttpClient(), AppKind.PHONE)
        versions("""{"version_code": 34}""")
        assertNull(source.newerThan(apiUrl, 34))
        versions("not found", code = 404)
        assertNull(source.newerThan(apiUrl, 1))
        versions("<html>")
        assertNull(source.newerThan(apiUrl, 1))
        versions("""{"tv_version_code": 99}""")
        assertNull(source.newerThan(apiUrl, 1))
    }

    @Test
    fun downloadWritesTheApkAndReportsProgress() {
        val bytes = ByteArray(200_000) { it.toByte() }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
        val target = tmp.root.resolve("updates/update.apk")
        val progress = mutableListOf<Float>()
        UpdateSource(OkHttpClient(), AppKind.PHONE)
            .download(AppUpdate(2, server.url("/android/x.apk").toString()), target) { progress += it }
        assertArrayEquals(bytes, target.readBytes())
        assertEquals(1f, progress.last())
    }

    @Test
    fun failedDownloadLeavesNoFile() {
        server.enqueue(MockResponse().setResponseCode(500))
        val target = tmp.root.resolve("updates/update.apk")
        val thrown = runCatching {
            UpdateSource(OkHttpClient(), AppKind.PHONE).download(AppUpdate(2, server.url("/a.apk").toString()), target) {}
        }.exceptionOrNull()
        assertTrue(thrown is IOException)
        assertFalse(target.exists())
        assertFalse(tmp.root.resolve("updates/update.apk.part").exists())
    }
}
