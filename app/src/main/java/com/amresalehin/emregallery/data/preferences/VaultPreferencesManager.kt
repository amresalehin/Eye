package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.amresalehin.emregallery.data.galleryDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Manages secure credentials, locked folder PIN hash, PIN brute-force rate limiting,
 * legacy hash migration tracking, and biometric toggles.
 */
class VaultPreferencesManager(private val context: Context) {

    private val lockedFolderPinKey = stringPreferencesKey("locked_folder_pin_hash")
    private val lockedFolderBiometricKey = booleanPreferencesKey("locked_folder_biometric_enabled")
    private val failedAttemptsKey = intPreferencesKey("locked_folder_failed_attempts")
    private val lockoutUntilKey = longPreferencesKey("locked_folder_lockout_until_ms")

    val lockedFolderPinHash: Flow<String?> = context.galleryDataStore.data.map {
        it[lockedFolderPinKey]
    }.distinctUntilChanged()

    val lockedFolderBiometricEnabled: Flow<Boolean> = context.galleryDataStore.data.map {
        it[lockedFolderBiometricKey] ?: true
    }.distinctUntilChanged()

    val lockedFolderLockoutUntilMillis: Flow<Long> = context.galleryDataStore.data.map {
        it[lockoutUntilKey] ?: 0L
    }.distinctUntilChanged()

    /**
     * True when a PIN is set using the legacy static-salt SHA-256 format and must be
     * migrated to salted PBKDF2-HMAC-SHA256 via a PIN entry.
     */
    val needsLegacyPinMigration: Flow<Boolean> = lockedFolderPinHash.map { stored ->
        !stored.isNullOrBlank() && !stored.startsWith(PBKDF2_PREFIX)
    }.distinctUntilChanged()

    suspend fun setLockedFolderPin(pin: String) {
        val hash = hashPin(pin.trim())
        context.galleryDataStore.edit { prefs ->
            prefs[lockedFolderPinKey] = hash
            prefs[failedAttemptsKey] = 0
            prefs[lockoutUntilKey] = 0L
        }
    }

    suspend fun getPinLockoutRemainingMillis(): Long {
        val lockoutUntil = lockedFolderLockoutUntilMillis.first()
        return (lockoutUntil - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    suspend fun resetPinLockout() {
        context.galleryDataStore.edit { prefs ->
            prefs[failedAttemptsKey] = 0
            prefs[lockoutUntilKey] = 0L
        }
    }

    suspend fun verifyLockedFolderPin(pin: String): Boolean {
        val now = System.currentTimeMillis()
        val lockoutUntil = lockedFolderLockoutUntilMillis.first()
        if (now < lockoutUntil) {
            return false
        }

        val stored = lockedFolderPinHash.first() ?: return false
        val trimmed = pin.trim()
        val matched = if (stored.startsWith(PBKDF2_PREFIX)) {
            verifyPbkdf2Hash(trimmed, stored)
        } else {
            // Legacy SHA-256 hash fallback with transparent upgrade on successful verification.
            val legacyExpected = hashPinLegacy(trimmed)
            val legacyMatched = java.security.MessageDigest.isEqual(
                stored.toByteArray(Charsets.UTF_8),
                legacyExpected.toByteArray(Charsets.UTF_8)
            )
            if (legacyMatched) {
                setLockedFolderPin(trimmed)
            }
            legacyMatched
        }

        if (matched) {
            resetPinLockout()
        } else {
            recordFailedPinAttempt()
        }
        return matched
    }

    private suspend fun recordFailedPinAttempt() {
        val now = System.currentTimeMillis()
        context.galleryDataStore.edit { prefs ->
            val attempts = (prefs[failedAttemptsKey] ?: 0) + 1
            prefs[failedAttemptsKey] = attempts
            if (attempts >= MAX_FREE_ATTEMPTS) {
                val exponent = (attempts - MAX_FREE_ATTEMPTS).coerceAtMost(6)
                val lockoutMs = (BASE_LOCKOUT_MS shl exponent).coerceAtMost(MAX_LOCKOUT_MS)
                prefs[lockoutUntilKey] = now + lockoutMs
            }
        }
    }

    suspend fun clearLockedFolderPin() {
        context.galleryDataStore.edit { prefs ->
            prefs.remove(lockedFolderPinKey)
            prefs.remove(failedAttemptsKey)
            prefs.remove(lockoutUntilKey)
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
        private const val MAX_FREE_ATTEMPTS = 5
        private const val BASE_LOCKOUT_MS = 30_000L
        private const val MAX_LOCKOUT_MS = 15 * 60 * 1000L
    }
}
