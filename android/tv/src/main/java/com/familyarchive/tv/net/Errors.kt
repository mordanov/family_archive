package com.familyarchive.tv.net

import retrofit2.HttpException
import java.io.IOException

/** A short, user-facing description of a failed request. */
fun errorMessage(e: Throwable): String = when (e) {
    is HttpException -> "Server error (HTTP ${e.code()})"
    is IOException -> "No connection to the server"
    // Retrofit rejects a malformed base URL with IllegalArgumentException.
    is IllegalArgumentException -> "Invalid server address"
    else -> e.message ?: e.javaClass.simpleName
}
