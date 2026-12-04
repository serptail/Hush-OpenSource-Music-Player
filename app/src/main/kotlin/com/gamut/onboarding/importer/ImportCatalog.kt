package com.gamut.onboarding.importer

import com.gamut.core.model.Track
import com.gamut.core.model.TrackSource
import com.gamut.core.network.DeezerApi
import com.gamut.core.network.DeezerTrackDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** What a catalog search turned up. The two failure-free outcomes must never be confused with [Unavailable]. */
sealed interface CatalogResult {
    /** The catalog answered. An empty list means it genuinely has nothing for that query. */
    data class Found(
        val tracks: List<Track>,
    ) : CatalogResult

    /** The catalog could not be asked (timeouts, quota, outage) even after retrying. Says nothing about the song. */
    data object Unavailable : CatalogResult
}

/**
 * Searches Deezer for the importer.
 *
 * Deezer answers rate-limit and overload problems with an HTTP 200 whose body is `{"error": {...}}` and no `data`,
 * which used to read as "no results" and made songs randomly "not found". Those answers are now recognised, retried
 * with a growing delay, and a quota hit pauses every concurrent search at once instead of letting them all keep failing.
 */
@Singleton
class ImportCatalog
    @Inject
    constructor(
        private val deezer: DeezerApi,
    ) {
        private val gate = Mutex()
        private val requestTimes = ArrayDeque<Long>()

        @Volatile private var pausedUntil = 0L

        suspend fun search(query: String): CatalogResult {
            repeat(MAX_ATTEMPTS) { attempt ->
                when (val outcome = attemptOnce(query)) {
                    is Outcome.Rows -> return CatalogResult.Found(outcome.rows.distinctBy { it.id }.map { it.toTrack() })
                    is Outcome.Quota -> pausedUntil = maxOf(pausedUntil, System.currentTimeMillis() + QUOTA_PAUSE_MS)
                    is Outcome.Retry -> Unit
                }
                if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_DELAY_MS * (attempt + 1))
            }
            return CatalogResult.Unavailable
        }

        private sealed interface Outcome {
            data class Rows(
                val rows: List<DeezerTrackDto>,
            ) : Outcome

            data object Quota : Outcome

            data object Retry : Outcome
        }

        private suspend fun attemptOnce(query: String): Outcome {
            val response =
                throttled {
                    withTimeoutOrNull(TIMEOUT_MS) {
                        try {
                            deezer.searchTracks(query, limit = LIMIT)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                } ?: return Outcome.Retry
            val error = response.error ?: return Outcome.Rows(response.data)
            return when (error.code) {
                QUOTA_CODE -> Outcome.Quota
                BUSY_CODE -> Outcome.Retry
                else -> Outcome.Rows(emptyList())
            }
        }

        private suspend fun <T> throttled(block: suspend () -> T): T {
            gate.withLock {
                while (true) {
                    val now = System.currentTimeMillis()
                    val pause = pausedUntil - now
                    if (pause > 0) {
                        delay(pause)
                        continue
                    }
                    while (requestTimes.firstOrNull()?.let { now - it >= WINDOW_MS } == true) requestTimes.removeFirst()
                    if (requestTimes.size < MAX_REQUESTS) {
                        requestTimes.addLast(now)
                        break
                    }
                    delay(WINDOW_MS - (now - requestTimes.first()))
                }
            }
            return block()
        }

        private fun DeezerTrackDto.toTrack(): Track =
            Track(
                isrc = "deezer:$id",
                title =
                    listOfNotNull(titleShort ?: title, titleVersion?.takeIf { it.isNotBlank() })
                        .joinToString(" "),
                artist = artist.name,
                album = album.title,
                durationMs = duration * 1_000L,
                albumArtUrl = album.coverXl ?: album.coverBig,
                source = TrackSource.ITUNES,
                isExplicit = explicitLyrics,
            )

        private companion object {
            const val LIMIT = 30
            const val TIMEOUT_MS = 8_000L
            const val MAX_ATTEMPTS = 4
            const val RETRY_DELAY_MS = 900L

            /** Deezer allows 50 requests per 5 seconds; staying well under it leaves room for the app's own searches. */
            const val WINDOW_MS = 5_000L
            const val MAX_REQUESTS = 30
            const val QUOTA_PAUSE_MS = 5_500L

            /** Deezer API error codes: 4 is "Quota limit exceeded", 700 is "Service busy". */
            const val QUOTA_CODE = 4
            const val BUSY_CODE = 700
        }
    }
