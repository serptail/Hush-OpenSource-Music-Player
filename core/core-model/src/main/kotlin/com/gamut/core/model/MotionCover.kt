package com.gamut.core.model

/**
 * The looping video some releases ship in place of their still sleeve.
 *
 * Always silent and always loops; the still cover ([Track.albumArtUrl]) stays the fallback and the picture shown
 * until the first frame is up.
 */
data class MotionCover(
    /** An HLS (or MP4) playlist URL for the square loop (the tall one when the release has no square). */
    val videoUrl: String,
    /** The tall (3:4) loop, when the release has one; the full-bleed banners crop it far less than a square. */
    val tallUrl: String? = null,
) {
    /** The loop that suits the frame: the tall one for a banner, the square one for a sleeve. */
    fun urlFor(preferTall: Boolean): String = if (preferTall) tallUrl ?: videoUrl else videoUrl
}

/** Finds the motion cover for a track's release, or null when the release has none (or the feature is off). */
fun interface MotionCoverProvider {
    suspend fun resolve(track: Track): MotionCover?
}
