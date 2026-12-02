package com.familyarchive.tv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.net.requestError
import com.familyarchive.tv.viewer.StreamUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** ◀ ▶ jump this far. */
const val SEEK_MS = 10_000L

/** While playing, the position is saved this often (and always on exit). */
const val SAVE_EVERY_MS = 10_000L

/**
 * One video on screen: the ExoPlayer, its resume position and the expired-URL retry.
 * [uiScope] = the screen's coroutine scope; [appScope] outlives the screen so the last save on exit completes.
 */
@OptIn(UnstableApi::class)
class VideoSession(
    context: Context,
    http: OkHttpClient,
    private val file: FileDto,
    private val streamUrls: StreamUrls,
    private val positions: PlaybackPositions,
    private val uiScope: CoroutineScope,
    private val appScope: CoroutineScope,
) {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http)))
        .setSeekBackIncrementMs(SEEK_MS)
        .setSeekForwardIncrementMs(SEEK_MS)
        .build()

    /** A fatal error to show instead of the video; null while all is well. */
    var error by mutableStateOf<VideoError?>(null)
        private set

    var isPlaying by mutableStateOf(false)
        private set

    // Only save once the video really played: an error before READY must not overwrite the old position.
    private var started = false

    // At most one fresh URL per failure; reset when playback works again.
    private var urlRefreshed = false

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    started = true
                    urlRefreshed = false
                }
                Player.STATE_ENDED -> {
                    started = false
                    appScope.launch { positions.clear(file.id) }
                }
            }
        }

        override fun onPlayerError(e: PlaybackException) {
            when (val failure = classifyPlayerError(e.errorCode, httpStatusOf(e), urlRefreshed)) {
                PlayerFailure.RefreshUrl -> refreshUrl()
                is PlayerFailure.Fatal -> error = failure.error
            }
        }
    }

    init {
        player.addListener(listener)
    }

    /** Fetches the URL and starts playing at the saved position; returns that position (null = from the start). */
    suspend fun start(): Long? {
        val resumeAt = positions.resumeAt(file.id)
        try {
            play(streamUrls.forFile(file.id), resumeAt ?: 0L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = VideoError.Request(requestError(e))
        }
        return resumeAt
    }

    fun togglePlayPause() {
        player.playWhenReady = !player.playWhenReady
    }

    /** Remembers the current position (only after the video actually started). */
    fun save() {
        if (!started) return
        val position = player.currentPosition
        val duration = player.duration
        appScope.launch { positions.save(file.id, position, duration) }
    }

    /** Saves the position and frees the decoder; the session is unusable afterwards. */
    fun release() {
        save()
        player.removeListener(listener)
        player.release()
    }

    private fun play(url: String, positionMs: Long) {
        player.setMediaItem(MediaItem.fromUri(url), positionMs)
        player.prepare()
        player.playWhenReady = true
    }

    /** The presigned URL expired mid-playback (S3 answered 403): get a new one and continue where it stopped. */
    private fun refreshUrl() {
        urlRefreshed = true
        val position = player.currentPosition
        streamUrls.invalidate(file.id)
        uiScope.launch {
            try {
                play(streamUrls.forFile(file.id), position)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = VideoError.Request(requestError(e))
            }
        }
    }
}
