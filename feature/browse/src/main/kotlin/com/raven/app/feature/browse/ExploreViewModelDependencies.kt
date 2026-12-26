package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.network.SiteConnectionWarmer
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.StateFlow

/**
 * [ExploreViewModel] 的可选依赖。
 *
 * 收藏、下载、私有库、站点会话等能力缺省时退化为“无对应能力”的轻量实现，
 * 因此集中收在一个 data class 里，主构造器只保留必需依赖。
 */
data class ExploreViewModelDependencies(
    val tagDictionary: TagDictionary = TagDictionary.default,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val favoriteRepository: FavoriteRepository? = null,
    val downloadStateRepository: DownloadStateRepository? = null,
    val downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val sessionStore: SiteSessionStore? = null,
    val discoveryHome: DiscoveryHomeFeed? = null,
    val connectionWarmer: SiteConnectionWarmer? = null,
    val snapshotStore: FeedPageSnapshotStore? = null,
    val routeEpoch: StateFlow<Long>? = null,
)
