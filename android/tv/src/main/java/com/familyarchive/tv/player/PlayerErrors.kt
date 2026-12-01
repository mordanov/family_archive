package com.familyarchive.tv.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource

private val UNSUPPORTED_CODES = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
)

private val NETWORK_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
)

/**
 * [errorCode] = `PlaybackException.errorCode`, [httpStatus] = the S3 response code if any ([httpStatusOf]),
 * [urlRefreshed] = a fresh URL was already tried since playback last became ready (refresh at most once).
 */
fun classifyPlayerError(errorCode: Int, httpStatus: Int?, urlRefreshed: Boolean): PlayerFailure = when {
    httpStatus == 403 && !urlRefreshed -> PlayerFailure.RefreshUrl
    errorCode in UNSUPPORTED_CODES -> PlayerFailure.Fatal(MSG_VIDEO_UNSUPPORTED)
    errorCode in NETWORK_CODES -> PlayerFailure.Fatal("No connection to the server")
    else -> PlayerFailure.Fatal(MSG_VIDEO_FAILED)
}

/** The HTTP status of the first `InvalidResponseCodeException` in [error]'s cause chain. */
fun httpStatusOf(error: Throwable): Int? =
    generateSequence(error) { it.cause }
        .take(10)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode
