package com.amresalehin.emregallery.core.preferences

import kotlinx.coroutines.flow.Flow

/** Vault security, PIN hash, and biometric lock preferences contract. */
interface VaultPreferencesContract {
    val lockedFolderPinHash: Flow<String?>
    val lockedFolderBiometricEnabled: Flow<Boolean>
    val lockedFolderLockoutUntilMillis: Flow<Long>
    val needsLegacyPinMigration: Flow<Boolean>
    suspend fun setLockedFolderPin(pin: String)
    suspend fun verifyLockedFolderPin(pin: String) : Boolean
    suspend fun getPinLockoutRemainingMillis() : Long
    suspend fun resetPinLockout()
    suspend fun clearLockedFolderPin()
    suspend fun setLockedFolderBiometricEnabled(enabled: Boolean)
}

internal class VaultPreferencesAdapter(
    private val vaultPrefs: VaultPreferencesManager
) : VaultPreferencesContract {
    override val lockedFolderPinHash: Flow<String?> get() = vaultPrefs.lockedFolderPinHash
    override val lockedFolderBiometricEnabled: Flow<Boolean> get() = vaultPrefs.lockedFolderBiometricEnabled
    override val lockedFolderLockoutUntilMillis: Flow<Long> get() = vaultPrefs.lockedFolderLockoutUntilMillis
    override val needsLegacyPinMigration: Flow<Boolean> get() = vaultPrefs.needsLegacyPinMigration
    override suspend fun setLockedFolderPin(pin: String) = vaultPrefs.setLockedFolderPin(pin)
    override suspend fun verifyLockedFolderPin(pin: String) : Boolean = vaultPrefs.verifyLockedFolderPin(pin)
    override suspend fun getPinLockoutRemainingMillis() : Long = vaultPrefs.getPinLockoutRemainingMillis()
    override suspend fun resetPinLockout() = vaultPrefs.resetPinLockout()
    override suspend fun clearLockedFolderPin() = vaultPrefs.clearLockedFolderPin()
    override suspend fun setLockedFolderBiometricEnabled(enabled: Boolean) = vaultPrefs.setLockedFolderBiometricEnabled(enabled)
}

/** OCR engine, language, and model preferences contract. */
interface OcrPreferencesContract {
    val ocrLanguages: Flow<Set<String>>
    val mlKitLanguages: Flow<Set<String>>
    val ppOcrScriptPacks: Flow<Set<String>>
    val ocrModel: Flow<String>
    val ocrEngine: Flow<String>
    val ocrAutoIndexEnabled: Flow<Boolean>
    suspend fun setOcrLanguages(languages: Set<String>)
    suspend fun setMlKitLanguages(languages: Set<String>)
    suspend fun setPpOcrScriptPacks(packs: Set<String>)
    suspend fun setOcrModel(modelId: String)
    suspend fun setOcrEngine(engine: String)
    suspend fun setOcrAutoIndexEnabled(enabled: Boolean)
}

internal class OcrPreferencesAdapter(
    private val ocrPrefs: OcrPreferencesManager
) : OcrPreferencesContract {
    override val ocrLanguages: Flow<Set<String>> get() = ocrPrefs.ocrLanguages
    override val mlKitLanguages: Flow<Set<String>> get() = ocrPrefs.mlKitLanguages
    override val ppOcrScriptPacks: Flow<Set<String>> get() = ocrPrefs.ppOcrScriptPacks
    override val ocrModel: Flow<String> get() = ocrPrefs.ocrModel
    override val ocrEngine: Flow<String> get() = ocrPrefs.ocrEngine
    override val ocrAutoIndexEnabled: Flow<Boolean> get() = ocrPrefs.ocrAutoIndexEnabled
    override suspend fun setOcrLanguages(languages: Set<String>) = ocrPrefs.setOcrLanguages(languages)
    override suspend fun setMlKitLanguages(languages: Set<String>) = ocrPrefs.setMlKitLanguages(languages)
    override suspend fun setPpOcrScriptPacks(packs: Set<String>) = ocrPrefs.setPpOcrScriptPacks(packs)
    override suspend fun setOcrModel(modelId: String) = ocrPrefs.setOcrModel(modelId)
    override suspend fun setOcrEngine(engine: String) = ocrPrefs.setOcrEngine(engine)
    override suspend fun setOcrAutoIndexEnabled(enabled: Boolean) = ocrPrefs.setOcrAutoIndexEnabled(enabled)
}
