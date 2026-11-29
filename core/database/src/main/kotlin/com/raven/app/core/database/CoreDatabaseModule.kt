package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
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
    single { get<RavenDatabase>().browsePositionDao() }
    single { get<RavenDatabase>().tagTranslationDao() }
    single { get<RavenDatabase>().mediaTagCacheDao() }
    single { get<RavenDatabase>().mediaLikeDao() }
    single { get<RavenDatabase>().backupRestoreJournalDao() }
    single { get<RavenDatabase>().seriesFollowDao() }
    single { get<RavenDatabase>().libraryFtsDao() }
    single { get<RavenDatabase>().localMediaMetadataDao() }

    // Preferences DataStore
    single<DataStore<Preferences>> { SettingsDataStore.createDataStore(androidContext()) }
    single { SettingsDataStore(get()) }
    single {
        PrivateLibraryAccess(get(), get<RavenDatabase>().privateLibraryDao(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
    }

    // Domain Repositories
    single {
        HistoryRepository(
            watchProgressDao = get(),
            readingProgressDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        FavoriteRepository(
            favoriteDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        LikeRepository(
            mediaLikeDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        ShelfRepository(
            shelfDao = get(),
            shelfItemDao = get(),
            smartShelfDao = get(),
            watchProgressDao = get(),
            readingProgressDao = get(),
            favoriteDao = get(),
            downloadItemDao = get(),
            blockedTermDao = get(),
            transactionRunner = get(),
            mediaTagCacheRepository = get(),
            privateLibrary = get(),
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
        )
    }
    single {
        BlockedTermsRepository(
            blockedTermDao = get(),
            transactionRunner = get(),
        )
    }
    single {
        SearchHistoryRepository(
            searchHistoryDao = get(),
            transactionRunner = get(),
            privateLibrary = get(),
        )
    }
    single {
        DownloadStateRepository(
            downloadItemDao = get(),
        )
    }
    single {
        BrowsePositionRepository(
            browsePositionDao = get(),
            transactionRunner = get(),
        )
    }
    single {
        PreferencesRepository(
            settingsDataStore = get(),
            playbackPreferencesDao = get(),
            readerPreferencesDao = get(),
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
        MediaTagCacheRepository(
            mediaTagCacheDao = get(),
            transactionRunner = get(),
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
            backupRestoreJournalDao = getOrNull(),
            seriesFollowDao = get(),
            privateLibrary = get(),
        )
    }
}
