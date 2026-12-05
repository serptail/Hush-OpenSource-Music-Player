package com.gamut.core.player.auto

import java.net.URLDecoder
import java.net.URLEncoder

/** The lists a browse entry can belong to. */
sealed interface AutoList {
    data object Favorites : AutoList

    data object Recents : AutoList

    data object Downloads : AutoList

    data class Playlist(
        val id: Long,
    ) : AutoList

    data class Search(
        val query: String,
    ) : AutoList
}

/** What a row inside a list does when tapped. */
sealed interface AutoEntry {
    data class Song(
        val isrc: String,
    ) : AutoEntry

    /** Plays the whole list in order. */
    data object Play : AutoEntry

    /** Plays the whole list in a random order. */
    data object Shuffle : AutoEntry
}

/** What a media id points at. */
sealed interface AutoNode {
    data object Root : AutoNode

    /** Root requested by system "resume" surfaces; its only child is what would be resumed. */
    data object RecentRoot : AutoNode

    /** The folder that lists every playlist. */
    data object PlaylistIndex : AutoNode

    /** A folder holding a list. Never holds [AutoList.Search]: searches are not folders. */
    data class Folder(
        val list: AutoList,
    ) : AutoNode

    data class Entry(
        val list: AutoList,
        val entry: AutoEntry,
    ) : AutoNode

    /** A row that only informs ("No favorites yet"). */
    data class Notice(
        val code: String,
    ) : AutoNode
}

/**
 * The media id scheme of the browse tree.
 *
 * Ids are `list|payload`. The payload is everything after the first separator that the list needs, so an ISRC may itself
 * contain `|` or `:` (local files use `local:`). Search queries are URL-encoded, which never leaves a raw `|` behind.
 * [parse] returns null for anything that is not an id this scheme produces, so a stale or hostile id can never throw.
 */
object AutoIds {
    const val ROOT = "root"
    const val RECENT_ROOT = "recent-root"
    const val FAVORITES = "fav"
    const val RECENTS = "recent"
    const val DOWNLOADS = "dl"
    const val PLAYLISTS = "pl"
    const val SEARCH = "search"
    const val NOTICE = "notice"

    /** Longest id accepted; a real id is a few dozen characters. */
    const val MAX_LENGTH = 512

    private const val SEP = '|'
    private const val PLAY = "*play"
    private const val SHUFFLE = "*shuffle"

    fun format(node: AutoNode): String =
        when (node) {
            AutoNode.Root -> ROOT
            AutoNode.RecentRoot -> RECENT_ROOT
            AutoNode.PlaylistIndex -> PLAYLISTS
            is AutoNode.Notice -> "$NOTICE$SEP${node.code}"
            is AutoNode.Folder -> folderId(node.list)
            is AutoNode.Entry -> "${listPrefix(node.list)}$SEP${entryToken(node.entry)}"
        }

    fun song(
        list: AutoList,
        isrc: String,
    ): String = format(AutoNode.Entry(list, AutoEntry.Song(isrc)))

    fun parse(id: String): AutoNode? {
        if (id.isEmpty() || id.length > MAX_LENGTH) return null
        when (id) {
            ROOT -> return AutoNode.Root
            RECENT_ROOT -> return AutoNode.RecentRoot
            PLAYLISTS -> return AutoNode.PlaylistIndex
            FAVORITES -> return AutoNode.Folder(AutoList.Favorites)
            RECENTS -> return AutoNode.Folder(AutoList.Recents)
            DOWNLOADS -> return AutoNode.Folder(AutoList.Downloads)
        }
        if (SEP !in id) return null
        val head = id.substringBefore(SEP)
        val rest = id.substringAfter(SEP)
        return when (head) {
            FAVORITES -> entry(AutoList.Favorites, rest)
            RECENTS -> entry(AutoList.Recents, rest)
            DOWNLOADS -> entry(AutoList.Downloads, rest)
            NOTICE -> if (rest.isEmpty()) null else AutoNode.Notice(rest)
            PLAYLISTS -> {
                val playlistId = rest.substringBefore(SEP).toLongOrNull() ?: return null
                val list = AutoList.Playlist(playlistId)
                if (SEP in rest) entry(list, rest.substringAfter(SEP)) else AutoNode.Folder(list)
            }
            SEARCH -> {
                if (SEP !in rest) return null
                val query = decode(rest.substringBefore(SEP)) ?: return null
                entry(AutoList.Search(query), rest.substringAfter(SEP))
            }
            else -> null
        }
    }

    private fun entry(
        list: AutoList,
        token: String,
    ): AutoNode? =
        when (token) {
            "" -> null
            PLAY -> AutoNode.Entry(list, AutoEntry.Play)
            SHUFFLE -> AutoNode.Entry(list, AutoEntry.Shuffle)
            else -> AutoNode.Entry(list, AutoEntry.Song(token))
        }

    private fun entryToken(entry: AutoEntry): String =
        when (entry) {
            is AutoEntry.Song -> entry.isrc
            AutoEntry.Play -> PLAY
            AutoEntry.Shuffle -> SHUFFLE
        }

    private fun folderId(list: AutoList): String =
        when (list) {
            AutoList.Favorites -> FAVORITES
            AutoList.Recents -> RECENTS
            AutoList.Downloads -> DOWNLOADS
            is AutoList.Playlist -> "$PLAYLISTS$SEP${list.id}"
            is AutoList.Search -> throw IllegalArgumentException("a search is not a folder")
        }

    private fun listPrefix(list: AutoList): String =
        when (list) {
            AutoList.Favorites -> FAVORITES
            AutoList.Recents -> RECENTS
            AutoList.Downloads -> DOWNLOADS
            is AutoList.Playlist -> "$PLAYLISTS$SEP${list.id}"
            is AutoList.Search -> "$SEARCH$SEP${URLEncoder.encode(list.query, "UTF-8")}"
        }

    private fun decode(value: String): String? = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
}
