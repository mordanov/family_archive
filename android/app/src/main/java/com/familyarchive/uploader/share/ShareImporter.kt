package com.familyarchive.uploader.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Files of a SEND / SEND_MULTIPLE intent; empty for text-only shares. Only `content://` URIs are accepted:
 * a `file://` URI could point at this app's private files and upload them.
 */
fun sharedUris(intent: Intent): List<Uri> {
    val uris = mutableListOf<Uri>()
    when (intent.action) {
        Intent.ACTION_SEND ->
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(uris::add)
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(uris::addAll)
        else -> return emptyList()
    }
    intent.clipData?.let { clip -> (0 until clip.itemCount).mapNotNullTo(uris) { clip.getItemAt(it).uri } }
    return uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.distinct()
}

/** Copies shared files into [dir] (share grants end with the activity) and queues them for upload. */
class ShareImporter(
    private val resolver: ContentResolver,
    private val dir: File,
    private val queue: UploadQueue,
) {
    data class Result(val queued: Int, val failed: Int)

    suspend fun import(uris: List<Uri>, folderId: Long): Result = withContext(Dispatchers.IO) {
        var queued = 0
        for (uri in uris) {
            val copy = try {
                copy(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: continue
            queue.enqueue(
                UploadItem(
                    uri = Uri.fromFile(copy).toString(), name = copy.name, size = copy.length(),
                    mime = mimeOf(uri, copy.name), source = UploadSource.SHARE, folderId = folderId,
                ),
            )
            queued++
        }
        Result(queued, uris.size - queued)
    }

    /** Removes the private copy of a shared [item]; anything outside [dir] is left alone. */
    fun delete(item: UploadItem) {
        val path = Uri.parse(item.uri).takeIf { it.scheme == "file" }?.path ?: return
        val holder = File(path).canonicalFile.parentFile ?: return
        if (holder.parentFile != dir.canonicalFile) return
        holder.deleteRecursively()
    }

    private fun copy(uri: Uri): File {
        val holder = File(dir, UUID.randomUUID().toString())
        try {
            holder.mkdirs()
            val target = File(holder, displayName(uri))
            val input = resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
            input.use { src -> target.outputStream().use { src.copyTo(it) } }
            return target
        } catch (e: Throwable) {
            holder.deleteRecursively()
            throw e
        }
    }

    private fun displayName(uri: Uri): String {
        val name = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: uri.lastPathSegment
        return safeFileName(name)
    }

    private fun mimeOf(uri: Uri, name: String): String =
        resolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
}

private const val MAX_NAME = 200

/** A name usable both as a local file name and as the archive file name; keeps the extension when shortened. */
internal fun safeFileName(raw: String?): String {
    val cleaned = raw.orEmpty().substringAfterLast('/').replace(Regex("[\\u0000-\\u001f\\\\:*?\"<>|]"), "_").trim()
    if (cleaned.isEmpty() || cleaned.all { it == '.' }) return "shared-file"
    if (cleaned.length <= MAX_NAME) return cleaned
    val ext = cleaned.substringAfterLast('.', "").take(20).let { if (it.isEmpty()) "" else ".$it" }
    return cleaned.take(MAX_NAME - ext.length) + ext
}
