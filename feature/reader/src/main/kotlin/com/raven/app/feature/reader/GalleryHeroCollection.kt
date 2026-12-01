package com.raven.app.feature.reader

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.MediaItem

@Composable
internal fun RowScope.GalleryCollectionActions(
    uiState: GalleryDetailUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    item: MediaItem,
    inCustomShelf: Boolean,
) {
    if (item.kind.isVideo) {
        FrostedHeroActionButton(
            label = if (uiState.isInWatchLater) "已稍后看" else "稍后看",
            active = uiState.isInWatchLater,
            feedbackEffect = if (uiState.isInWatchLater) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
            onClick = onToggleWatchLater,
            modifier = Modifier
                .weight(1f)
                .ravenBurstFeedback(trigger = uiState.isInWatchLater),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.isInWatchLater) RavenMorphIcons.Check else RavenMorphIcons.Plus,
                contentDescription = if (uiState.isInWatchLater) "已稍后看" else "稍后看",
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                modifier = iconModifier,
            )
        }
    }
    FrostedHeroActionButton(
        label = if (uiState.isFavorite) "已收藏" else "收藏",
        active = uiState.isFavorite,
        feedbackEffect = if (uiState.isFavorite) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
        onClick = onToggleFavorite,
        modifier = Modifier
            .weight(1f)
            .ravenBurstFeedback(trigger = uiState.isFavorite),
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
    FrostedHeroActionButton(
        icon = if (inCustomShelf) RavenIcons.AutoMirrored.PlaylistAddCheck else RavenIcons.AutoMirrored.PlaylistAdd,
        label = if (inCustomShelf) "已入片单" else "加入片单",
        active = inCustomShelf,
        onClick = onOpenShelfPicker,
        modifier = Modifier
            .weight(1f)
            .testTag(ReaderTestTags.GALLERY_ACTION_SHELF_PICKER),
    )
}

@Composable
internal fun RowScope.GalleryFollowActions(
    uiState: GalleryDetailUiState,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
) {
    if (uiState.seriesFollowSupported) {
        FrostedHeroActionButton(
            label = when {
                uiState.seriesFollowInProgress -> "处理中"
                uiState.isSeriesFollowed -> "已追更"
                else -> "追更"
            },
            active = uiState.isSeriesFollowed,
            onClick = onToggleSeriesFollow,
            enabled = !uiState.seriesFollowInProgress,
            modifier = Modifier
                .weight(1f)
                .ravenBurstFeedback(trigger = uiState.isSeriesFollowed),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.isSeriesFollowed) RavenMorphIcons.Check else RavenMorphIcons.Plus,
                contentDescription = if (uiState.isSeriesFollowed) "已追更" else "追更",
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                modifier = iconModifier,
            )
        }
    }
    FrostedHeroActionButton(
        icon = if (uiState.isLiked) RavenIcons.Filled.ThumbUp else RavenIcons.Outlined.ThumbUp,
        label = if (uiState.isLiked) "已点赞" else "点赞",
        active = uiState.isLiked,
        feedbackEffect = if (uiState.isLiked) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
        onClick = onToggleLike,
        modifier = Modifier
            .weight(1f)
            .ravenBurstFeedback(trigger = uiState.isLiked)
            .testTag("gallery_action_like"),
    )
}
