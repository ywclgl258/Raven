package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel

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
    private val shelfRepository: ShelfRepository? = null,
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
                        val visibleSmartIds = shelfRepository?.observeSmartShelves()?.first()
                            ?.mapTo(hashSetOf()) { it.id }
                        val hits = searchDao.search(
                            query = query,
                            hiddenSites = policy.hiddenSiteIds.map { it.value },
                            revealPrivate = policy.revealPrivate,
                        ).filter { hit ->
                            hit.source != "smart_shelves" || visibleSmartIds == null || hit.targetId in visibleSmartIds
                        }.map { hit ->
                            if (hit.title.isBlank() && hit.source == "local_media_metadata") {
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

@Composable
internal fun LibrarySearchEntry(navigator: LibraryNavigator) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    RavenSecondaryButton(
        text = "搜索资料库",
        onClick = { isOpen = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    if (isOpen) {
        val viewModel: LibrarySearchViewModel = koinViewModel()
        LibrarySearchSheet(navigator, viewModel) { isOpen = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySearchSheet(
    navigator: LibraryNavigator,
    viewModel: LibrarySearchViewModel,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.search(query) }
    RavenBottomSheet(title = "搜索资料库", onDismissRequest = onDismiss) {
        RavenSearchField(
            query = query,
            onQueryChange = {
                query = it.take(200)
                viewModel.search(query)
            },
            placeholder = "作品、作者、片单、书签、标签",
            modifier = Modifier.fillMaxWidth(),
        )
        val status = when {
            query.isBlank() -> null
            state.pending -> "搜索中…"
            state.failed -> "资料库索引暂不可用"
            state.indexed.isEmpty() && state.imported.isEmpty() -> "没有匹配的资料"
            else -> null
        }
        status?.let { Text(it, modifier = Modifier.padding(vertical = 12.dp)) }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(state.imported, key = { "imported:${it.id}" }) { item ->
                ResultRow(item.title, "本地导入") {
                    scope.launch {
                        viewModel.openImportedResult(navigator, item)
                        onDismiss()
                    }
                }
            }
            items(state.indexed, key = { "indexed:${it.rowId}" }) { hit ->
                val open: (() -> Unit)? = if (hit.source == "tag_translations") null else {
                    {
                        scope.launch {
                            viewModel.openResult(navigator, hit)
                            onDismiss()
                        }
                    }
                }
                ResultRow(hit.title, listOf(hit.sourceLabel(), hit.subtitle).filter(String::isNotBlank).joinToString(" · "), open)
            }
        }
    }
}

@Composable
private fun ResultRow(title: String, subtitle: String, onOpen: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        if (onOpen == null) Text(title, style = MaterialTheme.typography.titleSmall)
        else RavenTextButton(text = title, onClick = onOpen, maxLines = 2)
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
}

private fun LibrarySearchHit.sourceLabel(): String = when (source) {
    "favorites" -> "收藏"
    "shelves", "shelf_items", "smart_shelves" -> "片单"
    "watch_progress", "reading_progress" -> "历史"
    "time_bookmarks", "page_bookmarks" -> "书签"
    "image_favorites" -> "图片收藏"
    "download_items" -> "下载"
    "media_likes" -> "点赞"
    "series_follows" -> "连载追更"
    "local_media_metadata" -> "本地元数据"
    "tag_translations" -> "标签译名"
    else -> ""
}

private fun LibraryNavigator.openSearchHit(hit: LibrarySearchHit) {
    val site = hit.siteId.takeIf(String::isNotBlank)?.let(SiteId::of)
    when (hit.source) {
        "shelves" -> openShelfDetail(hit.targetId)
        "smart_shelves" -> openSmartShelfDetail(hit.targetId)
        "series_follows" -> if (site == null || hit.url.isBlank()) openSubscriptions(site) else openSearchMedia(hit, site)
        "favorites" -> if (hit.kind in setOf("TAG", "AUTHOR", "CHARACTER")) openFavorites(site) else openSearchMedia(hit, site)
        else -> openSearchMedia(hit, site)
    }
}

private fun LibraryNavigator.openSearchMedia(hit: LibrarySearchHit, site: SiteId?) {
    if (site == null || hit.url.isBlank() || hit.mediaId.isBlank()) {
        when (hit.source) {
            "favorites" -> openFavorites(site)
            "image_favorites", "page_bookmarks" -> openImageFavorites()
            else -> openHistory()
        }
        return
    }
    when {
        hit.kind == MediaKind.VIDEO.name || hit.source in setOf("watch_progress", "time_bookmarks") ->
            openVideo(
                site, hit.mediaId, hit.url, title = hit.title,
                startPositionMs = hit.positionMs.takeIf { hit.source == "time_bookmarks" && it >= 0 },
                offlineOnly = site.isLocal,
            )
        hit.kind == MediaKind.AUDIO.name ->
            openAudioWork(site, hit.mediaId, hit.url, title = hit.title)
        hit.pageNumber > 0 -> openReader(site, hit.mediaId, hit.url, startPage = hit.pageNumber, offlineOnly = site.isLocal)
        else -> openGallery(site, hit.mediaId, hit.url)
    }
}
