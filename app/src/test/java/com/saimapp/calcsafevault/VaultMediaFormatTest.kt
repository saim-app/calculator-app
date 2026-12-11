package com.saimapp.calcsafevault

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class VaultMediaFormatTest {
    @Test
    fun acceptsLegacyAndVmkFormats() {
        assertEquals(0, VaultMediaFormat.requireSupported(0))
        assertEquals(1, VaultMediaFormat.requireSupported(1))
    }

    @Test
    fun rejectsUnknownFormatVersions() {
        try {
            VaultMediaFormat.requireSupported(99)
            fail("Unknown format should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
