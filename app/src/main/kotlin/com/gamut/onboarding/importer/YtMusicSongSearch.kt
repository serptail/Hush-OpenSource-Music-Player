package com.gamut.onboarding.importer

import com.gamut.core.model.Track
import com.gamut.core.model.TrackSource
import com.gamut.onboarding.ytmusic.YtMusicClient
import com.gamut.onboarding.ytmusic.YtMusicParser
import com.gamut.onboarding.ytmusic.YtSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * YouTube Music's own song search (the catalogue the app plays from), asked directly instead of through the
 * app-wide search that merges several sources and loses songs in the merge.
 *
 * Anonymous: nothing about the person's account is sent. A failed request is [CatalogResult.Unavailable], never an
 * empty list, so "YouTube Music didn't answer" can't be mistaken for "YouTube Music doesn't have it".
 */
@Singleton
class YtMusicSongSearch
    @Inject
    constructor() {
        private val client =
            YtMusicClient(
                OkHttpClient
                    .Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build(),
                YtSession.anonymous(),
            )
        private val answers = ConcurrentHashMap<String, List<Track>>()

        fun reset() = answers.clear()

        suspend fun search(query: String): CatalogResult {
            answers[query]?.let { return CatalogResult.Found(it) }
            return try {
                val hits = withContext(Dispatchers.IO) { YtMusicParser.parseSearchHits(client.search(query, SONGS_PARAMS)) }
                val tracks = hits.map { it.toTrack() }
                answers[query] = tracks
                CatalogResult.Found(tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                CatalogResult.Unavailable
            }
        }

        private fun YtMusicParser.SearchHit.toTrack() =
            Track(
                isrc = "youtube:$videoId",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs ?: 0L,
                albumArtUrl = coverUrl ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                source = TrackSource.YOUTUBE,
                youtubeVideoId = videoId,
                // The badge says "explicit"; its absence isn't proof of "clean", so that stays unknown.
                isExplicit = true.takeIf { isExplicit },
            )

        companion object {
            /** YouTube Music's "Songs" filter token, as used by its own web client. */
            const val SONGS_PARAMS = "EgWKAQIIAWoMEA4QChADEAQQCRAF"
        }
    }
