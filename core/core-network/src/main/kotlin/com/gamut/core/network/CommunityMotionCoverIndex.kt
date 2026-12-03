package com.gamut.core.network

import com.gamut.core.common.TextMatch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * The community motion cover index: a hand-kept list of "this song has this loop", published as one JSON file.
 *
 * Apple and Tidal only have a loop where a label made one, which is a thin slice of anything older or smaller. A
 * person matching a clip to a song fills some of that gap. Everything here is plain functions over parsed JSON so
 * it can be tested on the JVM; [CommunityMotionCoverSource] fetches the file and calls into this.
 */

/** One line of the index: a clip somebody matched to a song. [album] is empty when the contributor didn't say. */
internal data class CommunityEntry(
    val song: String,
    val artist: String,
    val album: String,
    val url: String,
)

/**
 * The usable lines of an index shaped `{"items": [{"song", "artist", "album", "url"}]}`.
 *
 * The file is written by strangers, so a line is judged on its own: one missing its song or artist, or whose clip
 * isn't an https URL, is dropped without costing the lines around it.
 */
internal fun parseCommunityIndex(root: JsonElement?): List<CommunityEntry> {
    val items = (root as? JsonObject)?.get("items") as? JsonArray ?: return emptyList()
    return items.mapNotNull { element ->
        val line = element as? JsonObject ?: return@mapNotNull null
        CommunityEntry(
            song = line.field("song") ?: return@mapNotNull null,
            artist = line.field("artist") ?: return@mapNotNull null,
            album = line.field("album").orEmpty(),
            url = line.field("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null,
        )
    }
}

private fun JsonObject.field(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** A contained title ("Starboy" inside "Starboy Reprise") only counts when the shorter side is at least this long. */
private const val MIN_CONTAINED_TITLE = 4

/**
 * The entry that is this track, or null.
 *
 * The lead artist must agree. Among that artist's entries the best song match wins: an identical title beats one that
 * merely contains the other, and the same release beats an unknown one. When both sides name a release and they
 * disagree the entry is dropped, since a different release usually means a different recording. A "(Remix)" or
 * "(Live)" on only one side is dropped for the same reason.
 *
 * With no entry for the song itself, a clip filed under the same release still belongs behind it, because a loop
 * belongs to the release rather than to one of its tracks. That fallback needs the release names to be identical.
 */
internal fun pickCommunityEntry(
    entries: List<CommunityEntry>,
    title: String,
    artist: String,
    album: String?,
): CommunityEntry? {
    val wantTitle = titleKey(title)
    val wantAlbum = album?.takeIf { it.isNotBlank() }
    val sameArtist = entries.filter { artistMatches(artist, it.artist) }

    var best: CommunityEntry? = null
    var bestScore = 0
    for (entry in sameArtist) {
        val score = songScore(wantTitle, wantAlbum, entry)
        if (score > bestScore) {
            best = entry
            bestScore = score
        }
    }
    if (best != null) return best

    if (wantAlbum == null) return null
    return sameArtist.firstOrNull { it.album.isNotBlank() && isExactAlbumName(wantAlbum, it.album) }
}

/** 0 when [entry] is not this song; otherwise higher the better it fits. */
private fun songScore(
    wantTitle: String,
    wantAlbum: String?,
    entry: CommunityEntry,
): Int {
    val song = titleKey(entry.song)
    val titleScore =
        when {
            song.isBlank() || wantTitle.isBlank() -> 0
            song == wantTitle -> 2
            minOf(song.length, wantTitle.length) >= MIN_CONTAINED_TITLE &&
                (containsWords(song, wantTitle) || containsWords(wantTitle, song)) &&
                derivativeTags(song) == derivativeTags(wantTitle) -> 1
            else -> 0
        }
    if (titleScore == 0) return 0

    val albumScore =
        when {
            wantAlbum == null || entry.album.isBlank() -> 0
            isExactAlbumName(wantAlbum, entry.album) -> 2
            albumNameMatches(wantAlbum, entry.album) -> 1
            else -> return 0
        }
    return titleScore * 10 + albumScore
}

/** Whole-word containment, so "love" is not found inside "glove". Both sides are already space-normalised. */
private fun containsWords(
    haystack: String,
    needle: String,
): Boolean = " $haystack ".contains(" $needle ")

/** The remix/live/karaoke style markers in a title; two titles that differ in these are different recordings. */
private fun derivativeTags(key: String): Set<String> = TextMatch.toks(key) intersect TextMatch.DERIVATIVE
