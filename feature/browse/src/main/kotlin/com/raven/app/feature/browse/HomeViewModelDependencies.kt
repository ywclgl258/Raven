package com.raven.app.feature.browse

import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.network.SiteConnectionWarmer
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.StateFlow

/** [HomeViewModel] 的可选依赖集合：词典、下载、私有库与会话等按需注入能力。 */
data class HomeViewModelDependencies(
    val tagDictionary: TagDictionary = TagDictionary.default,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val downloadStateRepository: DownloadStateRepository? = null,
    val downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val sessionStore: SiteSessionStore? = null,
    val discoveryHome: DiscoveryHomeFeed? = null,
    val subscriptions: SubscriptionRepository? = null,
    val networkConnected: StateFlow<Boolean>? = null,
    val snapshotStore: HomeFeedSnapshotStore? = null,
    val connectionWarmer: SiteConnectionWarmer? = null,
    val routeEpoch: StateFlow<Long>? = null,
)
