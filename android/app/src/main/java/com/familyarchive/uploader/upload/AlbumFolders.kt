package com.familyarchive.uploader.upload

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderCreateDto
import retrofit2.HttpException

/** Finds or creates the subfolder named after a phone album, remembering the ids it has seen. */
class AlbumFolders(private val api: ArchiveApi) {
    private val known = mutableMapOf<String, Long>()

    private fun key(parentId: Long, name: String) = "$parentId/${name.lowercase()}"

    /** Id of [parentId]/[name]; [FolderMissingException] when the parent itself is gone. */
    suspend fun resolve(parentId: Long, name: String): Long {
        known[key(parentId, name)]?.let { return it }
        val id = find(parentId, name) ?: create(parentId, name)
        known[key(parentId, name)] = id
        return id
    }

    fun forget(parentId: Long, name: String) {
        known.remove(key(parentId, name))
    }

    // Folder names are unique per parent ignoring case, like on the server.
    private suspend fun find(parentId: Long, name: String): Long? = missingAs404 {
        api.listChildren(parentId).folders.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
    }

    private suspend fun create(parentId: Long, name: String): Long = missingAs404 {
        try {
            api.createFolder(FolderCreateDto(parentId, name)).id
        } catch (e: HttpException) {
            // Created meanwhile (another upload, the website): use that one.
            if (e.code() == 409) find(parentId, name) ?: throw e else throw e
        }
    }

    private inline fun <T> missingAs404(block: () -> T): T = try {
        block()
    } catch (e: HttpException) {
        if (e.code() == 404) throw FolderMissingException() else throw e
    }
}

/** A server-safe folder name for [album], or null when nothing usable is left (upload into the parent). */
fun albumFolderName(album: String): String? {
    val name = album.filter { it.code >= 32 }.replace('/', '_').replace('\\', '_').trim().take(255).trim()
    return name.takeUnless { it.isEmpty() || it == "." || it == ".." }
}
