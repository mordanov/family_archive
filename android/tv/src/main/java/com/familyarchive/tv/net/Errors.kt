package com.familyarchive.tv.net

import retrofit2.HttpException
import java.io.IOException

/** Why a request failed, in terms the screen can describe (the text lives in the UI layer, see `ui/ErrorText.kt`). */
sealed interface RequestError {
    /** A guest token outside its allowlist: not a sign-out, just a refusal. */
    data object Forbidden : RequestError
    data class Server(val code: Int) : RequestError
    data object Offline : RequestError
    data object InvalidAddress : RequestError

    /** Anything else; [detail] is the exception's own (untranslated) message. */
    data class Other(val detail: String) : RequestError
}

fun requestError(e: Throwable): RequestError = when (e) {
    is HttpException -> if (e.code() == 403) RequestError.Forbidden else RequestError.Server(e.code())
    is IOException -> RequestError.Offline
    // Retrofit rejects a malformed base URL with IllegalArgumentException.
    is IllegalArgumentException -> RequestError.InvalidAddress
    else -> RequestError.Other(e.message ?: e.javaClass.simpleName)
}
