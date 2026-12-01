package com.familyarchive.core.api

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object ApiFactory {
    private val json = Json { ignoreUnknownKeys = true }

    /** [baseUrl] must end with `/api/v1/`. [tokenProvider] is read on every request. */
    fun create(baseUrl: String, tokenProvider: () -> String?): ArchiveApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val token = tokenProvider()
                val request = if (token == null) chain.request()
                else chain.request().newBuilder().header("Authorization", "Bearer $token").build()
                chain.proceed(request)
            }
            .writeTimeout(2, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
        return create(baseUrl, client)
    }

    /** For callers that manage auth themselves (the TV adds the token only for the archive host). */
    fun create(baseUrl: String, client: OkHttpClient): ArchiveApi =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ArchiveApi::class.java)
}
