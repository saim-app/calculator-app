package com.saimapp.calcsafevault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultMigrationStageTest {
    @Test
    fun migrationStagesAdvanceOnlyInSafeOrder() {
        assertEquals(VaultMigrationStage.TARGET_WRITTEN,
            VaultMigrationStage.next(VaultMigrationStage.PREPARED))
        assertEquals(VaultMigrationStage.TARGET_VERIFIED,
            VaultMigrationStage.next(VaultMigrationStage.TARGET_WRITTEN))
        assertEquals(VaultMigrationStage.INDEX_SWITCHED,
            VaultMigrationStage.next(VaultMigrationStage.TARGET_VERIFIED))
        assertEquals(VaultMigrationStage.SOURCE_REMOVED,
            VaultMigrationStage.next(VaultMigrationStage.INDEX_SWITCHED))
    }

    @Test
    fun finalStageHasNoNextStage() {
        assertNull(VaultMigrationStage.next(VaultMigrationStage.SOURCE_REMOVED))
    }

    @Test
    fun onlyDefinedStagesAreAccepted() {
        assertTrue(VaultMigrationStage.isKnown(VaultMigrationStage.PREPARED))
        assertTrue(VaultMigrationStage.isKnown(VaultMigrationStage.SOURCE_REMOVED))
        assertFalse(VaultMigrationStage.isKnown("SKIP_TO_DELETE"))
    }
}
