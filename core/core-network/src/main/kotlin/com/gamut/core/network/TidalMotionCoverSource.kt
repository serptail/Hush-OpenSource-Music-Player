package com.gamut.core.network

import android.util.Log
import com.gamut.core.model.MotionCover
import com.gamut.core.model.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Finds the square looping "video cover" an album ships on Tidal.
 *
 * Covers what Apple's catalogue has no motion artwork for, which is a lot of back catalogue. Asked through the
 * public search endpoint Tidal's own embeddable player uses, with that player's read-only token: an album
 * object carries a `videoCover` id, and the id expands to a fixed MP4 on Tidal's CDN. No account, no scraping.
 *
 * The album is searched first (the cover belongs to the album in Tidal's model, so that is one request and the
 * right record), and a track search is the fallback for tracks with no album name or whose album Tidal files
 * under a different name. Like [AppleMotionCoverSource], no match or no cover gives null and a network failure
 * throws.
 *
 * This is not a documented API. If Tidal changes it, this class and the parsing below are all that change.
 */
@Singleton
class TidalMotionCoverSource
    @Inject
    constructor(
        @Named("tidal") private val client: OkHttpClient,
    ) : MotionCoverSource {
        private val json = Json { ignoreUnknownKeys = true }

        /** Tidal's catalogue, and which albums have a cover, is regional; the device's own country when it has one. */
        private val countryCode: String by lazy {
            Locale
                .getDefault()
                .country
                .takeIf { it.length == 2 }
                ?.uppercase(Locale.ROOT) ?: "US"
        }

        override val name: String = "tidal"

        override suspend fun find(track: Track): MotionCover? {
            val artist = cleanSearchTerm(track.artist)
            val album = track.album?.let(::cleanSearchTerm)?.takeIf { it.isNotBlank() }

            if (album != null) {
                findByAlbum(track, artist, album)?.let { return it }
            }
            return findByTrack(track, artist)
        }

        private suspend fun findByAlbum(
            track: Track,
            artist: String,
            album: String,
        ): MotionCover? {
            val albums = parseTidalAlbums(search("$artist $album", "ALBUMS"))
            val ranked =
                rankAlbumCandidates(
                    wantedAlbum = album,
                    wantedArtist = track.artist,
                    candidates = albums,
                    name = { it.title },
                    artists = { it.artists },
                    hasVideo = { tidalVideoUrl(it.videoCover) != null },
                )
            val withCover = ranked.count { tidalVideoUrl(it.videoCover) != null }
            Log.d(TAG, "tidal albums for \"$artist $album\": ${albums.size} results, ${ranked.size} match, $withCover with a cover")
            if (albums.isNotEmpty() && ranked.isEmpty()) {
                // The usual reason for a miss that should have been a hit: what Tidal calls the release.
                Log.d(TAG, "tidal saw only: " + albums.joinToString { it.describe() })
            }
            return ranked
                .firstNotNullOfOrNull { tidalVideoUrl(it.videoCover) }
                ?.let { MotionCover(videoUrl = it) }
        }

        private suspend fun findByTrack(
            track: Track,
            artist: String,
        ): MotionCover? {
            val title = cleanSearchTerm(track.title)
            val tracks = parseTidalTracks(search("$artist $title", "TRACKS"))
            val wantedTitle = titleKey(title)
            val matching = tracks.filter { titleKey(it.title) == wantedTitle && artistMatchesAny(track.artist, it.artists) }
            val withCover = matching.count { tidalVideoUrl(it.album?.videoCover) != null }
            Log.d(TAG, "tidal tracks for \"$artist $title\": ${tracks.size} results, ${matching.size} match, $withCover with a cover")
            if (tracks.isNotEmpty() && matching.isEmpty()) {
                Log.d(TAG, "tidal saw only: " + tracks.joinToString { "\"${it.title}\" by ${it.artists.joinToString("/")}" })
            }
            return matching
                .asSequence()
                .mapNotNull { tidalVideoUrl(it.album?.videoCover) }
                .firstOrNull()
                ?.let { MotionCover(videoUrl = it) }
        }

        private suspend fun search(
            query: String,
            type: String,
        ): JsonElement? {
            val url =
                SEARCH
                    .toHttpUrl()
                    .newBuilder()
                    .addQueryParameter("query", query)
                    .addQueryParameter("types", type)
                    .addQueryParameter("limit", "10")
                    .addQueryParameter("countryCode", countryCode)
                    .build()
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("X-Tidal-Token", EMBED_TOKEN)
                    .header("User-Agent", USER_AGENT)
                    .build()
            val body =
                client.newCall(request).await().use {
                    // Not "no cover": the caller must not cache a refused request as an answer.
                    if (!it.isSuccessful) throw IOException("tidal $type search answered HTTP ${it.code}")
                    it.body?.string()
                }
            // An answer that isn't JSON is "nothing here", not a failure worth retrying on every track.
            return body?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        }

        private companion object {
            const val TAG = "GamutMotionCover"
            const val SEARCH = "https://api.tidal.com/v1/search"

            /** The read-only token Tidal's public embed player ships. */
            const val EMBED_TOKEN = "vNVdglQOjFJJGG2U"
            const val USER_AGENT =
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Mobile Safari/537.36"
        }
    }

/** An album as Tidal's search returns it, reduced to what matching needs. */
internal data class TidalAlbum(
    val title: String,
    val artists: List<String>,
    val videoCover: String?,
)

private fun TidalAlbum.describe(): String = "\"$title\" by ${artists.joinToString("/")} cover=${videoCover != null}"

/** A track hit: its credits, and the album it sits on (which is where the cover lives). */
internal data class TidalTrack(
    val title: String,
    val artists: List<String>,
    val album: TidalAlbum?,
)

/** `albums.items` of an `ALBUMS` search. A section Tidal left out, or an unexpected shape, gives an empty list. */
internal fun parseTidalAlbums(root: JsonElement?): List<TidalAlbum> =
    items(root, "albums").mapNotNull { it.toTidalAlbum(fallbackArtists = emptyList()) }

/** `tracks.items` of a `TRACKS` search. */
internal fun parseTidalTracks(root: JsonElement?): List<TidalTrack> =
    items(root, "tracks").mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val title = o["title"].text() ?: return@mapNotNull null
        val artists = o.artistNames()
        TidalTrack(
            title = title,
            artists = artists,
            // The album object on a track has no credits of its own; it is by the track's artists.
            album = (o["album"] as? JsonObject)?.toTidalAlbum(fallbackArtists = artists),
        )
    }

/**
 * The CDN URL for a `videoCover` id, or null if [videoCover] is blank or not shaped like one. An id is a UUID
 * whose five groups spell out its path; anything else is a format this doesn't know how to address, and
 * guessing would only produce a 404 behind the sleeve.
 */
internal fun tidalVideoUrl(videoCover: String?): String? {
    val id = videoCover?.trim().orEmpty()
    if (!COVER_ID.matches(id)) return null
    return "https://resources.tidal.com/videos/${id.replace('-', '/')}/1280x1280.mp4"
}

private val COVER_ID = Regex("^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$")

/** The `items` array of one result section. Tidal answers every type's section, most of them empty, so name it. */
private fun items(
    root: JsonElement?,
    section: String,
): JsonArray =
    ((root as? JsonObject)?.get(section) as? JsonObject)?.get("items") as? JsonArray ?: JsonArray(emptyList())

private fun JsonElement.toTidalAlbum(fallbackArtists: List<String>): TidalAlbum? {
    val o = this as? JsonObject ?: return null
    val title = o["title"].text() ?: return null
    return TidalAlbum(
        title = title,
        artists = o.artistNames().ifEmpty { fallbackArtists },
        videoCover = o["videoCover"].text()?.takeIf { it.isNotBlank() },
    )
}

/** Credited artist names: the `artists` array, or the single `artist` object older records carry. */
private fun JsonObject.artistNames(): List<String> {
    val many =
        (this["artists"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("name").text() }
            .orEmpty()
    if (many.isNotEmpty()) return many
    return listOfNotNull((this["artist"] as? JsonObject)?.get("name").text())
}

/** A string value, or null for a missing field, a JSON null or anything that isn't a plain value. */
private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
