package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.sitespi.SiteSessionStore

/** [SiteFeedViewModel] 的可选依赖集合：词典、收藏、下载与站点会话能力。 */
data class SiteFeedViewModelDependencies(
    val tagDictionary: TagDictionary = TagDictionary.default,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val favoriteRepository: FavoriteRepository? = null,
    val downloadStateRepository: DownloadStateRepository? = null,
    val downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    val sessionStore: SiteSessionStore? = null,
    val pageCache: SiteFeedPageCache? = null,
    val snapshotStore: FeedPageSnapshotStore? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
)
