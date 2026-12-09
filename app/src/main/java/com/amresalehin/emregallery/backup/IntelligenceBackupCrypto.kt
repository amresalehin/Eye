package com.amresalehin.emregallery.backup

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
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
 * - 8 bytes : ASCII magic "EMREBAK1"
 * - 1 byte  : flags (0x01 = AES-256-GCM encrypted)
 * - 4 bytes : big-endian PBKDF2 iteration count
 * - 16 bytes: random salt
 * - 12 bytes: random GCM IV
 * - rest    : AES-256-GCM ciphertext + 16-byte authentication tag
 */
object IntelligenceBackupCrypto {

    private val MAGIC_HEADER = "EMREBAK1".toByteArray(Charsets.US_ASCII)
    private const val FLAG_ENCRYPTED: Byte = 0x01
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val DEFAULT_ITERATIONS = 120_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val BUFFER_BYTES = 64 * 1024

    fun isEncryptedFile(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC_HEADER.size + 1 + 4 + SALT_BYTES + GCM_IV_BYTES) {
            return false
        }
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(MAGIC_HEADER.size)
                val read = readFully(input, header)
                read == MAGIC_HEADER.size && header.contentEquals(MAGIC_HEADER)
            }
        }.getOrDefault(false)
    }

    fun encryptFileToStream(
        plainZipFile: File,
        outputStream: OutputStream,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ) {
        require(passphrase.isNotEmpty()) { "Passphrase must not be blank" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt, iterations)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

        val bufferedOut = BufferedOutputStream(outputStream, BUFFER_BYTES)
        val dataOut = DataOutputStream(bufferedOut)
        dataOut.write(MAGIC_HEADER)
        dataOut.writeByte(FLAG_ENCRYPTED.toInt())
        dataOut.writeInt(iterations)
        dataOut.write(salt)
        dataOut.write(iv)
        dataOut.flush()

        CipherOutputStream(bufferedOut, cipher).use { cipherOut ->
            BufferedInputStream(FileInputStream(plainZipFile), BUFFER_BYTES).use { plainIn ->
                plainIn.copyTo(cipherOut, BUFFER_BYTES)
            }
        }
    }

    fun decryptFileToFile(
        encryptedFile: File,
        destPlainZipFile: File,
        passphrase: CharArray
    ) {
        if (passphrase.isEmpty()) throw BackupPassphraseRequiredException()

        try {
            BufferedInputStream(FileInputStream(encryptedFile), BUFFER_BYTES).use { bufferedIn ->
                val dataIn = DataInputStream(bufferedIn)
                val header = ByteArray(MAGIC_HEADER.size)
                dataIn.readFully(header)
                if (!header.contentEquals(MAGIC_HEADER)) {
                    throw InvalidBackupArchiveException("Not an encrypted Emre Gallery backup file.")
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
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

                BufferedOutputStream(FileOutputStream(destPlainZipFile), BUFFER_BYTES).use { out ->
                    CipherInputStream(bufferedIn, cipher).use { cipherIn ->
                        cipherIn.copyTo(out, BUFFER_BYTES)
                    }
                }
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
            throw InvalidBackupPassphraseException(t)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_LENGTH_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun isAuthenticationFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is AEADBadTagException) return true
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
