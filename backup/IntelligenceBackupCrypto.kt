package com.amresalehin.emregallery.studio.backup

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable passphrase-based AES-256-GCM encryption for `.emrebak` archives.
 *
 * Unlike [com.amresalehin.emregallery.data.VaultCrypto] (which binds keys to the device's
 * AndroidKeyStore), backup archives must decrypt cleanly on any new device, so keys are
 * derived via PBKDF2WithHmacSHA256 from a user-supplied passphrase and random per-archive salt.
 *
 * Binary envelope layout:
 * - 8 bytes : ASCII magic "EMREBAK2" (header authenticated via GCM AAD) or legacy "EMREBAK1"
 * - 1 byte  : flags (0x01 = AES-256-GCM encrypted)
 * - 4 bytes : big-endian PBKDF2 iteration count
 * - 16 bytes: random salt
 * - 12 bytes: random GCM IV
 * - rest    : AES-256-GCM ciphertext + 16-byte authentication tag
 */
object IntelligenceBackupCrypto {

    private val MAGIC_HEADER_V1 = "EMREBAK1".toByteArray(Charsets.US_ASCII)
    private val MAGIC_HEADER_V2 = "EMREBAK2".toByteArray(Charsets.US_ASCII)
    private const val FLAG_ENCRYPTED: Byte = 0x01
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val DEFAULT_ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val BUFFER_BYTES = 64 * 1024

    fun isEncryptedFile(file: File): Boolean {
        val minEnvelopeSize = MAGIC_HEADER_V2.size + 1 + 4 + SALT_BYTES + GCM_IV_BYTES
        if (!file.isFile || file.length() < minEnvelopeSize) {
            return false
        }
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(MAGIC_HEADER_V2.size)
                val read = readFully(input, header)
                read == MAGIC_HEADER_V2.size &&
                    (header.contentEquals(MAGIC_HEADER_V2) || header.contentEquals(MAGIC_HEADER_V1))
            }
        }.getOrDefault(false)
    }

    private fun buildHeaderBytes(
        magic: ByteArray,
        flags: Byte,
        iterations: Int,
        salt: ByteArray,
        iv: ByteArray
    ): ByteArray {
        val baos = ByteArrayOutputStream(magic.size + 1 + 4 + salt.size + iv.size)
        DataOutputStream(baos).use { out ->
            out.write(magic)
            out.writeByte(flags.toInt())
            out.writeInt(iterations)
            out.write(salt)
            out.write(iv)
        }
        return baos.toByteArray()
    }

    private const val PROGRESS_EMIT_INTERVAL_BYTES = 256L * 1024L

    fun encryptFileToStream(
        plainZipFile: File,
        outputStream: OutputStream,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        onBytesProcessed: (processedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        require(passphrase.isNotEmpty()) { "Passphrase must not be blank" }
        val totalBytes = plainZipFile.length().coerceAtLeast(1L)
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt, iterations)
        onBytesProcessed(0L, totalBytes)

        val headerBytes = buildHeaderBytes(MAGIC_HEADER_V2, FLAG_ENCRYPTED, iterations, salt, iv)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(headerBytes)

        val bufferedOut = BufferedOutputStream(outputStream, BUFFER_BYTES)
        bufferedOut.write(headerBytes)

        // Stream explicitly through cipher.update / cipher.doFinal instead of CipherOutputStream
        // so crypto errors are never masked on close().
        var processed = 0L
        var lastReported = 0L
        BufferedInputStream(FileInputStream(plainZipFile), BUFFER_BYTES).use { plainIn ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = plainIn.read(buffer)
                if (read == -1) break
                val encryptedChunk = cipher.update(buffer, 0, read)
                if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                    bufferedOut.write(encryptedChunk)
                }
                processed += read
                if (processed - lastReported >= PROGRESS_EMIT_INTERVAL_BYTES) {
                    lastReported = processed
                    onBytesProcessed(processed.coerceAtMost(totalBytes), totalBytes)
                }
            }
            val finalChunk = cipher.doFinal()
            if (finalChunk != null && finalChunk.isNotEmpty()) {
                bufferedOut.write(finalChunk)
            }
        }
        bufferedOut.flush()
        onBytesProcessed(totalBytes, totalBytes)
    }

    fun decryptFileToFile(
        encryptedFile: File,
        destPlainZipFile: File,
        passphrase: CharArray,
        onBytesProcessed: (processedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        if (passphrase.isEmpty()) throw BackupPassphraseRequiredException()

        val headerSize = MAGIC_HEADER_V2.size + 1 + 4 + SALT_BYTES + GCM_IV_BYTES
        val minEncryptedSize = headerSize + GCM_TAG_BYTES
        if (!encryptedFile.isFile || encryptedFile.length() < minEncryptedSize) {
            throw InvalidBackupArchiveException("Backup archive is truncated or corrupted.")
        }
        val totalCipherBytes = (encryptedFile.length() - headerSize).coerceAtLeast(1L)

        try {
            BufferedInputStream(FileInputStream(encryptedFile), BUFFER_BYTES).use { bufferedIn ->
                val dataIn = DataInputStream(bufferedIn)
                val magic = ByteArray(MAGIC_HEADER_V2.size)
                dataIn.readFully(magic)
                val authenticateHeader = when {
                    magic.contentEquals(MAGIC_HEADER_V2) -> true
                    magic.contentEquals(MAGIC_HEADER_V1) -> false
                    else -> throw InvalidBackupArchiveException("Not an encrypted Emre Gallery backup file.")
                }
                val flags = dataIn.readByte()
                if (flags != FLAG_ENCRYPTED) {
                    throw InvalidBackupArchiveException("Unsupported backup encryption flags: $flags")
                }
                val iterations = dataIn.readInt()
                if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                    throw InvalidBackupArchiveException("Invalid key derivation parameters.")
                }
                val salt = ByteArray(SALT_BYTES)
                dataIn.readFully(salt)
                val iv = ByteArray(GCM_IV_BYTES)
                dataIn.readFully(iv)

                val key = deriveKey(passphrase, salt, iterations)
                onBytesProcessed(0L, totalCipherBytes)
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                if (authenticateHeader) {
                    cipher.updateAAD(buildHeaderBytes(magic, flags, iterations, salt, iv))
                }

                // Stream directly via cipher.update + cipher.doFinal so AEADBadTagException is
                // always thrown deterministically on every Android API level (26+), avoiding
                // CipherInputStream's silent EOF swallowing on older Conscrypt builds.
                var processed = 0L
                var lastReported = 0L
                BufferedOutputStream(FileOutputStream(destPlainZipFile), BUFFER_BYTES).use { out ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = bufferedIn.read(buffer)
                        if (read == -1) break
                        val decryptedChunk = cipher.update(buffer, 0, read)
                        if (decryptedChunk != null && decryptedChunk.isNotEmpty()) {
                            out.write(decryptedChunk)
                        }
                        processed += read
                        if (processed - lastReported >= PROGRESS_EMIT_INTERVAL_BYTES) {
                            lastReported = processed
                            onBytesProcessed(processed.coerceAtMost(totalCipherBytes), totalCipherBytes)
                        }
                    }
                    val finalChunk = cipher.doFinal()
                    if (finalChunk != null && finalChunk.isNotEmpty()) {
                        out.write(finalChunk)
                    }
                    out.flush()
                }
                onBytesProcessed(totalCipherBytes, totalCipherBytes)
            }
        } catch (e: BackupPassphraseRequiredException) {
            runCatching { destPlainZipFile.delete() }
            throw e
        } catch (e: InvalidBackupArchiveException) {
            runCatching { destPlainZipFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { destPlainZipFile.delete() }
            if (isAuthenticationFailure(t)) {
                throw InvalidBackupPassphraseException(t)
            }
            if (t is EOFException) {
                throw InvalidBackupArchiveException("Backup archive is truncated or corrupted.", t)
            }
            if (t is IOException) {
                throw InvalidBackupArchiveException(
                    "I/O error while decrypting backup archive: ${t.localizedMessage ?: "storage error"}",
                    t
                )
            }
            throw InvalidBackupArchiveException(
                "Failed to decrypt backup archive: ${t.localizedMessage ?: t.javaClass.simpleName}",
                t
            )
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_LENGTH_BITS)
        var keyBytes: ByteArray? = null
        try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            keyBytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
            keyBytes?.fill(0)
        }
    }

    private fun isAuthenticationFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is AEADBadTagException || cur is BadPaddingException) return true
            cur = cur.cause
        }
        return false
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
