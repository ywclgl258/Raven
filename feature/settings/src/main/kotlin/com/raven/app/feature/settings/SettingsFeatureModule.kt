package com.raven.app.feature.settings

import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:settings` per `ARCHITECTURE.md` §3.1.
 *
 * Registers [RavenUpdater], [BackupSafBridge], [StorageMigrationExecutor], [DuplicateCopyDeleter],
 * and Settings ViewModels for preferences, site accounts, backup, storage and duplicate scanning.
 */
val settingsFeatureModule: Module = module {
    includes(settingsServicesModule, settingsViewModelsModule)
}
