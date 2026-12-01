package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf

/**
 * Single-screen Apple HIG action sheet shown on long-press of any media card.
 *
 * Beyond Watch Later / custom shelf / similar-tag actions, hosts can supply Favorite and
 * Download callbacks. Both are optional so call sites without those facilities keep compiling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaCardActionAndShelfHost(
    targetItem: MediaItem?,
    watchLaterKeys: Set<String>,
    shelves: List<ShelfWithSummary>,
    selectedShelfIds: Set<String>,
    onInspectShelfTarget: (MediaItem?) -> Unit,
    onDismiss: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit,
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit,
    onSearchSimilar: ((String) -> Unit)? = null,
    favoriteKeys: Set<String> = emptySet(),
    onToggleFavorite: ((MediaItem) -> Unit)? = null,
    downloadStateByKey: Map<String, MediaCardDownloadState> = emptyMap(),
    onDownload: ((MediaItem) -> Unit)? = null,
) {
    var shelfPickerItem by remember { mutableStateOf<MediaItem?>(null) }

    if (targetItem != null) {
        val downloadKind = resolveMediaCardDownloadKind(targetItem.kind)
        val downloadState = downloadStateByKey[targetItem.compositeKey] ?: MediaCardDownloadState()
        MediaCardActionSheet(
            item = targetItem,
            isInWatchLater = targetItem.compositeKey in watchLaterKeys,
            isFavorite = onToggleFavorite != null && targetItem.compositeKey in favoriteKeys,
            onDismiss = onDismiss,
            onOpen = { onOpen(targetItem) },
            onToggleWatchLater = { onToggleWatchLater(targetItem) },
            onAddToShelf = if (shelves.isNotEmpty() || onCreateShelfAndAdd != NOOP_CREATE_SHELF) {
                {
                    onInspectShelfTarget(targetItem)
                    shelfPickerItem = targetItem
                }
            } else {
                null
            },
            onToggleFavorite = onToggleFavorite?.let { toggle -> { toggle(targetItem) } },
            onDownload = onDownload?.takeIf { downloadKind != null }?.let { enqueue -> { enqueue(targetItem) } },
            downloadLabel = downloadKind?.actionLabel,
            downloadSubtitle = downloadState.subtitleFor(downloadKind),
            downloadIsActive = downloadState.isActive,
            onSearchSimilar = onSearchSimilar,
        )
    }

    val activePickerItem = shelfPickerItem
    if (activePickerItem != null) {
        RavenShelfPickerSheet(
            title = activePickerItem.title,
            shelves = shelves.map { summary ->
                RavenShelfOption(
                    id = summary.shelf.id,
                    name = summary.shelf.name,
                    itemCount = summary.itemCount,
                    selected = summary.shelf.id in selectedShelfIds ||
                        (summary.shelf.id == Shelf.WATCH_LATER_ID && activePickerItem.compositeKey in watchLaterKeys),
                    isSystem = summary.shelf.isSystem,
                )
            },
            onToggleShelf = { shelfId, add ->
                onToggleShelfMembership(shelfId, activePickerItem, add)
            },
            onCreateShelf = { name ->
                onCreateShelfAndAdd(name, activePickerItem)
            },
            onDismiss = {
                shelfPickerItem = null
                onInspectShelfTarget(null)
            },
        )
    }
}

internal val NOOP_CREATE_SHELF: (String, MediaItem) -> Unit = { _, _ -> }

/** Resolved download affordance for a media card long-press action. */
enum class MediaCardDownloadKind(val actionLabel: String) {
    VIDEO("下载视频"),
    GALLERY("下载图集"),
}

/**
 * Whether the existing download APIs can service this [MediaKind]. Videos go through
 * [DownloadCoordinator.enqueueVideoWithPreferredQuality], everything else through
 * [DownloadCoordinator.enqueueGallery]; both are supported, so this returns non-null for all
 * current kinds. Returning null for an unknown future kind keeps the row hidden instead of failing.
 */
fun resolveMediaCardDownloadKind(kind: MediaKind): MediaCardDownloadKind? = when {
    kind.isVideo -> MediaCardDownloadKind.VIDEO
    kind.isGallery -> MediaCardDownloadKind.GALLERY
    else -> null
}

/** Download status surfaced in the action sheet for duplicate-enqueue prevention. */
data class MediaCardDownloadState(
    val isActive: Boolean = false,
    val isCompleted: Boolean = false,
) {
    fun subtitleFor(kind: MediaCardDownloadKind?): String = when {
        isCompleted -> "已在本地下载完成"
        isActive -> "正在下载队列中"
        kind == MediaCardDownloadKind.GALLERY -> "按默认页码范围加入下载队列"
        else -> "按偏好清晰度加入下载队列"
    }
}
