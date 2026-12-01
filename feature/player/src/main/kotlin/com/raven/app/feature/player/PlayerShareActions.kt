package com.raven.app.feature.player

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.icon.RavenIcons

internal fun LazyListScope.playerShareActions(
    uiState: PlayerUiState,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onOpenCast: () -> Unit,
    onCrossSiteWorkSearch: (() -> Unit)?,
    itemModifier: Modifier,
) {
    if (onCrossSiteWorkSearch != null) {
        item(key = "cross_site_search") {
            DetailActionButton(
                icon = RavenIcons.Outlined.Search,
                label = "跨站搜同作",
                onClick = onCrossSiteWorkSearch,
                modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_CROSS_SITE),
            )
        }
    }
    item(key = "cast") {
        DetailActionButton(
            icon = if (uiState.activeCastDevice != null) {
                RavenIcons.Filled.CastConnected
            } else {
                RavenIcons.Outlined.Cast
            },
            label = if (uiState.activeCastDevice != null) "投屏中" else "投屏",
            active = uiState.activeCastDevice != null,
            onClick = onOpenCast,
            modifier = itemModifier,
        )
    }
    item(key = "share") {
        DetailActionButton(
            icon = RavenIcons.Outlined.Share,
            label = "分享",
            enabled = uiState.url.isNotBlank(),
            onClick = onShareClick,
            modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_SHARE),
        )
    }
    item(key = "external") {
        DetailActionButton(
            icon = RavenIcons.AutoMirrored.OpenInNew,
            label = "站外",
            enabled = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http"),
            onClick = onOpenExternalPlayers,
            modifier = itemModifier.testTag(PlayerTestTags.PLAYER_ACTION_EXTERNAL),
        )
    }
}
