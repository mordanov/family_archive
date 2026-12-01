package com.familyarchive.tv.net

import retrofit2.HttpException
import java.io.IOException

/** A short, user-facing description of a failed request. */
fun errorMessage(e: Throwable): String = when (e) {
    // A guest token outside its allowlist: not a sign-out, just a refusal.
    is HttpException -> if (e.code() == 403) "Not allowed on this TV" else "Server error (HTTP ${e.code()})"
    is IOException -> "No connection to the server"
    // Retrofit rejects a malformed base URL with IllegalArgumentException.
    is IllegalArgumentException -> "Invalid server address"
    else -> e.message ?: e.javaClass.simpleName
}
