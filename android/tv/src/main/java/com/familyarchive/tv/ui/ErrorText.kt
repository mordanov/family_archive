package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.familyarchive.tv.R
import com.familyarchive.tv.net.RequestError
import com.familyarchive.tv.player.VideoError

/** A short, user-facing description of a failed request. */
@Composable
fun RequestError.text(): String = when (this) {
    RequestError.Forbidden -> stringResource(R.string.error_forbidden)
    is RequestError.Server -> stringResource(R.string.error_server, code)
    RequestError.Offline -> stringResource(R.string.error_offline)
    RequestError.InvalidAddress -> stringResource(R.string.error_invalid_address)
    is RequestError.Other -> detail
}

@Composable
fun VideoError.text(): String = when (this) {
    VideoError.Unsupported -> stringResource(R.string.video_unsupported)
    VideoError.Failed -> stringResource(R.string.video_failed)
    is VideoError.Request -> error.text()
}
