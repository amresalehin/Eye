package com.amresalehin.emregallery.intelligence.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrIndexingSettingsTest {
    @Test
    fun selectingFoldersRestrictsOcrMediaToThoseFolders() {
        val media = listOf(
            "Camera/one.jpg",
            "Camera/two.jpg",
            "Screenshots/three.jpg",
            "Downloads/four.jpg"
        )
        val scoped = OcrIndexingSettings.filterMediaByFolders(
            media = media,
            allFolders = false,
            selectedFolders = setOf("Camera", "Downloads"),
            pathSelector = { it.substringBeforeLast('/') }
        )
        assertEquals(
            listOf("Camera/one.jpg", "Camera/two.jpg", "Downloads/four.jpg"),
            scoped
        )
    }

    @Test
    fun allFoldersSelectionKeepsEveryMediaItem() {
        val media = listOf("Camera/one.jpg", "Screenshots/two.jpg")
        val scoped = OcrIndexingSettings.filterMediaByFolders(
            media = media,
            allFolders = true,
            selectedFolders = setOf("Camera"),
            pathSelector = { it.substringBeforeLast('/') }
        )
        assertEquals(media, scoped)
    }

    @Test
    fun emptyFolderSelectionFallsBackToAllMedia() {
        val media = listOf("Camera/one.jpg", "Screenshots/two.jpg")
        val scoped = OcrIndexingSettings.filterMediaByFolders(
            media = media,
            allFolders = false,
            selectedFolders = emptySet(),
            pathSelector = { it.substringBeforeLast('/') }
        )
        assertEquals(media, scoped)
    }
}
