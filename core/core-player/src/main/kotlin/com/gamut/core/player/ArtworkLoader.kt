package com.gamut.core.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.gamut.core.player.auto.AutoArt
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The session's artwork loader, with a memory cache and a way to load pictures ahead of time.
 *
 * When a song changes, Media3 publishes the new metadata at once and the cover only when its bitmap is done. If the bitmap is
 * still downloading, the car (and the lock screen) show an empty cover until it arrives. Handing Media3 a bitmap that is already
 * loaded, as a finished future, publishes cover and metadata together. So the covers of the playing and the next song are
 * loaded early ([preload]) and kept here.
 */
@OptIn(UnstableApi::class)
internal class ArtworkLoader(
    context: Context,
) : BitmapLoader {
    private val delegate = DataSourceBitmapLoader.Builder(context).setMaximumOutputDimension(MAX_DIMENSION).build()
    private val lock = Any()
    private val inFlight = HashMap<String, ListenableFuture<Bitmap>>()
    private val cache =
        object : LruCache<String, Bitmap>(CACHE_BYTES) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.byteCount
        }

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = load("data:${data.size}:${data.contentHashCode()}") { delegate.decodeBitmap(data) }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = load("uri:$uri") { delegate.loadBitmap(uri) }

    /** Starts loading the cover at [url] so it is in memory by the time that song becomes current. Fetchable URLs only. */
    fun preload(url: String?) {
        val reachable = AutoArt.reachable(url) ?: return
        loadBitmap(Uri.parse(reachable))
    }

    /** Returns once the cover of [metadata] is in memory, or failed to load. Returns at once when there is none or it is cached. */
    suspend fun awaitReady(metadata: MediaMetadata) {
        val future = loadBitmapFromMetadata(metadata) ?: return
        if (future.isDone) return
        suspendCancellableCoroutine { continuation ->
            future.addListener({ if (continuation.isActive) continuation.resume(Unit) }, MoreExecutors.directExecutor())
        }
    }

    private fun load(
        key: String,
        start: () -> ListenableFuture<Bitmap>,
    ): ListenableFuture<Bitmap> =
        synchronized(lock) {
            cache.get(key)?.let { return Futures.immediateFuture(it) }
            // Callers share one download. Nobody can cancel it for the others.
            inFlight[key]?.let { return Futures.nonCancellationPropagating(it) }
            val future = start()
            inFlight[key] = future
            Futures.addCallback(
                future,
                object : FutureCallback<Bitmap> {
                    override fun onSuccess(result: Bitmap) {
                        synchronized(lock) {
                            cache.put(key, result)
                            inFlight.remove(key)
                        }
                    }

                    override fun onFailure(t: Throwable) {
                        synchronized(lock) { inFlight.remove(key) }
                    }
                },
                MoreExecutors.directExecutor(),
            )
            Futures.nonCancellationPropagating(future)
        }

    private companion object {
        /** Covers are shown at most this large (a car or the lock screen); keeps a handful of them cheap to hold. */
        const val MAX_DIMENSION = 1024
        const val CACHE_BYTES = 16 * 1024 * 1024
    }
}
