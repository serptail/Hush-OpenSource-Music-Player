package com.gamut.onboarding.importer

data class ImportTrack(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long? = null,
)

data class ImportPlaylist(
    val name: String,
    val tracks: List<ImportTrack>,
    /** Entries the source listed but that couldn't be read as songs (removed or greyed-out videos, repeats on a page). */
    val skipped: Int = 0,
)

data class ImportLibrary(
    val playlists: List<ImportPlaylist>,
    val liked: List<ImportTrack>,
) {
    val trackCount: Int get() = playlists.sumOf { it.tracks.size } + liked.size
    val isEmpty: Boolean get() = trackCount == 0
}

enum class MissReason {
    /** The catalog was searched properly and has no trustworthy match. */
    NotFound,

    /** The search itself kept failing (offline, rate limited), so the song was never really checked. */
    CouldntCheck,
}

/** A song the importer read but couldn't find a match for, and the playlist it was in (null for liked songs). */
data class MissedTrack(
    val title: String,
    val artist: String,
    val playlist: String? = null,
    val reason: MissReason = MissReason.NotFound,
)
