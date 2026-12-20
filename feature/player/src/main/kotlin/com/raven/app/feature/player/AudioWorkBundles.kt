package com.raven.app.feature.player

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.sitespi.SiteSessionStore

/** 音声作品页依赖的本地存储后端集合。 */
internal data class AudioWorkRepositories(
    val favoriteRepository: FavoriteRepository? = null,
    val shelfRepository: ShelfRepository? = null,
    val historyRepository: HistoryRepository? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    val preferencesRepository: PreferencesRepository? = null,
    val sessionStore: SiteSessionStore? = null,
    val detailCache: WorkDetailCache? = null,
)
