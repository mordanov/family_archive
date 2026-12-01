package com.familyarchive.uploader.upload

import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.ON_CONFLICT_RENAME
import com.familyarchive.uploader.api.UploadCreateDto
import com.familyarchive.uploader.queue.UploadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream

fun interface StreamOpener {
    fun open(uri: String): InputStream
}

sealed interface UploadOutcome {
    data class Done(val fileId: Long) : UploadOutcome
    data class Skipped(val fileId: Long) : UploadOutcome
}

private val OCTET = "application/octet-stream".toMediaType()

class Uploader(private val api: ArchiveApi, private val streams: StreamOpener) {

    suspend fun upload(item: UploadItem, onStarted: suspend (uploadId: String) -> Unit = {}): UploadOutcome {
        val init = api.initUpload(UploadCreateDto(item.folderId, item.name, item.size, item.mime, ON_CONFLICT_RENAME))
        if (init.action == "skipped") return UploadOutcome.Skipped(requireNotNull(init.file).id)
        val up = requireNotNull(init.upload) { "init returned no upload" }
        onStarted(up.id)

        withContext(Dispatchers.IO) {
            streams.open(item.uri).use { input ->
                for (part in 1..up.totalParts) {
                    val offset = (part - 1).toLong() * up.chunkSize
                    val bytes = readChunk(input, minOf(up.chunkSize.toLong(), item.size - offset).toInt())
                    api.putPart(up.id, part, bytes.toRequestBody(OCTET)).close()
                }
                if (input.read() != -1) throw SourceChangedException()
            }
        }
        return UploadOutcome.Done(api.completeUpload(up.id).file.id)
    }
}

internal fun readChunk(input: InputStream, size: Int): ByteArray {
    val buf = ByteArray(size)
    var off = 0
    while (off < size) {
        val n = input.read(buf, off, size - off)
        if (n < 0) break
        off += n
    }
    return if (off == size) buf else buf.copyOf(off)
}

/** The source has more bytes than the size recorded when it was queued. */
class SourceChangedException : Exception("source changed")
