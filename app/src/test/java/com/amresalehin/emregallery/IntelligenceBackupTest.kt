package com.amresalehin.emregallery

import com.amresalehin.emregallery.backup.*
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IntelligenceBackupTest {

    @Test
    fun cryptoRoundTripAndWrongPassphraseRejection() {
        val tempDir = Files.createTempDirectory("emrebak_crypto_test_").toFile()
        try {
            val plain = File(tempDir, "plain.zip").apply {
                writeBytes("PK\u0003\u0004synthetic-backup-payload-1234567890".toByteArray(Charsets.UTF_8))
            }
            val encrypted = File(tempDir, "out.emrebak")
            val decrypted = File(tempDir, "dec.zip")

            assertFalse(IntelligenceBackupCrypto.isEncryptedFile(plain))

            FileOutputStream(encrypted).use { out ->
                IntelligenceBackupCrypto.encryptFileToStream(
                    plainZipFile = plain,
                    outputStream = out,
                    passphrase = "correct-horse-battery".toCharArray(),
                    iterations = 15_000
                )
            }

            assertTrue(IntelligenceBackupCrypto.isEncryptedFile(encrypted))

            IntelligenceBackupCrypto.decryptFileToFile(
                encryptedFile = encrypted,
                destPlainZipFile = decrypted,
                passphrase = "correct-horse-battery".toCharArray()
            )
            assertArrayEquals(plain.readBytes(), decrypted.readBytes())

            // Wrong passphrase must throw InvalidBackupPassphraseException and delete temp output
            val badDecrypted = File(tempDir, "bad.zip")
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = encrypted,
                    destPlainZipFile = badDecrypted,
                    passphrase = "wrong-passphrase".toCharArray()
                )
                fail("Expected InvalidBackupPassphraseException")
            } catch (_: InvalidBackupPassphraseException) {
                assertFalse(badDecrypted.exists())
            }

            // Blank passphrase must throw BackupPassphraseRequiredException
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = encrypted,
                    destPlainZipFile = badDecrypted,
                    passphrase = CharArray(0)
                )
                fail("Expected BackupPassphraseRequiredException")
            } catch (_: BackupPassphraseRequiredException) {
                // expected
            }

            // Truncated archive must throw InvalidBackupArchiveException, NOT InvalidBackupPassphraseException
            val truncated = File(tempDir, "truncated.emrebak").apply {
                writeBytes(encrypted.readBytes().copyOf(20))
            }
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = truncated,
                    destPlainZipFile = badDecrypted,
                    passphrase = "correct-horse-battery".toCharArray()
                )
                fail("Expected InvalidBackupArchiveException")
            } catch (_: InvalidBackupArchiveException) {
                assertFalse(badDecrypted.exists())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun uriRemapperHandlesAllFourTiersAndFaceIdRewriting() {
        val archived = linkedMapOf(
            // Tier 1: exact URI & name still present
            "content://media/external/images/media/10" to MediaFingerprint(
                uri = "content://media/external/images/media/10",
                name = "IMG_001.jpg",
                relativePath = "DCIM/Camera",
                sizeBytes = 1000L,
                dateTakenMillis = 1_700_000_000_000L
            ),
            // Tier 2: new phone changed MediaStore ID, same path + name + size
            "content://media/external/images/media/20" to MediaFingerprint(
                uri = "content://media/external/images/media/20",
                name = "IMG_002.jpg",
                relativePath = "DCIM/Camera/",
                sizeBytes = 2500L,
                dateTakenMillis = 1_700_000_010_000L
            ),
            // Tier 3: moved folder, matched by name + size + dateTaken within tolerance
            "content://media/external/images/media/30" to MediaFingerprint(
                uri = "content://media/external/images/media/30",
                name = "RECEIPT.png",
                relativePath = "Pictures/Screenshots",
                sizeBytes = 4200L,
                dateTakenMillis = 1_700_000_050_000L
            ),
            // Tier 4: unique name + size with missing dateTaken
            "content://media/external/images/media/40" to MediaFingerprint(
                uri = "content://media/external/images/media/40",
                name = "SCAN_NOTES.jpg",
                relativePath = "Documents",
                sizeBytes = 9999L,
                dateTakenMillis = 0L
            ),
            // Unmatched: photo not copied to new phone yet
            "content://media/external/images/media/50" to MediaFingerprint(
                uri = "content://media/external/images/media/50",
                name = "MISSING.jpg",
                relativePath = "DCIM/Camera",
                sizeBytes = 7777L,
                dateTakenMillis = 1_700_000_090_000L
            )
        )

        val currentDevice = listOf(
            fakeMedia(10L, "content://media/external/images/media/10", "IMG_001.jpg", "DCIM/Camera", 1000L, 1_700_000_000_000L),
            fakeMedia(902L, "content://media/external/images/media/902", "IMG_002.jpg", "dcim/camera", 2500L, 1_700_000_010_000L),
            fakeMedia(903L, "content://media/external/images/media/903", "RECEIPT.png", "Pictures/Archive", 4200L, 1_700_000_050_500L),
            fakeMedia(904L, "content://media/external/images/media/904", "SCAN_NOTES.jpg", "Download/Scans", 9999L, 1_700_000_080_000L)
        )

        val remap = BackupUriRemapper.buildRemap(archived, currentDevice)
        assertEquals(1, remap.exactCount)
        assertEquals(3, remap.remappedCount)
        assertEquals(1, remap.unmatchedCount)
        assertEquals("content://media/external/images/media/902", remap.uriMap["content://media/external/images/media/20"])
        assertEquals("content://media/external/images/media/903", remap.uriMap["content://media/external/images/media/30"])
        assertEquals("content://media/external/images/media/904", remap.uriMap["content://media/external/images/media/40"])
        assertNull(remap.uriMap["content://media/external/images/media/10"])
        assertNull(remap.uriMap["content://media/external/images/media/50"])

        val rewrittenFaceId = BackupUriRemapper.rewriteFaceId(
            "buffalo_l#content://media/external/images/media/20#1",
            remap.uriMap
        )
        assertEquals("buffalo_l#content://media/external/images/media/902#1", rewrittenFaceId)
        assertEquals(
            "buffalo_l#content://media/external/images/media/10#0",
            BackupUriRemapper.rewriteFaceId("buffalo_l#content://media/external/images/media/10#0", remap.uriMap)
        )
    }

    @Test
    fun collectionsCodecAndRemapRoundTrip() {
        val original = BackupCollectionsSnapshot(
            favourites = setOf("uri://old/1", "uri://old/2"),
            archive = setOf("uri://old/3"),
            customAlbums = listOf(
                CustomAlbum(
                    id = "alb-1",
                    name = "Trips",
                    parentPath = "2026",
                    mediaUris = setOf("uri://old/1", "uri://old/3")
                )
            ),
            customTagsMap = mapOf("uri://old/1" to setOf("sunset", "beach")),
            customPeopleMap = mapOf("uri://old/2" to setOf("Jui")),
            recentSearches = listOf("receipts", "person:Jui")
        )

        val encoded = BackupJsonCodec.encodeCollections(original)
        val decoded = BackupJsonCodec.decodeCollections(encoded)
        assertEquals(original, decoded)

        val remapped = BackupJsonCodec.remapCollections(
            decoded,
            mapOf("uri://old/1" to "uri://new/101", "uri://old/2" to "uri://new/102")
        )
        assertEquals(setOf("uri://new/101", "uri://new/102"), remapped.favourites)
        assertEquals(setOf("uri://old/3"), remapped.archive)
        assertEquals(setOf("uri://new/101", "uri://old/3"), remapped.customAlbums.first().mediaUris)
        assertEquals(setOf("sunset", "beach"), remapped.customTagsMap["uri://new/101"])
        assertEquals(setOf("Jui"), remapped.customPeopleMap["uri://new/102"])
    }

    private fun fakeMedia(
        id: Long,
        uri: String,
        name: String,
        relativePath: String,
        sizeBytes: Long,
        dateTakenMillis: Long
    ) = MediaItem(
        id = id,
        uri = uri,
        name = name,
        mimeType = "image/jpeg",
        dateAddedSeconds = 0L,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = sizeBytes,
        width = 1000,
        height = 1000,
        relativePath = relativePath,
        isVideo = false
    )
}
