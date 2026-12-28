package com.amresalehin.emregallery.gallery.locked

import android.content.Context
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Provides Android Keystore-backed AES-256-GCM encryption for files stored in the Locked Vault.
 *
 * Encrypted files begin with the 6-byte magic header "EMREV1" followed by a 12-byte GCM IV
 * and the authenticated ciphertext. Legacy unencrypted vault files lacking the header continue
 * to be readable transparently.
 */
object VaultCrypto {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "emre_locked_vault_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val BUFFER_BYTES = 64 * 1024
    const val MAX_IN_MEMORY_BYTES = 32 * 1024 * 1024
    private val MAGIC_HEADER = "EMREV1".toByteArray(Charsets.US_ASCII)

    /**
     * Explicit opt-in for JVM unit tests where AndroidKeyStore does not exist.
     * Must remain false in production so a transient Keystore error never silently
     * encrypts vault media with an ephemeral in-memory key.
     */
    @VisibleForTesting
    @Volatile
    internal var allowInMemoryFallbackForTests: Boolean = false

    @Volatile
    private var cachedFallbackKey: SecretKey? = null

    private fun getOrCreateSecretKey(): SecretKey = synchronized(this) {
        var keystoreError: Throwable? = null
        try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@synchronized existing

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                generator.init(spec)
                return@synchronized generator.generateKey()
            }
        } catch (t: Throwable) {
            keystoreError = t
        }

        if (allowInMemoryFallbackForTests) {
            return@synchronized cachedFallbackKey ?: KeyGenerator.getInstance("AES")
                .apply { init(256) }
                .generateKey()
                .also { cachedFallbackKey = it }
        }

        throw IllegalStateException(
            "AndroidKeyStore is unavailable; aborting vault crypto operation to prevent data loss.",
            keystoreError
        )
    }

    fun isVaultFile(context: Context, file: File): Boolean {
        val vaultRoot = runCatching {
            File(context.applicationContext.filesDir, "locked_vault").canonicalPath
        }.getOrNull() ?: return false
        val targetPath = runCatching { file.canonicalPath }.getOrNull() ?: return false
        return targetPath.startsWith(vaultRoot + File.separator)
    }

    fun isVaultUri(context: Context, uri: Uri): Boolean {
        if (!uri.scheme.equals("file", ignoreCase = true)) return false
        val path = uri.path ?: return false
        return isVaultFile(context, File(path))
    }

    fun isEncrypted(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC_HEADER.size + GCM_IV_BYTES) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(MAGIC_HEADER.size)
                val read = input.read(header)
                read == MAGIC_HEADER.size && header.contentEquals(MAGIC_HEADER)
            }
        }.getOrDefault(false)
    }

    fun encryptToFile(inputStream: InputStream, destFile: File) {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Let AndroidKeyStore generate a fresh random IV when available; fall back to explicit IV otherwise.
        val iv: ByteArray = runCatching {
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            cipher.iv
        }.getOrElse {
            ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }.also { generatedIv ->
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, generatedIv))
            }
        }
        require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }

        val tmpPrefix = "${destFile.name}.".let { if (it.length >= 3) it else "${it}___" }
        val tmpFile = File.createTempFile(tmpPrefix, ".enc.tmp", destFile.parentFile)
        try {
            BufferedOutputStream(FileOutputStream(tmpFile), BUFFER_BYTES).use { rawOut ->
                rawOut.write(MAGIC_HEADER)
                rawOut.write(iv)
                rawOut.flush()
                CipherOutputStream(rawOut, cipher).use { cipherOut ->
                    inputStream.copyTo(cipherOut, BUFFER_BYTES)
                }
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    fun openDecryptedStream(file: File): InputStream {
        val raw = BufferedInputStream(FileInputStream(file), BUFFER_BYTES)
        raw.mark(MAGIC_HEADER.size + GCM_IV_BYTES + 1)
        val header = ByteArray(MAGIC_HEADER.size)
        val headerRead = readFully(raw, header)
        if (headerRead != MAGIC_HEADER.size || !header.contentEquals(MAGIC_HEADER)) {
            raw.reset()
            return raw
        }

        val iv = ByteArray(GCM_IV_BYTES)
        val ivRead = readFully(raw, iv)
        if (ivRead != GCM_IV_BYTES) {
            raw.close()
            throw IllegalStateException("Corrupted encrypted vault file header")
        }

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            CipherInputStream(raw, cipher)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }
    }

    /**
     * Reads a decrypted vault file into memory up to [maxBytes], returning null if the file
     * exceeds the cap so callers can fall back safely without triggering an OutOfMemoryError.
     */
    fun readDecryptedBytesBounded(file: File, maxBytes: Int = MAX_IN_MEMORY_BYTES): ByteArray? {
        openDecryptedStream(file).use { input ->
            val out = ByteArrayOutputStream(minOf(file.length().coerceAtLeast(1024L), maxBytes.toLong()).toInt())
            val chunk = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(chunk, 0, read)
            }
            return out.toByteArray()
        }
    }

    fun decryptToTempFile(context: Context, srcFile: File, suffix: String = ".tmp"): File {
        val dir = File(context.applicationContext.cacheDir, "vault_playback_tmp")
        if (!dir.exists()) dir.mkdirs()
        val cleanSuffix = suffix.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.startsWith(".")) it else ".$it" }
            .take(16)
        val tempFile = File.createTempFile("vault_dec_", cleanSuffix, dir)
        try {
            openDecryptedStream(srcFile).use { input ->
                BufferedOutputStream(FileOutputStream(tempFile), BUFFER_BYTES).use { output ->
                    input.copyTo(output, BUFFER_BYTES)
                }
            }
            return tempFile
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }
    }

    fun pruneTempFiles(context: Context, minAgeMillis: Long = 0L) {
        val dir = File(context.applicationContext.cacheDir, "vault_playback_tmp")
        val files = dir.listFiles() ?: return
        val now = System.currentTimeMillis()
        for (file in files) {
            if (!file.isFile) continue
            if (minAgeMillis > 0L && (now - file.lastModified()) < minAgeMillis) continue
            runCatching { file.delete() }
        }
    }

    private fun readFully(input: InputStream, target: ByteArray): Int {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read <= 0) break
            offset += read
        }
        return offset
    }
}
