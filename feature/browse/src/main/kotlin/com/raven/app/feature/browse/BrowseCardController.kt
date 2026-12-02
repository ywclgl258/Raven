package com.raven.app.feature.browse

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
internal class BrowseCardController(
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    shelfRepository: ShelfRepository,
    favoriteRepository: FavoriteRepository?,
    downloadStateRepository: DownloadStateRepository?,
    downloadEnqueuer: BrowseDownloadEnqueuer?,
    downloadSiteIds: Flow<SiteId>? = null,
    fixedSiteId: SiteId? = null,
) {
    val shelves = BrowseShelfController(shelfRepository, scope, io)
    val media = if (favoriteRepository != null && downloadStateRepository != null && downloadEnqueuer != null) {
        BrowseMediaActions(favoriteRepository, downloadStateRepository, downloadEnqueuer, scope, io)
    } else {
        null
    }

    val favoriteKeys = (media?.favoriteKeysFlow(fixedSiteId) ?: flowOf(emptySet()))
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptySet())
    val downloadStates = (downloadSiteIds?.flatMapLatest { media?.downloadStatesFlow(it) ?: flowOf(emptyMap()) }
        ?: media?.downloadStatesFlow(fixedSiteId)
        ?: flowOf(emptyMap()))
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyMap())
    val actionMessage = media?.messages ?: MutableStateFlow<BrowseActionMessage?>(null).asStateFlow()
}
