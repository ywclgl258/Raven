package com.raven.app

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineAutoCleanup
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.security.WebDavCredentialStore
import com.raven.app.feature.library.SeriesFollowSyncRunner
import com.raven.app.feature.library.SubscriptionSyncRunner
import com.raven.app.feature.settings.WebDavSyncClient

/** 后台维护任务需要同步的来源。 */
data class BackgroundMaintenanceSources(
    val preferencesRepository: PreferencesRepository,
    val subscriptionSyncRunner: SubscriptionSyncRunner,
    val updateInboxDao: UpdateInboxDao,
    val seriesFollowSyncRunner: SeriesFollowSyncRunner,
    val subscriptions: SubscriptionRepository,
)

/** 后台维护任务需要写入与清理的目标。 */
data class BackgroundMaintenanceTargets(
    val downloads: DownloadCoordinator,
    val offlineCleanup: OfflineAutoCleanup,
    val storage: StorageRootManager,
    val privateLibrary: PrivateLibraryAccess,
    val webDavSyncClient: WebDavSyncClient,
    val webDavCredentialStore: WebDavCredentialStore,
    val dispatchers: AppDispatchers,
)
