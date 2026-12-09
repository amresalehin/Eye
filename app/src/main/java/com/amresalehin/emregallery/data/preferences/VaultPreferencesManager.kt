package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.amresalehin.emregallery.data.galleryDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Manages secure credentials, locked folder PIN hash, and biometric toggles.
 */
class VaultPreferencesManager(private val context: Context) {

    private val lockedFolderPinKey = stringPreferencesKey("locked_folder_pin_hash")
    private val lockedFolderBiometricKey = booleanPreferencesKey("locked_folder_biometric_enabled")

    val lockedFolderPinHash: Flow<String?> = context.galleryDataStore.data.map {
        it[lockedFolderPinKey]
    }.distinctUntilChanged()

    val lockedFolderBiometricEnabled: Flow<Boolean> = context.galleryDataStore.data.map {
        it[lockedFolderBiometricKey] ?: true
    }.distinctUntilChanged()

    suspend fun setLockedFolderPin(pin: String) {
        val hash = hashPin(pin.trim())
        context.galleryDataStore.edit { prefs ->
            prefs[lockedFolderPinKey] = hash
        }
    }

    suspend fun verifyLockedFolderPin(pin: String): Boolean {
        val stored = lockedFolderPinHash.first() ?: return false
        val trimmed = pin.trim()
        if (stored.startsWith(PBKDF2_PREFIX)) {
            return verifyPbkdf2Hash(trimmed, stored)
        }
        // Legacy SHA-256 hash fallback with transparent upgrade on successful verification.
        val legacyExpected = hashPinLegacy(trimmed)
        val matched = java.security.MessageDigest.isEqual(
            stored.toByteArray(Charsets.UTF_8),
            legacyExpected.toByteArray(Charsets.UTF_8)
        )
        if (matched) {
            setLockedFolderPin(trimmed)
        }
        return matched
    }

    suspend fun clearLockedFolderPin() {
        context.galleryDataStore.edit { prefs ->
            prefs.remove(lockedFolderPinKey)
        }
    }

    suspend fun setLockedFolderBiometricEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { prefs ->
            prefs[lockedFolderBiometricKey] = enabled
        }
    }

    private fun hashPin(pin: String): String {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val derived = derivePbkdf2(pin, salt, PBKDF2_ITERATIONS)
        return "${PBKDF2_PREFIX}${PBKDF2_ITERATIONS}\$${salt.toHex()}\$${derived.toHex()}"
    }

    private fun verifyPbkdf2Hash(pin: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it >= 10_000 } ?: return false
        val salt = hexToBytes(parts[2]) ?: return false
        val expected = hexToBytes(parts[3]) ?: return false
        val actual = derivePbkdf2(pin, salt, iterations)
        return java.security.MessageDigest.isEqual(actual, expected)
    }

    private fun derivePbkdf2(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        return try {
            javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun hashPinLegacy(pin: String): String {
        val salt = "EmreGallerySecureSalt2026"
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val digest = md.digest((salt + pin).toByteArray(Charsets.UTF_8))
        return digest.toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    private companion object {
        private const val PBKDF2_PREFIX = "pbkdf2\$"
        private const val PBKDF2_ITERATIONS = 100_000
    }
}
