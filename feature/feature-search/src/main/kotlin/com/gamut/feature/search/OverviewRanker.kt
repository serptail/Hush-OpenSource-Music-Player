package com.gamut.feature.search

import com.gamut.core.common.TrackIdentity
import com.gamut.core.model.Track
import kotlin.math.ln

internal data class ArtistEntry(
    val id: Long,
    val name: String,
    val imageUrl: String?,
    val fans: Long,
)

internal data class AlbumEntry(
    val id: Long,
    val title: String,
    val artist: String,
    val imageUrl: String?,
    val year: String?,
    /** "album", "single", "ep", ... as the catalogue says; null when it does not. */
    val kind: String?,
)

internal data class PlaylistEntry(
    val id: Long,
    val title: String,
    val imageUrl: String?,
    val trackCount: Int,
)

/** The one result shown big above the sections. */
internal sealed interface TopResult {
    val confidence: Double

    data class OfArtist(val hit: ArtistEntry, override val confidence: Double) : TopResult

    data class OfSong(val track: Track, override val confidence: Double) : TopResult

    data class OfAlbum(val hit: AlbumEntry, override val confidence: Double) : TopResult

    data class OfPlaylist(val hit: PlaylistEntry, override val confidence: Double) : TopResult
}

/** Everything the search screen shows for one query. Sections fill in as each source answers. */
internal data class SearchOverview(
    val intent: QueryIntent = QueryIntent.EMPTY,
    val top: TopResult? = null,
    val songs: List<Track> = emptyList(),
    val artists: List<ArtistEntry> = emptyList(),
    val albums: List<AlbumEntry> = emptyList(),
    val playlists: List<PlaylistEntry> = emptyList(),
    val isFinal: Boolean = false,
) {
    val isEmpty: Boolean get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()
}

/** One section's list as it grows page by page. */
internal data class PagedList<T>(
    val items: List<T> = emptyList(),
    /** Where the next request starts (the catalogue's `index`). */
    val nextIndex: Int = 0,
    val exhausted: Boolean = false,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

internal object OverviewRanker {
    const val MIN_TOP_CONFIDENCE = 0.45
    const val SECTION_PREVIEW = 6
    const val MAX_PER_ARTIST_HEAD = 3
    private const val HEAD = 12

    private fun popularity(
        value: Long,
        ceiling: Double,
    ): Double = (ln(1.0 + value.coerceAtLeast(0L)) / ln(1.0 + ceiling)).coerceIn(0.0, 1.0)

    // ---- artists -------------------------------------------------------------------------------------------

    fun rankArtists(
        intent: QueryIntent,
        hits: List<ArtistEntry>,
    ): List<ArtistEntry> {
        val q = intent.fields[Field.ARTIST] ?: intent.text
        if (q.isBlank()) return hits.distinctBy { TrackIdentity.fold(it.name) }.sortedByDescending { it.fans }
        return hits
            .distinctBy { TrackIdentity.fold(it.name) }
            .map { it to artistScore(q, it) }
            .filter { it.second >= 0.30 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun artistScore(
        q: String,
        hit: ArtistEntry,
    ): Double = FuzzyScore.score(q, hit.name) * (0.80 + 0.20 * popularity(hit.fans, 50_000_000.0))

    // ---- albums --------------------------------------------------------------------------------------------

    private val EDITION_WORDS = setOf("deluxe", "edition", "remastered", "expanded", "anniversary", "bonus", "version", "explicit")

    fun rankAlbums(
        intent: QueryIntent,
        hits: List<AlbumEntry>,
        knownArtists: List<ArtistEntry> = emptyList(),
    ): List<AlbumEntry> {
        val q = intent.fields[Field.ALBUM] ?: intent.text
        if (q.isBlank()) return hits.distinctBy { it.id }
        val artistKeys = knownArtists.take(2).map { TrackIdentity.fold(it.name) }.toSet()
        val scored =
            hits
                .distinctBy { it.id }
                .map { a ->
                    val byTitle = FuzzyScore.score(q, a.title)
                    val byBoth = FuzzyScore.score(q, "${a.title} ${a.artist}") * 0.97
                    var s = maxOf(byTitle, byBoth)
                    // "weeknd" should surface the Weeknd's albums, not only albums with "weeknd" in the title.
                    if (TrackIdentity.fold(a.artist) in artistKeys) s = maxOf(s, 0.55)
                    if (a.kind.equals("album", ignoreCase = true)) s += 0.03
                    if (TextEdition.isEdition(a.title)) s -= 0.04
                    a to s
                }.filter { it.second >= 0.30 }
        // The same album often comes back once per edition; keep the best-scoring (plain) one.
        return scored
            .sortedByDescending { it.second }
            .distinctBy { TrackIdentity.fold(TextEdition.strip(it.first.title)) + "|" + TrackIdentity.fold(it.first.artist) }
            .map { it.first }
    }

    private object TextEdition {
        private val BRACKET = Regex("[(\\[][^)\\]]*[)\\]]")

        fun isEdition(title: String): Boolean = BRACKET.findAll(title).any { m -> FuzzyScore.words(TrackIdentity.fold(m.value)).any { it in EDITION_WORDS } }

        fun strip(title: String): String = title.replace(BRACKET, " ").replace(WHITESPACE_RUN, " ").trim()
    }

    // ---- playlists -----------------------------------------------------------------------------------------

    fun rankPlaylists(
        intent: QueryIntent,
        hits: List<PlaylistEntry>,
    ): List<PlaylistEntry> {
        val q = intent.fields[Field.PLAYLIST] ?: intent.text
        val vibeTerms = intent.allVibes.flatMap { it.expansions + it.label } + intent.allGenres.map { it.label }
        return hits
            .distinctBy { it.id }
            .filter { it.trackCount >= 5 }
            .map { p ->
                val byText = if (q.isBlank()) 0.0 else FuzzyScore.score(q, p.title)
                val byVibe = vibeTerms.maxOfOrNull { FuzzyScore.score(it, p.title) } ?: 0.0
                val size = (ln(1.0 + p.trackCount) / ln(1.0 + 100.0)).coerceIn(0.0, 1.0)
                p to (maxOf(byText, byVibe * 0.9) * 0.85 + size * 0.15)
            }.filter { it.second >= 0.25 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    // ---- songs ---------------------------------------------------------------------------------------------

    /**
     * Keeps the order [SearchRanking.rank] decided but stops one artist from owning the top of the list:
     * after [perArtist] songs by the same artist inside the first [HEAD] rows, the rest of that artist's songs
     * wait until the other artists have had their turn. Nothing is dropped, only deferred.
     */
    fun diversify(
        tracks: List<Track>,
        perArtist: Int = MAX_PER_ARTIST_HEAD,
    ): List<Track> {
        val head = ArrayList<Track>()
        val deferred = ArrayList<Track>()
        val counts = HashMap<String, Int>()
        for (t in tracks) {
            val key = com.gamut.core.common.TextMatch.primaryArtist(t.artist)
            val n = counts[key] ?: 0
            if (head.size < HEAD && n >= perArtist) {
                deferred += t
            } else {
                head += t
                counts[key] = n + 1
            }
        }
        return head + deferred
    }

    /**
     * Songs that belong to the query without containing its words: the matched artist's best-known tracks, the
     * genre chart, vibe playlists' tracks. They go after the direct matches, never between them.
     */
    fun withRelated(
        direct: List<Track>,
        related: List<Track>,
    ): List<Track> {
        val seen = HashSet<String>()
        return (direct + related).filter { seen.add(TrackIdentity.key(it.title, it.artist)) }
    }

    // ---- top result ----------------------------------------------------------------------------------------

    fun pickTop(
        intent: QueryIntent,
        songs: List<Track>,
        artists: List<ArtistEntry>,
        albums: List<AlbumEntry>,
        playlists: List<PlaylistEntry>,
    ): TopResult? {
        val q = intent.text.ifBlank { intent.searchText }
        if (q.isBlank()) {
            // A pure mood or genre query: the best playlist for it is the answer.
            val p = playlists.firstOrNull() ?: return null
            return TopResult.OfPlaylist(p, 0.6)
        }
        val candidates = ArrayList<TopResult>()

        artists.firstOrNull()?.let { a ->
            val conf = SearchRanking.artistConfidence(q, a.name, a.fans, songs)
            // artistConfidence is strict by design (it guards the artist card); lift an exact name to a clear win.
            val fuzzy = FuzzyScore.score(q, a.name)
            val score = if (fuzzy >= 0.97 && popularity(a.fans, 50_000_000.0) >= 0.3) maxOf(conf, 0.92) else conf
            candidates += TopResult.OfArtist(a, score)
        }
        songs.firstOrNull()?.let { s ->
            val byTitle = FuzzyScore.score(q, s.title)
            val byBoth = maxOf(FuzzyScore.score(q, "${s.title} ${s.artist}"), FuzzyScore.score(q, "${s.artist} ${s.title}"))
            candidates += TopResult.OfSong(s, maxOf(byTitle, byBoth) * 0.93)
        }
        albums.firstOrNull()?.let { a ->
            candidates += TopResult.OfAlbum(a, maxOf(FuzzyScore.score(q, a.title), FuzzyScore.score(q, "${a.title} ${a.artist}")) * 0.90)
        }
        if (intent.allVibes.isNotEmpty() || intent.allGenres.isNotEmpty()) {
            playlists.firstOrNull()?.let { p -> candidates += TopResult.OfPlaylist(p, FuzzyScore.score(q, p.title) * 0.8) }
        }
        return candidates.filter { it.confidence >= MIN_TOP_CONFIDENCE }.maxByOrNull { it.confidence }
    }

    // ---- paging --------------------------------------------------------------------------------------------

    /**
     * Appends a freshly ranked page behind the rows already on screen. Rows already shown never move, so the list
     * does not reshuffle under the finger while it is scrolled, and repeats are dropped. [rawCount] is how many rows
     * the catalogue returned for [requested]; a short page means there is nothing further.
     */
    fun <T> appendPage(
        current: PagedList<T>,
        incoming: List<T>,
        requested: Int,
        rawCount: Int,
        key: (T) -> String,
    ): PagedList<T> {
        val seen = current.items.mapTo(HashSet(), key)
        val fresh = incoming.filter { seen.add(key(it)) }
        return current.copy(
            items = current.items + fresh,
            nextIndex = current.nextIndex + requested,
            // Judged on what the catalogue returned, not on what survived ranking and de-duplication.
            exhausted = rawCount < requested,
            loading = false,
            failed = false,
        )
    }
}

private val WHITESPACE_RUN = Regex("\\s+")
