package com.familyarchive.uploader.api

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
)

@Serializable
data class UploadInitDto(val action: String, val upload: UploadDto? = null, val file: FileDto? = null)

@Serializable
data class UploadCompleteDto(val file: FileDto)

@Serializable
data class FolderDto(val id: Long, @SerialName("parent_id") val parentId: Long? = null, val name: String)

@Serializable
data class FolderListingDto(val folders: List<FolderDto>, val files: List<FileDto>)

@Serializable
data class FolderCreateDto(@SerialName("parent_id") val parentId: Long, val name: String)
