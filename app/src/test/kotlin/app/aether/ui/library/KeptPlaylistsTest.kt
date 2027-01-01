package app.aether.ui.library

import app.aether.KeepSync
import app.aether.core.data.LocalPlaylist
import app.aether.core.data.PlaylistSnapshots
import app.aether.core.model.Artwork
import app.aether.core.model.MediaId
import app.aether.core.model.Playlist
import app.aether.core.model.Track
import app.aether.player.Downloads
import app.aether.ui.common.ListOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptPlaylistsTest {

    private fun track(id: String, title: String = id) = Track(MediaId("ytm:$id"), title, artists = emptyList())
    private fun entry(id: String, status: Downloads.Status = Downloads.Status.Kept, progress: Float = 1f) =
        MediaId("ytm:$id") to Downloads.Entry(track(id), status, progress)

    private fun snapshot(id: String, title: String, songIds: List<String>, keptFrom: Boolean = true, keptAt: Long = 0L) =
        MediaId("ytm:$id") to PlaylistSnapshots.Snapshot(
            playlist = Playlist(MediaId("ytm:$id"), title, author = "Someone", trackCount = songIds.size, artwork = Artwork.None),
            songs = songIds.map { MediaId("ytm:$it") },
            keptFrom = keptFrom,
            keptAt = keptAt,
        )

    private fun local(id: Long, title: String, createdAt: Long = 0L) = LocalPlaylist(
        id = id,
        title = title,
        description = null,
        artworkUri = null,
        folderId = null,
        count = 0,
        updatedAt = createdAt,
        createdAt = createdAt,
        preview = emptyList(),
    )

    @Test
    fun emptyDownloads_returnsNoGroups() {
        assertTrue(keptPlaylistGroups(emptyMap(), emptyMap(), emptyList(), emptyMap(), emptySet()).isEmpty())
    }

    @Test
    fun groupsCataloguePlaylistsSeparately_andLeavesLooseSongsInOtherSongs() {
        val entries = linkedMapOf(
            entry("a1"), entry("a2"),
            entry("b1"), entry("shared"),
            entry("loose"),
        )
        val snapshots = linkedMapOf(
            snapshot("PL1", "Phonk", listOf("a1", "shared", "a2"), keptFrom = true, keptAt = 10),
            snapshot("PL2", "Ambient", listOf("b1", "shared", "b2"), keptFrom = true, keptAt = 20),
            // Merely browsed, never kept from: must not create a folder.
            snapshot("PL3", "Top 50", listOf("loose"), keptFrom = false, keptAt = 30),
        )
        val groups = keptPlaylistGroups(entries, snapshots, emptyList(), emptyMap(), emptySet())

        assertEquals(listOf("Phonk", "Ambient", "Other songs"), groups.map { it.title })
        assertEquals(listOf("a1", "shared", "a2"), groups[0].tracks.map { it.title })
        assertEquals("3 songs", groups[0].detail)
        assertEquals(listOf("b1", "shared"), groups[1].tracks.map { it.title })
        assertEquals("2 of 3 kept", groups[1].detail)
        assertEquals(listOf("loose"), groups[2].tracks.map { it.title })
        assertTrue(groups[2].isOther)
    }

    @Test
    fun looseSongsOnly_usesKeptSongsTitle() {
        val entries = linkedMapOf(entry("x"), entry("y"))
        val groups = keptPlaylistGroups(entries, emptyMap(), emptyList(), emptyMap(), emptySet())

        assertEquals(1, groups.size)
        assertEquals("Kept songs", groups[0].title)
        assertEquals("2 songs", groups[0].detail)
        assertTrue(groups[0].isOther)
    }

    @Test
    fun downloadingSongs_showInPlaylistFolderImmediately() {
        val entries = linkedMapOf(
            entry("s1", Downloads.Status.Kept),
            entry("s2", Downloads.Status.Keeping, 0.4f),
            entry("s3", Downloads.Status.Queued, 0f),
        )
        val snapshots = linkedMapOf(
            snapshot("PL1", "Road Trip", listOf("s1", "s2"), keptFrom = true, keptAt = 100),
            snapshot("PL2", "Focus", listOf("s3"), keptFrom = true, keptAt = 200),
        )
        val groups = keptPlaylistGroups(entries, snapshots, emptyList(), emptyMap(), emptySet())

        assertEquals(2, groups.size)
        assertEquals("1 kept  ·  1 keeping", groups[0].detail)
        assertEquals(setOf(MediaId("ytm:s2")), groups[0].comingIds)
        assertEquals("Keeping 1", groups[1].detail)
        assertEquals(setOf(MediaId("ytm:s3")), groups[1].comingIds)
    }

    @Test
    fun followedLocalPlaylists_areGroupedSeparately() {
        val entries = linkedMapOf(entry("l1"), entry("l2"))
        val localList = listOf(local(7L, "Gym", createdAt = 500L))
        val songIds = mapOf(7L to listOf(MediaId("ytm:l1"), MediaId("ytm:l2")))
        val groups = keptPlaylistGroups(entries, emptyMap(), localList, songIds, setOf(KeepSync.local(7L)))

        assertEquals(1, groups.size)
        assertEquals("local:7", groups[0].key)
        assertEquals("Gym", groups[0].title)
        assertEquals(7L, groups[0].localId)
        assertEquals(listOf("l1", "l2"), groups[0].tracks.map { it.title })
    }

    @Test
    fun inKeptOrder_sortsPlaylistsAndKeepsOtherSongsLast() {
        val entries = linkedMapOf(entry("a"), entry("b"), entry("c"), entry("loose"))
        val snapshots = linkedMapOf(
            snapshot("PL1", "Zebra", listOf("a"), keptAt = 10),
            snapshot("PL2", "Alpha", listOf("b"), keptAt = 30),
            snapshot("PL3", "Middle", listOf("c"), keptAt = 20),
        )
        val groups = keptPlaylistGroups(entries, snapshots, emptyList(), emptyMap(), emptySet())

        assertEquals(listOf("Alpha", "Middle", "Zebra", "Other songs"), groups.inKeptOrder(ListOrder.AToZ).map { it.title })
        assertEquals(listOf("Zebra", "Middle", "Alpha", "Other songs"), groups.inKeptOrder(ListOrder.ZToA).map { it.title })
        assertEquals(listOf("Alpha", "Middle", "Zebra", "Other songs"), groups.inKeptOrder(ListOrder.Added).map { it.title })
    }

    @Test
    fun failedEntriesOnly_areIgnored() {
        val entries = linkedMapOf(entry("bad", Downloads.Status.Failed, 0f))
        val snapshots = linkedMapOf(snapshot("PL1", "Broken", listOf("bad"), keptFrom = true))
        assertTrue(keptPlaylistGroups(entries, snapshots, emptyList(), emptyMap(), emptySet()).isEmpty())
    }

    @Test
    fun keepSyncLocalIdOf_parsesLocalKeysOnly() {
        assertEquals(42L, KeepSync.localIdOf(KeepSync.local(42L)))
        assertNull(KeepSync.localIdOf(KeepSync.playlist(MediaId("ytm:PL1"))))
        assertNull(KeepSync.localIdOf(KeepSync.album(MediaId("ytm:AL1"))))
        assertNull(KeepSync.localIdOf("local|notanumber"))
    }
}
