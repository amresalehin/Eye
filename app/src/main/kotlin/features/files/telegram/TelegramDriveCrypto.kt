package com.amresalehin.emre.files.telegram

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted local preferences backed by Android KeyStore AES-256-GCM.
 * Eliminates alpha androidx.security-crypto / Tink dependencies while keeping
 * API credentials and master password material encrypted at rest.
 */
class TelegramSecureStore(
    context: Context,
    prefsName: String = PREFS_NAME
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
    }.getOrNull()

    private fun encryptValue(plain: String): String {
        val key = getOrCreateKey() ?: return "$PREFIX_PLAIN$plain"
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse { "$PREFIX_PLAIN$plain" }
    }

    private fun decryptValue(stored: String): String? {
        if (stored.startsWith(PREFIX_PLAIN)) return stored.removePrefix(PREFIX_PLAIN)
        if (!stored.startsWith(PREFIX_ENC)) return stored
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
            if (combined.size <= IV_BYTES) return null
            val iv = combined.copyOfRange(0, IV_BYTES)
            val ciphertext = combined.copyOfRange(IV_BYTES, combined.size)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun saveSecretString(key: String, value: String) {
        prefs.edit().putString(key, encryptValue(value)).apply()
    }

    fun getSecretString(key: String, defaultValue: String? = null): String? {
        val raw = prefs.getString(key, null) ?: return defaultValue
        return decryptValue(raw) ?: defaultValue
    }

    fun saveString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun getString(key: String, defaultValue: String? = null): String? =
        prefs.getString(key, defaultValue)

    fun saveBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean =
        prefs.getBoolean(key, defaultValue)

    fun saveInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    fun getInt(key: String, defaultValue: Int = 0): Int =
        prefs.getInt(key, defaultValue)

    fun saveLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    fun getLong(key: String, defaultValue: Long = 0L): Long =
        prefs.getLong(key, defaultValue)

    fun saveStringList(key: String, list: List<String>) {
        val serialized = list.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        saveString(key, serialized)
    }

    fun getStringList(key: String): List<String> {
        val raw = getString(key, "").orEmpty()
        if (raw.isEmpty()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun getApiId(): Int = getSecretString(KEY_API_ID)?.toIntOrNull() ?: 0

    fun getApiHash(): String = getSecretString(KEY_API_HASH).orEmpty()

    fun saveApiCredentials(apiId: Int, apiHash: String) {
        saveSecretString(KEY_API_ID, apiId.toString())
        saveSecretString(KEY_API_HASH, apiHash.trim())
        saveBoolean(KEY_API_CLEARED, false)
    }

    fun clearApiCredentials() {
        prefs.edit()
            .remove(KEY_API_ID)
            .remove(KEY_API_HASH)
            .putBoolean(KEY_API_CLEARED, true)
            .apply()
    }

    fun isApiConfigured(): Boolean = getApiId() > 0 && getApiHash().isNotEmpty()

    fun isSecurityEnabled(): Boolean = getBoolean(KEY_SECURITY_ENABLED, false)

    fun setSecurityEnabled(enabled: Boolean) = saveBoolean(KEY_SECURITY_ENABLED, enabled)

    fun isBiometricEnabled(): Boolean = getBoolean(KEY_BIOMETRIC_ENABLED, false)

    fun setBiometricEnabled(enabled: Boolean) = saveBoolean(KEY_BIOMETRIC_ENABLED, enabled)

    fun saveDownloadUri(uri: String) = saveString(KEY_DOWNLOAD_URI, uri)

    fun getDownloadUri(): String? = getString(KEY_DOWNLOAD_URI)?.takeIf { it.isNotBlank() }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "emre_telegram_drive_secure_v1"

        fun prefsNameForAccount(accountId: String): String {
            if (accountId.isBlank() || accountId == TelegramAccountProfile.DEFAULT_ACCOUNT_ID) {
                return PREFS_NAME
            }
            val safe = accountId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "emre_telegram_drive_secure_${safe}_v1"
        }
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "emre_telegram_drive_master_key"
        private const val AES_GCM = "AES/GCM/NoPadding"
        private const val PREFIX_ENC = "enc_v1:"
        private const val PREFIX_PLAIN = "plain:"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        const val KEY_API_ID = "api_id"
        const val KEY_API_HASH = "api_hash"
        const val KEY_API_CLEARED = "api_explicitly_cleared"
        const val KEY_SECURITY_ENABLED = "security_enabled"
        const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        const val KEY_DOWNLOAD_URI = "download_uri"
        const val KEY_BACKUP_FOLDERS = "backup_folders"
        const val KEY_LAST_BACKUP_TIME = "last_backup_time"
        const val KEY_FREE_UP_SPACE_AFTER_UPLOAD = "free_up_space_after_upload"
    }
}

/**
 * Pure-JVM PBKDF2WithHmacSHA256 master password verifier (replaces native argon2kt
 * for zero 16 KB page-alignment risk and constant-time digest verification).
 */
class TelegramMasterPassword(private val secureStore: TelegramSecureStore) {

    fun isPasswordSet(): Boolean = !secureStore.getSecretString(KEY_HASH).isNullOrEmpty()

    fun setPassword(password: String) {
        require(password.length >= 4) { "Master password must be at least 4 characters" }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = deriveHash(password, salt)
        secureStore.saveSecretString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
        secureStore.saveSecretString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
        secureStore.saveSecretString(KEY_VAULT_SECRET, password)
        secureStore.setSecurityEnabled(true)
    }

    fun verifyPassword(password: String): Boolean {
        val saltB64 = secureStore.getSecretString(KEY_SALT) ?: return false
        val storedHashB64 = secureStore.getSecretString(KEY_HASH) ?: return false
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        val storedHash = runCatching { Base64.decode(storedHashB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        val candidate = deriveHash(password, salt)
        return MessageDigest.isEqual(candidate, storedHash)
    }

    /**
     * Retrieves the encrypted master password for BiometricPrompt unlock flows.
     */
    fun getStoredPasswordForBiometric(): String? = secureStore.getSecretString(KEY_VAULT_SECRET)

    fun clearPassword() {
        secureStore.saveSecretString(KEY_SALT, "")
        secureStore.saveSecretString(KEY_HASH, "")
        secureStore.saveSecretString(KEY_VAULT_SECRET, "")
        secureStore.setSecurityEnabled(false)
        secureStore.setBiometricEnabled(false)
    }

    private fun deriveHash(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        private const val KEY_SALT = "master_password_salt_v2"
        private const val KEY_HASH = "master_password_hash_v2"
        private const val KEY_VAULT_SECRET = "master_password_secret_v2"
        private const val SALT_BYTES = 16
        private const val HASH_BITS = 256
        private const val PBKDF2_ITERATIONS = 210_000
    }
}

/**
 * Streaming AES-256-GCM file encryptor wire-compatible with Awd TeleDrive:
 * layout is `salt (16 B) || iv (12 B) || AES-GCM ciphertext + 128-bit auth tag`.
 */
object TelegramFileEncryptor {
    private const val ALGORITHM = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BIT = 128
    private const val IV_LENGTH_BYTE = 12
    private const val SALT_LENGTH_BYTE = 16
    private const val ITERATION_COUNT = 10_000
    private const val KEY_LENGTH_BIT = 256
    private const val BUFFER_SIZE = 64 * 1024

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATION_COUNT, KEY_LENGTH_BIT)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    suspend fun encryptFile(
        inputFile: File,
        outputFile: File,
        password: String,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        outputFile.parentFile?.mkdirs()
        val random = SecureRandom()
        val salt = ByteArray(SALT_LENGTH_BYTE).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTE).also { random.nextBytes(it) }

        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BIT, iv))

        val totalSize = inputFile.length()
        var processedBytes = 0L
        var lastReported = -1f

        FileOutputStream(outputFile).use { fos ->
            fos.write(salt)
            fos.write(iv)
            CipherOutputStream(fos, cipher).use { cos ->
                FileInputStream(inputFile).use { fis ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var read = fis.read(buffer)
                    while (read != -1) {
                        cos.write(buffer, 0, read)
                        processedBytes += read
                        if (totalSize > 0L) {
                            val progress = (processedBytes.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
                            if (progress - lastReported >= 0.02f || progress >= 1f) {
                                onProgress(progress)
                                lastReported = progress
                                yield()
                            }
                        }
                        read = fis.read(buffer)
                    }
                }
            }
        }
        onProgress(1f)
    }

    suspend fun decryptFile(
        encryptedFile: File,
        outputFile: File,
        password: String,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        outputFile.parentFile?.mkdirs()
        val headerSize = SALT_LENGTH_BYTE + IV_LENGTH_BYTE
        if (encryptedFile.length() <= headerSize) {
            throw IllegalArgumentException("Encrypted file is truncated or invalid")
        }
        val payloadSize = encryptedFile.length() - headerSize
        var processedBytes = 0L
        var lastReported = -1f

        try {
            FileInputStream(encryptedFile).use { fis ->
                val salt = ByteArray(SALT_LENGTH_BYTE)
                if (fis.read(salt) != SALT_LENGTH_BYTE) {
                    throw IllegalArgumentException("Invalid salt header")
                }
                val iv = ByteArray(IV_LENGTH_BYTE)
                if (fis.read(iv) != IV_LENGTH_BYTE) {
                    throw IllegalArgumentException("Invalid IV header")
                }

                val key = deriveKey(password, salt)
                val cipher = Cipher.getInstance(ALGORITHM)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BIT, iv))

                CipherInputStream(fis, cipher).use { cis ->
                    FileOutputStream(outputFile).use { fos ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var read = cis.read(buffer)
                        while (read != -1) {
                            fos.write(buffer, 0, read)
                            processedBytes += read
                            if (payloadSize > 0L) {
                                val progress = (processedBytes.toFloat() / payloadSize.toFloat()).coerceIn(0f, 1f)
                                if (progress - lastReported >= 0.02f || progress >= 1f) {
                                    onProgress(progress)
                                    lastReported = progress
                                    yield()
                                }
                            }
                            read = cis.read(buffer)
                        }
                    }
                }
            }
            onProgress(1f)
        } catch (e: Exception) {
            outputFile.delete()
            throw e
        }
    }
}

/**
 * In-memory session vault for unlocked Secure Folder encryption password.
 */
class TelegramSessionVault {
    private val _sessionPassword = MutableStateFlow<String?>(null)
    val sessionPassword: StateFlow<String?> = _sessionPassword.asStateFlow()

    fun unlock(password: String) {
        _sessionPassword.value = password
    }

    fun lock() {
        _sessionPassword.value = null
    }

    fun isUnlocked(): Boolean = _sessionPassword.value != null
}

object TelegramBiometricHelper {
    fun canAuthenticate(context: Context): Boolean {
        val manager = BiometricManager.from(context)
        val result = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock Telegram Vault",
        subtitle: String = "Confirm your identity to access encrypted folders",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("Use Password")
            .build()
        prompt.authenticate(info)
    }
}
