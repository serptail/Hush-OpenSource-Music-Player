package com.gamut.core.player

import com.gamut.core.model.Track
import com.gamut.core.player.auto.VoiceRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** How the children of a folder are laid out on a head unit. */
enum class FolderStyle { LIST, GRID }

enum class FolderKind { MIXED, PLAYLISTS, ALBUMS }

sealed interface BrowseEntry {
    val id: String

    data class Folder(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val artUrl: String? = null,
        val kind: FolderKind = FolderKind.MIXED,
        /** How this folder's own children are laid out. */
        val childStyle: FolderStyle = FolderStyle.LIST,
    ) : BrowseEntry

    data class Song(
        override val id: String,
        val track: Track,
    ) : BrowseEntry

    /** A playable row that starts its whole list, such as "Shuffle". */
    data class PlayAll(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
    ) : BrowseEntry

    /** A row that only tells the driver something. Neither playable nor browsable. */
    data class Notice(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
    ) : BrowseEntry
}

data class BrowseQueue(
    val tracks: List<Track>,
    val startIndex: Int,
)

/** What the connected controller asked for when it opened the tree. */
data class BrowseHints(
    val offline: Boolean = false,
    /** Most root rows the controller can show; Android Auto shows its root as tabs and sends 4. */
    val rootLimit: Int = DEFAULT_ROOT_LIMIT,
) {
    companion object {
        const val DEFAULT_ROOT_LIMIT = 4
    }
}

interface BrowseTreeProvider {
    suspend fun children(
        parentId: String,
        hints: BrowseHints = BrowseHints(),
    ): List<BrowseEntry>

    suspend fun item(id: String): BrowseEntry?

    /** The queue that tapping [mediaId] plays: a song plays its list from that song, a folder plays from its start. */
    suspend fun queueFor(mediaId: String): BrowseQueue?

    suspend fun search(query: String): List<BrowseEntry.Song>

    /** What an assistant's "play ..." request should play, or null when nothing matched. */
    suspend fun voice(request: VoiceRequest): BrowseQueue? = null

    /** What a bare play button should start when nothing is loaded. */
    suspend fun resumption(): BrowseQueue?

    /** Ids of folders whose children changed, so connected browsers can refresh. */
    val changes: Flow<String> get() = emptyFlow()

    /** Songs the listener has hearted, to draw the heart button of the playing song. */
    val favoriteIsrcs: Flow<Set<String>> get() = flowOf(emptySet())

    /** Hearts or un-hearts [track]. Returns whether it is a favorite afterwards. */
    suspend fun toggleFavorite(track: Track): Boolean = false

    companion object {
        const val ROOT = "root"
    }
}
