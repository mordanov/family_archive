package com.familyarchive.tv.browse

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FileMetaDto
import kotlinx.coroutines.CancellationException
import com.familyarchive.tv.viewer.formatDuration

/** What the info panel says about a video; null = the server did not know it. */
data class VideoFacts(val duration: String?, val video: String?, val audio: String?) {
    val isEmpty: Boolean get() = duration == null && video == null && audio == null
}

fun videoFacts(meta: FileMetaDto) = VideoFacts(
    duration = meta.duration?.let { formatDuration((it * 1000).toLong()) },
    video = listOfNotNull(meta.videoCodec, if (meta.width != null && meta.height != null) "${meta.width}×${meta.height}" else null)
        .joinToString(" ").ifEmpty { null },
    audio = meta.audioCodec,
)

/** What the info panel could learn beyond the listing's size and date. */
sealed interface Details {
    data object Basic : Details
    data class Pages(val count: Int) : Details
    data class Video(val facts: VideoFacts) : Details
    data object Unavailable : Details
}

suspend fun loadDetails(api: ArchiveApi, file: FileDto): Details = try {
    when {
        file.isVideo() -> Details.Video(videoFacts(api.fileMeta(file.id)))
        file.isPdf() -> Details.Pages(api.pdfInfo(file.id).pageCount)
        else -> Details.Basic
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Details.Unavailable
}
