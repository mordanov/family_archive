package com.familyarchive.tv.browse

import com.familyarchive.core.api.FileMetaDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileFactsTest {
    @Test
    fun fullVideoMeta() {
        val facts = videoFacts(FileMetaDto(duration = 3723.4, videoCodec = "h264", audioCodec = "aac", width = 1920, height = 1080))

        assertEquals(VideoFacts(duration = "1:02:03", video = "h264 1920×1080", audio = "aac"), facts)
    }

    @Test
    fun missingPartsAreNull() {
        val facts = videoFacts(FileMetaDto(videoCodec = "hevc"))

        assertEquals(VideoFacts(duration = null, video = "hevc", audio = null), facts)
        assertNull(videoFacts(FileMetaDto()).video)
    }

    @Test
    fun emptyMetaHasNoFacts() {
        assertEquals(true, videoFacts(FileMetaDto()).isEmpty)
    }
}
