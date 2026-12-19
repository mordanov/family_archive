package com.familyarchive.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceTokenCreateDto(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
data class DeviceTokenCreatedDto(val id: Long, val name: String, val token: String)

const val ON_CONFLICT_RENAME = "rename"

@Serializable
data class UploadCreateDto(
    @SerialName("folder_id") val folderId: Long,
    val filename: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("content_type") val contentType: String,
    // No default value on purpose: kotlinx.serialization does not encode defaults.
    @SerialName("on_conflict") val onConflict: String,
)

@Serializable
data class UploadPartDto(@SerialName("part_number") val partNumber: Int, val size: Long, val etag: String)

@Serializable
data class UploadDto(
    val id: String,
    @SerialName("folder_id") val folderId: Long,
    val filename: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("chunk_size") val chunkSize: Int,
    @SerialName("total_parts") val totalParts: Int,
    val status: String,
    val parts: List<UploadPartDto> = emptyList(),
)

@Serializable
data class FileDto(
    val id: Long,
    @SerialName("folder_id") val folderId: Long,
    val name: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    // Defaults keep older/partial payloads decodable; the server always sends them (FileOut).
    @SerialName("content_type") val contentType: String = "",
    @SerialName("has_thumbnail") val hasThumbnail: Boolean = false,
    @SerialName("has_poster") val hasPoster: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
)

/** The few `files/{id}/meta` fields the TV shows for a video; the server sends more (and EXIF for photos). */
@Serializable
data class FileMetaDto(
    val duration: Double? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
    @SerialName("audio_codec") val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

@Serializable
data class PdfInfoDto(@SerialName("page_count") val pageCount: Int)

@Serializable
data class UploadInitDto(val action: String, val upload: UploadDto? = null, val file: FileDto? = null)

@Serializable
data class UploadCompleteDto(val file: FileDto)

@Serializable
data class FolderDto(val id: Long, @SerialName("parent_id") val parentId: Long? = null, val name: String)

@Serializable
data class FolderListingDto(
    val folders: List<FolderDto>,
    val files: List<FileDto>,
    @SerialName("next_cursor") val nextCursor: String? = null,
)

@Serializable
data class BreadcrumbDto(val id: Long, val name: String)

/** `GET /folders/{id}`; for a guest token the breadcrumb starts at the guest root. */
@Serializable
data class FolderDetailDto(val folder: FolderDto, val breadcrumb: List<BreadcrumbDto> = emptyList())

const val ROLE_FAMILY = "family"
const val ROLE_GUEST = "guest"

/** `GET /auth/me`. Phone tokens and web sessions are always [ROLE_FAMILY] with the archive root. */
@Serializable
data class MeDto(
    val id: Long,
    val username: String,
    val role: String = ROLE_FAMILY,
    @SerialName("root_folder_id") val rootFolderId: Long = 1,
)

@Serializable
data class FolderCreateDto(@SerialName("parent_id") val parentId: Long, val name: String)

const val DEVICE_KIND_TV = "tv"

@Serializable
data class PairingCreateDto(
    @SerialName("device_name") val deviceName: String,
    @SerialName("device_kind") val deviceKind: String,
)

@Serializable
data class PairingCreatedDto(
    @SerialName("pairing_id") val pairingId: String,
    val code: String,
    @SerialName("poll_secret") val pollSecret: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("poll_interval") val pollInterval: Int = 3,
)

@Serializable
data class PairingPollDto(@SerialName("poll_secret") val pollSecret: String)

/** 200 carries the token; 202 (`{"status":"pending"}`) decodes with both fields null. */
@Serializable
data class PairingPollResultDto(
    val token: String? = null,
    @SerialName("device_token_id") val deviceTokenId: Long? = null,
)

@Serializable
data class StreamUrlDto(val url: String, @SerialName("expires_at") val expiresAt: String)

/** A page of `/media/recent` (cursor-paged) or `/media/random` (always `next_cursor = null`). */
@Serializable
data class MediaPageDto(
    val files: List<FileDto>,
    @SerialName("next_cursor") val nextCursor: String? = null,
)
