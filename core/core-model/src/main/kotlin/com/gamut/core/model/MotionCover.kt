package com.gamut.core.model

/**
 * The looping video some releases ship in place of their still sleeve.
 *
 * Always silent and always loops; the still cover ([Track.albumArtUrl]) stays the fallback and the picture shown
 * until the first frame is up.
 */
data class MotionCover(
    /** An HLS (or MP4) playlist URL for a square loop. */
    val videoUrl: String,
)

/** Finds the motion cover for a track's release, or null when the release has none (or the feature is off). */
fun interface MotionCoverProvider {
    suspend fun resolve(track: Track): MotionCover?
}
