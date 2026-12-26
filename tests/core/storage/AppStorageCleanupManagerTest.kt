package com.amresalehin.emregallery.core.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import com.amresalehin.emregallery.core.catalog.MediaCaptureDateResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppStorageCleanupManagerTest {

    @Test
    fun pruneCrashOrphanedTempFiles_deletesOldTempAndPreservesFreshAndUnrelatedFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val oldTime = System.currentTimeMillis() - 2L * 60L * 60L * 1000L

        val oldDeepRead = File(context.cacheDir, "deep_read_123.jpg").apply {
            writeBytes(ByteArray(128) { 1 })
            setLastModified(oldTime)
        }
        val oldLocalVlm = File(context.cacheDir, "local_vlm_456.jpg").apply {
            writeBytes(ByteArray(128) { 2 })
            setLastModified(oldTime)
        }
        val oldRedditAudio = File(context.cacheDir, "clip_reddit_audio.m4a").apply {
            writeBytes(ByteArray(128) { 3 })
            setLastModified(oldTime)
        }
        val oldBackupStaging = File(context.cacheDir, "emre_backup_staging").apply {
            mkdirs()
            val nested = File(this, "part.bin").apply {
                writeBytes(ByteArray(256) { 4 })
                setLastModified(oldTime)
            }
            assertTrue(nested.exists())
            setLastModified(oldTime)
        }
        val freshDeepRead = File(context.cacheDir, "deep_read_fresh.jpg").apply {
            writeBytes(ByteArray(64) { 5 })
            setLastModified(System.currentTimeMillis())
        }
        val unrelatedCacheFile = File(context.cacheDir, "keep_me.dat").apply {
            writeBytes(ByteArray(64) { 6 })
            setLastModified(oldTime)
        }

        val result = AppStorageCleanupManager.pruneCrashOrphanedTempFiles(
            context = context,
            minAgeMillis = 30L * 60L * 1000L
        )

        assertTrue(result.bytesFreed >= 640L)
        assertFalse(oldDeepRead.exists())
        assertFalse(oldLocalVlm.exists())
        assertFalse(oldRedditAudio.exists())
        assertFalse(oldBackupStaging.exists())
        assertTrue(freshDeepRead.exists())
        assertTrue(unrelatedCacheFile.exists())

        freshDeepRead.delete()
        unrelatedCacheFile.delete()
    }

    @Test
    fun pruneCrashOrphanedTempFiles_preservesStagingDirWithFreshNestedFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val oldTime = System.currentTimeMillis() - 2L * 60L * 60L * 1000L

        val stagingDir = File(context.cacheDir, "emre_backup_staging").apply {
            mkdirs()
            setLastModified(oldTime)
        }
        val nestedFresh = File(File(stagingDir, "sub").apply { mkdirs() }, "active.part").apply {
            writeBytes(ByteArray(256) { 7 })
            setLastModified(System.currentTimeMillis())
        }
        stagingDir.setLastModified(oldTime)

        AppStorageCleanupManager.pruneCrashOrphanedTempFiles(
            context = context,
            minAgeMillis = 30L * 60L * 1000L
        )

        assertTrue(stagingDir.exists())
        assertTrue(nestedFresh.exists())

        stagingDir.deleteRecursively()
    }

    @Test
    fun measurePaths_deduplicatesNestedParentChildDirectories() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parent = File(context.cacheDir, "overlap_test_root").apply { mkdirs() }
        val child = File(parent, "tiles").apply { mkdirs() }
        File(child, "tile_1.png").writeBytes(ByteArray(512) { 1 })

        val (bytes, count) = AppStorageCleanupManager.measurePaths(listOf(child, parent, child))

        assertEquals(512L, bytes)
        assertEquals(1, count)

        parent.deleteRecursively()
    }

    @Test
    fun clearAllSafeCacheAndJunk_clearsCachesWhilePreservingLockedVaultAndModels(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Populate rebuildable caches & temp files
        val preparedThumb = File(File(context.filesDir, "prepared_thumbnails").apply { mkdirs() }, "abc.webp")
            .apply { writeBytes(ByteArray(512) { 1 }) }
        val faceThumb = File(File(context.filesDir, "face-thumbnails-v4").apply { mkdirs() }, "face.webp")
            .apply { writeBytes(ByteArray(256) { 2 }) }
        val catalogBin = File(context.noBackupFilesDir, "media_catalog.bin")
            .apply { writeBytes(ByteArray(256) { 3 }) }
        val vaultTmp = File(File(context.cacheDir, "vault_playback_tmp").apply { mkdirs() }, "vault_dec_1.mp4")
            .apply { writeBytes(ByteArray(256) { 4 }) }

        // Populate protected user data & downloaded models
        val vaultFile = File(File(context.filesDir, "locked_vault").apply { mkdirs() }, "secret.enc")
            .apply { writeBytes(ByteArray(512) { 9 }) }
        val faceModelFile = File(File(context.filesDir, "face-models/buffalo_l").apply { mkdirs() }, "det.onnx")
            .apply { writeBytes(ByteArray(512) { 8 }) }

        val breakdownBefore = AppStorageCleanupManager.inspectStorage(context)
        assertTrue(breakdownBefore.totalSafeCacheAndJunkBytes >= 1280L)
        assertTrue(breakdownBefore.downloadedModels.bytes >= 512L)

        val result = AppStorageCleanupManager.clearAllSafeCacheAndJunk(context)
        assertTrue(result.bytesFreed >= 1280L)

        // Caches & temp cleared
        assertFalse(preparedThumb.exists())
        assertFalse(faceThumb.exists())
        assertFalse(catalogBin.exists())
        assertFalse(vaultTmp.exists())

        // Locked vault & downloaded models strictly preserved
        assertTrue(vaultFile.exists())
        assertTrue(faceModelFile.exists())

        // Explicit model deletion clears models while still preserving vault
        val modelResult = AppStorageCleanupManager.clearCategory(
            context,
            StorageCleanupCategory.DOWNLOADED_MODELS
        )
        assertTrue(modelResult.bytesFreed >= 512L)
        assertFalse(faceModelFile.exists())
        assertTrue(vaultFile.exists())

        vaultFile.delete()
    }

    @Test
    fun clearModelGroup_deletesOnlySelectedModelFamilyAndEmitsSyncEvent(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val faceModelFile = File(File(context.filesDir, "face-models/buffalo_l").apply { mkdirs() }, "det.onnx")
            .apply { writeBytes(ByteArray(512) { 1 }) }
        val ppOcrFile = File(File(context.filesDir, "ppocrv5").apply { mkdirs() }, "det.ort")
            .apply { writeBytes(ByteArray(768) { 2 }) }

        val versionBefore = StorageSyncEvents.modelInventoryVersion.value
        val result = AppStorageCleanupManager.clearModelGroup(context, ModelStorageGroup.FACE_RECOGNITION)

        assertTrue(result.bytesFreed >= 512L)
        assertFalse(faceModelFile.exists())
        assertTrue(ppOcrFile.exists())
        assertTrue(StorageSyncEvents.modelInventoryVersion.value > versionBefore)

        ppOcrFile.delete()
    }

    @Test
    fun clearCaches_preservesMediaCaptureDateCacheToAvoidDateRecalculation(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dateCacheFile = MediaCaptureDateResolver.cacheFile(context)
        dateCacheFile.parentFile?.mkdirs()
        dateCacheFile.writeBytes(ByteArray(256) { 7 })

        AppStorageCleanupManager.clearAllSafeCacheAndJunk(context)
        assertTrue(dateCacheFile.exists())

        AppStorageCleanupManager.clearCategory(context, StorageCleanupCategory.METADATA_CACHES)
        assertTrue(dateCacheFile.exists())

        dateCacheFile.delete()
    }

}
