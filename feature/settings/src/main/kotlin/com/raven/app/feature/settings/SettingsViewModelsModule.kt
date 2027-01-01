package com.raven.app.feature.settings

import android.os.Build
import com.raven.app.core.model.RavenRoute
import com.raven.app.feature.settings.lansync.LanSyncViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

internal val settingsViewModelsModule: Module = module {
    viewModel {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        FeedbackViewModel(
            feedbackClient = get(),
            appInfo = info,
            diagnostics = getOrNull<FeedbackDiagnosticSource>() ?: EmptyFeedbackDiagnosticSource(),
            deviceSnapshot = FeedbackDeviceSnapshot(
                model = Build.MODEL ?: "unknown",
                androidRelease = Build.VERSION.RELEASE ?: "unknown",
                sdkInt = Build.VERSION.SDK_INT,
                locale = java.util.Locale.getDefault().toLanguageTag(),
            ),
            dispatchers = get(),
        )
    }

    viewModel {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        SettingsViewModel(
            dependencies = SettingsViewModelDependencies(
                preferencesRepository = get(),
                siteRegistry = get(),
                galleryPageRepository = get(),
                storageRootManager = get(),
                networkDiagnostics = get(),
                networkMonitor = get(),
                ravenUpdater = get(),
                appInfo = info,
                dispatchers = get(),
                tagDictionaryRepository = get(),
                downloadCaches = getOrNull(),
                imageLoader = getOrNull(),
                privacyLockStore = getOrNull(),
                privateLibrary = getOrNull(),
                appLockCoordinator = get(),
                dohDns = getOrNull(),
                rotationMonitor = getOrNull(),
                weightedSelector = getOrNull(),
            ),
        )
    }

    viewModel {
        TagDictionaryViewModel(
            tagDictionaryRepository = get(),
            preferencesRepository = get(),
            syncer = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        UpscaleModelViewModel(manager = get(), engineInstaller = get())
    }

    viewModel { params ->
        SiteAccountViewModel(
            route = params.get<RavenRoute.SiteAccount>(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        BackupRestoreViewModel(
            backupDataRepository = get(),
            backupCodec = get(),
            backupValidator = get(),
            safBridge = get(),
            appInfo = info,
            dispatchers = get(),
            webDavCredentialStore = getOrNull(),
            webDavSyncClient = getOrNull(),
            preferencesRepository = getOrNull(),
            appLockCoordinator = get(),
        )
    }

    viewModel {
        DuplicateScannerViewModel(
            privateLibrary = get(),
            duplicateScanner = get(),
            copyDeleter = get(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        LanSyncViewModel(
            server = get(),
            client = get(),
            discoveryBridge = get(),
            trustStore = get(),
            appInfo = info,
            dispatchers = get(),
            defaultDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Raven 设备",
        )
    }
}
