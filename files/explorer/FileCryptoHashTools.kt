package com.amresalehin.emregallery.files.explorer

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Single-pass multi-hash checksums (MD5, SHA-1, SHA-256, SHA-512, CRC32)
 * and portable AES-256-GCM passphrase file encryption/decryption (`.emreenc`).
 */
internal object FileCryptoHashTools {

    // -------------------------------------------------------------------------
    // Multi-Hash Checksums (Single Streaming Pass)
    // -------------------------------------------------------------------------

    fun computeAllHashes(file: File): MultiHashResult? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val md5 = MessageDigest.getInstance("MD5")
            val sha1 = MessageDigest.getInstance("SHA-1")
            val sha256 = MessageDigest.getInstance("SHA-256")
            val sha512 = MessageDigest.getInstance("SHA-512")
            val crc32 = CRC32()

            BufferedInputStream(FileInputStream(file)).use { bis ->
                val buf = ByteArray(32 * 1024)
                var read = bis.read(buf)
                while (read > 0) {
                    md5.update(buf, 0, read)
                    sha1.update(buf, 0, read)
                    sha256.update(buf, 0, read)
                    sha512.update(buf, 0, read)
                    crc32.update(buf, 0, read)
                    read = bis.read(buf)
                }
            }

            MultiHashResult(
                md5 = md5.digest().toHexString(),
                sha1 = sha1.digest().toHexString(),
                sha256 = sha256.digest().toHexString(),
                sha512 = sha512.digest().toHexString(),
                crc32 = String.format(Locale.US, "%08x", crc32.value)
            )
        }.getOrNull()
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(Locale.US, it) }

    // -------------------------------------------------------------------------
    // Portable AES-256-GCM File Encryption / Decryption (.emreenc)
    const val ENCRYPTED_EXTENSION = ".emreenc"
    // -------------------------------------------------------------------------

    private val ENC_MAGIC = byteArrayOf('E'.code.toByte(), 'M'.code.toByte(), 'R'.code.toByte(), 'E'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
    private const val ENC_SALT_BYTES = 16
    private const val ENC_IV_BYTES = 12
    private const val ENC_PBKDF2_ITERATIONS = 100_000

    fun encryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult {
        if (passphrase.length < 4) {
            return FileOperationResult(0, 1, "Passphrase must be at least 4 characters")
        }
        val source = File(sourcePath)
        if (!source.exists() || !source.isFile) {
            return FileOperationResult(0, 1, "Source file not found")
        }
        val parent = source.parentFile ?: return FileOperationResult(0, 1, "Invalid parent folder")
        val target = FileExplorerEngine.resolveNonConflictingTarget(parent, "${source.name}.emreenc", isDirectory = false)
        return runCatching {
            val rng = SecureRandom()
            val salt = ByteArray(ENC_SALT_BYTES).also { rng.nextBytes(it) }
            val iv = ByteArray(ENC_IV_BYTES).also { rng.nextBytes(it) }
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plaintext = source.readBytes()
            val ciphertext = cipher.doFinal(plaintext)
            FileOutputStream(target).use { fos ->
                fos.write(ENC_MAGIC)
                fos.write(salt)
                fos.write(iv)
                fos.write(ciphertext)
                fos.flush()
            }
            FileOperationResult(1, 0, "Encrypted to ${target.name}", listOf(target.absolutePath))
        }.getOrElse {
            runCatching { target.delete() }
            FileOperationResult(0, 1, "Encryption failed: ${it.message}")
        }
    }

    fun decryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult {
        if (passphrase.isEmpty()) {
            return FileOperationResult(0, 1, "Passphrase is required")
        }
        val source = File(sourcePath)
        if (!source.exists() || !source.isFile) {
            return FileOperationResult(0, 1, "Encrypted file not found")
        }
        val parent = source.parentFile ?: return FileOperationResult(0, 1, "Invalid parent folder")
        val rawName = if (source.name.endsWith(".emreenc", ignoreCase = true)) {
            source.name.dropLast(".emreenc".length).ifBlank { "decrypted_file" }
        } else {
            "${source.name}.decrypted"
        }
        val target = FileExplorerEngine.resolveNonConflictingTarget(parent, rawName, isDirectory = false)
        return runCatching {
            val allBytes = source.readBytes()
            val headerLen = ENC_MAGIC.size + ENC_SALT_BYTES + ENC_IV_BYTES
            if (allBytes.size <= headerLen) error("File is not a valid encrypted archive")
            for (i in ENC_MAGIC.indices) {
                if (allBytes[i] != ENC_MAGIC[i]) error("Unsupported encrypted file format")
            }
            val salt = allBytes.copyOfRange(ENC_MAGIC.size, ENC_MAGIC.size + ENC_SALT_BYTES)
            val iv = allBytes.copyOfRange(ENC_MAGIC.size + ENC_SALT_BYTES, headerLen)
            val ciphertext = allBytes.copyOfRange(headerLen, allBytes.size)
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(ciphertext)
            FileOutputStream(target).use { fos ->
                fos.write(plaintext)
                fos.flush()
            }
            FileOperationResult(1, 0, "Decrypted to ${target.name}", listOf(target.absolutePath))
        }.getOrElse {
            runCatching { target.delete() }
            FileOperationResult(0, 1, "Decryption failed (wrong passphrase or corrupted file)")
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ENC_PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }
}
