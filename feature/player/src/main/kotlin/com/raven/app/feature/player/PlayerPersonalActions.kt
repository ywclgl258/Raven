package com.raven.app.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.Shelf

internal val PlayerLocalUiState.watchLaterLabel: String
    get() = if (hasAccountWatchLater) Shelf.LOCAL_WATCH_LATER_LABEL else "稍后看"

internal fun buildPlayerPersonalActionItems(
    uiState: PlayerUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
): List<RavenDetailActionItem> = listOf(
    RavenDetailActionItem(
        id = "watch_later",
        label = uiState.local.watchLaterLabel,
        active = uiState.inWatchLater,
        testTag = PlayerTestTags.PLAYER_ACTION_WATCH_LATER,
        feedbackEffect = if (uiState.inWatchLater) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
        onClick = onToggleWatchLater,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.inWatchLater) RavenMorphIcons.Check else RavenMorphIcons.Plus,
            contentDescription = uiState.local.watchLaterLabel,
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    },
    RavenDetailActionItem(
        id = "favorite",
        label = if (uiState.isFavorite) "已收藏" else "收藏",
        active = uiState.isFavorite,
        testTag = PlayerTestTags.PLAYER_ACTION_FAVORITE,
        feedbackEffect = if (uiState.isFavorite) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
        celebrateActivation = true,
        onClick = onToggleFavorite,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
            contentDescription = if (uiState.isFavorite) "已收藏" else "收藏",
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.BOUNCY,
            modifier = iconModifier,
        )
    },
)
