package com.saimapp.calcsafevault

import javax.crypto.Cipher

/**
 * Opens the same 256-bit VMK through a selected wrapper.
 *
 * This class is not wired to an Activity/UI and does not alter the media
 * encryption path yet. Callers must keep the returned key in memory only
 * for the shortest possible time and clear the byte array when finished.
 */
internal class VaultKeyUnlocker(
    private val database: VaultIndexDatabase,
    private val throttle: VaultUnlockThrottle = VaultUnlockThrottle(database)
) {
    fun unlockWithPin(pin: CharArray): ByteArray =
        unlockWithPasscode(pin, VaultUnlockThrottle.Method.PIN, "pin-v1")

    fun unlockWithPattern(pattern: CharArray): ByteArray =
        unlockWithPasscode(pattern, VaultUnlockThrottle.Method.PATTERN, "pattern-v1")

    private fun unlockWithPasscode(
        passcode: CharArray,
        method: VaultUnlockThrottle.Method,
        wrapperId: String
    ): ByteArray {
        try {
            val status = throttle.status(method)
            check(status.allowed) {
                "Too many attempts. Try again in ${status.remainingDelayMillis} milliseconds."
            }
            val record = database.readMasterKeyWrappers()
                .firstOrNull { it.wrapperId == wrapperId }
                ?: error("The selected unlock method has not been configured")
            return try {
                VaultPasscodeWrapper.unwrap(passcode, record.wrappedMasterKey)
                    .also {
                        check(it.size == 32) { "Invalid Vault master key" }
                        throttle.recordSuccess(method)
                    }
            } catch (error: Exception) {
                throttle.recordFailure(method)
                throw SecurityException("PIN or pattern was not accepted", error)
            }
        } finally {
            passcode.fill('\u0000')
        }
    }

    /**
     * Verify the recovery code, then replace only the PIN wrapper for the same VMK.
     * The caller supplies a new six-digit PIN and this method clears both secrets.
     */
    fun resetPinWithRecoveryCode(recoveryCode: String, newPin: CharArray) {
        require(newPin.size == 6 && newPin.all { it in '0'..'9' }) {
            "New PIN must contain exactly six digits"
        }
        var masterKey: ByteArray? = null
        try {
            masterKey = unlockWithRecoveryCode(recoveryCode)
            val wrapped = VaultPasscodeWrapper.wrap(newPin, masterKey)
            database.replacePinMasterKeyWrapper(
                StoredMasterKeyWrapper(
                    wrapperId = "pin-v1",
                    wrapperType = "pin",
                    formatVersion = wrapped.formatVersion,
                    saltBase64 = wrapped.saltBase64,
                    kdfParameters = "PBKDF2-HMAC-SHA256;iterations=${wrapped.iterations}",
                    wrappedMasterKey = wrapped.encode()
                )
            )
        } finally {
            masterKey?.fill(0)
            newPin.fill('\\u0000')
        }
    }
    fun unlockWithRecoveryCode(recoveryCode: String): ByteArray {
        val record = database.readMasterKeyWrappers()
            .firstOrNull { it.wrapperId == "recovery-v1" }
            ?: error("Recovery has not been configured")
        return VaultRecoveryWrapper.unwrap(recoveryCode, record.wrappedMasterKey)
    }

    /**
     * Prepare the decrypt Cipher to pass into BiometricPrompt.CryptoObject.
     * After authentication, pass result.cryptoObject.cipher to unlockWithBiometric.
     */
    fun createBiometricUnwrapCipher(): Cipher {
        val record = database.readMasterKeyWrappers()
            .firstOrNull { it.wrapperId == "biometric-v1" }
            ?: error("Biometric unlock has not been configured")
        val iv = VaultMasterKey.envelopeIv(record.wrappedMasterKey)
        return VaultBiometricKeyManager.createUnwrapCipher(iv)
    }

    /** Supply only a Cipher returned by a successful biometric CryptoObject prompt. */
    fun unlockWithBiometric(authenticatedCipher: Cipher): ByteArray {
        val record = database.readMasterKeyWrappers()
            .firstOrNull { it.wrapperId == "biometric-v1" }
            ?: error("Biometric unlock has not been configured")
        return VaultMasterKey.unwrap(record.wrappedMasterKey, authenticatedCipher)
    }
}
