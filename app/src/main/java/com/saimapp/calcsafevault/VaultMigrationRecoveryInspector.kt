package com.saimapp.calcsafevault

/**
 * Read-only bridge between the persisted migration journal and the recovery planner.
 *
 * This class deliberately receives file-presence information through an interface.
 * It does not open, copy, decrypt, rename, delete, or otherwise mutate media files,
 * and it never changes the journal or media index.
 */
internal fun interface MigrationFilePresence {
    fun exists(fileName: String): Boolean
}

internal data class VaultMigrationRecoveryReport(
    val mediaId: String,
    val stage: String,
    val sourceExists: Boolean,
    val targetExists: Boolean,
    val partialExists: Boolean,
    val decision: String
)

internal class VaultMigrationRecoveryInspector(
    private val journal: VaultIndexDatabase,
    private val filePresence: MigrationFilePresence
) {
    /**
     * Produces a recovery report from committed journal rows and file-presence
     * observations only. File existence is not proof of file integrity.
     */
    fun inspect(): List<VaultMigrationRecoveryReport> =
        journal.readMediaMigrations().map { entry ->
            val sourceExists = filePresence.exists(entry.sourceFileName)
            val targetExists = filePresence.exists(entry.targetFileName)
            val partialExists = filePresence.exists(entry.targetFileName + ".partial")
            VaultMigrationRecoveryReport(
                mediaId = entry.mediaId,
                stage = entry.stage,
                sourceExists = sourceExists,
                targetExists = targetExists,
                partialExists = partialExists,
                decision = VaultMigrationRecoveryPlanner.plan(
                    entry.stage, sourceExists, targetExists, partialExists
                )
            )
        }
}
