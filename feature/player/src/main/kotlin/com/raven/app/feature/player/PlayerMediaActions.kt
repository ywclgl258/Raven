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

internal fun LazyListScope.playerMediaActions(
    uiState: PlayerUiState,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onToggleLike: () -> Unit,
    itemModifier: Modifier,
    downloadLabel: String,
) {
    item(key = "like") {
        DetailActionButton(
            icon = if (uiState.isLiked) RavenIcons.Filled.ThumbUp else RavenIcons.Outlined.ThumbUp,
            label = if (uiState.isLiked) "已点赞" else "点赞",
            active = uiState.isLiked,
            feedbackEffect = if (uiState.isLiked) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
            onClick = onToggleLike,
            modifier = itemModifier
                .ravenBurstFeedback(trigger = uiState.isLiked)
                .testTag("player_action_like"),
        )
    }
    item(key = "download") {
        DetailActionButton(
            label = downloadLabel,
            active = uiState.isOfflineDownloaded,
            enabled = !uiState.isLocal,
            onClick = onOpenDownloadSheet,
            modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_DOWNLOAD),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.isOfflineDownloaded) RavenMorphIcons.DownloadDone else RavenMorphIcons.Download,
                contentDescription = downloadLabel,
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                modifier = iconModifier,
            )
        }
    }
    item(key = "bookmark") {
        DetailActionButton(
            label = "书签",
            active = uiState.timeBookmarks.isNotEmpty(),
            onClick = onOpenAddBookmark,
            modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_BOOKMARK),
        ) { tint, iconModifier ->
            RavenMorphIcon(
                glyph = if (uiState.timeBookmarks.isNotEmpty()) RavenMorphIcons.BookmarkFilled else RavenMorphIcons.BookmarkOutline,
                contentDescription = "书签",
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                modifier = iconModifier,
            )
        }
    }
}
