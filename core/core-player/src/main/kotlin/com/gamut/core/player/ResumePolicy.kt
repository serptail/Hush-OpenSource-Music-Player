package com.gamut.core.player

import com.gamut.core.model.Track

/** What the audio engine is holding, as far as a play press cares. */
internal enum class EngineHold {
    /** Nothing prepared for this song: idle, released, or holding a different one. */
    NONE,

    /** The song finished playing. */
    ENDED,

    /** The song is loaded and can be played from where it stopped. */
    READY,
}

/** What a play press has to know about the player, gathered in one place so the choice itself can be tested. */
internal data class ResumeInput(
    /** A start of this very song is already running and will play when it is ready. */
    val startUnderway: Boolean,
    /** This song stopped on an error or a lost connection and is waiting to be picked up again. */
    val needsRecovery: Boolean,
    /** The engine was handed this song's stream in this process. False after a restart or a queue swap. */
    val loadedThisSong: Boolean,
    val casting: Boolean,
    val engine: EngineHold,
    /** How long playback has been stopped, 0 while it is playing or unknown. */
    val pausedForMs: Long,
)

internal enum class ResumeAction {
    /** Do nothing, the start in flight does the job. A second press must not restart it from zero. */
    KEEP_STARTING,

    /** Reload from the saved spot with a fresh stream, after an error or a lost connection. */
    RECOVER,

    /** Reload with a fresh stream from where it stopped: the old one is gone, finished, or likely expired. */
    REFRESH_STREAM,

    /** Play the song again from its start, because it had finished. */
    RESTART,

    /** The engine never got this song: resolve a stream and start from the remembered position. */
    LOAD,

    /** The loaded stream is good: just play. */
    PLAY,
}

internal object ResumePolicy {
    /**
     * Stream links expire. After this long stopped the old link is not trusted, and a new one is asked for before play
     * rather than after it has already failed in the listener's ear.
     */
    const val STALE_STREAM_AFTER_MS = 20 * 60_000L

    fun decide(input: ResumeInput): ResumeAction =
        when {
            input.startUnderway -> ResumeAction.KEEP_STARTING
            input.needsRecovery -> ResumeAction.RECOVER
            !input.loadedThisSong -> ResumeAction.LOAD
            input.casting -> ResumeAction.PLAY
            input.engine == EngineHold.ENDED -> ResumeAction.RESTART
            input.engine == EngineHold.NONE -> ResumeAction.REFRESH_STREAM
            input.pausedForMs >= STALE_STREAM_AFTER_MS -> ResumeAction.REFRESH_STREAM
            else -> ResumeAction.PLAY
        }
}

/** A song a play press would start, and where in it. */
internal data class ResumeTarget(
    val track: Track,
    val positionMs: Long,
)
