package com.gamut.feature.search

import com.gamut.core.model.Track

/** Rows each playlist request asks for. The first one also decides how quickly playback can start. */
internal const val PLAYLIST_PAGE = 100

/** The most songs a playlist adds to the queue, so a playlist of tens of thousands cannot flood it. */
internal const val PLAYLIST_MAX_TRACKS = 2_000

/**
 * The rules for playing a whole playlist: the first page starts playback, the rest are read in the background and
 * appended to the queue. These are the decisions that loop makes, kept apart from the player and the network so
 * they can be tested.
 */
internal object PlaylistQueue {
    /** How many rows to ask for at [index], never reaching past [maxTracks]. */
    fun limitFor(
        index: Int,
        maxTracks: Int = PLAYLIST_MAX_TRACKS,
    ): Int = (maxTracks - index).coerceIn(0, PLAYLIST_PAGE)

    /**
     * Where the next request starts, or null when the playlist has been read to its end. [index] is where the page
     * just read started and [rawCount] how many rows it held. The position moves by what the catalogue actually
     * returned, never by what was asked for, so a catalogue that caps pages below [PLAYLIST_PAGE] is still read
     * to the end; a short page alone does not mean the end. The end is an empty page, the playlist's own
     * song count when it is known ([knownTotal] above zero), or [maxTracks].
     */
    fun nextIndex(
        index: Int,
        rawCount: Int,
        knownTotal: Int,
        maxTracks: Int = PLAYLIST_MAX_TRACKS,
    ): Int? {
        if (rawCount <= 0) return null
        val next = index + rawCount
        if (knownTotal > 0 && next >= knownTotal) return null
        if (next >= maxTracks) return null
        return next
    }

    /** The songs of [page] worth appending: not queued already, and no repeats within the page. */
    fun fresh(
        page: List<Track>,
        queuedIsrcs: Set<String>,
    ): List<Track> {
        val seen = HashSet<String>()
        return page.filter { it.isrc !in queuedIsrcs && seen.add(it.isrc) }
    }

    /**
     * True while the queue still holds every song of [anchor] (the first page), which is how the loop knows it is
     * still this playlist's queue: when the listener starts something else the queue is replaced and the rest is
     * not appended to it. Shuffle reorders a queue but never removes songs, so a set check is the right one.
     */
    fun holds(
        queueIsrcs: Collection<String>,
        anchor: Set<String>,
    ): Boolean = anchor.isNotEmpty() && queueIsrcs.toHashSet().containsAll(anchor)
}
