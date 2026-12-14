package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet

@Composable
internal fun PlayerTagActionsDestination(
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    tagActions: PlayerSheet.TagActions,
) {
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
        onToggleFavorite = { actions.library.toggleTagFavorite(targetTag) },
        onSaveCustomTranslation = { chineseName ->
            actions.library.saveCustomTagTranslation(targetTag, chineseName)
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
