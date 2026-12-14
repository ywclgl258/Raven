package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

// The action target is dismissed before the picker opens, so its site may no longer be available.
private data class ShelfPickerTarget(val item: MediaItem, val hasAccountWatchLater: Boolean)

/** Mutually exclusive bottom-sheet layers hosted for a long-pressed media card. */
internal enum class MediaCardSheetLayer { ACTION, SHELF_PICKER }

/**
 * Pure arbitration between the action sheet and the shelf picker.
 *
 * The shelf picker outranks the action sheet so the two `ModalBottomSheet`s can never be
 * composed at the same time (which would stack two dialog windows and break back/scrim focus).
 */
internal fun resolveMediaCardSheetLayer(
    actionTarget: MediaItem?,
    shelfPickerTarget: MediaItem?,
): MediaCardSheetLayer? = when {
    shelfPickerTarget != null -> MediaCardSheetLayer.SHELF_PICKER
    actionTarget != null -> MediaCardSheetLayer.ACTION
    else -> null
}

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
    site: SiteDescriptor?,
    navigator: BrowseNavigator,
    watchLaterKeys: Set<String>,
    shelfActions: MediaCardShelfActions,
    onDismiss: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSearchSimilar: ((String) -> Unit)? = null,
    favoriteKeys: Set<String> = emptySet(),
    onToggleFavorite: ((MediaItem) -> Unit)? = null,
    downloadStateByKey: Map<String, MediaCardDownloadState> = emptyMap(),
    onDownload: ((MediaItem) -> Unit)? = null,
) {
    var shelfPicker by remember { mutableStateOf<ShelfPickerTarget?>(null) }
    val actionItem = targetItem

    when (resolveMediaCardSheetLayer(actionItem, shelfPicker?.item)) {
        MediaCardSheetLayer.ACTION -> if (actionItem != null) {
            val hasAccountWatchLater = site?.takeIf { it.id == actionItem.siteId }?.hasAccountWatchLater == true
            val download = mediaDownloadAction(
                actionItem, site, navigator, downloadStateByKey[actionItem.compositeKey], onDownload,
            )
            MediaCardActionSheet(
                item = actionItem,
                isInWatchLater = actionItem.compositeKey in watchLaterKeys,
                hasAccountWatchLater = hasAccountWatchLater,
                isFavorite = onToggleFavorite != null && actionItem.compositeKey in favoriteKeys,
                onDismiss = onDismiss,
                onOpen = { onOpen(actionItem) },
                onToggleWatchLater = { onToggleWatchLater(actionItem) },
                onAddToShelf = if (
                    shelfActions.shelves.isNotEmpty() || shelfActions.onCreateShelfAndAdd != NOOP_CREATE_SHELF
                ) {
                    {
                        shelfActions.onInspectShelfTarget(actionItem)
                        shelfPicker = ShelfPickerTarget(actionItem, hasAccountWatchLater)
                    }
                } else {
                    null
                },
                onToggleFavorite = onToggleFavorite?.let { toggle -> { toggle(actionItem) } },
                onDownload = download?.onClick,
                downloadLabel = download?.title,
                downloadSubtitle = download?.subtitle,
                downloadIsActive = download?.isActive == true,
                onSearchSimilar = onSearchSimilar,
            )
        }
        MediaCardSheetLayer.SHELF_PICKER -> shelfPicker?.let { (pickerItem, hasAccountWatchLater) ->
            RavenShelfPickerSheet(
                title = pickerItem.title,
                shelves = shelfActions.shelves.map { summary ->
                    RavenShelfOption(
                        id = summary.shelf.id,
                        name = summary.shelf.pickerName(hasAccountWatchLater),
                        itemCount = summary.itemCount,
                        selected = summary.shelf.id in shelfActions.selectedShelfIds ||
                            (summary.shelf.id == Shelf.WATCH_LATER_ID && pickerItem.compositeKey in watchLaterKeys),
                        isSystem = summary.shelf.isSystem,
                    )
                },
                onToggleShelf = { shelfId, add ->
                    shelfActions.onToggleShelfMembership(shelfId, pickerItem, add)
                },
                onCreateShelf = { name ->
                    shelfActions.onCreateShelfAndAdd(name, pickerItem)
                },
                onDismiss = {
                    shelfPicker = null
                    shelfActions.onInspectShelfTarget(null)
                    onDismiss()
                },
            )
        }
        null -> Unit
    }
}

private data class MediaDownloadAction(
    val title: String,
    val subtitle: String,
    val isActive: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun mediaDownloadAction(
    item: MediaItem,
    site: SiteDescriptor?,
    navigator: BrowseNavigator,
    downloadState: MediaCardDownloadState?,
    onEnqueue: ((MediaItem) -> Unit)?,
): MediaDownloadAction? {
    if (item.isDirectoryEntryItem()) return null
    val source = site?.takeIf { it.id == item.siteId }
    if (item.kind.isAudio && source?.hasCapability(SiteCapability.NATIVE_AUDIO_DOWNLOADS) == true) {
        return MediaDownloadAction(
            title = stringResource(R.string.browse_native_audio_action),
            subtitle = stringResource(R.string.browse_native_audio_files),
            onClick = {
                navigator.openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl, showDownloadOptions = true)
            },
        )
    }
    val kind = resolveMediaCardDownloadKind(item.kind) ?: return null
    val enqueue = onEnqueue ?: return null
    val state = downloadState ?: MediaCardDownloadState()
    val prefersNativeVideo = kind == MediaCardDownloadKind.VIDEO && source?.hasCapability(SiteCapability.NATIVE_VIDEO_DOWNLOADS) == true
    val subtitle = if (prefersNativeVideo && !state.isActive && !state.isCompleted) {
        stringResource(R.string.browse_native_video_preferred)
    } else {
        state.subtitleFor(kind)
    }
    return MediaDownloadAction(kind.actionLabel, subtitle, state.isActive) { enqueue(item) }
}

internal val NOOP_CREATE_SHELF: (String, MediaItem) -> Unit = { _, _ -> }

/** Resolved download affordance for a media card long-press action. */
enum class MediaCardDownloadKind(val actionLabel: String) {
    VIDEO("下载视频"),
    GALLERY("下载图集"),
}

/** Downloads that can be enqueued directly. Native audio files use their own file picker. */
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
