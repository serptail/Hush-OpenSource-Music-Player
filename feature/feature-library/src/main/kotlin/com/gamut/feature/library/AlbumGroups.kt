package com.gamut.feature.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.bold.DotsThreeVertical
import com.gamut.core.designsystem.ArtistLine
import com.gamut.core.designsystem.ExplicitMark
import com.gamut.core.designsystem.LocalCoverPalette
import com.gamut.core.designsystem.NowPlayingBars
import com.gamut.core.designsystem.TablerIcons
import com.gamut.core.designsystem.creditIncludes
import com.gamut.core.designsystem.ink
import com.gamut.core.designsystem.pressScale
import com.gamut.core.designsystem.splitArtists
import com.gamut.core.model.GroupedTrack
import com.gamut.core.model.Track
import java.util.Collections

// ---------------------------------------------------------------------------------------------
// Model. A playlist or the favorites is a list of entries: a loose song, or an album that was
// added as one group and is shown and managed as one.
// ---------------------------------------------------------------------------------------------

internal sealed interface ListEntry {
    /** A song that was added on its own. [item] carries the song's place in the whole list. */
    data class Single(
        val item: IndexedValue<Track>,
    ) : ListEntry

    /** An album group: its songs in order, each with its place in the whole list. */
    data class Album(
        val id: String,
        val items: List<IndexedValue<Track>>,
    ) : ListEntry {
        /** Place in the whole list of the group's first song. Distinguishes two blocks that share an id. */
        val start: Int get() = items.first().index

        val key: String get() = "album:$id:$start"

        val title: String =
            items.firstNotNullOfOrNull { it.value.album?.trim()?.takeIf { name -> name.isNotEmpty() } } ?: "Album"

        /** The artist most of the songs are credited to. */
        val artist: String =
            items
                .groupingBy { splitArtists(it.value.artist).firstOrNull() ?: it.value.artist }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                .orEmpty()

        val coverUrl: String? = items.firstNotNullOfOrNull { it.value.albumArtUrl?.takeIf { url -> url.isNotBlank() } }

        val totalMs: Long = items.sumOf { it.value.durationMs.coerceAtLeast(0L) }

        val tracks: List<Track> get() = items.map { it.value }

        fun holds(isrc: String?): Boolean = isrc != null && items.any { it.value.isrc == isrc }
    }
}

/** Splits [rows] into entries. Neighbouring songs with the same album group become one [ListEntry.Album]. */
internal fun buildEntries(rows: List<GroupedTrack>): List<ListEntry> {
    val out = ArrayList<ListEntry>()
    var i = 0
    while (i < rows.size) {
        val group = rows[i].albumGroupId
        if (group == null) {
            out += ListEntry.Single(IndexedValue(i, rows[i].track))
            i++
        } else {
            val items = ArrayList<IndexedValue<Track>>()
            while (i < rows.size && rows[i].albumGroupId == group) {
                items += IndexedValue(i, rows[i].track)
                i++
            }
            out += ListEntry.Album(group, items)
        }
    }
    return out
}

/** The same songs with no grouping, for a view that filters the list (a search shows matching songs, not albums). */
internal fun flatEntries(items: List<IndexedValue<Track>>): List<ListEntry> = items.map { ListEntry.Single(it) }

private fun ListEntry.songs(): List<Track> =
    when (this) {
        is ListEntry.Single -> listOf(item.value)
        is ListEntry.Album -> tracks
    }

private fun moveEntry(
    entries: List<ListEntry>,
    from: Int,
    delta: Int,
): List<Track>? {
    val to = from + delta
    if (from < 0 || to !in entries.indices) return null
    val moved = entries.toMutableList()
    moved.add(to, moved.removeAt(from))
    return moved.flatMap { it.songs() }
}

/**
 * The song order after moving the song at [index] one step ([delta] is -1 or +1), or null if it cannot move.
 * A song inside an album group only moves inside the group. A loose song steps over a whole group in one go.
 */
internal fun reorderTrack(
    rows: List<GroupedTrack>,
    index: Int,
    delta: Int,
): List<Track>? {
    val row = rows.getOrNull(index) ?: return null
    val group = row.albumGroupId
    if (group != null) {
        val to = index + delta
        if (rows.getOrNull(to)?.albumGroupId != group) return null
        return rows.map { it.track }.toMutableList().also { Collections.swap(it, index, to) }
    }
    val entries = buildEntries(rows)
    return moveEntry(entries, entries.indexOfFirst { it is ListEntry.Single && it.item.index == index }, delta)
}

/** The song order after moving an album group one step past a loose song or another group, or null if it cannot. */
internal fun reorderAlbum(
    rows: List<GroupedTrack>,
    albumId: String,
    delta: Int,
): List<Track>? {
    val entries = buildEntries(rows)
    return moveEntry(entries, entries.indexOfFirst { it is ListEntry.Album && it.id == albumId }, delta)
}

internal fun canMoveTrack(
    rows: List<GroupedTrack>,
    index: Int,
    delta: Int,
): Boolean = reorderTrack(rows, index, delta) != null

internal fun canMoveAlbum(
    rows: List<GroupedTrack>,
    albumId: String,
    delta: Int,
): Boolean = reorderAlbum(rows, albumId, delta) != null

// ---------------------------------------------------------------------------------------------
// Fold state. Which albums are unfolded. Survives rotation and coming back to the screen.
// ---------------------------------------------------------------------------------------------

@Stable
internal class AlbumFolds(
    initial: Set<String>,
) {
    var open by mutableStateOf(initial)
        private set

    fun isOpen(id: String): Boolean = id in open

    fun toggle(id: String) {
        open = if (id in open) open - id else open + id
    }
}

@Composable
internal fun rememberAlbumFolds(): AlbumFolds =
    rememberSaveable(
        saver = listSaver<AlbumFolds, String>(save = { it.open.toList() }, restore = { AlbumFolds(it.toSet()) }),
    ) { AlbumFolds(emptySet()) }

/**
 * Emits an album group into a lazy list: its header, then one item per song while it is unfolded. The songs reuse
 * the `"<isrc>-<index>"` keys of loose songs, so a song keeps its identity whether it is shown loose or in a group.
 */
internal fun LazyListScope.albumEntry(
    album: ListEntry.Album,
    expanded: Boolean,
    header: @Composable LazyItemScope.() -> Unit,
    child: @Composable LazyItemScope.(position: Int, item: IndexedValue<Track>) -> Unit,
) {
    item(key = album.key) { header() }
    if (expanded) {
        items(album.items.size, key = { album.songKey(it) }) { position ->
            // The wrapper carries the unfold animation: songs fade in under the header and the rows below make room.
            Box(Modifier.fillMaxWidth().animateItem()) { child(position, album.items[position]) }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The thread line, drawn the way a comment thread draws its replies: one line drops from the album,
// runs down the left of every song in it, and each song branches off it through a small curve.
// ---------------------------------------------------------------------------------------------

internal val RailWidth = 2.dp
internal val RailRadius = 12.dp
internal val RailBranch = 10.dp
private val RailGap = 8.dp

/** Distance from the rail to where a song's content starts. */
internal val RailChildInset: Dp = RailRadius + RailBranch + RailGap

/** Colour of the rail: quiet normally, the accent while a song of the album is playing. */
@Composable
internal fun railColor(
    accent: Color,
    playing: Boolean,
): Color = if (playing) accent.copy(alpha = 0.75f) else ink(0.22f)

/** One unfolded album's thread line: where its header and songs sit in a lazy list, and the line's colour. */
internal class AlbumThread(
    val headerKey: Any,
    val songKeys: List<Any>,
    val color: Color,
) {
    val lastSongKey: Any? = songKeys.lastOrNull()
}

/** The lazy-list key of the song at [position] of this album, the same one [albumEntry] gives it. */
internal fun ListEntry.Album.songKey(position: Int): String = "${items[position].value.isrc}-${items[position].index}"

/**
 * The thread of every unfolded album among [entries]. Remembered: it is rebuilt only when the entries, the fold state,
 * the playing song or the accent change, never while the list merely scrolls.
 */
@Composable
internal fun albumThreads(
    entries: List<ListEntry>,
    folds: AlbumFolds,
    nowPlayingIsrc: String?,
    accent: Color,
): List<AlbumThread> {
    val quiet = railColor(accent, playing = false)
    val active = railColor(accent, playing = true)
    val open = folds.open
    return remember(entries, open, nowPlayingIsrc, quiet, active) {
        entries.mapNotNull { entry ->
            if (entry is ListEntry.Album && entry.id in open) {
                AlbumThread(
                    headerKey = entry.key,
                    songKeys = List(entry.items.size) { entry.songKey(it) },
                    color = if (entry.holds(nowPlayingIsrc)) active else quiet,
                )
            } else {
                null
            }
        }
    }
}

/**
 * Draws the thread lines of [threads] over a lazy list. Each album's line and every branch off it are one path in a
 * single stroke, laid out from where the list has put the rows. Drawn row by row the pieces would meet at the seams
 * between rows, and a translucent colour shows every overlap as a heavier patch; drawn once there is nothing to
 * overlap. [x] is where the line sits from the list's left edge, [fromY] how far below the top of an album's header
 * it starts (just under the cover). Each song's branch leaves the line at the middle of its row.
 *
 * The cost of a frame is proportional to the rows on screen, not to the songs in the playlist: a key to thread index
 * is built once per [threads], each visible row is bucketed into its thread, and one [Path] is reused for all lines.
 */
internal fun Modifier.albumThreads(
    state: LazyListState,
    threads: List<AlbumThread>,
    x: Dp,
    fromY: Dp,
): Modifier =
    if (threads.isEmpty()) {
        this
    } else {
        drawWithCache {
            val headerOf = HashMap<Any, Int>(threads.size * 2)
            val songOf = HashMap<Any, Int>()
            threads.forEachIndexed { t, thread ->
                headerOf[thread.headerKey] = t
                thread.songKeys.forEach { songOf[it] = t }
            }
            val headers = arrayOfNulls<LazyListItemInfo>(threads.size)
            val songs = Array(threads.size) { ArrayList<LazyListItemInfo>() }
            val path = Path()
            onDrawWithContent {
                drawContent()
                val info = state.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) return@onDrawWithContent
                headers.fill(null)
                songs.forEach { it.clear() }
                for (item in visible) {
                    headerOf[item.key]?.let { headers[it] = item }
                    songOf[item.key]?.let { songs[it].add(item) }
                }
                // Item offsets start where the list's content starts, which lies below the top when there is padding.
                val origin = -info.viewportStartOffset.toFloat()
                val lineX = x.toPx()
                val radius = RailRadius.toPx()
                val branch = RailBranch.toPx()
                val startY = fromY.toPx()
                val stroke = Stroke(width = RailWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                clipRect(0f, 0f, size.width, size.height) {
                    for (t in threads.indices) {
                        val thread = threads[t]
                        val header = headers[t]
                        val rows = songs[t]
                        if (header == null && rows.isEmpty()) continue
                        val last = rows.lastOrNull()
                        val endsHere = last != null && last.key == thread.lastSongKey
                        val top = if (header != null) origin + header.offset + startY else -radius
                        val bottom =
                            if (endsHere) origin + last!!.offset + last.size / 2f - radius else size.height + radius
                        path.rewind()
                        if (bottom > top) {
                            path.moveTo(lineX, top)
                            path.lineTo(lineX, bottom)
                        }
                        for (song in rows) {
                            val mid = origin + song.offset + song.size / 2f
                            // Every curve starts with its own moveTo: the last one would otherwise be joined to the tip
                            // of the branch before it by a straight line. The last curve starts where the line ends.
                            path.moveTo(lineX, mid - radius)
                            path.arcTo(Rect(lineX, mid - radius * 2f, lineX + radius * 2f, mid), 180f, -90f, false)
                            path.lineTo(lineX + radius + branch, mid)
                        }
                        drawPath(path, thread.color, style = stroke)
                    }
                }
            }
        }
    }

// ---------------------------------------------------------------------------------------------
// Rows. The content of an album header and of a song inside an album, without any padding, fill,
// shape or click handling: every list style wraps them in its own.
// ---------------------------------------------------------------------------------------------

private fun runtimeLabel(ms: Long): String {
    val minutes = (ms / 60_000L).coerceAtLeast(0L)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

private fun songCountLabel(n: Int) = if (n == 1) "1 song" else "$n songs"

private fun lengthLabel(ms: Long): String {
    val seconds = ms / 1000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Album title with the count and running time under it, then the fold arrow and, when given, a menu button. */
@Composable
internal fun RowScope.AlbumHeaderContent(
    album: ListEntry.Album,
    expanded: Boolean,
    playing: Boolean,
    accent: Color,
    cover: @Composable () -> Unit,
    onMore: (() -> Unit)?,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    subtitleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    titleColor: Color = ink(),
    subtitleColor: Color = ink(0.6f),
) {
    cover()
    Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (playing) NowPlayingBars(color = accent, modifier = Modifier.padding(end = 8.dp))
            Text(
                album.title,
                style = titleStyle.copy(fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium),
                color = if (playing) accent else titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        val parts =
            listOfNotNull(
                album.artist.takeIf { it.isNotBlank() },
                songCountLabel(album.items.size),
                runtimeLabel(album.totalMs).takeIf { album.totalMs > 0 },
            )
        Text(
            parts.joinToString(" \u00B7 "),
            style = subtitleStyle,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
    val turn by animateFloatAsState(if (expanded) 180f else 0f, tween(200), label = "album-fold-arrow")
    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Icon(
            TablerIcons.ChevronDown,
            if (expanded) "Fold album" else "Unfold album",
            tint = ink(0.7f),
            modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
        )
    }
    if (onMore != null) {
        Box(Modifier.size(40.dp).pressScale(onClick = onMore), contentAlignment = Alignment.Center) {
            Icon(PhosphorIcons.Bold.DotsThreeVertical, "Album options", tint = ink(0.7f), modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * One song inside an unfolded album: its number in the album, title, the artist when it differs from the album's,
 * and its length. There is no cover; the album's cover is on the header. [trailing] adds the style's own buttons.
 */
@Composable
internal fun RowScope.AlbumChildContent(
    number: Int,
    track: Track,
    showArtist: Boolean,
    playing: Boolean,
    accent: Color,
    onArtist: (String) -> Unit,
    belowTitle: @Composable () -> Unit = {},
    showLength: Boolean = true,
    trailing: @Composable RowScope.() -> Unit = {},
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
        if (playing) {
            NowPlayingBars(color = accent)
        } else {
            Text(number.toString(), style = MaterialTheme.typography.bodyMedium, color = ink(0.4f))
        }
    }
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExplicitMark(track.isExplicit, ink(0.6f), size = 13.dp)
            Text(
                track.title,
                style = titleStyle.copy(fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium),
                color = if (playing) accent else ink(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (showArtist) {
            ArtistLine(track.artist, track.album, onArtist, stackSize = 16.dp, modifier = Modifier.padding(top = 2.dp)) { m ->
                Text(
                    track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = ink(0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = m,
                )
            }
        }
        belowTitle()
    }
    if (showLength && track.durationMs > 0) {
        Text(
            lengthLabel(track.durationMs),
            style = MaterialTheme.typography.bodySmall,
            color = ink(0.4f),
            modifier = Modifier.padding(start = 4.dp),
        )
    }
    trailing()
}

/**
 * Whether a song should show its artist inside an album: only when the album's own artist isn't among its credits. A
 * collaboration that includes the album's artist is treated like any other song of the album, so a multi-artist credit
 * never turns up in an album where the other songs name no artist.
 */
internal fun showsArtistInAlbum(
    track: Track,
    album: ListEntry.Album,
): Boolean = !creditIncludes(track.artist, album.artist)

// ---------------------------------------------------------------------------------------------
// The album's own menu.
// ---------------------------------------------------------------------------------------------

private val MenuShape = RoundedCornerShape(16.dp)
private val MenuDanger = Color(0xFFFF6B6B)

/**
 * Options for an album group: play it, move it, split it into loose songs, or take it out. Taking it out asks
 * first, because it removes every song of the album at once.
 */
@Composable
internal fun AlbumGroupMenu(
    album: ListEntry.Album,
    coverShape: Shape,
    removeLabel: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    showMove: Boolean,
    pendingDownloads: Int,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onDownload: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onUngroup: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val base = LocalCoverPalette.current.base
    var confirming by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MenuShape)
                .background(base)
                .background(ink(0.08f))
                .padding(vertical = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverImage(
                    resolveCoverUrl(album.coverUrl, 160),
                    Modifier.size(44.dp).softCover(coverShape),
                )
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(album.title, style = MaterialTheme.typography.titleMedium, color = ink(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(album.artist.takeIf { it.isNotBlank() }, songCountLabel(album.items.size)).joinToString(" \u00B7 "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ink(0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ink(0.10f)))
            if (confirming) {
                Text(
                    "Remove ${songCountLabel(album.items.size)} of \u201C${album.title}\u201D?",
                    style = MaterialTheme.typography.titleMedium,
                    color = ink(),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Cancel",
                        style = MaterialTheme.typography.titleMedium,
                        color = ink(0.8f),
                        modifier = Modifier.pressScale(onClick = { confirming = false }).padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                    Text(
                        "Remove",
                        style = MaterialTheme.typography.titleMedium,
                        color = MenuDanger,
                        modifier =
                            Modifier
                                .pressScale(onClick = {
                                    onRemove()
                                    onDismiss()
                                }).padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            } else {
                MenuAction(TablerIcons.PlayRegular, "Play album", true) {
                    onPlay()
                    onDismiss()
                }
                MenuAction(TablerIcons.Shuffle, "Shuffle album", true) {
                    onShuffle()
                    onDismiss()
                }
                // Queues every song of the album that is not on the device yet, in one go.
                MenuAction(
                    TablerIcons.CircleArrowDown,
                    if (pendingDownloads > 0) "Download album" else "Album downloaded",
                    pendingDownloads > 0,
                ) {
                    onDownload()
                    onDismiss()
                }
                if (showMove) {
                    MenuAction(TablerIcons.ArrowUp, "Move up", canMoveUp) {
                        onMoveUp()
                        onDismiss()
                    }
                    MenuAction(TablerIcons.ArrowDown, "Move down", canMoveDown) {
                        onMoveDown()
                        onDismiss()
                    }
                }
                MenuAction(TablerIcons.Stack, "Ungroup songs", true) {
                    onUngroup()
                    onDismiss()
                }
                MenuAction(TablerIcons.Trash, removeLabel, true, danger = true) { confirming = true }
            }
        }
    }
}

@Composable
private fun MenuAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.3f
    val tint = if (danger) MenuDanger else ink()
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.pressScale(onClick = onClick, scaleDown = 0.98f) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint.copy(alpha = tint.alpha * 0.85f * alpha), modifier = Modifier.size(22.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = tint.copy(alpha = tint.alpha * alpha),
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
