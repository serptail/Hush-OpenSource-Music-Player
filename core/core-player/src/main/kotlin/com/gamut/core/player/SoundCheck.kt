package com.gamut.core.player

import android.content.Context
import com.gamut.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The built-in clip the audio settings play when nothing else is loaded, so a setting can be heard without finding
 * a song first. It plays through the real player, which is the only way the EQ and spatial audio can act on it, so
 * it is a queue entry like any other. [isSample] is how the places that keep history, play counts and the saved
 * session tell it apart and leave it out.
 */
object SoundCheck {
    const val ISRC = "soundcheck:v1"

    private const val FILE_NAME = "sound-check-v1.wav"

    val track: Track =
        Track(
            isrc = ISRC,
            title = "Sound check",
            artist = "Built-in loop",
            durationMs = SoundCheckClip.durationMs,
        )

    fun isSample(track: Track?): Boolean = track?.isrc == ISRC

    private val writing = Mutex()

    /** The loop as a WAV file in the cache: written the first time, reused after. */
    suspend fun file(context: Context): File =
        writing.withLock {
            withContext(Dispatchers.IO) {
                val target = File(context.cacheDir, FILE_NAME)
                if (!target.exists() || target.length() != EXPECTED_BYTES) {
                    val bytes = withContext(Dispatchers.Default) { SoundCheckClip.wav() }
                    val part = File(context.cacheDir, "$FILE_NAME.part")
                    part.writeBytes(bytes)
                    target.delete()
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                }
                target
            }
        }

    /** A 44-byte header and 16-bit stereo frames; a file of any other size is a half-written one. */
    private val EXPECTED_BYTES = 44L + SoundCheckClip.frames.toLong() * 4L
}
