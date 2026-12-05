package com.gamut.core.player.auto

import com.gamut.core.model.Track
import kotlin.random.Random

object AutoQueues {
    /** A random order of [tracks]. The queue starts at its first song, so "shuffle" never lands mid-list. */
    fun shuffled(
        tracks: List<Track>,
        random: Random = Random.Default,
    ): List<Track> = tracks.shuffled(random)
}

object AutoArt {
    /**
     * Only artwork a car can fetch. An app-private `file:` path or a `content:` URI of this app means nothing to the head
     * unit, and an empty tile is better than a failed load.
     */
    fun reachable(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        val lower = trimmed.lowercase()
        return trimmed.takeIf { lower.startsWith("https://") || lower.startsWith("http://") }
    }

    /** A grid of cards only reads well when most of them have a picture. */
    fun gridWorthy(covers: List<String?>): Boolean {
        if (covers.size < 2) return false
        return covers.count { reachable(it) != null } * 2 >= covers.size
    }
}
