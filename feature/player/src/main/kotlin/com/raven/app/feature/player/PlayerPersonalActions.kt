package com.raven.app.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

internal fun LazyListScope.playerPersonalActions(
    uiState: PlayerUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    itemModifier: Modifier,
    hasCustomShelf: Boolean,
) {
    item(key = "watch_later") {
        DetailActionButton(
            label = "稍后看",
            active = uiState.inWatchLater,
            feedbackEffect = if (uiState.inWatchLater) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
            onClick = onToggleWatchLater,
            modifier = itemModifier
                .ravenBurstFeedback(trigger = uiState.inWatchLater)
                .testTag(PlayerTestTags.PLAYER_ACTION_WATCH_LATER),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.inWatchLater) RavenMorphIcons.Check else RavenMorphIcons.Plus,
                contentDescription = "稍后看",
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                modifier = iconModifier,
            )
        }
    }
    item(key = "favorite") {
        DetailActionButton(
            label = if (uiState.isFavorite) "已收藏" else "收藏",
            active = uiState.isFavorite,
            feedbackEffect = if (uiState.isFavorite) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
            onClick = onToggleFavorite,
            modifier = itemModifier
                .ravenBurstFeedback(trigger = uiState.isFavorite)
                .testTag(PlayerTestTags.PLAYER_ACTION_FAVORITE),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
                contentDescription = if (uiState.isFavorite) "已收藏" else "收藏",
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.BOUNCY,
                modifier = iconModifier,
            )
        }
    }
    item(key = "shelf") {
        DetailActionButton(
            icon = if (hasCustomShelf) {
                RavenIcons.Filled.CollectionsBookmark
            } else {
                RavenIcons.Outlined.CollectionsBookmark
            },
            label = if (hasCustomShelf) "已入片单" else "加入片单",
            active = hasCustomShelf,
            onClick = onOpenShelfPicker,
            modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_SHELF),
        )
    }
}
