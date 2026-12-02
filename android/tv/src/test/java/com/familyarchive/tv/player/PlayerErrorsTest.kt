package com.familyarchive.tv.player

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.familyarchive.tv.net.RequestError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PlayerErrorsTest {
    @Test
    fun expiredUrlIsRefreshedOnceThenFatal() {
        val code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

        assertEquals(PlayerFailure.RefreshUrl, classifyPlayerError(code, 403, urlRefreshed = false))
        assertEquals(PlayerFailure.Fatal(VideoError.Failed), classifyPlayerError(code, 403, urlRefreshed = true))
        assertEquals(PlayerFailure.Fatal(VideoError.Failed), classifyPlayerError(code, 404, urlRefreshed = false))
    }

    @Test
    fun decoderAndNetworkErrorsGetTheirOwnMessages() {
        assertEquals(
            PlayerFailure.Fatal(VideoError.Unsupported),
            classifyPlayerError(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, null, false),
        )
        assertEquals(
            PlayerFailure.Fatal(VideoError.Unsupported),
            classifyPlayerError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null, false),
        )
        assertEquals(
            PlayerFailure.Fatal(VideoError.Request(RequestError.Offline)),
            classifyPlayerError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null, false),
        )
    }

    @Test
    fun httpStatusIsFoundInTheCauseChain() {
        val http = HttpDataSource.InvalidResponseCodeException(
            403, "Forbidden", null, emptyMap(), DataSpec(Uri.parse("https://s3.example/v.mp4")), ByteArray(0),
        )
        val wrapped = PlaybackException("source error", IOException(http), PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)

        assertEquals(403, httpStatusOf(wrapped))
        assertNull(httpStatusOf(PlaybackException("x", null, PlaybackException.ERROR_CODE_DECODING_FAILED)))
    }
}
