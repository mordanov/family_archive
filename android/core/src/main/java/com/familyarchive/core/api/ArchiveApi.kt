package com.familyarchive.core.api

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Relative paths; base URL is `<server>/api/v1/`. */
interface ArchiveApi {
    @POST("auth/device-tokens")
    suspend fun createDeviceToken(@Body body: DeviceTokenCreateDto): DeviceTokenCreatedDto

    /** Who the token belongs to; for a TV also its role and the folder it may browse from. */
    @GET("auth/me")
    suspend fun me(): MeDto

    @POST("uploads")
    suspend fun initUpload(@Body body: UploadCreateDto): UploadInitDto

    @PUT("uploads/{id}/parts/{n}")
    suspend fun putPart(@Path("id") uploadId: String, @Path("n") partNumber: Int, @Body body: RequestBody): ResponseBody

    @GET("uploads/{id}")
    suspend fun getUpload(@Path("id") uploadId: String): UploadDto

    @POST("uploads/{id}/complete")
    suspend fun completeUpload(@Path("id") uploadId: String): UploadCompleteDto

    /** [cursor] = the previous page's `next_cursor`; null for the first page (Retrofit then omits it). */
    @GET("folders/{id}/children")
    suspend fun listChildren(@Path("id") folderId: Long, @Query("cursor") cursor: String? = null): FolderListingDto

    @GET("folders/{id}")
    suspend fun getFolder(@Path("id") folderId: Long): FolderDetailDto

    @POST("folders")
    suspend fun createFolder(@Body body: FolderCreateDto): FolderDto

    @POST("auth/pairings")
    suspend fun createPairing(@Body body: PairingCreateDto): PairingCreatedDto

    /** Not converted to an exception: 200 = token, 202 = pending, 410 = expired/used, 404 = unknown. */
    @POST("auth/pairings/{id}/poll")
    suspend fun pollPairing(@Path("id") pairingId: String, @Body body: PairingPollDto): Response<PairingPollResultDto>

    @GET("files/{id}/meta")
    suspend fun fileMeta(@Path("id") fileId: Long): FileMetaDto

    @GET("files/{id}/pdf/info")
    suspend fun pdfInfo(@Path("id") fileId: Long): PdfInfoDto

    @GET("files/{id}/stream-url")
    suspend fun streamUrl(@Path("id") fileId: Long): StreamUrlDto

    /** Newest images/videos across all folders; [cursor] = the previous page's `next_cursor`. */
    @GET("media/recent")
    suspend fun recentMedia(@Query("cursor") cursor: String? = null, @Query("limit") limit: Int = 60): MediaPageDto

    /** Random images (never videos) for the photo frame. */
    @GET("media/random")
    suspend fun randomMedia(@Query("count") count: Int = 50): MediaPageDto
}
