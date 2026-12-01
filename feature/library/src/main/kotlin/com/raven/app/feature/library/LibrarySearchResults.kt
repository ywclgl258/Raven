package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.flow.first

@Composable
internal fun LibrarySearchResults(
    state: LibrarySearchState,
    onImported: (MediaItem) -> Unit,
    onIndexed: (LibrarySearchHit) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.imported.isNotEmpty()) {
            item(key = "section_imported") {
                RavenGroupedSection(title = "本地导入 (${state.imported.size})") {
                    state.imported.forEachIndexed { index, item ->
                        RavenGroupedRow(
                            title = item.title,
                            subtitle = "本地导入 · ${item.kind.displayLabel()}",
                            icon = RavenIcons.Outlined.FolderZip,
                            showChevron = true,
                            onClick = {
                                onImported(item)
                            },
                        )
                        if (index < state.imported.lastIndex) {
                            RavenGroupedDivider(insetWithIcon = true)
                        }
                    }
                }
            }
        }
        if (state.indexed.isNotEmpty()) {
            item(key = "section_indexed") {
                RavenGroupedSection(title = "资料库结果 (${state.indexed.size})") {
                    state.indexed.forEachIndexed { index, hit ->
                        val open: (() -> Unit)? = if (hit.source == "tag_translations") null else {
                            {
                                onIndexed(hit)
                            }
                        }
                        val subtitle = listOf(searchSources[hit.source]?.first.orEmpty(), hit.subtitle)
                            .filter(String::isNotBlank)
                            .joinToString(" · ")
                        RavenGroupedRow(
                            title = hit.title,
                            subtitle = subtitle.takeIf(String::isNotBlank),
                            icon = searchSources[hit.source]?.second ?: RavenIcons.Outlined.BookmarkBorder,
                            showChevron = open != null,
                            onClick = open,
                        )
                        if (index < state.indexed.lastIndex) {
                            RavenGroupedDivider(insetWithIcon = true)
                        }
                    }
                }
            }
        }
    }
}

private val searchSources = mapOf(
    "favorites" to ("收藏" to RavenIcons.Outlined.FavoriteBorder),
    "media_likes" to ("点赞" to RavenIcons.Outlined.FavoriteBorder),
    "smart_shelves" to ("片单" to RavenIcons.Outlined.AutoAwesome),
    "shelves" to ("片单" to RavenIcons.Outlined.Collections),
    "shelf_items" to ("片单" to RavenIcons.Outlined.Collections),
    "watch_progress" to ("历史" to RavenIcons.Outlined.History),
    "reading_progress" to ("历史" to RavenIcons.Outlined.History),
    "time_bookmarks" to ("书签" to RavenIcons.Outlined.BookmarkBorder),
    "page_bookmarks" to ("书签" to RavenIcons.Outlined.BookmarkBorder),
    "image_favorites" to ("图片收藏" to RavenIcons.Outlined.Image),
    "download_items" to ("下载" to RavenIcons.Outlined.Download),
    "series_follows" to ("连载追更" to RavenIcons.Outlined.NotificationsActive),
    "local_media_metadata" to ("本地元数据" to RavenIcons.Outlined.FolderZip),
    "tag_translations" to ("标签译名" to RavenIcons.Outlined.Translate),
)
