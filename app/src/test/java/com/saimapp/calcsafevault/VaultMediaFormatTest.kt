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
    @Test
    fun allowsLegacyToVmkMigration() {
        VaultMediaFormat.requireMigration(
            VaultMediaFormat.LEGACY_FORMAT_VERSION,
            VaultMediaFormat.VMK_FORMAT_VERSION
        )
    }

    @Test
    fun rejectsMigrationToSameFormat() {
        try {
            VaultMediaFormat.requireMigration(0, 0)
            fail("Same-format migration should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun rejectsUnknownMigrationSourceOrTarget() {
        try {
            VaultMediaFormat.requireMigration(9, VaultMediaFormat.VMK_FORMAT_VERSION)
            fail("Unknown source format should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            VaultMediaFormat.requireMigration(
                VaultMediaFormat.LEGACY_FORMAT_VERSION, 9
            )
            fail("Unknown target format should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

}
