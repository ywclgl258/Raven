package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.sitespi.SiteRegistry

/**
 * [LibraryHubViewModel] 的全部依赖。
 *
 * 依赖数量超过仓库「构造器参数 ≤ 12」红线，因此收敛进一个 `data class`：
 * `data class` 的构造器被红线脚本显式豁免，构造点（Koin、测试）只需改动调用方式。
 */
data class LibraryHubViewModelDependencies(
    val shelfRepository: ShelfRepository,
    val historyRepository: HistoryRepository,
    val favoriteRepository: FavoriteRepository,
    val bookmarkRepository: BookmarkRepository,
    val subscriptionRepository: SubscriptionRepository,
    val downloadGateway: LibraryDownloadGateway,
    val localLibraryImporter: LocalLibraryImporter,
    val siteRegistry: SiteRegistry,
    val dispatchers: AppDispatchers,
    val clockMs: () -> Long = System::currentTimeMillis,
    val preferencesRepository: PreferencesRepository? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
)
