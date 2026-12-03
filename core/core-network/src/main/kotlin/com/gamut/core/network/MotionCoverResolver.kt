package com.gamut.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.gamut.core.common.TextMatch
import com.gamut.core.model.MotionCover
import com.gamut.core.model.MotionCoverProvider
import com.gamut.core.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** One place a release's looping video can come from. */
interface MotionCoverSource {
    /** For the log. */
    val name: String

    /**
     * The loop for [track]'s release, or null if this source has none. Throws if it could not be asked at all
     * (no connection, a server error), which is not the same answer as "none".
     */
    suspend fun find(track: Track): MotionCover?
}

/**
 * Finds the looping video that belongs behind a track's still cover.
 *
 * Asks each source in turn and takes the first that has one. They cover different ground rather than being routes
 * to the same catalogue: Apple has the most and the best-shaped loops for current releases, Tidal has square loops
 * on a lot of older catalogue that Apple never made motion artwork for, and the community index is a hand-kept
 * list that fills in what neither has. A source that fails is skipped, not fatal.
 *
 * Everything is best effort and the still cover is always underneath: switched off, no match, no network on a
 * metered connection, or a failure anywhere gives null, and the player keeps the still.
 *
 * Answers are cached, misses included (most releases have no loop, and without that every revisit would pay for
 * every source again). A miss is not cached if any source could not be reached, so a dropped connection doesn't
 * hide a release's video for hours.
 */
@Singleton
class MotionCoverResolver
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val prefs: MotionCoverPreferences,
        apple: AppleMotionCoverSource,
        tidal: TidalMotionCoverSource,
        community: CommunityMotionCoverSource,
    ) : MotionCoverProvider {
        // Order matters: the first source that answers wins, and a later one is only paid for if the earlier
        // ones came up empty. The community index goes last: it is the least predictable and the only one kept by hand.
        private val sources: List<MotionCoverSource> = listOf(apple, tidal, community)
        private val cache = ConcurrentHashMap<String, Cached>()

        private data class Cached(
            val cover: MotionCover?,
            val expiresAtMs: Long,
        )

        override suspend fun resolve(track: Track): MotionCover? {
            if (!prefs.enabled.value) {
                Log.d(TAG, "skip \"${track.title}\": motion covers are switched off")
                return null
            }
            val artist = TextMatch.primaryArtist(track.artist)
            if (artist.isBlank() || track.title.isBlank()) {
                Log.d(TAG, "skip \"${track.title}\": no artist or title to search with")
                return null
            }

            val key = "$artist|${TextMatch.norm(track.album ?: track.title)}"
            cache[key]?.takeIf { it.expiresAtMs > now() }?.let {
                Log.d(TAG, "cached ${if (it.cover != null) "loop" else "miss"} for \"${track.title}\" [$key]")
                return it.cover
            }
            // A lookup spends data; a cached answer doesn't, so this check comes after the cache.
            if (prefs.wifiOnly.value && isMetered()) {
                Log.d(TAG, "skip \"${track.title}\": Wi-Fi only and the connection is metered")
                return null
            }

            return withContext(Dispatchers.IO) { lookUp(track, key) }
        }

        private suspend fun lookUp(
            track: Track,
            key: String,
        ): MotionCover? {
            var unreachable = false
            Log.d(TAG, "looking up \"${track.title}\" by ${track.artist}, album=${track.album ?: "none"} [$key]")
            for (source in sources) {
                val started = now()
                try {
                    val cover = source.find(track)
                    if (cover != null) {
                        Log.d(TAG, "${source.name}: loop found in ${now() - started} ms: ${cover.videoUrl}")
                        cache[key] = Cached(cover, now() + HIT_TTL_MS)
                        return cover
                    }
                    Log.d(TAG, "${source.name}: no loop (${now() - started} ms)")
                } catch (e: CancellationException) {
                    // Usually the player moved to another track before the answer came back.
                    Log.d(TAG, "lookup for \"${track.title}\" cancelled while asking ${source.name} (${now() - started} ms)")
                    throw e
                } catch (e: Exception) {
                    unreachable = true
                    Log.w(TAG, "${source.name} motion cover lookup failed for ${track.title}: ${e.message}")
                }
            }
            val outcome = if (unreachable) "not cached, a source could not be asked" else "cached as a miss"
            Log.d(TAG, "no loop for \"${track.title}\"; $outcome")
            if (!unreachable) cache[key] = Cached(null, now() + MISS_TTL_MS)
            return null
        }

        private fun isMetered(): Boolean =
            context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false

        private fun now() = System.currentTimeMillis()

        private companion object {
            const val TAG = "GamutMotionCover"
            const val HIT_TTL_MS = 24L * 60 * 60 * 1000
            const val MISS_TTL_MS = 6L * 60 * 60 * 1000
        }
    }
