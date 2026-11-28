package com.gamut.core.player

import android.content.Context
import android.util.Log
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A small, silent, looping video player for a motion cover.
 *
 * Unlike [VideoSyncPlayer] it has no clock to follow: it just loops. It is capped at a size a cover can use and
 * buffers little, since the clip is a few seconds long and sits in a ~360 dp square.
 */
class LoopingCoverPlayer(
    context: Context,
) {
    private val exo: ExoPlayer =
        ExoPlayer
            .Builder(context.applicationContext)
            .setLoadControl(
                DefaultLoadControl
                    .Builder()
                    .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, PLAYBACK_BUFFER_MS, REBUFFER_MS)
                    .build(),
            ).build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters =
                    trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .setMaxVideoSize(MAX_SIDE_PX, MAX_SIDE_PX)
                        .build()
            }

    private val renderedFlow = MutableStateFlow(false)

    /** True once a frame of the current clip is on the surface. */
    val rendered: StateFlow<Boolean> = renderedFlow

    private val aspectFlow = MutableStateFlow(1f)

    /** Display aspect (width / height) of the clip; 1 (square) until the decoder reports it. */
    val videoAspect: StateFlow<Float> = aspectFlow

    private val failedFlow = MutableStateFlow(false)

    /** True after a playback error; the owner should drop the video and keep the still. */
    val failed: StateFlow<Boolean> = failedFlow

    private var attached: TextureView? = null
    private var released = false
    private var wantPlay = false

    private val listener =
        object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = videoSize.width * videoSize.pixelWidthHeightRatio
                if (w.isFinite() && w > 0f && videoSize.height > 0) aspectFlow.value = w / videoSize.height
            }

            override fun onRenderedFirstFrame() {
                renderedFlow.value = true
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "motion cover failed: ${error.errorCodeName} ${error.cause?.message}")
                renderedFlow.value = false
                failedFlow.value = true
            }
        }

    init {
        exo.addListener(listener)
    }

    fun attach(view: TextureView) {
        if (released) return
        attached = view
        exo.setVideoTextureView(view)
    }

    fun detach(view: TextureView) {
        if (released || attached !== view) return
        attached = null
        exo.clearVideoTextureView(view)
        renderedFlow.value = false
    }

    fun load(url: String) {
        if (released) return
        renderedFlow.value = false
        failedFlow.value = false
        exo.setMediaItem(MediaItem.fromUri(url))
        exo.prepare()
        exo.playWhenReady = wantPlay
    }

    /** Plays while the song plays and the page is on screen; holds the current frame otherwise. */
    fun setPlaying(playing: Boolean) {
        if (released) return
        wantPlay = playing
        exo.playWhenReady = playing
    }

    fun release() {
        if (released) return
        released = true
        exo.removeListener(listener)
        attached?.let { exo.clearVideoTextureView(it) }
        attached = null
        exo.release()
    }

    private companion object {
        const val TAG = "GamutMotionCover"
        const val MAX_SIDE_PX = 1080
        const val MIN_BUFFER_MS = 2_000
        const val MAX_BUFFER_MS = 6_000
        const val PLAYBACK_BUFFER_MS = 1_000
        const val REBUFFER_MS = 1_500
    }
}
