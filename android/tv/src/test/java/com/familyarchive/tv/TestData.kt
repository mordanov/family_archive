package com.familyarchive.tv

import com.familyarchive.core.api.FileDto
import com.familyarchive.core.auth.TokenStore
import okhttp3.mockwebserver.MockResponse

/** Thread-safe enough for OkHttp's callback threads. */
class FakeTokenStore(serverUrl: String? = null, token: String? = null) : TokenStore {
    @Volatile override var serverUrl: String? = serverUrl
    @Volatile override var token: String? = token

    override fun save(serverUrl: String, token: String) {
        this.serverUrl = serverUrl
        this.token = token
    }

    override fun clear() {
        serverUrl = null
        token = null
    }
}

fun jsonResponse(body: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

fun fileJson(id: Long, name: String, contentType: String = "image/jpeg", folderId: Long = 1, hasPoster: Boolean = false) =
    """{"id":$id,"uuid":"00000000-0000-0000-0000-${id.toString().padStart(12, '0')}","folder_id":$folderId,""" +
        """"name":"$name","size_bytes":2048,"content_type":"$contentType","has_thumbnail":true,""" +
        """"has_poster":$hasPoster,"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""

fun folderJson(id: Long, name: String, parentId: Long = 1) =
    """{"id":$id,"parent_id":$parentId,"name":"$name","created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z"}"""

fun listingJson(folders: List<String> = emptyList(), files: List<String> = emptyList(), nextCursor: String? = null) =
    """{"folders":[${folders.joinToString(",")}],"files":[${files.joinToString(",")}],""" +
        """"next_cursor":${nextCursor?.let { "\"$it\"" } ?: "null"}}"""

fun pairingCreatedJson(id: String = "p1", code: String = "482913", expiresAt: String = "2026-12-01T10:10:00Z") =
    """{"pairing_id":"$id","code":"$code","poll_secret":"secret-$id","expires_at":"$expiresAt","poll_interval":3}"""

fun file(id: Long, name: String, contentType: String = "image/jpeg") =
    FileDto(
        id = id, folderId = 1, name = name, sizeBytes = 2048, contentType = contentType,
        hasThumbnail = true, hasPoster = false, createdAt = "2026-01-02T03:04:05Z",
    )

fun mediaPageJson(files: List<String>, nextCursor: String? = null) =
    """{"files":[${files.joinToString(",")}],"next_cursor":${nextCursor?.let { "\"$it\"" } ?: "null"}}"""

fun streamUrlJson(url: String, expiresAt: String = "2026-12-01T16:00:00Z") =
    """{"url":"$url","expires_at":"$expiresAt"}"""

fun meJson(role: String = "family", rootFolderId: Long = 1) =
    """{"id":1,"username":"alex","role":"$role","root_folder_id":$rootFolderId}"""

fun folderDetailJson(id: Long, name: String, parentId: Long = 1) =
    """{"folder":${folderJson(id, name, parentId)},"breadcrumb":[{"id":$id,"name":"$name"}]}"""
