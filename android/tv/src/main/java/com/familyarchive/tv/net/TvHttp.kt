package com.familyarchive.tv.net

import com.familyarchive.core.auth.TokenStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Adds the device token only to requests for the archive itself — presigned S3 URLs must not carry it.
 * A 401 from the archive while the token used is still the stored one means "revoked" → [onUnauthorized].
 */
class ArchiveAuthInterceptor(
    private val tokens: TokenStore,
    private val onUnauthorized: () -> Unit,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val server = tokens.serverUrl?.toHttpUrlOrNull()
        val token = tokens.token
        if (server == null || token == null || !sameOrigin(request.url, server)) return chain.proceed(request)

        val response = chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code == 401 && tokens.token == token) onUnauthorized()
        return response
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
}

/** The one client of the TV app: Retrofit and Coil both use it. */
fun tvHttpClient(tokens: TokenStore, onUnauthorized: () -> Unit): OkHttpClient =
    OkHttpClient.Builder()
        .addInterceptor(ArchiveAuthInterceptor(tokens, onUnauthorized))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
