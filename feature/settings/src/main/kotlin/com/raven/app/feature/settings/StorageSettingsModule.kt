package com.raven.app.feature.settings

import com.raven.app.core.media.download.OfflineAutoCleanup
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

internal val storageSettingsModule = module {
    viewModel {
        StorageMigrationViewModel(
            storageRootManager = get(),
            migrationExecutor = get(),
            dispatchers = get(),
            preferencesRepository = getOrNull(),
        )
    }

    viewModel { params ->
        val cleanup = get<OfflineAutoCleanup>()
        StorageHealthViewModel(
            repository = StorageHealthRepository(
                dependencies = StorageHealthDependencies(
                    storage = get(),
                    downloads = get(),
                    downloadState = get(),
                    localLibrary = get(),
                    history = get(),
                    shelves = get(),
                    reader = get(),
                    playback = get(),
                    imageLoader = get(),
                    siteRegistry = get(),
                    diagnostics = get(),
                    clearDiagnosticLogs = params.get<() -> Unit>(),
                    dispatchers = get(),
                    deleteDownloadForCleanup = { id -> cleanup.deleteManually(id, includePinned = false) },
                    privateLibrary = getOrNull(),
                    favorites = getOrNull(),
                    bookmarks = getOrNull(),
                ),
            ),
        )
    }
}
