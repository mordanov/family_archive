package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.jsonResponse
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PdfPagesTest {
    private val server = MockWebServer()

    @Before fun setUp() { server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun api() = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())

    @Test
    fun nextAndPreviousStopAtTheEnds() {
        val start = PdfPages(count = 3)

        assertEquals(0, start.previous().index)
        assertEquals(2, start.next().next().next().index)
    }

    @Test
    fun singlePageDoesNotMove() {
        val one = PdfPages(count = 1)

        assertEquals(0, one.next().index)
        assertEquals(0, one.previous().index)
        assertEquals("1 / 1", one.label)
    }

    @Test
    fun labelCountsFromOneAndInfoToggles() {
        assertEquals("5 / 5", PdfPages(count = 5, index = 4).label)
        assertFalse(PdfPages(count = 2).toggleInfo().showInfo)
        assertTrue(PdfPages(count = 2).toggleInfo().toggleInfo().showInfo)
    }

    @Test
    fun loadsPageCount() = runTest {
        server.enqueue(jsonResponse("""{"page_count":4}"""))

        assertEquals(4, loadPdfPageCount(api(), 9).getOrNull())
    }

    @Test
    fun serverErrorBecomesFailure() = runTest {
        server.enqueue(jsonResponse("""{"detail":"Could not read PDF"}""", 422))

        assertTrue(loadPdfPageCount(api(), 9).isFailure)
    }

    @Test
    fun zeroPagesIsFailure() = runTest {
        server.enqueue(jsonResponse("""{"page_count":0}"""))

        assertTrue(loadPdfPageCount(api(), 9).isFailure)
    }
}
