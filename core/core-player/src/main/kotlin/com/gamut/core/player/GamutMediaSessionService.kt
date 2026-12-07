package com.gamut.core.player

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.gamut.core.model.RepeatMode
import com.gamut.core.model.Track
import com.gamut.core.player.auto.AutoArt
import com.gamut.core.player.auto.AutoControllerPolicy
import com.gamut.core.player.auto.AutoIds
import com.gamut.core.player.auto.AutoPaging
import com.gamut.core.player.auto.VoiceFocus
import com.gamut.core.player.auto.VoiceQuery
import com.gamut.core.player.auto.VoiceRequest
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * The media session behind the notification, the lock screen, Bluetooth and headset buttons, Google Assistant and Android Auto.
 *
 * What Android Auto sees of the app is decided here: the browse tree and how it is laid out, search and voice requests, the
 * custom buttons next to the transport controls, and what a play button does when nothing is loaded.
 * See `ANDROID_AUTO.md` next to this module for the behaviour and how to test it on a head unit.
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class GamutMediaSessionService : MediaLibraryService() {
    @Inject lateinit var musicPlayer: MusicPlayer

    @Inject lateinit var browseTree: BrowseTreeProvider
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player get() = musicPlayer as Media3MusicPlayer

    private val favoriteCommand = SessionCommand(ACTION_FAVORITE, Bundle.EMPTY)
    private val repeatCommand = SessionCommand(ACTION_REPEAT, Bundle.EMPTY)
    private val shuffleCommand = SessionCommand(ACTION_SHUFFLE, Bundle.EMPTY)

    /** What each browser said when it opened the tree. The root listing needs it later, when it is no longer passed along. */
    private val browserHints = HashMap<MediaSession.ControllerInfo, BrowseHints>()
    private val pendingChanges = LinkedHashSet<String>()
    private var flushJob: Job? = null
    private var swapJob: Job? = null
    private lateinit var artwork: ArtworkLoader

    private data class ButtonState(
        val shuffle: Boolean,
        val repeat: RepeatMode,
        /** Whether the playing song is a favorite; null when nothing is playing. */
        val favorite: Boolean?,
    )

    override fun onCreate() {
        super.onCreate()

        val icon =
            listOf("ic_stat_gamut", "ic_gamut_mark_white")
                .map { resources.getIdentifier(it, "drawable", packageName) }
                .firstOrNull { it != 0 } ?: 0
        if (icon != 0) {
            setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().also { it.setSmallIcon(icon) })
        }

        artwork = ArtworkLoader(this)
        val builder = MediaLibrarySession.Builder(this, player.mediaSessionPlayer, LibraryCallback()).setBitmapLoader(artwork)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setSessionActivity(
                PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        session = builder.build()
        player.warmSession()
        scope.launch { observeButtons() }
        scope.launch { observeLibraryChanges() }
        scope.launch { preloadArtwork() }
        player.onSessionPlayerChanged = ::applySessionPlayer
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    // region buttons

    private suspend fun observeButtons() {
        combine(musicPlayer.shuffleEnabled, musicPlayer.repeatMode, currentSongIsFavorite()) { shuffle, repeat, favorite ->
            ButtonState(shuffle, repeat, favorite)
        }.distinctUntilChanged().collect(::applyButtons)
    }

    private fun currentSongIsFavorite(): Flow<Boolean?> =
        combine(
            musicPlayer.queue.map { queue -> queue.tracks.getOrNull(queue.currentIndex)?.isrc }.distinctUntilChanged(),
            browseTree.favoriteIsrcs,
        ) { isrc, favorites -> isrc?.let { it in favorites } }

    /**
     * Buttons go in the overflow slot, so Media3 lays them out as custom actions and keeps the places of Previous and Next
     * reserved. A button in the back or forward slot would replace one of them.
     */
    private fun applyButtons(state: ButtonState) {
        val buttons =
            buildList {
                state.favorite?.let { favorite ->
                    add(
                        CommandButton
                            .Builder(if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                            .setDisplayName(if (favorite) "Remove from favorites" else "Add to favorites")
                            .setSessionCommand(favoriteCommand)
                            .setSlots(CommandButton.SLOT_OVERFLOW)
                            .build(),
                    )
                }
                add(
                    CommandButton
                        .Builder(if (state.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
                        .setDisplayName(if (state.shuffle) "Shuffle on" else "Shuffle off")
                        .setSessionCommand(shuffleCommand)
                        .setCustomIconResId(if (state.shuffle) R.drawable.gamut_ic_shuffle_on else R.drawable.gamut_ic_shuffle_off)
                        .setSlots(CommandButton.SLOT_OVERFLOW)
                        .build(),
                )
                add(
                    CommandButton
                        .Builder(
                            when (state.repeat) {
                                RepeatMode.OFF -> CommandButton.ICON_REPEAT_OFF
                                RepeatMode.ALL -> CommandButton.ICON_REPEAT_ALL
                                RepeatMode.ONE -> CommandButton.ICON_REPEAT_ONE
                            },
                        ).setDisplayName(
                            when (state.repeat) {
                                RepeatMode.OFF -> "Repeat off"
                                RepeatMode.ALL -> "Repeat all"
                                RepeatMode.ONE -> "Repeat one"
                            },
                        ).setSessionCommand(repeatCommand)
                        .setCustomIconResId(
                            when (state.repeat) {
                                RepeatMode.OFF -> R.drawable.gamut_ic_repeat_off
                                RepeatMode.ALL -> R.drawable.gamut_ic_repeat_all
                                RepeatMode.ONE -> R.drawable.gamut_ic_repeat_one
                            },
                        ).setSlots(CommandButton.SLOT_OVERFLOW)
                        .build(),
                )
            }
        session?.setMediaButtonPreferences(buttons)
    }

    private suspend fun toggleCurrentFavorite() {
        val queue = musicPlayer.queue.value
        val track = queue.tracks.getOrNull(queue.currentIndex) ?: return
        runCatching { browseTree.toggleFavorite(track) }.onFailure { Log.w(TAG, "toggleFavorite failed", it) }
    }

    // endregion

    // region artwork

    /**
     * Loads the cover of the song that is about to play and of the one after it. The queue is published when a song is chosen,
     * seconds before its stream is resolved and playing, so the cover is in memory before the car is told about the song.
     */
    private suspend fun preloadArtwork() {
        musicPlayer.queue
            .map { queue -> listOfNotNull(queue.tracks.getOrNull(queue.currentIndex), queue.tracks.getOrNull(queue.currentIndex + 1)) }
            .map { tracks -> tracks.mapNotNull { it.albumArtUrl } }
            .distinctUntilChanged()
            .collect { urls -> urls.forEach(artwork::preload) }
    }

    /**
     * Hands the session its next player. Normally the cover is already loaded and this happens right away. If it is not, the
     * session keeps showing the previous song for a moment instead of an empty cover, and a stuck download cannot hold it up.
     */
    private fun applySessionPlayer(next: Player) {
        swapJob?.cancel()
        swapJob =
            scope.launch {
                withTimeoutOrNull(ARTWORK_SWAP_WAIT_MS) { artwork.awaitReady(next.mediaMetadata) }
                session?.player = next
            }
    }

    // endregion

    // region live updates

    /** Tells connected browsers when a list they may be showing changed. Bursts are merged into one refresh per folder. */
    private suspend fun observeLibraryChanges() {
        browseTree.changes.collect { parentId ->
            pendingChanges += parentId
            flushJob?.cancel()
            flushJob =
                scope.launch {
                    delay(CHANGE_DEBOUNCE_MS)
                    val ids = pendingChanges.toList()
                    pendingChanges.clear()
                    ids.forEach { session?.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
                }
        }
    }

    // endregion

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val libraryAccess =
                AutoControllerPolicy.hasLibraryAccess(
                    packageName = controller.packageName,
                    ownPackage = packageName,
                    trusted = controller.isTrusted,
                    automotive = session.isAutomotiveController(controller),
                    autoCompanion = session.isAutoCompanionController(controller),
                )
            // Everyone may play and control. Browsing the library and the app's own buttons are for the allowed ones.
            val commands =
                if (libraryAccess) {
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                        .buildUpon()
                        .add(favoriteCommand)
                        .add(repeatCommand)
                        .add(shuffleCommand)
                        .build()
                } else {
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                }
            return MediaSession.ConnectionResult
                .AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            browserHints.remove(controller)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_FAVORITE -> {
                    scope.launch { toggleCurrentFavorite() }
                }

                ACTION_SHUFFLE -> {
                    musicPlayer.setShuffle(!musicPlayer.shuffleEnabled.value)
                }

                ACTION_REPEAT -> {
                    musicPlayer.setRepeatMode(
                        when (musicPlayer.repeatMode.value) {
                            RepeatMode.OFF -> RepeatMode.ALL
                            RepeatMode.ALL -> RepeatMode.ONE
                            RepeatMode.ONE -> RepeatMode.OFF
                        },
                    )
                }

                else -> {
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val hints = hintsOf(params, BrowseHints())
            browserHints[browser] = hints
            // System "resume" surfaces ask for a root whose only child is what would resume.
            val rootId = if (params?.isRecent == true) AutoIds.RECENT_ROOT else BrowseTreeProvider.ROOT
            val title = if (params?.isRecent == true) "Recently played" else "Gamut"
            val root = folderItem(BrowseEntry.Folder(rootId, title))
            val rootParams =
                LibraryParams
                    .Builder()
                    .setRecent(params?.isRecent == true)
                    .setOffline(hints.offline)
                    .setExtras(styleExtras(FolderStyle.LIST))
                    .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            libraryFuture {
                if (parentId.length > AutoIds.MAX_LENGTH) return@libraryFuture LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                val hints = hintsOf(params, browserHints[browser] ?: BrowseHints())
                val entries =
                    withTimeoutOrNull(BROWSE_TIMEOUT_MS) { browseTree.children(parentId, hints) }
                        ?: return@libraryFuture LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN)
                Log.d(TAG, "children($parentId) page=$page size=$pageSize -> ${entries.size} entries")
                val items = AutoPaging.page(entries, page, pageSize).map(::toItem)
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            libraryFuture {
                if (mediaId.length > AutoIds.MAX_LENGTH) return@libraryFuture LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                val entry =
                    withTimeoutOrNull(BROWSE_TIMEOUT_MS) { browseTree.item(mediaId) }
                        ?: return@libraryFuture LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                LibraryResult.ofItem(toItem(entry), null)
            }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> =
            libraryFuture {
                val text = VoiceQuery.sanitize(query)
                if (text.isEmpty() || query.isEmpty()) return@libraryFuture LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                val found = withTimeoutOrNull(SEARCH_TIMEOUT_MS) { browseTree.search(text) }.orEmpty()
                // Reported under the query as the browser sent it, which is how it will ask for the results.
                session.notifySearchResultChanged(browser, query, found.size, params)
                LibraryResult.ofVoid()
            }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            libraryFuture {
                val text = VoiceQuery.sanitize(query)
                val found = if (text.isEmpty()) emptyList() else withTimeoutOrNull(SEARCH_TIMEOUT_MS) { browseTree.search(text) }.orEmpty()
                val items = AutoPaging.page(found, page, pageSize).map(::toItem)
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }

        /**
         * Starting playback from a browse row or a voice request. This is the only place that replaces the queue: adding items
         * to an existing queue ([onAddMediaItems]) must never do that.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            future {
                val first = mediaItems.firstOrNull()
                val queue = first?.let { queueFor(it) }
                if (queue == null || queue.tracks.isEmpty()) {
                    val asked = first?.let { VoiceQuery.sanitize(it.requestMetadata.searchQuery) }.orEmpty()
                    val message = if (asked.isEmpty()) "Nothing to play yet" else "Couldn't find \"$asked\""
                    mediaSession.sendError(controller, SessionError(SessionError.ERROR_BAD_VALUE, message))
                    throw NothingToPlayException()
                }
                val index = queue.startIndex.coerceIn(0, queue.tracks.lastIndex)
                player.prepareExternalQueue(queue.tracks, index)
                MediaSession.MediaItemsWithStartPosition(
                    listOf(songItem(queue.tracks[index].isrc, queue.tracks[index])),
                    0,
                    startPositionMs.coerceAtLeast(0L),
                )
            }

        /** Resolves items without touching the queue; the player ignores additions, so this only has to be harmless. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            future {
                mediaItems
                    .map { item ->
                        val entry = if (item.mediaId.isEmpty()) null else browseTree.item(item.mediaId)
                        if (entry is BrowseEntry.Song) toItem(entry) else item
                    }.toMutableList()
            }

        /**
         * A play button with nothing loaded: the notification, a Bluetooth or car button after the app was swiped away or
         * killed, or the system's resume tile.
         *
         * The last session is put back first, so playback continues in the song and at the spot where the listener left,
         * with the queue they had. Only when nothing was ever saved does it fall back to the library's recent songs.
         *
         * With [isForPlayback] false the system only wants to know what would play, to draw a notification, so the live queue
         * must stay untouched.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            future {
                val remembered = if (isForPlayback) player.prepareResume() else player.resumeTarget()
                if (remembered != null) {
                    return@future MediaSession.MediaItemsWithStartPosition(
                        listOf(songItem(remembered.track.isrc, remembered.track)),
                        0,
                        remembered.positionMs,
                    )
                }
                val queue = browseTree.resumption()
                if (queue == null || queue.tracks.isEmpty()) throw UnsupportedOperationException("nothing to resume")
                val index = queue.startIndex.coerceIn(0, queue.tracks.lastIndex)
                val track = queue.tracks[index]
                if (isForPlayback) player.prepareExternalQueue(queue.tracks, index)
                MediaSession.MediaItemsWithStartPosition(listOf(songItem(track.isrc, track)), 0, 0L)
            }
    }

    private class NothingToPlayException : Exception("nothing to play")

    private suspend fun queueFor(item: MediaItem): BrowseQueue? =
        withTimeoutOrNull(VOICE_TIMEOUT_MS) {
            if (item.mediaId.isNotEmpty()) browseTree.queueFor(item.mediaId) else browseTree.voice(voiceRequestOf(item))
        }

    /** An assistant's request: free text in the search query, the parts it understood in the extras. */
    private fun voiceRequestOf(item: MediaItem): VoiceRequest {
        val extras = item.requestMetadata.extras

        fun text(key: String) = VoiceQuery.sanitize(extras?.getString(key))
        return VoiceRequest(
            query = VoiceQuery.sanitize(item.requestMetadata.searchQuery),
            focus = focusOf(extras?.getString(EXTRA_FOCUS)),
            title = text(EXTRA_TITLE),
            artist = text(EXTRA_ARTIST),
            album = text(EXTRA_ALBUM),
            playlist = text(EXTRA_PLAYLIST),
        )
    }

    private fun focusOf(value: String?): VoiceFocus =
        when (value?.substringAfterLast('/')) {
            "audio" -> VoiceFocus.SONG
            "artist" -> VoiceFocus.ARTIST
            "album" -> VoiceFocus.ALBUM
            "playlist" -> VoiceFocus.PLAYLIST
            "genre" -> VoiceFocus.GENRE
            else -> VoiceFocus.ANY
        }

    private fun hintsOf(
        params: MediaLibraryService.LibraryParams?,
        fallback: BrowseHints,
    ): BrowseHints {
        val limit = params?.extras?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0) ?: 0
        return BrowseHints(
            offline = params?.isOffline == true || fallback.offline,
            rootLimit = if (limit > 0) limit else fallback.rootLimit,
        )
    }

    // region items

    private fun toItem(entry: BrowseEntry): MediaItem =
        when (entry) {
            is BrowseEntry.Folder -> folderItem(entry)
            is BrowseEntry.Song -> songItem(entry.id, entry.track)
            is BrowseEntry.PlayAll -> actionItem(entry.id, entry.title, entry.subtitle, playable = true)
            is BrowseEntry.Notice -> actionItem(entry.id, entry.title, entry.subtitle, playable = false)
        }

    private fun folderItem(folder: BrowseEntry.Folder): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(folder.id)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(folder.title)
                    .setSubtitle(folder.subtitle)
                    .setArtworkUri(AutoArt.reachable(folder.artUrl)?.let(Uri::parse))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(
                        when (folder.kind) {
                            FolderKind.PLAYLISTS -> MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
                            FolderKind.ALBUMS -> MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
                            FolderKind.MIXED -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                        },
                    ).setExtras(styleExtras(folder.childStyle))
                    .build(),
            ).build()

    /** A row that is not a song: either starts a whole list ([playable]) or only informs. */
    private fun actionItem(
        id: String,
        title: String,
        subtitle: String?,
        playable: Boolean,
    ): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(playable)
                    .setMediaType(if (playable) MediaMetadata.MEDIA_TYPE_PLAYLIST else MediaMetadata.MEDIA_TYPE_MIXED)
                    .build(),
            ).build()

    private fun songItem(
        id: String,
        track: Track,
    ): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setDurationMs(track.durationMs.takeIf { it > 0 })
                    .setArtworkUri(AutoArt.reachable(track.albumArtUrl)?.let(Uri::parse))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .also { builder ->
                        if (track.isExplicit == true) {
                            builder.setExtras(
                                Bundle().apply {
                                    putLong(MediaConstants.EXTRAS_KEY_IS_EXPLICIT, MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT)
                                },
                            )
                        }
                    }.build(),
            ).build()

    /** How the children of a folder are laid out; songs are always a list. */
    private fun styleExtras(browsable: FolderStyle): Bundle =
        Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, browsable.constant())
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        }

    private fun FolderStyle.constant(): Int =
        when (this) {
            FolderStyle.LIST -> MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
            FolderStyle.GRID -> MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        }

    // endregion

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        val job =
            scope.launch {
                try {
                    result.set(block())
                } catch (e: CancellationException) {
                    result.cancel(false)
                    throw e
                } catch (e: NothingToPlayException) {
                    result.setException(e)
                } catch (e: Throwable) {
                    Log.e(TAG, "Library callback failed", e)
                    result.setException(e)
                }
            }
        result.addListener({ if (result.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return result
    }

    /** Like [future] for browse calls: a failure is answered with an error result instead of a failed future. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> libraryFuture(block: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> =
        future<LibraryResult<T>> {
            val outcome: Any =
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Browse call failed", e)
                    LibraryResult.ofError<Any>(LibraryResult.RESULT_ERROR_UNKNOWN)
                }
            outcome as LibraryResult<T>
        }

    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ) {
        super.onUpdateNotification(session, startInForegroundRequired || player.keepForeground)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Remember where the listener was before anything is torn down, so a later play press can pick it up again.
        player.saveSessionNow()
        val sessionPlayer = session?.player
        val playing = sessionPlayer != null && sessionPlayer.mediaItemCount > 0 && sessionPlayer.playWhenReady
        // A song that is still being found keeps the service up too: it is about to play.
        if (playing || player.keepForeground) return
        // Nothing is playing: end the service and take its notification down with it. A notification left behind would
        // have no player behind its buttons. If the system leaves one anyway, a play press on it restores the session.
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java)?.cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
        stopSelf()
    }

    override fun onDestroy() {
        player.saveSessionNow()
        player.onSessionPlayerChanged = null
        scope.cancel()
        session?.release()
        session = null
        browserHints.clear()
        super.onDestroy()
    }

    private companion object {
        const val ACTION_FAVORITE = "gamut.action.FAVORITE"
        const val ACTION_REPEAT = "gamut.action.REPEAT"
        const val ACTION_SHUFFLE = "gamut.action.SHUFFLE"
        const val TAG = "GamutAuto"

        // The extras Google Assistant puts on a play-from-search request (the MediaStore.EXTRA_MEDIA_* keys).
        const val EXTRA_FOCUS = "android.intent.extra.focus"
        const val EXTRA_TITLE = "android.intent.extra.title"
        const val EXTRA_ARTIST = "android.intent.extra.artist"
        const val EXTRA_ALBUM = "android.intent.extra.album"
        const val EXTRA_PLAYLIST = "android.intent.extra.playlist"

        const val BROWSE_TIMEOUT_MS = 8_000L
        const val SEARCH_TIMEOUT_MS = 8_000L
        const val VOICE_TIMEOUT_MS = 10_000L
        const val CHANGE_DEBOUNCE_MS = 750L
        const val ARTWORK_SWAP_WAIT_MS = 1_200L
    }
}
