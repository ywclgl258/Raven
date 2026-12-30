package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import java.io.File

/**
 * Operation 569 owns startup, recovery and maintenance. Call only with all handles
 * closed, before publishing the connection or inside the exclusive maintenance window.
 */
class DatabaseCutover(
    private val databaseFile: File,
    val journalFile: File = File(databaseFile.parentFile, "${databaseFile.name}.cutover-journal"),
    private val snapshotFile: File = File(databaseFile.parentFile, "${databaseFile.name}.cutover-snapshot"),
) {
    enum class Phase { PREPARED, SEALED, VERIFIED, SWITCHING, SWITCHED }

    data class Outcome(val phase: Phase, val resumed: Boolean, val keyRecords: Long)

    internal fun open(): NativeSqliteConnection = request(startup = true) {
        NativeSqliteConnection.fromLibraryHandle(int())
    }

    fun run(): Outcome = request(startup = false) {
        Outcome(Phase.valueOf(text()), flag(), long())
    }

    private fun <T : Any> request(startup: Boolean, read: RustParsers.Frame.() -> T): T =
        checkNotNull(
            RustParsers.request(569, {
                flag(startup)
                text(databaseFile.absolutePath)
                text(journalFile.absolutePath)
                text(snapshotFile.absolutePath)
                if (startup) long(System.currentTimeMillis())
            }) {
                if (!flag()) error(text())
                read()
            },
        ) { "Native database cutover unavailable" }
}
