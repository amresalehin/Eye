package com.amresalehin.emregallery.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaIndexStoreTest {

    private lateinit var context: Context
    private lateinit var store: MediaIndexStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("media_index.db")
        store = MediaIndexStore(context)
    }

    @After
    fun tearDown() {
        store.close()
    }

    @Test
    fun stagedFullSyncIsInvisibleUntilCommittedAndReplacesOnlyItsVolume() {
        val primary = record(
            id = 1L,
            uri = "content://media/external/images/media/1",
            volume = "external_primary"
        )
        val removable = record(
            id = 2L,
            uri = "content://media/external/images/media/2",
            volume = "ABCD-1234"
        )

        store.stageFullSyncBatch("primary-first", listOf(primary))
        assertFalse(store.hasIndexedSnapshot())
        assertTrue(store.loadAllMedia().isEmpty())

        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "primary-first",
            version = "version-1",
            generation = 10L,
            permissionScope = "all",
            auditMillis = 100L
        )
        store.stageFullSyncBatch("removable-first", listOf(removable))
        store.commitFullSync(
            volumeName = "ABCD-1234",
            syncToken = "removable-first",
            version = "version-1",
            generation = 5L,
            permissionScope = "all",
            auditMillis = 100L
        )

        val replacement = record(
            id = 3L,
            uri = "content://media/external/images/media/3",
            volume = "external_primary"
        )
        store.stageFullSyncBatch("primary-second", listOf(replacement))
        assertEquals(2, store.loadAllMedia().size)

        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "primary-second",
            version = "version-1",
            generation = 20L,
            permissionScope = "all",
            auditMillis = 200L
        )

        assertEquals(
            setOf(replacement.item.uri, removable.item.uri),
            store.loadAllMedia().map { it.uri }.toSet()
        )
        assertEquals(20L, store.getSyncState("external_primary")?.generation)
        assertEquals(5L, store.getSyncState("ABCD-1234")?.generation)
    }

    @Test
    fun indexedMediaCanBeReadInStableKeysetPagesWithoutDuplicatesOrGaps() {
        val records = (1L..5L).map { id ->
            val base = record(id, "content://media/external/images/media/$id", "external_primary")
            if (id == 4L || id == 5L) {
                base.copy(item = base.item.copy(dateTakenMillis = 5_000L))
            } else {
                base
            }
        } + record(
            id = 4L,
            uri = "content://media/external/images/media/4-duplicate",
            volume = "external_primary"
        ).let { it.copy(item = it.item.copy(dateTakenMillis = 5_000L)) }
        store.stageFullSyncBatch("paged-index", records)
        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "paged-index",
            version = "version-1",
            generation = 5L,
            permissionScope = "all",
            auditMillis = 100L
        )

        val first = store.loadMediaPage(pageSize = 2)
        val second = store.loadMediaPage(pageSize = 2, after = first.nextCursor)
        val third = store.loadMediaPage(pageSize = 2, after = second.nextCursor)

        assertEquals(
            listOf(
                "content://media/external/images/media/4",
                "content://media/external/images/media/4-duplicate"
            ),
            first.items.map { it.uri }
        )
        assertEquals(listOf(5L, 3L), second.items.map { it.id })
        assertEquals(listOf(2L, 1L), third.items.map { it.id })
        assertTrue(first.hasMore)
        assertTrue(second.hasMore)
        assertFalse(third.hasMore)
        val allPagedUris = (first.items + second.items + third.items).map { it.uri }
        assertEquals(6, allPagedUris.size)
        assertEquals(6, allPagedUris.toSet().size)
    }

    @Test
    fun fullTextSearchSupportsPrefixInfixAndStagedMedia() {
        val item = record(
            id = 21L,
            uri = "content://media/external/images/media/21",
            volume = "external_primary"
        ).copy(
            item = record(
                id = 21L,
                uri = "content://media/external/images/media/21",
                volume = "external_primary"
            ).item.copy(
                name = "Everest_Mountain_View.jpg",
                relativePath = "DCIM/Travel Photos/"
            )
        )

        store.stageFullSyncBatch("fts-stage", listOf(item))

        val prefixMatch = store.searchMetadataMatchScores("Ever")
        assertTrue(prefixMatch?.containsKey(item.item.uri) == true)

        // Match text in the middle of a filename token, not only its prefix.
        val infixMatch = store.searchMetadataMatchScores("Mount")
        assertTrue(infixMatch?.containsKey(item.item.uri) == true)

        // Folder names support both token-prefix and in-token substring matching.
        val folderMatch = store.searchMetadataMatchScores("Travel")
        assertTrue(folderMatch?.containsKey(item.item.uri) == true)
        val folderInfixMatch = store.searchMetadataMatchScores("avel")
        assertTrue(folderInfixMatch?.containsKey(item.item.uri) == true)

        store.discardStagedSync("fts-stage")
        assertNull(store.searchMetadataMatchScores("Mount"))
    }

    @Test
    fun incrementalUpdatesReplaceOldSearchTerms() {
        val original = record(22L, "content://media/external/images/media/22", "external_primary")
            .copy(item = record(22L, "content://media/external/images/media/22", "external_primary").item.copy(name = "OldMountain.jpg"))
        store.stageFullSyncBatch("initial-fts", listOf(original))
        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "initial-fts",
            version = "version-1",
            generation = 10L,
            permissionScope = "all",
            auditMillis = 100L
        )
        assertTrue(store.searchMetadataMatchScores("Mountain")?.containsKey(original.item.uri) == true)

        val changed = original.copy(item = original.item.copy(name = "NewBeach.jpg"))
        store.applyIncrementalBatch(listOf(changed))

        assertFalse(store.searchMetadataMatchScores("Mountain")?.containsKey(original.item.uri) == true)
        assertTrue(store.searchMetadataMatchScores("Beach")?.containsKey(original.item.uri) == true)
    }

    @Test
    fun incrementalBatchUpdatesExistingRowsAndAdvancesCheckpoint() {
        val original = record(
            id = 7L,
            uri = "content://media/external/images/media/7",
            volume = "external_primary"
        )
        store.stageFullSyncBatch("initial", listOf(original))
        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "initial",
            version = "version-1",
            generation = 10L,
            permissionScope = "all",
            auditMillis = 100L
        )

        val changed = original.copy(
            item = original.item.copy(name = "renamed.jpg", sizeBytes = 99L),
            generationModified = 18L
        )
        store.applyIncrementalBatch(listOf(changed))
        store.commitIncrementalSync(
            volumeName = "external_primary",
            version = "version-1",
            generation = 18L,
            permissionScope = "all"
        )

        val saved = store.loadAllMedia().single()
        assertEquals("renamed.jpg", saved.name)
        assertEquals(99L, saved.sizeBytes)
        assertEquals(18L, store.getSyncState("external_primary")?.generation)
        assertEquals(100L, store.getSyncState("external_primary")?.membershipAuditMillis)
    }

    @Test
    fun videoRotationMetadataSurvivesStagedCommitAndIndexReload() {
        val video = record(
            id = 39L,
            uri = "content://media/external/video/media/39",
            volume = "external_primary"
        ).copy(
            item = record(
                id = 39L,
                uri = "content://media/external/video/media/39",
                volume = "external_primary"
            ).item.copy(
                isVideo = true,
                width = 1920,
                height = 1080,
                orientationDegrees = 90
            )
        )

        store.stageFullSyncBatch("rotation-sync", listOf(video))
        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "rotation-sync",
            version = "version-1",
            generation = 39L,
            permissionScope = "all",
            auditMillis = 100L
        )

        assertEquals(90, store.loadAllMedia().single().orientationDegrees)

        val changed = video.copy(item = video.item.copy(orientationDegrees = 270))
        store.applyIncrementalBatch(listOf(changed))
        assertEquals(270, store.loadAllMedia().single().orientationDegrees)
    }

    @Test
    fun membershipReconciliationRemovesMissingRowsAndRecordsAuditTime() {
        val first = record(1L, "content://media/external/images/media/1", "external_primary")
        val second = record(2L, "content://media/external/images/media/2", "external_primary")
        store.stageFullSyncBatch("initial", listOf(first, second))
        store.commitFullSync(
            volumeName = "external_primary",
            syncToken = "initial",
            version = "version-1",
            generation = 10L,
            permissionScope = "all",
            auditMillis = 100L
        )

        val removed = store.reconcileMembership(
            volumeName = "external_primary",
            presentUris = setOf(first.item.uri),
            checkedAtMillis = 500L
        )

        assertEquals(listOf(second.item.uri), removed)
        assertEquals(listOf(first.item.uri), store.loadAllMedia().map { it.uri })
        assertEquals(500L, store.getSyncState("external_primary")?.membershipAuditMillis)
    }

    @Test
    fun unavailableVolumeRowsAreRemovedFromTheIndex() {
        val item = record(11L, "content://media/external/images/media/11", "REMOVABLE")
        store.stageFullSyncBatch("removable", listOf(item))
        store.commitFullSync(
            volumeName = "REMOVABLE",
            syncToken = "removable",
            version = "version-1",
            generation = 1L,
            permissionScope = "all",
            auditMillis = 100L
        )

        val removed = store.removeUnavailableVolumes(setOf("external_primary"))

        assertEquals(listOf(item.item.uri), removed)
        assertTrue(store.loadAllMedia().isEmpty())
        assertNull(store.getSyncState("REMOVABLE"))
    }

    private fun record(id: Long, uri: String, volume: String) = MediaStoreMediaRecord(
        item = MediaItem(
            id = id,
            uri = uri,
            name = "image_$id.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = id,
            dateTakenMillis = id * 1_000L,
            sizeBytes = 10L,
            width = 100,
            height = 100,
            relativePath = "Pictures/Test/",
            isVideo = false
        ),
        volumeName = volume,
        generationAdded = id,
        generationModified = id
    )
}
