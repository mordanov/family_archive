package com.familyarchive.uploader.media

import android.content.Context
import android.net.Uri
import java.io.File

data class MediaCandidate(val mediaId: Long?, val uri: String, val name: String, val size: Long, val mime: String)

interface MediaSource {
    suspend fun newMedia(): List<MediaCandidate>
}

/** Walking-skeleton stub: produces one small text file. Replaced by MediaStore scanning in Plan 2. */
class SkeletonMediaSource(private val context: Context) : MediaSource {
    override suspend fun newMedia(): List<MediaCandidate> {
        val file = File(context.cacheDir, "skeleton-${System.currentTimeMillis()}.txt")
        file.writeText("hello from android")
        return listOf(MediaCandidate(null, Uri.fromFile(file).toString(), file.name, file.length(), "text/plain"))
    }
}
