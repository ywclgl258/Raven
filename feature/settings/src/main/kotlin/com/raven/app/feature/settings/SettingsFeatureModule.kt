package com.raven.app.feature.settings

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.network.ApplicationScope
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.feature.settings.lansync.AndroidLanSyncDiscoveryBridge
import com.raven.app.feature.settings.lansync.LanSyncClient
import com.raven.app.feature.settings.lansync.LanSyncDiscoveryBridge
import com.raven.app.feature.settings.lansync.LanSyncServer
import com.raven.app.feature.settings.lansync.LanSyncViewModel
import java.io.File
import android.os.Build
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:settings` per `ARCHITECTURE.md` §3.1.
 *
 * Registers [RavenUpdater], [BackupSafBridge], [StorageMigrationExecutor], [DuplicateCopyDeleter],
 * and Settings ViewModels for preferences, site accounts, terms, backup, storage and duplicate scanning.
 */
val settingsFeatureModule: Module = module {
    single { LauncherAppearance(androidContext()) }
    single { PrivateSpaceCoordinator(get(named(PrivacyLockStore.PRIVATE_SPACE_PREFS_NAME)), get(), get()) }

    single {
        val assets = androidContext().assets
        RemoteMirrorConfigSyncer(
            client = get<RavenOkHttpPool>().externalApiClient,
            pacer = get(),
            store = get(),
            registry = get(),
            publicKey = {
                try {
                    assets.open("mirror-signing-public.der").use { it.readBytes() }
                } catch (_: java.io.FileNotFoundException) {
                    null
                }
            },
        )
    }

    single<BackupSafBridge> {
        AndroidBackupSafBridge(
            context = androidContext(),
            dispatchers = get(),
        )
    }

    single<ApkSignatureVerifier> {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        AndroidApkSignatureVerifier(
            context = androidContext(),
            appInfo = info,
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        val updatesDir = File(appContext.cacheDir, "updates")
        RavenUpdater(
            appInfo = info,
            metadataClient = get<RavenOkHttpPool>().externalApiClient,
            downloadClient = get<RavenOkHttpPool>().externalDownloadClient,
            updatesDir = updatesDir,
            signatureVerifier = get(),
            stateStore = FileUpdateStateStore(
                stateFile = File(updatesDir, "updater-state.json"),
                dispatchers = get(),
            ),
            dispatchers = get(),
        )
    }

    single {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        FeedbackClient(
            httpClient = FeedbackClient.diagnosticClient(get<RavenOkHttpPool>().externalApiClient),
            appInfo = info,
            dispatchers = get(),
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        EhTagTranslationSyncer(
            apiClient = get<RavenOkHttpPool>().externalApiClient,
            tagDictionaryRepository = get(),
            preferencesRepository = get(),
            appInfo = info,
            dispatchers = get(),
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        WebDavSyncClient(
            apiClient = get<RavenOkHttpPool>().externalApiClient,
            backupDataRepository = get(),
            backupCodec = get(),
            backupValidator = get(),
            preferencesRepository = get(),
            appInfo = info,
            dispatchers = get(),
            privateLibrary = getOrNull(),
            autoSyncScope = get<ApplicationScope>(),
        )
    }

    single<StorageMigrationExecutor> {
        val coordinator = get<DownloadCoordinator>()
        StorageMigrationExecutor { onProgress ->
            coordinator.migrateToSharedStorage(onProgress)
        }
    }

    single<DuplicateCopyDeleter> {
        val coordinator = get<DownloadCoordinator>()
        val localImporter = get<LocalLibraryImporter>()
        val shelfRepository = get<ShelfRepository>()
        val historyRepository = get<HistoryRepository>()
        DuplicateCopyDeleter { copy ->
            when (copy.source) {
                DuplicateSource.DOWNLOAD -> coordinator.delete(copy.id, sourceRoot = copy.sourceRoot)
                DuplicateSource.LOCAL -> deleteLocalBookCompletely(
                    bookId = copy.mediaId,
                    localLibraryImporter = localImporter,
                    shelfRepository = shelfRepository,
                    historyRepository = historyRepository,
                    favoriteRepository = getOrNull(),
                    bookmarkRepository = getOrNull(),
                )
            }
        }
    }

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
            preferencesRepository = get(),
            blockedTermsRepository = get(),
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
            appLockCoordinator = getOrNull(),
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

    viewModel { params ->
        SiteAccountViewModel(
            route = params.get<RavenRoute.SiteAccount>(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    viewModel { params ->
        BlockedTermsViewModel(
            route = params.get<RavenRoute.BlockedTerms>(),
            siteRegistry = get(),
            blockedTermsRepository = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            dispatchers = get(),
            preferencesRepository = get(),
            tagDictionaryRepository = get(),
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
        )
    }

    viewModel {
        StorageMigrationViewModel(
            storageRootManager = get(),
            migrationExecutor = get(),
            dispatchers = get(),
            preferencesRepository = getOrNull(),
        )
    }

    viewModel { params ->
        StorageHealthViewModel(
            repository = StorageHealthRepository(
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
                privateLibrary = getOrNull(),
                favorites = getOrNull(),
                bookmarks = getOrNull(),
            ),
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

    single { com.raven.app.core.media.playback.VideoCachePackager(get()) }
    single {
        com.raven.app.feature.settings.lansync.LanMediaCatalog(
            privateLibrary = get(),
            downloads = get(),
            storageRootManager = get(),
            videos = get(),
            galleries = get(),
            tempDir = androidContext().cacheDir,
        )
    }

    factory<LanSyncDiscoveryBridge> {
        AndroidLanSyncDiscoveryBridge(
            context = androidContext(),
            dispatchers = get(),
        )
    }

    factory {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        LanSyncServer(
            backupDataRepository = get(),
            backupValidator = get(),
            trustStore = get(),
            appVersion = info.versionName,
            dispatchers = get(),
            media = get(),
            defaultDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Raven 设备",
        )
    }

    factory {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        LanSyncClient(
            backupDataRepository = get(),
            backupValidator = get(),
            trustStore = get(),
            appVersion = info.versionName,
            dispatchers = get(),
            media = get(),
            defaultDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Raven 设备",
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
