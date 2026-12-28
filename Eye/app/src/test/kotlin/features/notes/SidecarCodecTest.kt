package com.amresalehin.emregallery.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TagSpacesSidecarCodecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractFilenameTags_handlesStandardCompoundAndMultiBracketNames() {
        assertEquals(
            listOf("vacation", "alps"),
            TagSpacesSidecarCodec.extractFilenameTags("IMG-2653[vacation alps].jpg")
        )
        assertEquals(
            listOf("backup", "2026"),
            TagSpacesSidecarCodec.extractFilenameTags("archive[backup 2026].tar.gz")
        )
        // Multi-bracket fix: parses final tag container instead of literal `[draft]`
        assertEquals(
            listOf("cardio", "notes"),
            TagSpacesSidecarCodec.extractFilenameTags("report [draft] [cardio notes].pdf")
        )
        // Dot inside tag container must not be mistaken for a file extension
        assertEquals("", TagSpacesSidecarCodec.extractFileExtension("[20261220 89.4kg]"))
        assertEquals(
            listOf("20261220", "89.4kg"),
            TagSpacesSidecarCodec.extractFilenameTags("[20261220 89.4kg]")
        )
    }

    @Test
    fun generateTaggedFileName_roundTripsWithoutCorruptingExtensions() {
        val tagged = TagSpacesSidecarCodec.generateTaggedFileName(
            "lecture.tar.gz",
            listOf("medicine", "ias/polity", "medicine")
        )
        assertEquals("lecture[medicine iaspolity].tar.gz", tagged)
        assertEquals("lecture.tar.gz", TagSpacesSidecarCodec.stripFilenameTags(tagged))
    }

    @Test
    fun sidecarReadWriteRenameMoveDeleteAndOrphanCleanup_workEndToEnd() {
        val dirA = tempFolder.newFolder("dirA")
        val dirB = tempFolder.newFolder("dirB")
        val doc = File(dirA, "Harrison_Notes[cardio].pdf").apply { writeText("pdf body") }

        val meta = FileSidecarMeta(
            id = "4194969c6bb84ad3acac779645c90e70",
            tags = listOf(SidecarTag(title = "high-yield", color = "#ffcc24", textColor = "#ffffff")),
            description = "# Heart Failure\nKey diagnostic criteria",
            lat = 22.528,
            lng = 88.365
        )
        assertTrue(TagSpacesSidecarCodec.writeFileSidecar(doc, meta))

        // Verify .ts/.nomedia was created to keep Android MediaScanner out
        assertTrue(File(dirA, ".ts/.nomedia").exists())

        val loaded = TagSpacesSidecarCodec.readFileSidecar(doc)
        assertNotNull(loaded)
        assertEquals("4194969c6bb84ad3acac779645c90e70", loaded!!.id)
        assertEquals(listOf("cardio", "high-yield"), TagSpacesSidecarCodec.getAllTagsForFile(doc))

        // Rename sync
        val renamed = File(dirA, "Harrison_Updated[cardio].pdf")
        assertTrue(doc.renameTo(renamed))
        TagSpacesSidecarCodec.syncSidecarOnRename(doc, renamed)
        assertFalse(TagSpacesSidecarCodec.sidecarJsonForFile(doc).exists())
        assertTrue(TagSpacesSidecarCodec.sidecarJsonForFile(renamed).exists())

        // Move sync
        val moved = File(dirB, renamed.name)
        assertTrue(renamed.renameTo(moved))
        TagSpacesSidecarCodec.syncSidecarOnMove(renamed, moved)
        assertFalse(TagSpacesSidecarCodec.sidecarJsonForFile(renamed).exists())
        assertTrue(TagSpacesSidecarCodec.sidecarJsonForFile(moved).exists())
        assertTrue(File(dirB, ".ts/.nomedia").exists())

        // Orphan cleanup leaves reserved files intact and removes stale sidecars
        val orphan = File(dirB, ".ts/deleted_file.txt.json").apply { writeText("{}") }
        val reserved = File(dirB, ".ts/tsm.json").apply { writeText("{}") }
        val removed = TagSpacesSidecarCodec.cleanOrphanSidecars(dirB)
        assertEquals(1, removed)
        assertFalse(orphan.exists())
        assertTrue(reserved.exists())

        // Delete sync
        TagSpacesSidecarCodec.deleteSidecarForFile(moved)
        assertNull(TagSpacesSidecarCodec.readFileSidecar(moved))
    }
}
