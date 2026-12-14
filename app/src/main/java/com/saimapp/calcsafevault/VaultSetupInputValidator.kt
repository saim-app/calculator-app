package com.saimapp.calcsafevault

/** Input rules shared by the setup screen and local unit tests. */
internal object VaultSetupInputValidator {
    /** Convert decimal digits from any numeral script to ASCII before validation/storage. */
    fun normalizePin(value: String): String = buildString {
        value.forEach { character ->
            val digit = Character.digit(character, 10)
            append(if (digit in 0..9) ('0'.code + digit).toChar() else character)
        }
    }

    fun validatePin(pin: String, confirmation: String) {
        val normalizedPin = normalizePin(pin)
        val normalizedConfirmation = normalizePin(confirmation)
        require(normalizedPin.matches(Regex("[0-9]{6}"))) {
            "PIN must contain exactly 6 digits."
        }
        require(normalizedPin == normalizedConfirmation) {
            "PIN confirmation does not match."
        }
    }

    /**
     * Pattern is represented by the ordered 1–9 grid nodes, not stored as text.
     * A valid pattern uses 4–9 distinct nodes.
     */
    fun validatePattern(pattern: String, confirmation: String) {
        require(pattern.matches(Regex("[1-9]{4,9}"))) {
            "Pattern must use 4 to 9 grid points (digits 1–9)."
        }
        require(pattern.toSet().size == pattern.length) {
            "A pattern cannot use the same grid point more than once."
        }
        require(pattern == confirmation) {
            "Pattern confirmation does not match."
        }
    }
}
