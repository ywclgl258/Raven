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

/** Domain repository bindings for `:core:database`, included by [coreDatabaseModule]. */
internal val databaseRepositoriesModule: Module = module {
    single {
        val settingsStore = get<SettingsDataStore>()
        HistoryRepository(
            watchProgressDao = get(),
            readingProgressDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            libraryQueryDao = get(),
        )
    }
    single {
        FavoriteRepository(
            favoriteDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single { FavoriteFolderRepository(dao = get(), transactionRunner = get()) }
    single { MediaAuthorOverrideRepository(dao = get(), transactionRunner = get()) }
    single { MediaTagOverrideRepository(dao = get(), transactionRunner = get()) }
    single {
        val settingsStore = get<SettingsDataStore>()
        LikeRepository(
            mediaLikeDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        ShelfRepository(
            daos = ShelfDaos(
                shelfDao = get(),
                shelfItemDao = get(),
                smartShelfDao = get(),
                watchProgressDao = get(),
                readingProgressDao = get(),
                favoriteDao = get(),
                downloadItemDao = get(),
                libraryQueryDao = get(),
            ),
            transactionRunner = get(),
            mediaTagCacheRepository = get(),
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
            pageBookmarkDao = get(),
            timeBookmarkDao = get(),
            imageFavoriteDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        SubscriptionRepository(
            tagSubscriptionDao = get(),
            savedSearchDao = get(),
            updateInboxDao = get(),
            transactionRunner = get(),
            seriesFollowDao = get(),
            inboxDismissedDao = get(),
            privateLibrary = get(),
            libraryQueryDao = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        SearchHistoryRepository(
            searchHistoryDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            libraryQueryDao = get(),
        )
    }
    single {
        DownloadStateRepository(
            downloadItemDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
            libraryQueryDao = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        BrowsePositionRepository(
            browsePositionDao = get(),
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        PreferencesRepository(
            transactionRunner = get(),
            settingsDataStore = get(),
            playbackPreferencesDao = get(),
            readerPreferencesDao = get(),
        )
    }
    single { NovelPreferencesRepository(dao = get(), transactionRunner = get()) }
    single {
        val settingsStore = get<SettingsDataStore>()
        NovelAnnotationRepository(
            transactionRunner = get(),
            dao = get(),
            isIncognito = { siteId: SiteId -> settingsStore.privacy.isIncognitoForSiteAsync(siteId.value) },
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        ReadingSessionRepository(
            transactionRunner = get(),
            dao = get(),
            isIncognito = { siteId: SiteId -> settingsStore.privacy.isIncognitoForSiteAsync(siteId.value) },
        )
    }
    single {
        TagDictionaryRepository(
            tagTranslationDao = get(),
            transactionRunner = get(),
            runtimeDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        MediaTagCacheRepository(
            mediaTagCacheDao = get(),
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            libraryQueryDao = get(),
        )
    }
    single {
        SeriesSkipRuleRepository(
            seriesSkipRuleDao = get(),
            transactionRunner = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        FeedEventRepository(
            dao = get(),
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.privacy.isIncognitoForSiteAsync(siteId?.value) },
            flushScope = CoroutineScope(SupervisorJob() + dispatchers.io),
        )
    }
    single {
        LibrarySearchRepository(
            libraryFtsDao = get(),
            privateLibrary = get(),
            transactionRunner = get(),
        )
    }
    single {
        BackupDataRepository(
            daos = BackupDaos(
                watchProgressDao = get(),
                readingProgressDao = get(),
                favoriteDao = get(),
                shelfDao = get(),
                shelfItemDao = get(),
                smartShelfDao = get(),
                pageBookmarkDao = get(),
                timeBookmarkDao = get(),
                imageFavoriteDao = get(),
                tagSubscriptionDao = get(),
                savedSearchDao = get(),
                updateInboxDao = get(),
                blockedTermDao = get(),
                searchHistoryDao = get(),
                playbackPreferencesDao = get(),
                readerPreferencesDao = get(),
                tagTranslationDao = get(),
                seriesFollowDao = get(),
                novelAnnotationDao = get(),
                readingSessionDao = get(),
            ),
            settingsDataStore = get(),
            transactionRunner = get(),
            // Optional: lets applyBackup refresh the in-memory TagDictionary custom layer so
            // restored translations take effect without a process restart.
            tagDictionaryRepository = getOrNull<TagDictionaryRepository>(),
            backupRestoreJournalDao = get(),
            privateLibrary = get(),
        )
    }
}
