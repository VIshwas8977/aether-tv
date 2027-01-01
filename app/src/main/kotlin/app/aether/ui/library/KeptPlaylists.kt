package app.aether.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.KeepSync
import app.aether.core.data.LocalPlaylist
import app.aether.core.data.PlaylistSnapshots
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.Strapline
import app.aether.core.model.Artwork
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.core.model.songCount
import app.aether.player.Downloads
import app.aether.ui.FolderPreview
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.Colophon
import app.aether.ui.common.ListOrder
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.OrderBy
import app.aether.ui.common.OrderKey
import app.aether.ui.common.inOrder
import app.aether.ui.common.rememberDerived
import app.aether.ui.common.rememberOrdering
import app.aether.ui.common.rememberPageListState
import app.aether.ui.detail.BackLine
import app.aether.ui.detail.HeadKey
import app.aether.ui.detail.SleeveHead
import app.aether.ui.detail.SleeveLabel
import app.aether.ui.detail.UnderKeys
import app.aether.ui.detail.sleeveTracks
import app.aether.ui.folderPreview
import app.aether.ui.rememberStagedRows
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal const val OtherKeptKey = "other"

/**
 * A playlist's kept songs, shown as a single folder inside the Library's Kept tab.
 * Songs kept on their own (not belonging to any kept playlist) are gathered under [isOther].
 */
@Immutable
internal data class KeptPlaylistGroup(
    val key: String,
    val title: String,
    val detail: String,
    val artwork: Artwork,
    val tracks: List<Track>,
    val comingCount: Int,
    val comingIds: Set<MediaId>,
    val totalCount: Int,
    val keptAt: Long,
    val catalogueId: MediaId? = null,
    val localId: Long? = null,
    val isOther: Boolean = false,
) {
    val folderKey: String get() = "folder:kept:$key"

    val preview: FolderPreview
        get() = FolderPreview(
            key = folderKey,
            title = title,
            detail = detail,
            artwork = artwork,
            files = tracks.take(3).map { FolderFile(it.title, it.artwork) },
        )
}

internal fun keptPlaylistDetail(keptCount: Int, comingCount: Int, totalCount: Int): String = when {
    comingCount > 0 && keptCount > 0 -> "$keptCount kept  ·  $comingCount keeping"
    comingCount > 0 -> "Keeping $comingCount"
    keptCount < totalCount -> "$keptCount of $totalCount kept"
    else -> songCount(keptCount)
}

/**
 * Groups downloaded and downloading songs into separate playlists using saved playlist snapshots
 * (and any followed local playlists). Songs not belonging to any kept playlist are placed in a
 * single trailing group so nothing kept on the phone disappears.
 */
internal fun keptPlaylistGroups(
    entries: Map<MediaId, Downloads.Entry>,
    snapshots: Map<MediaId, PlaylistSnapshots.Snapshot>,
    localPlaylists: List<LocalPlaylist>,
    localSongIds: Map<Long, List<MediaId>>,
    keptCollections: Set<String>,
): List<KeptPlaylistGroup> {
    if (entries.isEmpty()) return emptyList()
    val keptMap = LinkedHashMap<MediaId, Track>()
    val comingIds = LinkedHashSet<MediaId>()
    entries.forEach { (id, entry) ->
        when (entry.status) {
            Downloads.Status.Kept -> keptMap[id] = entry.track
            Downloads.Status.Keeping, Downloads.Status.Queued -> comingIds += id
            Downloads.Status.Failed -> Unit
        }
    }
    if (keptMap.isEmpty() && comingIds.isEmpty()) return emptyList()

    val groups = ArrayList<KeptPlaylistGroup>()
    val groupedKeptIds = HashSet<MediaId>()
    val groupedComingIds = HashSet<MediaId>()

    snapshots.values
        .filter { it.keptFrom || KeepSync.playlist(it.playlist.id) in keptCollections }
        .forEach { snapshot ->
            val ids = snapshot.songs.distinct()
            val tracks = ids.mapNotNull { keptMap[it] }
            val coming = ids.filter { it in comingIds }
            if (tracks.isEmpty() && coming.isEmpty()) return@forEach
            tracks.forEach { groupedKeptIds += it.id }
            groupedComingIds += coming
            val artwork = snapshot.playlist.artwork.takeIf { !it.isEmpty }
                ?: tracks.firstOrNull()?.artwork
                ?: Artwork.None
            groups += KeptPlaylistGroup(
                key = "playlist:${snapshot.playlist.id.value}",
                title = snapshot.playlist.title,
                detail = keptPlaylistDetail(tracks.size, coming.size, ids.size),
                artwork = artwork,
                tracks = tracks,
                comingCount = coming.size,
                comingIds = coming.toSet(),
                totalCount = ids.size,
                keptAt = snapshot.keptAt,
                catalogueId = snapshot.playlist.id,
            )
        }

    localPlaylists
        .filter { KeepSync.local(it.id) in keptCollections }
        .forEach { playlist ->
            val ids = localSongIds[playlist.id].orEmpty().distinct()
            val tracks = ids.mapNotNull { keptMap[it] }
            val coming = ids.filter { it in comingIds }
            if (tracks.isEmpty() && coming.isEmpty()) return@forEach
            tracks.forEach { groupedKeptIds += it.id }
            groupedComingIds += coming
            val artwork = tracks.firstOrNull()?.artwork
                ?: playlist.preview.firstOrNull()?.artwork
                ?: Artwork.None
            groups += KeptPlaylistGroup(
                key = "local:${playlist.id}",
                title = playlist.title,
                detail = keptPlaylistDetail(tracks.size, coming.size, ids.size),
                artwork = artwork,
                tracks = tracks,
                comingCount = coming.size,
                comingIds = coming.toSet(),
                totalCount = ids.size,
                keptAt = playlist.createdAt,
                localId = playlist.id,
            )
        }

    val otherTracks = keptMap.values.filter { it.id !in groupedKeptIds }
    val otherComingIds = comingIds.filter { it !in groupedComingIds }.toSet()
    if (otherTracks.isNotEmpty() || otherComingIds.isNotEmpty()) {
        val title = if (groups.isEmpty()) "Kept songs" else "Other songs"
        groups += KeptPlaylistGroup(
            key = OtherKeptKey,
            title = title,
            detail = keptPlaylistDetail(otherTracks.size, otherComingIds.size, otherTracks.size + otherComingIds.size),
            artwork = otherTracks.firstOrNull()?.artwork ?: Artwork.None,
            tracks = otherTracks,
            comingCount = otherComingIds.size,
            comingIds = otherComingIds,
            totalCount = otherTracks.size + otherComingIds.size,
            keptAt = 0L,
            isOther = true,
        )
    }

    return groups
}

/** Orders kept playlists while keeping the trailing "Other songs" folder at the end. */
internal fun List<KeptPlaylistGroup>.inKeptOrder(order: ListOrder): List<KeptPlaylistGroup> {
    val playlists = filter { !it.isOther }
        .inOrder(order, OrderBy(name = { it.title }, added = { it.keptAt }))
    val other = filter { it.isOther }
    return playlists + other
}

/** Observes song ids only for local playlists that are actively followed by [KeepSync]. */
@Composable
internal fun rememberKeptLocalSongIds(keptCollections: Set<String>): State<Map<Long, List<MediaId>>> {
    val library = LocalContainer.current.library
    val localIds = remember(keptCollections) { keptCollections.mapNotNull(KeepSync::localIdOf).sorted() }
    return remember(library, localIds) {
        if (localIds.isEmpty()) flowOf(emptyMap())
        else combine(localIds.map { id -> library.songIds(id).map { ids -> id to ids.map(::MediaId) } }) { pairs ->
            pairs.toMap()
        }
    }.collectAsStateWithLifecycle(emptyMap())
}

/** One playlist's kept songs, opening directly from its folder in the Library's Kept tab. */
@Composable
fun KeptPlaylistScreen(key: String) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val entries = container.downloads.entries.collectAsStateWithLifecycle()
    val snapshots = container.snapshots.all.collectAsStateWithLifecycle()
    val localPlaylists = remember(container.library) { container.library.playlistsWithPreview() }.collectAsStateWithLifecycle(emptyList())
    val keptCollections = container.settings.keptCollections.collectAsStateWithLifecycle()
    val localSongIds = rememberKeptLocalSongIds(keptCollections.value)
    val isOther = key == OtherKeptKey
    val ordering = rememberOrdering(
        list = "kept-list:$key",
        offered = if (isOther) ListOrder.Songs else ListOrder.CataloguePlaylist,
        fallback = if (isOther) ListOrder.Added else ListOrder.Own,
    )
    val group by rememberDerived(key) {
        keptPlaylistGroups(
            entries = entries.value,
            snapshots = snapshots.value,
            localPlaylists = localPlaylists.value,
            localSongIds = localSongIds.value,
            keptCollections = keptCollections.value,
        ).firstOrNull { it.key == key }
    }
    val current = group
    val shown = remember(current?.tracks, ordering.order) {
        current?.tracks.orEmpty().inOrder(ordering.order, OrderBy.Songs)
    }
    val comingText by rememberDerived(key) {
        val g = group ?: return@rememberDerived null
        if (g.comingIds.isEmpty()) return@rememberDerived null
        val under = g.comingIds.mapNotNull { id ->
            entries.value[id]?.takeIf { it.status == Downloads.Status.Keeping || it.status == Downloads.Status.Queued }
        }
        if (under.isEmpty()) null
        else "Keeping ${under.size}  ·  ${(under.sumOf { it.progress.toDouble() } / under.size * 100).toInt()}%"
    }
    val play: (Int) -> Unit = { i -> actions.play(shown, i) }
    val preview = folderPreview("folder:kept:$key")
    val staged = rememberStagedRows(current != null)
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        item { BackLine() }
        item(key = "head") {
            val headTitle = current?.title ?: preview?.title ?: "Kept"
            val headDetail = current?.detail ?: preview?.detail
            val headArtwork = preview?.artwork ?: current?.artwork ?: Artwork.None
            val headFiles = preview?.files ?: current?.tracks?.take(3)?.map { FolderFile(it.title, it.artwork) }.orEmpty()
            val openFull: (() -> Unit)? = when {
                current?.catalogueId != null -> { { actions.nav.open(Route.Playlist(current.catalogueId)) } }
                current?.localId != null -> { { actions.nav.open(Route.LocalPlaylist(current.localId)) } }
                else -> null
            }
            SleeveHead(headTitle, headDetail, headArtwork, headFiles) {
                if (shown.isNotEmpty()) PlayRow(
                    shown,
                    last = openFull?.let { open ->
                        { GlassCircle(Glyph.Forward, "Open full playlist", open, size = HeadKey) }
                    },
                ) else if (openFull != null) {
                    GlassCircle(Glyph.Forward, "Open full playlist", openFull, size = HeadKey)
                }
            }
        }
        val n = staged.value
        if (n <= 0) return@LazyColumn
        if (current == null) {
            item { Notice("Nothing kept here", "This playlist's songs are no longer on this phone.") }
        } else {
            comingText?.let { status ->
                item(key = "coming") {
                    Box(Modifier.fillMaxWidth().padding(bottom = UnderKeys), contentAlignment = Alignment.Center) {
                        Strapline(status)
                    }
                }
            }
            if (shown.isEmpty()) {
                item { Notice("Keeping songs", "Songs appear here as they finish downloading.") }
            } else {
                if (shown.size > 1) item(key = "order") { OrderKey(ordering, Modifier.padding(bottom = UnderKeys)) }
                sleeveTracks(shown, keyPrefix = "kp", count = n, onPlay = play)
                if (n == Int.MAX_VALUE) item(key = "label") {
                    SleeveLabel(shown.first().artwork, current.title, "Kept on this phone", shown)
                }
            }
        }
        if (n == Int.MAX_VALUE) item(key = "colophon") { Colophon() }
    }
}
