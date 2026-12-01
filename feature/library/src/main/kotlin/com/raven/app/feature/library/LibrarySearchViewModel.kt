package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibrarySearchState(
    val pending: Boolean = false,
    val failed: Boolean = false,
    val indexed: List<LibrarySearchHit> = emptyList(),
    val imported: List<MediaItem> = emptyList(),
)

internal class LibrarySearchViewModel(
    private val searchDao: LibraryFtsDao,
    private val localLibrary: LocalLibraryImporter,
    private val downloads: DownloadStateRepository,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess,
    private val siteRegistry: SiteRegistry,
    private val shelfRepository: ShelfRepository? = null,
    private val searchRepository: LibrarySearchRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(LibrarySearchState())
    val state = _state.asStateFlow()
    private val searchQuery = MutableStateFlow("")

    init {
        viewModelScope.launch {
            combine(searchQuery, privateLibrary.observe(), localLibrary.books, ::Triple)
                .collectLatest { (query, policy, books) ->
                    if (query.isEmpty() || policy.restoring) {
                        _state.value = LibrarySearchState()
                        return@collectLatest
                    }
                    _state.value = LibrarySearchState(pending = true)
                    delay(180)
                    val visibleBooks = books.filter { book -> policy.allowsMedia(SiteId.LOCAL, book.id) }
                    val bookTitleById = visibleBooks.associate { it.id to it.title }
                    val imported = withContext(dispatchers.io) {
                        val terms = query.split(' ').filter(String::isNotBlank)
                        visibleBooks.asSequence()
                            .filter { book ->
                                val meta = book.metadata
                                terms.all { term ->
                                    book.title.contains(term, ignoreCase = true) ||
                                        meta?.title?.contains(term, ignoreCase = true) == true ||
                                        meta?.author?.contains(term, ignoreCase = true) == true ||
                                        meta?.series?.contains(term, ignoreCase = true) == true ||
                                        meta?.tags?.any { it.contains(term, ignoreCase = true) } == true
                                }
                            }
                            .take(20)
                            .map(localLibrary::toMediaItem)
                            .toList()
                    }
                    _state.value = try {
                        val rawHits = if (searchRepository != null) {
                            searchRepository.search(query = query, limit = 50, includeUnlocked = true)
                        } else {
                            val visibleSmartIds = shelfRepository?.observeSmartShelves()?.first()
                                ?.mapTo(hashSetOf()) { it.id }
                            searchDao.search(
                                query = query,
                                hiddenSites = policy.hiddenSiteIds.map { it.value },
                                revealPrivate = policy.revealPrivate,
                            ).filter { hit ->
                                hit.source != "smart_shelves" || visibleSmartIds == null || hit.targetId in visibleSmartIds
                            }
                        }
                        val hits = rawHits.map { hit ->
                            if (hit.source == "watch_progress" && hit.kind != MediaKind.AUDIO.name) {
                                hit.copy(kind = siteRegistry.resolveWatchMediaKind(SiteId.of(hit.siteId)).name)
                            } else if (hit.title.isBlank() && hit.source == "local_media_metadata") {
                                val fallback = bookTitleById[hit.mediaId] ?: hit.subtitle.ifBlank { "本地作品" }
                                hit.copy(title = fallback)
                            } else {
                                hit
                            }
                        }
                        LibrarySearchState(indexed = hits, imported = imported)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        LibrarySearchState(failed = true, imported = imported)
                    }
                }
        }
    }

    suspend fun openImportedResult(navigator: LibraryNavigator, item: MediaItem) {
        if (privateLibrary.current().allowsMedia(item.siteId, item.id)) {
            navigator.openMedia(item, offlineOnly = true)
        }
    }

    suspend fun openResult(navigator: LibraryNavigator, hit: LibrarySearchHit) {
        val policy = privateLibrary.current()
        if (hit.source == "shelves" && !policy.allowsShelf(hit.targetId)) return
        val siteId = hit.siteId.takeIf(String::isNotBlank)?.let(SiteId::of)
        if (siteId != null && !policy.allowsMedia(siteId, hit.mediaId)) return
        when {
            hit.source == "download_items" -> {
                val item = downloads.getById(hit.targetId)
                if (item?.status == DownloadStatus.COMPLETED) {
                    navigator.openMedia(
                        MediaItem(
                            siteId = item.siteId,
                            id = item.mediaId,
                            url = item.url,
                            kind = MediaKind.valueOf(item.kind.name),
                            title = item.title,
                            coverUrl = item.coverUrl,
                        ),
                        offlineOnly = true,
                    )
                } else {
                    navigator.openDownloads(hit.siteId.takeIf(String::isNotBlank)?.let(SiteId::of))
                }
            }
            hit.siteId == SiteId.LOCAL.value -> {
                val local = localLibrary.books.value.firstOrNull { it.id == hit.mediaId }
                val item = local?.let { withContext(dispatchers.io) { localLibrary.toMediaItem(it) } }
                if (item == null) navigator.openLocalLibrary()
                else if (item.kind.isVideo && hit.source == "time_bookmarks") {
                    navigator.openVideo(
                        item.siteId, item.id, item.url, item.title, item.coverUrl, offlineOnly = true,
                        startPositionMs = hit.positionMs.takeIf { it >= 0 },
                    )
                } else {
                    navigator.openMedia(item, offlineOnly = true, startPage = hit.pageNumber)
                }
            }
            else -> navigator.openSearchHit(hit)
        }
    }

    fun search(input: String) {
        searchQuery.value = input.trim()
    }
}
