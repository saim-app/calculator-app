package com.saimapp.calcsafevault

import android.util.Base64
import javax.crypto.Cipher

/**
 * Creates the first set of independent wrappers for one random Vault Master Key.
 *
 * This is setup scaffolding only. It is not called by MainActivity and does
 * not change the current media encryption key. The biometric Cipher must be
 * returned by a successful BiometricPrompt CryptoObject authentication.
 */
internal object VaultKeySetup {
    data class SetupResult(
        val recoveryCode: String,
        val masterKeyFormatVersion: Int
    )

    fun createInitialWrappers(
        pin: CharArray,
        pattern: CharArray,
        authenticatedBiometricCipher: Cipher,
        database: VaultIndexDatabase
    ): SetupResult {
        require(pin.isNotEmpty()) { "PIN cannot be empty" }
        require(pattern.isNotEmpty()) { "Pattern cannot be empty" }
        check(database.readMasterKeyWrappers().isEmpty()) {
            "A Vault master-key setup already exists; refusing to replace it"
        }

        val masterKey = VaultMasterKey.generate()
        try {
            val biometricEnvelope = VaultMasterKey.wrap(
                masterKey,
                authenticatedBiometricCipher
            )
            val pinWrapper = VaultPasscodeWrapper.wrap(pin, masterKey)
            val patternWrapper = VaultPasscodeWrapper.wrap(pattern, masterKey)
            val recovery = VaultRecoveryWrapper.create(masterKey)

            val records = listOf(
                StoredMasterKeyWrapper(
                    wrapperId = "biometric-v1",
                    wrapperType = "biometric",
                    formatVersion = VaultMasterKey.FORMAT_VERSION,
                    saltBase64 = null,
                    kdfParameters = "AES-256-GCM;AndroidKeystore;BIOMETRIC_STRONG",
                    wrappedMasterKey = biometricEnvelope
                ),
                StoredMasterKeyWrapper(
                    wrapperId = "pin-v1",
                    wrapperType = "pin",
                    formatVersion = pinWrapper.formatVersion,
                    saltBase64 = pinWrapper.saltBase64,
                    kdfParameters = "PBKDF2-HMAC-SHA256;iterations=${pinWrapper.iterations}",
                    wrappedMasterKey = pinWrapper.encode()
                ),
                StoredMasterKeyWrapper(
                    wrapperId = "pattern-v1",
                    wrapperType = "pattern",
                    formatVersion = patternWrapper.formatVersion,
                    saltBase64 = patternWrapper.saltBase64,
                    kdfParameters = "PBKDF2-HMAC-SHA256;iterations=${patternWrapper.iterations}",
                    wrappedMasterKey = patternWrapper.encode()
                ),
                StoredMasterKeyWrapper(
                    wrapperId = "recovery-v1",
                    wrapperType = "recovery",
                    formatVersion = VaultRecoveryWrapper.FORMAT_VERSION,
                    saltBase64 = null,
                    kdfParameters = "random-256-bit;AES-256-GCM",
                    wrappedMasterKey = recovery.wrappedMasterKey
                )
            )

            database.saveMasterKeyWrappersAtomically(records)
            return SetupResult(
                recoveryCode = recovery.recoveryCode,
                masterKeyFormatVersion = VaultMasterKey.FORMAT_VERSION
            )
        } finally {
            masterKey.fill(0)
            pin.fill('\u0000')
            pattern.fill('\u0000')
        }
    }
}
