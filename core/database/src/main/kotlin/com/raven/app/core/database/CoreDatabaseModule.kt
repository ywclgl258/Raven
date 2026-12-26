package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.LocalLibraryCleanupDao
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.datastore.RavenInstallState
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.database.datastore.atomicPreferencesDataStore
import com.raven.app.core.model.Shelf
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Koin DI module for `:core:database` per `ARCHITECTURE.md` §3.1.
 *
 * Production builds run exclusively on the Rust-owned SQLite connection (op 565/566) and the
 * Rust-backed preference store (op 560..567). Room is never opened and no Room DAO is bound
 * in the production DI graph.
 */
fun coreDatabaseModule(publishFile: (File, File) -> Unit): Module = module {
    includes(databaseRepositoriesModule)

    single<DatabaseTransactionRunner> {
        RustParsers.loadOrThrow()
        val databaseFile = androidContext().getDatabasePath(RavenDatabase.DATABASE_NAME)
        databaseFile.parentFile?.mkdirs()
        val existed = databaseFile.exists()
        val cutover = DatabaseCutover(databaseFile)
        val alreadySwitched = existed && cutover.journalFile.isFile &&
            runCatching { cutover.journalFile.readText(Charsets.UTF_8).trim() }
                .getOrNull() == DatabaseCutover.Phase.SWITCHED.name
        val connection = if (alreadySwitched) {
            val outcome = cutover.run()
            RavenLog.i(
                "CoreDatabaseModule",
                "Cutover maintenance: ${outcome.phase} resumed=${outcome.resumed}",
            )
            val reused = NativeSqliteConnection.openForCutover(databaseFile.absolutePath)
            try {
                val schemaStatus = reused.bootstrapSchema()
                RavenLog.i("CoreDatabaseModule", "Cutover schema bootstrap: $schemaStatus")
                if (schemaStatus != "up_to_date" || needsCutoverSeed(reused)) {
                    seedCutoverDatabase(reused)
                }
            } catch (failure: Throwable) {
                try {
                    reused.close()
                } catch (closeFailure: Throwable) {
                    failure.addSuppressed(closeFailure)
                }
                throw failure
            }
            reused
        } else {
            val schemaStatus = NativeSqliteConnection.openForCutover(databaseFile.absolutePath).use { bootstrap ->
                val status = bootstrap.bootstrapSchema()
                seedCutoverDatabase(bootstrap)
                status
            }
            RavenLog.i("CoreDatabaseModule", "Cutover schema bootstrap: $schemaStatus")
            if (existed) {
                val outcome = cutover.run()
                RavenLog.i(
                    "CoreDatabaseModule",
                    "Cutover maintenance: ${outcome.phase} resumed=${outcome.resumed}",
                )
            }
            NativeSqliteConnection.openForCutover(databaseFile.absolutePath)
        }
        RavenLog.i("CoreDatabaseModule", "Cutover: Rust owns schema, reads and writes exclusively; Room retired")
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        RustConnectionTransactionRunner(connection, dispatchers = dispatchers)
    }

    single { MaintenanceLibraryQueries(get()) }
    single { MaintenanceDownloads(get()) }
    single { MaintenanceReading(get()) }
    single { MaintenanceInbox(get()) }
    single<LocalMediaMetadataDao> { LocalMetadataStore(get()) }
    single<LocalLibraryCleanupDao> { LocalCleanupStore(get()) }

    single {
        val directory = androidContext().noBackupFilesDir
        LocalCommentLikes(atomicPreferencesDataStore(directory.resolve("comment_likes.preferences_pb"), publishFile))
    }
    single {
        SwitchablePreferencesDataStore(
            legacyProvider = { error("Legacy Android DataStore is retired; use Rust preference store") },
            startGated = true,
        )
    }
    single<DataStore<Preferences>> { get<SwitchablePreferencesDataStore>() }
    single<RavenInstallState> { RavenInstallState.detect(androidContext()) }
    single { SettingsDataStore(get<DataStore<Preferences>>(), get<RavenInstallState>()) }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        PrivateLibraryAccess(
            settings = get(),
            dao = null,
            scope = CoroutineScope(SupervisorJob() + dispatchers.io),
            restoreJournal = null,
            transactionRunner = get(),
        )
    }
}

private fun needsCutoverSeed(connection: NativeSqliteConnection): Boolean {
    val row = connection.query(
        "SELECT " +
            "(SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'), " +
            "(SELECT COUNT(*) FROM shelves WHERE id = ?)",
        listOf(Shelf.WATCH_LATER_ID),
    ).firstOrNull() ?: return true
    val triggerCount = row.getOrNull(0) as? Long ?: return true
    val watchLaterCount = row.getOrNull(1) as? Long ?: return true
    return triggerCount < LibrarySearchIndex.Batch.INSTALL.statements || watchLaterCount == 0L
}
