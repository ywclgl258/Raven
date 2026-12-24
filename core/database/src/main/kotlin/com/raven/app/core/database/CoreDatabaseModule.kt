package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.LocalLibraryCleanupDao
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.datastore.RavenInstallState
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.database.datastore.atomicPreferencesDataStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Koin DI module for `:core:database` per `ARCHITECTURE.md` §3.1.
 * Provides [RavenDatabase], Room DAOs and [SettingsDataStore]; the repository bindings live in
 * [databaseRepositoriesModule] and are included here so consumers keep a single graph entry point.
 */
fun coreDatabaseModule(publishFile: (File, File) -> Unit): Module = module {
    includes(databaseRepositoriesModule)

    single<RavenDatabase> {
        // Cutover builds seed the default shelf and FTS triggers on the Rust connection
        // (seedCutoverDatabase) instead of through the Room callback write entry.
        RavenDatabase.build(
            androidContext(),
            RavenDatabase.DATABASE_NAME,
            seedWithRoomCallback = !nativeSqliteAvailable(),
        )
    }

    // P4 cutover: when the native library was built with the `sqlite` feature, the Rust
    // connection owns schema bootstrap (op 566) and Room is never opened. All reads, writes,
    // and reactive Flow notifications run exclusively on the Rust-owned SQLite connection.
    // The lazy `single<RavenDatabase>` DAO bindings below only instantiate Room when a
    // non-cutover build resolves them.
    single<DatabaseTransactionRunner> {
        if (nativeSqliteAvailable()) {
            val databaseFile = androidContext().getDatabasePath(RavenDatabase.DATABASE_NAME)
            databaseFile.parentFile?.mkdirs()
            val existed = databaseFile.exists()
            // P4 op 566: Rust owns the schema bootstrap entirely (fresh v20 DDL or step
            // migrations 1..20 -> 20) without ever opening Room in this process.
            val schemaStatus = NativeSqliteConnection.openForCutover(databaseFile.absolutePath).use { connection ->
                val status = connection.bootstrapSchema()
                seedCutoverDatabase(connection)
                status
            }
            RavenLog.i("CoreDatabaseModule", "Cutover schema bootstrap: $schemaStatus")
            if (existed) {
                // P4 step 4 maintenance window: the process is still before Koin/DB writers start,
                // so seal the WAL, verify and atomically switch the existing database file.
                val outcome = DatabaseCutover(databaseFile).run()
                RavenLog.i(
                    "CoreDatabaseModule",
                    "Cutover maintenance: ${outcome.phase} resumed=${outcome.resumed}",
                )
            }
            val connection = NativeSqliteConnection.openForCutover(databaseFile.absolutePath)
            RavenLog.i("CoreDatabaseModule", "Cutover: Rust owns schema, reads and writes exclusively; Room never opened")
            val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
            RustConnectionTransactionRunner(connection, dispatchers = dispatchers)
        } else {
            val database = get<RavenDatabase>()
            RoomTransactionRunner(database)
        }
    }

    single { get<RavenDatabase>().watchProgressDao() }
    single<ReadingProgressDao> { MaintenanceReading(get(), get<RavenDatabase>().readingProgressDao()) }
    single { get<RavenDatabase>().favoriteDao() }
    single { get<RavenDatabase>().shelfDao() }
    single { get<RavenDatabase>().shelfItemDao() }
    single { get<RavenDatabase>().smartShelfDao() }
    single { get<RavenDatabase>().pageBookmarkDao() }
    single { get<RavenDatabase>().timeBookmarkDao() }
    single { get<RavenDatabase>().imageFavoriteDao() }
    single { get<RavenDatabase>().tagSubscriptionDao() }
    single { get<RavenDatabase>().savedSearchDao() }
    single<UpdateInboxDao> { MaintenanceInbox(get(), get<RavenDatabase>().updateInboxDao()) }
    single { get<RavenDatabase>().inboxDismissedDao() }
    single { get<RavenDatabase>().blockedTermDao() }
    single { get<RavenDatabase>().searchHistoryDao() }
    single<DownloadItemDao> { MaintenanceDownloads(get(), get<RavenDatabase>().downloadItemDao()) }
    single { get<RavenDatabase>().playbackPreferencesDao() }
    single { get<RavenDatabase>().readerPreferencesDao() }
    single { get<RavenDatabase>().novelPreferencesDao() }
    single { get<RavenDatabase>().novelAnnotationDao() }
    single { get<RavenDatabase>().readingSessionDao() }
    single { get<RavenDatabase>().browsePositionDao() }
    single { get<RavenDatabase>().tagTranslationDao() }
    single { get<RavenDatabase>().mediaTagCacheDao() }
    single { get<RavenDatabase>().mediaLikeDao() }
    single { get<RavenDatabase>().backupRestoreJournalDao() }
    single { get<RavenDatabase>().seriesFollowDao() }
    single { get<RavenDatabase>().libraryFtsDao() }
    single<LibraryQueryDao> { MaintenanceLibraryQueries(get(), get<RavenDatabase>().libraryQueryDao()) }
    single<LocalMediaMetadataDao> { LocalMetadataStore(get(), get<RavenDatabase>().localMediaMetadataDao()) }
    single { get<RavenDatabase>().seriesSkipRuleDao() }
    single { get<RavenDatabase>().favoriteFolderDao() }
    single { get<RavenDatabase>().mediaAuthorOverrideDao() }
    single { get<RavenDatabase>().mediaTagOverrideDao() }
    single<LocalLibraryCleanupDao> { LocalCleanupStore(get(), get<RavenDatabase>().localLibraryCleanupDao()) }
    single { get<RavenDatabase>().feedEventDao() }

    single {
        val directory = androidContext().noBackupFilesDir
        LocalCommentLikes(atomicPreferencesDataStore(directory.resolve("comment_likes.preferences_pb"), publishFile))
    }
    // Preferences DataStore (P4 step 5: switched to the Rust preference store after import).
    // Gated only when the native library was built with the `sqlite` feature: otherwise the
    // legacy store is used immediately and the gate is never involved. The legacy Android
    // DataStore itself is created strictly lazily, so normal cutover startups — where the
    // import entry activates the Rust store directly on a missing legacy file or an
    // already-imported marker — never instantiate it at all.
    single {
        SwitchablePreferencesDataStore(
            legacyProvider = { SettingsDataStore.createDataStore(androidContext()) },
            startGated = nativeSqliteAvailable(),
        )
    }
    single<DataStore<Preferences>> { get<SwitchablePreferencesDataStore>() }
    single<RavenInstallState> { RavenInstallState.detect(androidContext()) }
    single { SettingsDataStore(get<DataStore<Preferences>>(), get<RavenInstallState>()) }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        PrivateLibraryAccess(
            get(),
            get<RavenDatabase>().privateLibraryDao(),
            CoroutineScope(SupervisorJob() + dispatchers.io),
            restoreJournal = get(),
            transactionRunner = get(),
        )
    }
}

/** Detects the `sqlite` Rust feature without assuming the host JNI library exists. */
private fun nativeSqliteAvailable(): Boolean =
    RustParsers.load() &&
        runCatching { NativeSqliteConnection.openInMemory().use { true } }.getOrDefault(false)
