package com.saimapp.calcsafevault

import java.security.MessageDigest
import javax.crypto.Cipher

/**
 * Two-phase initial wrapper setup.
 *
 * Prepare generates the wrappers in memory only. The caller must show the
 * recovery code and ask the user to re-enter it. Only a matching confirmation
 * commits the wrappers to SQLite. If the process dies before confirmation,
 * nothing is persisted and setup can safely be restarted.
 */
internal object VaultKeySetup {
    class PendingSetup internal constructor(
        val recoveryCodeForOneTimeDisplay: String,
        private val wrappers: List<StoredMasterKeyWrapper>
    ) {
        private var completed = false

        @Synchronized
        fun confirmRecoveryCodeAndSave(
            confirmation: String,
            database: VaultIndexDatabase
        ) {
            check(!completed) { "This setup session has already been completed" }
            val expected = recoveryCodeForOneTimeDisplay
                .filterNot { it == '-' || it.isWhitespace() }
                .uppercase()
                .toByteArray(Charsets.US_ASCII)
            val supplied = confirmation
                .filterNot { it == '-' || it.isWhitespace() }
                .uppercase()
                .toByteArray(Charsets.US_ASCII)
            check(MessageDigest.isEqual(expected, supplied)) {
                "Recovery code confirmation does not match"
            }
            check(database.readMasterKeyWrappers().isEmpty()) {
                "A Vault master-key setup already exists; refusing to replace it"
            }
            database.saveMasterKeyWrappersAtomically(wrappers)
            completed = true
        }
    }

    /**
     * The biometric cipher must come from
     * VaultBiometricKeyManager.createWrapCipher() and be returned by a
     * successful BiometricPrompt CryptoObject authentication. It must NOT
     * use the legacy media encryption key. PIN and pattern should be
     * validated by the UI first.
     * No wrapper is saved to the database until the recovery code is confirmed.
     */
    fun prepareInitialWrappers(
        pin: CharArray,
        pattern: CharArray,
        authenticatedBiometricCipher: Cipher,
        database: VaultIndexDatabase
    ): PendingSetup {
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

            return PendingSetup(recovery.recoveryCode, records)
        } finally {
            masterKey.fill(0)
            pin.fill('\u0000')
            pattern.fill('\u0000')
        }
    }
}
