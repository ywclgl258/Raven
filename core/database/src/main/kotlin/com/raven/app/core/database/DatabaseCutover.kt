package com.raven.app.core.database

import android.os.Build
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * P4 step 4: maintenance-window cutover procedure.
 *
 * Seals the WAL with a TRUNCATE checkpoint, verifies the live database (integrity, foreign
 * keys, FTS integrity, Room identity and key record counts), writes a verified snapshot and
 * atomically replaces the live database with that snapshot. Every phase is recorded in
 * [journalFile] as an intent log, so an interrupted run resumes idempotently:
 *
 * - before the switch, the snapshot temp file is still present and recovery completes the
 *   switch from it;
 * - after the atomic rename the snapshot temp file is gone, so recovery only records the
 *   completed phase and never overwrites writes made after the switch.
 *
 * Callers must hold the write maintenance window for the whole call:
 * [RustConnectionTransactionRunner.maintenanceWindow] blocks new transactions and waits for
 * the in-flight one.
 */
class DatabaseCutover(
    private val databaseFile: File,
    val journalFile: File = File(databaseFile.parentFile, "${databaseFile.name}.cutover-journal"),
    private val snapshotFile: File = File(databaseFile.parentFile, "${databaseFile.name}.cutover-snapshot"),
) {
    enum class Phase { PREPARED, SEALED, VERIFIED, SWITCHING, SWITCHED }

    data class Outcome(val phase: Phase, val resumed: Boolean, val keyRecords: Long)

    fun run(): Outcome {
        val existing = readPhase()
        if (existing == Phase.SWITCHED) {
            snapshotFile.delete()
            return Outcome(Phase.SWITCHED, resumed = true, keyRecords = 0)
        }
        // A previous run crashed at or after verification: the snapshot is either waiting to
        // be swapped in, or the atomic rename already consumed it.
        if (existing != null && existing >= Phase.VERIFIED) {
            if (snapshotFile.exists()) {
                val record = verify(snapshotFile)
                writePhase(Phase.SWITCHING)
                switchToSnapshot()
                writePhase(Phase.SWITCHED)
                return Outcome(Phase.SWITCHED, resumed = true, keyRecords = record)
            }
            // No snapshot left: either the rename already happened or the run stopped before
            // the snapshot existed. The live file must be a complete verified state either way.
            val record = verify(databaseFile)
            writePhase(Phase.SWITCHED)
            return Outcome(Phase.SWITCHED, resumed = true, keyRecords = record)
        }

        writePhase(Phase.PREPARED)
        val live = verify(databaseFile)
        writePhase(Phase.SEALED)
        sealAndSnapshot()
        val snapshot = verify(snapshotFile)
        check(snapshot == live) { "snapshot logical state differs from the live database" }
        writePhase(Phase.VERIFIED)
        writePhase(Phase.SWITCHING)
        switchToSnapshot()
        writePhase(Phase.SWITCHED)
        return Outcome(Phase.SWITCHED, resumed = existing != null, keyRecords = snapshot)
    }

    private fun sealAndSnapshot() {
        snapshotFile.delete()
        NativeSqliteConnection.openForCutover(databaseFile.absolutePath).use { connection ->
            val (busy, _, _) = connection.walCheckpointTruncate()
            check(busy == 0) { "WAL checkpoint is busy: a writer or another handle is still open" }
            connection.snapshotTo(snapshotFile.absolutePath)
        }
    }

    private fun switchToSnapshot() {
        atomicReplace(snapshotFile, databaseFile)
        // The TRUNCATE checkpoint left an empty WAL; drop stale sidecars so SQLite cannot
        // replay frames from the previous database generation.
        File("${databaseFile.absolutePath}-wal").delete()
        File("${databaseFile.absolutePath}-shm").delete()
    }

    /** Verifies [file] and returns the key-record count used to compare live and snapshot. */
    private fun verify(file: File): Long =
        NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
            check(connection.integrityCheck() == "ok") { "integrity check failed for ${file.name}" }
            check(connection.query("PRAGMA foreign_key_check").isEmpty()) {
                "foreign key check failed for ${file.name}"
            }
            connection.execute("INSERT INTO library_search_fts(library_search_fts) VALUES('integrity-check')")
            val identity = connection.query("SELECT identity_hash FROM room_master_table WHERE id = 42")
            check(identity.size == 1) { "room_master_table identity missing in ${file.name}" }
            connection.query(
                "SELECT (SELECT COUNT(*) FROM favorites) + (SELECT COUNT(*) FROM watch_progress) + " +
                    "(SELECT COUNT(*) FROM reading_progress) + (SELECT COUNT(*) FROM shelves) + " +
                    "(SELECT COUNT(*) FROM shelf_items)",
            ).single().single() as Long
        }

    private fun readPhase(): Phase? {
        if (!journalFile.exists()) return null
        return runCatching { Phase.valueOf(journalFile.readText(Charsets.UTF_8).trim()) }.getOrNull()
    }

    private fun writePhase(phase: Phase) {
        journalFile.parentFile?.mkdirs()
        val temp = File(journalFile.parentFile, "${journalFile.name}.tmp")
        temp.writeText(phase.name, Charsets.UTF_8)
        atomicReplace(temp, journalFile)
    }

    private fun atomicReplace(source: File, target: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return
        }
        if (source.renameTo(target)) return
        if (target.exists()) target.delete()
        if (!source.renameTo(target)) {
            throw IOException("Failed to move ${source.name} to ${target.name}")
        }
    }
}
