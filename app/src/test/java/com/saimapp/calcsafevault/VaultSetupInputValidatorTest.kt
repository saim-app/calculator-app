package com.saimapp.calcsafevault

import org.junit.Assert.assertThrows
import org.junit.Test

class VaultSetupInputValidatorTest {
    @Test
    fun acceptsMatchingSixDigitPin() {
        VaultSetupInputValidator.validatePin("123456", "123456")
    }

    @Test
    fun rejectsPinWithWrongLengthOrCharacters() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePin("12345", "12345")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePin("12a456", "12a456")
        }
    }

    @Test
    fun acceptsMatchingDigitsWrittenWithDifferentNumeralScripts() {
        VaultSetupInputValidator.validatePin("123456", "۱۲۳۴۵۶")
    }

    @Test
    fun normalizesDigitsBeforePinStorage() {
        org.junit.Assert.assertEquals("123456", VaultSetupInputValidator.normalizePin("۱۲۳۴۵۶"))
    }

    @Test
    fun rejectsMismatchedPinConfirmation() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePin("123456", "123457")
        }
    }

    @Test
    fun acceptsMatchingPatternWithFourToNineDistinctPoints() {
        VaultSetupInputValidator.validatePattern("1234", "1234")
        VaultSetupInputValidator.validatePattern("123456789", "123456789")
    }

    @Test
    fun rejectsPatternWithTooFewTooManyOrRepeatedPoints() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePattern("123", "123")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePattern("11234", "11234")
        }
    }

    @Test
    fun rejectsMismatchedPatternConfirmation() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultSetupInputValidator.validatePattern("1234", "4321")
        }
    }
}
