package com.gamut.core.cast

/** A Cast receiver found on the network. */
data class CastDevice(
    val id: String,
    val name: String,
    val description: String?,
    val selected: Boolean,
    val connecting: Boolean,
)

sealed interface CastState {
    /** Cast is not usable: not started yet, or this device has no Google Play services. */
    data object Unavailable : CastState

    /** Cast works and nothing is connected. */
    data object Ready : CastState

    data class Connecting(
        val deviceName: String?,
    ) : CastState

    data class Connected(
        val deviceName: String,
        /** The receiver's volume, 0..1. */
        val volume: Float,
    ) : CastState
}

/** A track to play on the receiver. [url] may be http(s), or a `file:` / `content:` Uri that only this phone can open. */
data class CastItem(
    /** Echoed back in [RemoteStatus.itemId], so updates about a track that was already replaced can be told apart. */
    val id: String,
    val url: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long,
)

enum class RemoteState { IDLE, BUFFERING, PLAYING, PAUSED }

data class RemoteStatus(
    val itemId: String? = null,
    val state: RemoteState = RemoteState.IDLE,
    val positionMs: Long = 0L,
    /** What the receiver reports, or what [CastItem.durationMs] said while the receiver has not told yet. */
    val durationMs: Long = 0L,
)

sealed interface CastEvent {
    /** The receiver played [id] to its end. */
    data class ItemFinished(
        val id: String,
    ) : CastEvent

    /** The receiver could not play [id]. */
    data class ItemFailed(
        val id: String,
    ) : CastEvent

    /**
     * The session is gone. [last] is the receiver's state taken just before it went, so playback can carry on from the
     * same spot on the phone. [switching] is true when the user picked another device: a new session follows.
     */
    data class Disconnected(
        val last: RemoteStatus,
        val byUser: Boolean,
        val switching: Boolean,
    ) : CastEvent
}
