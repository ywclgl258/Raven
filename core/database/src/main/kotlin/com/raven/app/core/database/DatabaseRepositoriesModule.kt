package com.raven.app.core.database

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.NovelAnnotationRepository
import com.raven.app.core.database.repository.NovelPreferencesRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SmartShelfCatalogRuntime
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.dsl.module

/** Domain repository bindings for `:core:database`, backed exclusively by Rust SQLite. */
internal val databaseRepositoriesModule: Module = module {
    single {
        val settingsStore = get<SettingsDataStore>()
        HistoryRepository(
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        FavoriteRepository(
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single { FavoriteFolderRepository(transactionRunner = get()) }
    single { MediaAuthorOverrideRepository(transactionRunner = get()) }
    single { MediaTagOverrideRepository(transactionRunner = get()) }
    single {
        val settingsStore = get<SettingsDataStore>()
        LikeRepository(
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        ShelfRepository(
            daos = ShelfDaos(),
            transactionRunner = get(),
            privateLibrary = get(),
            dispatchers = dispatchers,
            catalogRuntime = SmartShelfCatalogRuntime(
                scope = CoroutineScope(SupervisorJob() + dispatchers.default),
                debounceMs = ShelfRepository.DEFAULT_CATALOG_DEBOUNCE_MS,
            ),
        )
    }
    single {
        BookmarkRepository(
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        SubscriptionRepository(
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        SearchHistoryRepository(
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        DownloadStateRepository(
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        BrowsePositionRepository(
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        PreferencesRepository(
            transactionRunner = get(),
            settingsDataStore = get(),
        )
    }
    single { NovelPreferencesRepository(transactionRunner = get()) }
    single {
        val settingsStore = get<SettingsDataStore>()
        NovelAnnotationRepository(
            transactionRunner = get(),
            isIncognito = { siteId: SiteId -> settingsStore.privacy.isIncognitoForSiteAsync(siteId.value) },
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        ReadingSessionRepository(
            transactionRunner = get(),
            isIncognito = { siteId: SiteId -> settingsStore.privacy.isIncognitoForSiteAsync(siteId.value) },
        )
    }
    single {
        TagDictionaryRepository(
            transactionRunner = get(),
            runtimeDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        MediaTagCacheRepository(
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            sharedScope = CoroutineScope(SupervisorJob() + dispatchers.default),
        )
    }
    single {
        SeriesSkipRuleRepository(
            transactionRunner = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        FeedEventRepository(
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            flushScope = CoroutineScope(SupervisorJob() + dispatchers.io),
        )
    }
    single {
        LibrarySearchRepository(
            privateLibrary = get(),
            transactionRunner = get(),
        )
    }
    single {
        BackupDataRepository(
            daos = BackupDaos(),
            settingsDataStore = get(),
            transactionRunner = get(),
            tagDictionaryRepository = getOrNull<TagDictionaryRepository>(),
            privateLibrary = get(),
        )
    }
}
