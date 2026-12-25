package com.raven.app.feature.player

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import kotlinx.coroutines.launch

@Composable
internal fun PlayerTagActionsDestination(
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    tagActions: PlayerSheet.TagActions,
) {
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    val targetTag = tagActions.tag.tag
    val matchesTag: (PlayerTagDisplay) -> Boolean = { candidate ->
        candidate.tag.slug == targetTag.slug &&
            candidate.tag.namespace.equals(targetTag.namespace, ignoreCase = true)
    }
    PlayerTagActionsSheet(
        tag = uiState.tags.firstOrNull(matchesTag)
            ?: uiState.characters.firstOrNull(matchesTag)
            ?: uiState.categories.firstOrNull(matchesTag)
            ?: tagActions.tag,
        onDismiss = overlay::dismiss,
        onOpenTagFeed = {
            overlay.dismiss()
            uiState.siteId?.let { navigator.openTagFeed(it, targetTag) }
        },
        onCopyTag = { text ->
            overlay.dismiss()
            clipboardScope.launch {
                clipboard.setClipEntry(ClipData.newPlainText("raven", text).toClipEntry())
                actions.library.showMessage("已复制标签名「$text」")
            }
        },
        onCrossSiteSearch = {
            overlay.dismiss()
            val query = targetTag.slug.trim().ifBlank { targetTag.label.trim() }
            if (query.isNotEmpty()) uiState.siteId?.let { navigator.openCrossSiteSearch(it, query) }
        },
        onToggleFavorite = { actions.library.toggleTagFavorite(targetTag) },
        onSaveCustomTranslation = { chineseName ->
            actions.library.saveCustomTagTranslation(targetTag, chineseName)
        },
    )
}

@Composable
internal fun PlayerAuthorActionsDestination(
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    authorActions: PlayerSheet.AuthorActions,
) {
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    val author = authorActions.author
    PlayerAuthorActionsSheet(
        author = author,
        onDismiss = overlay::dismiss,
        onCopyAuthorName = { text ->
            overlay.dismiss()
            clipboardScope.launch {
                clipboard.setClipEntry(ClipData.newPlainText("raven", text).toClipEntry())
                actions.library.showMessage("已复制作者名「$text」")
            }
        },
        onOpenAuthorFeed = {
            overlay.dismiss()
            uiState.siteId?.let { navigator.openAuthorFeed(it, author) }
        },
        onCrossSiteSearch = {
            overlay.dismiss()
            val query = author.name.trim().ifBlank { author.id.trim() }
            if (query.isNotEmpty()) uiState.siteId?.let { navigator.openCrossSiteSearch(it, query) }
        },
    )
}

@Composable
internal fun PlayerShelfPickerDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    RavenShelfPickerSheet(
        title = uiState.title,
        shelves = uiState.shelves.map { summary ->
            RavenShelfOption(
                id = summary.shelf.id,
                name = summary.shelf.pickerName(uiState.local.hasAccountWatchLater),
                itemCount = summary.itemCount,
                selected = summary.shelf.id in uiState.containingShelfIds,
                isSystem = summary.shelf.isSystem,
            )
        },
        onToggleShelf = actions.library.setShelfMembership,
        onCreateShelf = actions.library.createShelfAndAdd,
        onDismiss = overlay::dismiss,
    )
}
