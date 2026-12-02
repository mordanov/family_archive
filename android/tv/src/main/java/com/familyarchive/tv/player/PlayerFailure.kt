package com.familyarchive.tv.player

import com.familyarchive.tv.net.RequestError

/** Why a video cannot be shown. */
sealed interface VideoError {
    data object Unsupported : VideoError
    data object Failed : VideoError
    data class Request(val error: RequestError) : VideoError
}

/** What the player does about a playback error (see `classifyPlayerError`). */
sealed interface PlayerFailure {
    /** S3 rejected the presigned URL (expired): fetch a new one and continue from the same position. */
    data object RefreshUrl : PlayerFailure

    /** Stop and show [error]; Back still closes the player. */
    data class Fatal(val error: VideoError) : PlayerFailure
}
