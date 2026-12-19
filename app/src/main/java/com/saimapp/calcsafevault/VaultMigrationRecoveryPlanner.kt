package com.saimapp.calcsafevault

/**
 * Pure, read-only recovery decisions for an interrupted media migration.
 *
 * This planner never changes files or the database. In particular, it never
 * authorizes deleting the source media file. Callers must verify file contents
 * and obtain any required legacy-key biometric authorization separately.
 */
internal object VaultMigrationRecoveryPlanner {
    const val START_COPY = "START_COPY"
    const val RESTART_COPY = "RESTART_COPY"
    const val VERIFY_TARGET = "VERIFY_TARGET"
    const val SWITCH_INDEX = "SWITCH_INDEX"
    const val WAIT_FOR_BACKUP_CONFIRMATION = "WAIT_FOR_BACKUP_CONFIRMATION"
    const val CLEAR_COMPLETED_JOURNAL = "CLEAR_COMPLETED_JOURNAL"
    const val HOLD_FOR_MANUAL_REVIEW = "HOLD_FOR_MANUAL_REVIEW"

    /**
     * Chooses a conservative next action using only the journal stage and
     * whether the source and target files exist. Existence is not proof that
     * either file is complete or authentic; VERIFY_TARGET must perform GCM
     * authentication and plaintext hash verification before any index switch.
     */
    fun plan(
        stage: String,
        sourceExists: Boolean,
        targetExists: Boolean,
        partialExists: Boolean = false
    ): String {
        require(VaultMigrationStage.isKnown(stage)) { "Unknown migration stage" }
        if (partialExists) return HOLD_FOR_MANUAL_REVIEW

        return when (stage) {
            VaultMigrationStage.PREPARED -> when {
                sourceExists && !targetExists -> START_COPY
                else -> HOLD_FOR_MANUAL_REVIEW
            }

            VaultMigrationStage.TARGET_WRITTEN -> when {
                sourceExists && targetExists -> VERIFY_TARGET
                sourceExists && !targetExists -> RESTART_COPY
                else -> HOLD_FOR_MANUAL_REVIEW
            }

            VaultMigrationStage.TARGET_VERIFIED -> when {
                sourceExists && targetExists -> SWITCH_INDEX
                else -> HOLD_FOR_MANUAL_REVIEW
            }

            // Keep the legacy source as rollback until a portable backup has
            // been independently restored and explicitly confirmed.
            VaultMigrationStage.INDEX_SWITCHED -> when {
                sourceExists && targetExists -> WAIT_FOR_BACKUP_CONFIRMATION
                else -> HOLD_FOR_MANUAL_REVIEW
            }

            // This stage is accepted only as an already-completed historical
            // state; this planner does not perform source deletion.
            VaultMigrationStage.SOURCE_REMOVED -> when {
                !sourceExists && targetExists -> CLEAR_COMPLETED_JOURNAL
                else -> HOLD_FOR_MANUAL_REVIEW
            }

            else -> HOLD_FOR_MANUAL_REVIEW
        }
    }
}
