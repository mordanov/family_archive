package com.familyarchive.tv.player

const val MSG_VIDEO_UNSUPPORTED = "This video format isn't supported on this TV"
const val MSG_VIDEO_FAILED = "Cannot play this video"

/** What the player does about a playback error (see `classifyPlayerError`). */
sealed interface PlayerFailure {
    /** S3 rejected the presigned URL (expired): fetch a new one and continue from the same position. */
    data object RefreshUrl : PlayerFailure

    /** Stop and show [message]; Back still closes the player. */
    data class Fatal(val message: String) : PlayerFailure
}
