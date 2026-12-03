package com.gamut.core.network

import android.util.Base64
import android.util.Log
import com.gamut.core.common.TextMatch
import com.gamut.core.model.MotionCover
import com.gamut.core.model.Track
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Finds the looping video ("motion artwork") an album ships on Apple Music.
 *
 * The public iTunes Search API never returns it, so this asks Apple Music's catalogue endpoint the way the
 * web player does, with the web player's own short-lived token (read from the page, refreshed when it
 * expires or is refused). Best effort: no token, no match or no video gives null, and the next source is tried.
 * A network failure throws, so the caller can tell "no video" from "couldn't ask".
 *
 * Preferences, the metered-connection check and the answer cache all live in [MotionCoverResolver].
 *
 * This is not a documented API. If Apple changes it, this class is the only thing that needs to change.
 */
@Singleton
class AppleMotionCoverSource
    @Inject
    constructor(
        @Named("apple") private val client: OkHttpClient,
    ) : MotionCoverSource {
        private val json = Json { ignoreUnknownKeys = true }
        private val tokenLock = Mutex()

        /**
         * For the web player's page and scripts only. The shared "apple" client forces a one-hour cache on every
         * GET, which would keep handing back a page whose token has expired, and would fill the catalog cache with
         * multi-megabyte script bundles. Same connection pool and dispatcher, no cache.
         */
        private val webClient by lazy { client.newBuilder().cache(null).build() }

        @Volatile private var token: AmpToken? = null

        override val name: String = "apple"

        override suspend fun find(track: Track): MotionCover? = lookup(track)

        private suspend fun lookup(track: Track): MotionCover? {
            val storefront = storefront()
            val artist = cleanSearchTerm(track.artist)
            val album = track.album?.let(::cleanSearchTerm)?.takeIf { it.isNotBlank() }

            if (album != null) {
                val albums =
                    parseSearchAlbums(
                        amp(
                            "/v1/catalog/$storefront/search",
                            "term" to "$artist $album",
                            "types" to "albums",
                            "limit" to "10",
                            "extend" to "editorialVideo",
                        ),
                    )
                // Not "the first album with this name": a single and the album it came from share a name, and
                // only one of them usually carries the loop. Try the real matches, best first.
                val ranked =
                    rankAlbumCandidates(
                        wantedAlbum = album,
                        wantedArtist = track.artist,
                        candidates = albums,
                        name = { it.name },
                        artists = { listOf(it.artist) },
                        hasVideo = { it.motionUrl != null },
                    )
                Log.d(
                    TAG,
                    "apple albums for \"$artist $album\": ${albums.size} results, ${ranked.size} match" +
                        ranked.take(MAX_ALBUMS_TRIED).joinToString(prefix = " [", postfix = "]") {
                            "\"${it.name}\" video=${it.motionUrl != null}"
                        },
                )
                if (albums.isNotEmpty() && ranked.isEmpty()) {
                    Log.d(TAG, "apple saw only: " + albums.joinToString { "\"${it.name}\" by ${it.artist}" })
                }
                for (candidate in ranked.take(MAX_ALBUMS_TRIED)) {
                    candidate.toMotionCover()?.let { return it }
                    // The search response doesn't always carry the video; the album endpoint does.
                    fetchAlbum(storefront, candidate.id)?.toMotionCover()?.let { return it }
                }
                return null
            }

            // No album on the track (e.g. a video-sourced song): find the song, then the album it sits on.
            val songs =
                parseSearchSongs(
                    amp(
                        "/v1/catalog/$storefront/search",
                        "term" to "$artist ${cleanSearchTerm(track.title)}",
                        "types" to "songs",
                        "limit" to "10",
                        "include" to "albums",
                    ),
                )
            val albumIds =
                songs
                    .filter { songMatches(track, it) }
                    .mapNotNull { it.albumId }
                    .filterNot { it.startsWith("pl.") } // a playlist's loop belongs to the playlist, not this song
                    .distinct()
            Log.d(TAG, "apple songs for \"$artist ${track.title}\": ${songs.size} results, ${albumIds.size} albums to try")
            for (id in albumIds.take(MAX_ALBUMS_TRIED)) {
                fetchAlbum(storefront, id)?.toMotionCover()?.let { return it }
            }
            return null
        }

        private suspend fun fetchAlbum(
            storefront: String,
            id: String,
        ): AmpAlbum? =
            parseAlbums(
                amp("/v1/catalog/$storefront/albums/$id", "extend" to "editorialVideo"),
            ).firstOrNull()

        /**
         * One authenticated GET; a refused token is replaced once and the request repeated.
         *
         * Returns null only for "Apple has no such record" (a 404). Anything that stops the question being asked at
         * all (no token, a refused token, a server error) throws, so [MotionCoverResolver] doesn't cache it as
         * "this release has no loop" for hours.
         */
        private suspend fun amp(
            path: String,
            vararg query: Pair<String, String>,
        ): JsonElement? {
            val url =
                "$AMP_BASE$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            var rejected: String? = null
            repeat(2) {
                val bearer = token(rejected) ?: throw IOException("no Apple Music web-player token")
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("Authorization", "Bearer ${bearer.value}")
                        .header("Origin", WEB_ORIGIN)
                        .header("Referer", "$WEB_ORIGIN/")
                        .header("User-Agent", WEB_USER_AGENT)
                        .build()
                client.newCall(request).await().use { response ->
                    when {
                        response.code == 401 || response.code == 403 -> {
                            rejected = bearer.value
                            token = null
                        }
                        response.code == 404 -> return null
                        !response.isSuccessful -> throw IOException("apple catalogue answered HTTP ${response.code} for $path")
                        else -> return json.parseToJsonElement(response.body?.string().orEmpty())
                    }
                }
            }
            throw IOException("apple catalogue refused the web-player token twice for $path")
        }

        private suspend fun token(rejected: String?): AmpToken? =
            tokenLock.withLock {
                token?.takeIf { it.value != rejected && it.expiresAtEpochSeconds > nowSeconds() + 60 }?.let { return it }
                val started = now()
                fetchToken(rejected).also {
                    token = it
                    Log.d(
                        TAG,
                        if (it != null) {
                            "apple web-player token ready after ${now() - started} ms"
                        } else {
                            "apple: no web-player token found after ${now() - started} ms"
                        },
                    )
                }
            }

        /** Reads a web-player token from music.apple.com: inline in the page, or in one of its scripts. */
        private suspend fun fetchToken(rejected: String?): AmpToken? {
            val page = getText("$WEB_ORIGIN/us/new") ?: return null
            findAmpToken(page, nowSeconds(), rejected, json, ::decodeBase64Url)?.let { return it }

            val scripts =
                SCRIPT_SRC
                    .findAll(page)
                    .map { it.groupValues[1] }
                    .map { if (it.startsWith("/")) "$WEB_ORIGIN$it" else it }
                    .filter { it.startsWith("$WEB_ORIGIN/") && it.contains("/assets/") }
                    .distinct()
                    .take(MAX_SCRIPTS)
            for (src in scripts) {
                val body = getText(src) ?: continue
                findAmpToken(body, nowSeconds(), rejected, json, ::decodeBase64Url)?.let { return it }
            }
            return null
        }

        private suspend fun getText(url: String): String? {
            val request = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
            return webClient.newCall(request).await().use { if (it.isSuccessful) it.body?.string() else null }
        }

        private fun storefront(): String =
            Locale
                .getDefault()
                .country
                .lowercase(Locale.ROOT)
                .takeIf { it.length == 2 } ?: "us"

        private fun now() = System.currentTimeMillis()

        private fun nowSeconds() = now() / 1_000L

        private companion object {
            const val TAG = "GamutMotionCover"
            const val MAX_ALBUMS_TRIED = 3
            const val AMP_BASE = "https://amp-api.music.apple.com"
            const val WEB_ORIGIN = "https://music.apple.com"
            const val WEB_USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Mobile Safari/537.36"
            const val MAX_SCRIPTS = 5
            val SCRIPT_SRC = Regex("""<script\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        }
    }

private fun decodeBase64Url(segment: String): String =
    String(Base64.decode(segment, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)

/** Same release? Album names must agree (a "- Single" / "- EP" suffix aside) and so must the lead artist. */
internal fun albumMatches(
    trackAlbum: String?,
    trackArtist: String,
    candidate: AmpAlbum,
): Boolean = albumNameMatches(trackAlbum, candidate.name) && artistMatches(trackArtist, candidate.artist)

internal fun songMatches(
    track: Track,
    song: AmpSong,
): Boolean {
    val wanted = TextMatch.norm(track.title)
    val got = TextMatch.norm(song.title)
    return wanted.length >= 2 && (wanted == got || wanted.startsWith(got) || got.startsWith(wanted)) &&
        artistMatches(track.artist, song.artist)
}

internal suspend fun Call.await(): Response =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }
