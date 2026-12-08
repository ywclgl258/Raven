package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.NovelPreferencesRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Koin DI module for `:core:database` per `ARCHITECTURE.md` §3.1.
 * Provides [RavenDatabase], Room DAOs, [SettingsDataStore], and domain repositories.
 */
val coreDatabaseModule: Module = module {
    single<RavenDatabase> { RavenDatabase.build(androidContext()) }
    single<DatabaseTransactionRunner> { RoomTransactionRunner(get()) }

    single { get<RavenDatabase>().watchProgressDao() }
    single { get<RavenDatabase>().readingProgressDao() }
    single { get<RavenDatabase>().favoriteDao() }
    single { get<RavenDatabase>().shelfDao() }
    single { get<RavenDatabase>().shelfItemDao() }
    single { get<RavenDatabase>().smartShelfDao() }
    single { get<RavenDatabase>().pageBookmarkDao() }
    single { get<RavenDatabase>().timeBookmarkDao() }
    single { get<RavenDatabase>().imageFavoriteDao() }
    single { get<RavenDatabase>().tagSubscriptionDao() }
    single { get<RavenDatabase>().savedSearchDao() }
    single { get<RavenDatabase>().updateInboxDao() }
    single { get<RavenDatabase>().inboxDismissedDao() }
    single { get<RavenDatabase>().blockedTermDao() }
    single { get<RavenDatabase>().searchHistoryDao() }
    single { get<RavenDatabase>().downloadItemDao() }
    single { get<RavenDatabase>().playbackPreferencesDao() }
    single { get<RavenDatabase>().readerPreferencesDao() }
    single { get<RavenDatabase>().novelPreferencesDao() }
    single { get<RavenDatabase>().browsePositionDao() }
    single { get<RavenDatabase>().tagTranslationDao() }
    single { get<RavenDatabase>().mediaTagCacheDao() }
    single { get<RavenDatabase>().mediaLikeDao() }
    single { get<RavenDatabase>().backupRestoreJournalDao() }
    single { get<RavenDatabase>().seriesFollowDao() }
    single { get<RavenDatabase>().libraryFtsDao() }
    single { get<RavenDatabase>().libraryQueryDao() }
    single { get<RavenDatabase>().localMediaMetadataDao() }
    single { get<RavenDatabase>().seriesSkipRuleDao() }
    single { get<RavenDatabase>().favoriteFolderDao() }
    single { get<RavenDatabase>().mediaAuthorOverrideDao() }
    single { get<RavenDatabase>().mediaTagOverrideDao() }
    single { get<RavenDatabase>().localLibraryCleanupDao() }

    // Preferences DataStore
    single<DataStore<Preferences>> { SettingsDataStore.createDataStore(androidContext()) }
    single { SettingsDataStore(get()) }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        PrivateLibraryAccess(
            get(),
            get<RavenDatabase>().privateLibraryDao(),
            CoroutineScope(SupervisorJob() + dispatchers.io),
            restoreJournal = get(),
        )
    }

    // Domain Repositories
    single {
        val settingsStore = get<SettingsDataStore>()
        HistoryRepository(
            watchProgressDao = get(),
            readingProgressDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.isIncognitoForSiteAsync(siteId?.value) },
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
    single { MediaAuthorOverrideRepository(dao = get()) }
    single { MediaTagOverrideRepository(dao = get()) }
    single {
        LikeRepository(
            mediaLikeDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        val dispatchers = getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()
        ShelfRepository(
            shelfDao = get(),
            shelfItemDao = get(),
            smartShelfDao = get(),
            watchProgressDao = get(),
            readingProgressDao = get(),
            favoriteDao = get(),
            downloadItemDao = get(),
            transactionRunner = get(),
            mediaTagCacheRepository = get(),
            privateLibrary = get(),
            libraryQueryDao = get(),
            dispatchers = dispatchers,
            catalogScope = CoroutineScope(SupervisorJob() + dispatchers.default),
            catalogDebounceMs = ShelfRepository.DEFAULT_CATALOG_DEBOUNCE_MS,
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
            isIncognito = { siteId: SiteId? -> settingsStore.isIncognitoForSiteAsync(siteId?.value) },
            libraryQueryDao = get(),
        )
    }
    single {
        DownloadStateRepository(
            downloadItemDao = get(),
            privateLibrary = get(),
            libraryQueryDao = get(),
        )
    }
    single {
        val settingsStore = get<SettingsDataStore>()
        BrowsePositionRepository(
            browsePositionDao = get(),
            transactionRunner = get(),
            isIncognito = { siteId: SiteId? -> settingsStore.isIncognitoForSiteAsync(siteId?.value) },
        )
    }
    single {
        PreferencesRepository(
            settingsDataStore = get(),
            playbackPreferencesDao = get(),
            readerPreferencesDao = get(),
        )
    }
    single { NovelPreferencesRepository(dao = get()) }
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
            isIncognito = { siteId: SiteId? -> settingsStore.isIncognitoForSiteAsync(siteId?.value) },
            libraryQueryDao = get(),
        )
    }
    single {
        SeriesSkipRuleRepository(
            seriesSkipRuleDao = get(),
        )
    }
    single {
        LibrarySearchRepository(
            libraryFtsDao = get(),
            privateLibrary = get(),
        )
    }
    single {
        BackupDataRepository(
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
            settingsDataStore = get(),
            transactionRunner = get(),
            tagTranslationDao = get(),
            // Optional: lets applyBackup refresh the in-memory TagDictionary custom layer so
            // restored translations take effect without a process restart.
            tagDictionaryRepository = getOrNull<TagDictionaryRepository>(),
            backupRestoreJournalDao = get(),
            seriesFollowDao = get(),
            privateLibrary = get(),
        )
    }
}
