package com.saimapp.calcsafevault

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultMigrationRecoveryPlannerTest {
    @Test
    fun preparedWithOnlySourceRestartsCopy() {
        assertEquals(
            VaultMigrationRecoveryPlanner.START_COPY,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.PREPARED, sourceExists = true, targetExists = false
            )
        )
    }

    @Test
    fun preparedWithUnexpectedTargetIsHeld() {
        assertEquals(
            VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.PREPARED, sourceExists = true, targetExists = true
            )
        )
    }

    @Test
    fun targetWrittenWithBothFilesRequiresVerification() {
        assertEquals(
            VaultMigrationRecoveryPlanner.VERIFY_TARGET,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.TARGET_WRITTEN, sourceExists = true, targetExists = true
            )
        )
    }

    @Test
    fun missingPartialTargetCanBeCopiedAgainWhileSourceRemains() {
        assertEquals(
            VaultMigrationRecoveryPlanner.RESTART_COPY,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.TARGET_WRITTEN, sourceExists = true, targetExists = false
            )
        )
    }

    @Test
    fun verifiedTargetCanSwitchIndexOnlyWhenBothFilesExist() {
        assertEquals(
            VaultMigrationRecoveryPlanner.SWITCH_INDEX,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.TARGET_VERIFIED, sourceExists = true, targetExists = true
            )
        )
        assertEquals(
            VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.TARGET_VERIFIED, sourceExists = false, targetExists = true
            )
        )
    }

    @Test
    fun switchedIndexAlwaysRetainsSourcePendingIndependentBackupConfirmation() {
        assertEquals(
            VaultMigrationRecoveryPlanner.WAIT_FOR_BACKUP_CONFIRMATION,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.INDEX_SWITCHED, sourceExists = true, targetExists = true
            )
        )
    }

    @Test
    fun completedJournalIsClearedOnlyWhenSourceIsAlreadyAbsent() {
        assertEquals(
            VaultMigrationRecoveryPlanner.CLEAR_COMPLETED_JOURNAL,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.SOURCE_REMOVED, sourceExists = false, targetExists = true
            )
        )
        assertEquals(
            VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
            VaultMigrationRecoveryPlanner.plan(
                VaultMigrationStage.SOURCE_REMOVED, sourceExists = true, targetExists = true
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownStageIsRejected() {
        VaultMigrationRecoveryPlanner.plan("UNKNOWN", sourceExists = true, targetExists = false)
    }
}
