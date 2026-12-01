package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet

@Composable
internal fun PlayerTagActionsDestination(
    viewModel: PlayerViewModel,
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
        blockTagsGlobally = uiState.blockTagsGlobally,
        onDismiss = overlay::dismiss,
        onOpenTagFeed = {
            overlay.dismiss()
            uiState.siteId?.let { navigator.openTagFeed(it, targetTag) }
        },
        onToggleFavorite = { viewModel.toggleTagFavorite(targetTag) },
        onToggleBlocked = { viewModel.toggleTagBlocked(targetTag) },
        onSaveCustomTranslation = { chineseName ->
            viewModel.saveCustomTagTranslation(targetTag, chineseName)
        },
    )
}

@Composable
internal fun PlayerShelfPickerDestination(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    RavenShelfPickerSheet(
        title = uiState.title,
        shelves = uiState.shelves.map { summary ->
            RavenShelfOption(
                id = summary.shelf.id,
                name = summary.shelf.name,
                itemCount = summary.itemCount,
                selected = summary.shelf.id in uiState.containingShelfIds,
                isSystem = summary.shelf.isSystem,
            )
        },
        onToggleShelf = viewModel::setShelfMembership,
        onCreateShelf = viewModel::createShelfAndAdd,
        onDismiss = overlay::dismiss,
    )
}
