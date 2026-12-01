package com.familyarchive.uploader.upload

import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.ON_CONFLICT_RENAME
import com.familyarchive.uploader.api.UploadCreateDto
import com.familyarchive.uploader.api.UploadDto
import com.familyarchive.uploader.queue.UploadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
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

    /**
     * Uploads [item]; resumes `item.uploadId` when the server still has it. [onStarted] is called with the id
     * of a newly created upload (not on resume) so the caller can persist it before any bytes are sent.
     */
    suspend fun upload(item: UploadItem, onStarted: suspend (uploadId: String) -> Unit = {}): UploadOutcome =
        upload(item, onStarted, restartOnFinished = true)

    private suspend fun upload(
        item: UploadItem,
        onStarted: suspend (uploadId: String) -> Unit,
        restartOnFinished: Boolean,
    ): UploadOutcome {
        val up = item.uploadId?.let { resumable(it) } ?: run {
            val init = try {
                api.initUpload(UploadCreateDto(item.folderId, item.name, item.size, item.mime, ON_CONFLICT_RENAME))
            } catch (e: HttpException) {
                if (e.code() == 404) throw FolderMissingException() else throw e
            }
            if (init.action == "skipped") return UploadOutcome.Skipped(requireNotNull(init.file).id)
            requireNotNull(init.upload) { "init returned no upload" }.also { onStarted(it.id) }
        }
        val uploaded = up.parts.mapTo(HashSet()) { it.partNumber }

        withContext(Dispatchers.IO) {
            streams.open(item.uri).use { input ->
                for (part in 1..up.totalParts) {
                    val offset = (part - 1).toLong() * up.chunkSize
                    val size = minOf(up.chunkSize.toLong(), item.size - offset).toInt()
                    if (part in uploaded) {
                        skipFully(input, size.toLong())
                        continue
                    }
                    val bytes = readChunk(input, size)
                    if (bytes.size < size) throw SourceChangedException()
                    api.putPart(up.id, part, bytes.toRequestBody(OCTET)).close()
                }
                if (input.read() != -1) throw SourceChangedException()
            }
        }
        val completed = try {
            api.completeUpload(up.id)
        } catch (e: HttpException) {
            // A retried complete whose first attempt already went through (or was aborted): start over;
            // the server then reports the file as already uploaded (skipped) or accepts a fresh upload.
            if (e.code() == 409 && restartOnFinished && finished(up.id)) {
                return upload(item.copy(uploadId = null), onStarted, restartOnFinished = false)
            }
            throw e
        }
        return UploadOutcome.Done(completed.file.id)
    }

    private suspend fun finished(uploadId: String): Boolean = try {
        api.getUpload(uploadId).status in setOf("completed", "aborted")
    } catch (e: HttpException) {
        if (e.code() == 404) true else throw e
    }

    /** The server-side upload if it can still be continued, else null (start over). */
    private suspend fun resumable(uploadId: String): UploadDto? = try {
        api.getUpload(uploadId).takeIf { it.status == "uploading" }
    } catch (e: HttpException) {
        if (e.code() == 404) null else throw e
    }
}

internal fun skipFully(input: InputStream, count: Long) {
    var left = count
    while (left > 0) {
        val skipped = input.skip(left)
        if (skipped > 0) {
            left -= skipped
        } else {
            if (input.read() == -1) throw SourceChangedException()
            left--
        }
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

/** The source no longer has the size recorded when it was queued. */
class SourceChangedException : Exception("source changed")
