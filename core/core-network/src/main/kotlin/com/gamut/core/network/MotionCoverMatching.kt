package com.gamut.core.network

import com.gamut.core.common.TextMatch

/*
 * Matching shared by every motion cover source.
 *
 * Each catalogue answers a free-text search with plausible wrong records (a single, a deluxe edition, a
 * tribute album), and a wrong loop behind the sleeve is worse than none. So a source never takes "the first
 * result": it asks which candidates are really this release, ranks them, and tries them in that order.
 */

/** "Starboy - Single" and "Starboy - EP" both reduce to "starboy": the suffix catalogues add to a short release. */
internal fun albumKey(name: String): String =
    TextMatch
        .norm(name)
        .removeSuffix(" single")
        .removeSuffix(" ep")
        .trim()

/**
 * Whether [got] could be the release called [wanted]. The names must be equal or one must start with the
 * other, so "(Deluxe)" and "(3am Edition)" still count. That is loose on purpose; [isExactAlbumName] is what
 * keeps the loose matches from outranking the real one.
 */
internal fun albumNameMatches(
    wanted: String?,
    got: String,
): Boolean {
    val w = albumKey(wanted.orEmpty())
    val g = albumKey(got)
    if (w.length < 2 || g.length < 2) return false
    return w == g || w.startsWith(g) || g.startsWith(w)
}

/** The same release name once "- Single" / "- EP" are ignored. */
internal fun isExactAlbumName(
    wanted: String?,
    got: String,
): Boolean = albumKey(wanted.orEmpty()) == albumKey(got)

/** Same lead artist: either name contains the other, so "The Weeknd" matches "The Weeknd & Daft Punk". */
internal fun artistMatches(
    wantedArtist: String,
    candidateArtist: String,
): Boolean {
    val wanted = TextMatch.primaryArtist(wantedArtist)
    val got = TextMatch.norm(candidateArtist)
    return wanted.isNotBlank() && got.isNotBlank() && (got.contains(wanted) || wanted.contains(got))
}

/** [artistMatches] against any one of several credited names (Tidal credits each artist separately). */
internal fun artistMatchesAny(
    wantedArtist: String,
    candidates: List<String>,
): Boolean = candidates.any { artistMatches(wantedArtist, it) }

/**
 * The [candidates] that are really the release [wantedAlbum] by [wantedArtist], best first.
 *
 * An exact name comes before a prefix match, so the album "Starboy" is tried before "Starboy (feat. Daft
 * Punk) - Single", which also matches by prefix but ships no video. Among equals, a candidate already known to
 * carry a video goes first (it saves a request), and otherwise the catalogue's own order is kept.
 */
internal fun <T> rankAlbumCandidates(
    wantedAlbum: String?,
    wantedArtist: String,
    candidates: List<T>,
    name: (T) -> String,
    artists: (T) -> List<String>,
    hasVideo: (T) -> Boolean = { false },
): List<T> =
    candidates
        .filter { albumNameMatches(wantedAlbum, name(it)) && artistMatchesAny(wantedArtist, artists(it)) }
        .sortedWith(
            compareBy<T>(
                { !isExactAlbumName(wantedAlbum, name(it)) },
                { !hasVideo(it) },
            ),
        )

private val TITLE_FEATURING =
    Regex("""\s*[(\[]\s*(?:feat|ft|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

/**
 * A track title reduced for comparing with a catalogue's. Players tag "Starboy (feat. Daft Punk)" where Tidal and
 * Apple file the song as "Starboy" and credit the guest on the artist line, so an exact comparison of the two
 * would never agree. Only the featured credit is dropped; "(Remix)" and "(Live)" still tell recordings apart.
 */
internal fun titleKey(title: String): String = TextMatch.norm(title.replace(TITLE_FEATURING, " "))

private val SEARCH_NOISE =
    Regex(
        """\[[^]]*]|\((?:official|lyrics?|audio|video|visualizer|hd|hq)[^)]*\)|\s+-\s+topic$""",
        RegexOption.IGNORE_CASE,
    )

/**
 * A title, album or artist as it should go into a catalogue search. YouTube Music tags titles with
 * "(Official Video)" or "[4K]" and names auto-generated channels "Artist - Topic"; none of that exists in a
 * catalogue, and searching with it finds nothing. For the query only; matching has its own normalising.
 */
internal fun cleanSearchTerm(value: String): String =
    value
        .replace(SEARCH_NOISE, " ")
        .replace(Regex("\\s+"), " ")
        .trim()
