package com.familyarchive.uploader.api

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/** Relative paths; base URL is `<server>/api/v1/`. */
interface ArchiveApi {
    @POST("auth/device-tokens")
    suspend fun createDeviceToken(@Body body: DeviceTokenCreateDto): DeviceTokenCreatedDto

    @POST("uploads")
    suspend fun initUpload(@Body body: UploadCreateDto): UploadInitDto

    @PUT("uploads/{id}/parts/{n}")
    suspend fun putPart(@Path("id") uploadId: String, @Path("n") partNumber: Int, @Body body: RequestBody): ResponseBody

    @GET("uploads/{id}")
    suspend fun getUpload(@Path("id") uploadId: String): UploadDto

    @POST("uploads/{id}/complete")
    suspend fun completeUpload(@Path("id") uploadId: String): UploadCompleteDto

    @GET("folders/{id}/children")
    suspend fun listChildren(@Path("id") folderId: Long): FolderListingDto

    @POST("folders")
    suspend fun createFolder(@Body body: FolderCreateDto): FolderDto
}
