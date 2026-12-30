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
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

const val LIBRARY_DATABASE_NAME: String = "raven.db"
internal const val DEFAULT_WATCH_LATER_NAME: String = "稍后看"

/** Operation 569 publishes a Rust handle only after the library is safe to use. */
fun coreDatabaseModule(publishFile: (File, File) -> Unit): Module = module {
    includes(databaseRepositoriesModule)

    single<DatabaseTransactionRunner> {
        RustParsers.loadOrThrow()
        val databaseFile = androidContext().getDatabasePath(LIBRARY_DATABASE_NAME)
        val connection = openLibraryDatabase(databaseFile)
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

internal fun openLibraryDatabase(databaseFile: File): NativeSqliteConnection {
    databaseFile.parentFile?.mkdirs()
    return DatabaseCutover(databaseFile).open()
}
