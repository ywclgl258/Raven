package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.StateFlow

/**
 * [SearchViewModel] 的全部依赖。
 *
 * 依赖数量远超仓库「构造器参数 ≤ 12」红线，因此收敛进一个 `data class`：
 * `data class` 的构造器被红线脚本显式豁免，构造点（Koin、测试）只需改动调用方式。
 */
data class SearchViewModelDependencies(
    val siteRegistry: SiteRegistry,
    val preferencesRepository: PreferencesRepository,
    val searchHistoryRepository: SearchHistoryRepository,
    val subscriptionRepository: SubscriptionRepository,
    val historyRepository: HistoryRepository,
    val shelfRepository: ShelfRepository,
    val dispatchers: AppDispatchers,
    val tagDictionary: TagDictionary = TagDictionary.default,
    val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val mediaAuthorOverrideRepository: MediaAuthorOverrideRepository? = null,
    val favoriteRepository: FavoriteRepository? = null,
    val downloadStateRepository: DownloadStateRepository? = null,
    val downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val sessionStore: SiteSessionStore? = null,
    val networkConnected: StateFlow<Boolean>? = null,
)
