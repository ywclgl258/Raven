package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.Shelf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerMoreActionsSheet(
    uiState: PlayerUiState,
    onToggleLike: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onCrossSiteWorkSearch: (() -> Unit)?,
    onOpenCast: () -> Unit,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasCustomShelf = uiState.containingShelfIds.any { it != Shelf.WATCH_LATER_ID }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "更多操作") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("player_more_actions_sheet"),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            PlayerMoreOrganizeSection(
                uiState = uiState,
                hasCustomShelf = hasCustomShelf,
                onOpenShelfPicker = onOpenShelfPicker,
                onToggleLike = onToggleLike,
                onCrossSiteWorkSearch = onCrossSiteWorkSearch,
                onDismiss = onDismiss,
            )
            PlayerMorePlaybackOutputSection(
                uiState = uiState,
                onOpenCast = onOpenCast,
                onShareClick = onShareClick,
                onOpenExternalPlayers = onOpenExternalPlayers,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun PlayerMoreOrganizeSection(
    uiState: PlayerUiState,
    hasCustomShelf: Boolean,
    onOpenShelfPicker: () -> Unit,
    onToggleLike: () -> Unit,
    onCrossSiteWorkSearch: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "整理与检索") {
        RavenGroupedRow(
            title = if (hasCustomShelf) "已入片单" else "加入片单",
            icon = if (hasCustomShelf) RavenIcons.Filled.CollectionsBookmark else RavenIcons.Outlined.CollectionsBookmark,
            iconTint = if (hasCustomShelf) colors.crimson else colors.inkPrimary,
            onClick = { onDismiss(); onOpenShelfPicker() },
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_ACTION_SHELF),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = if (uiState.isLiked) "已点赞" else "点赞",
            icon = if (uiState.isLiked) RavenIcons.Filled.ThumbUp else RavenIcons.Outlined.ThumbUp,
            iconTint = if (uiState.isLiked) colors.crimson else colors.inkPrimary,
            trailingContent = if (uiState.isLiked) {
                { Icon(RavenIcons.Outlined.Check, contentDescription = null, tint = colors.crimson) }
            } else null,
            onClick = { onDismiss(); onToggleLike() },
            modifier = Modifier.testTag("player_action_like"),
        )
        if (onCrossSiteWorkSearch != null) {
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "跨站搜同作",
                icon = RavenIcons.Outlined.Search,
                onClick = { onDismiss(); onCrossSiteWorkSearch() },
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_ACTION_CROSS_SITE),
            )
        }
    }
}

@Composable
private fun PlayerMorePlaybackOutputSection(
    uiState: PlayerUiState,
    onOpenCast: () -> Unit,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val castActive = uiState.local.activeCastDevice != null
    RavenGroupedSection(title = "播放与外部分享") {
        RavenGroupedRow(
            title = if (castActive) "投屏中" else "投屏",
            icon = if (castActive) RavenIcons.Filled.CastConnected else RavenIcons.Outlined.Cast,
            iconTint = if (castActive) colors.crimson else colors.inkPrimary,
            onClick = { onDismiss(); onOpenCast() },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "分享",
            icon = RavenIcons.Outlined.Share,
            enabled = uiState.url.isNotBlank(),
            onClick = { onDismiss(); onShareClick() },
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_ACTION_SHARE),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "站外播放",
            icon = RavenIcons.AutoMirrored.OpenInNew,
            enabled = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http"),
            onClick = { onDismiss(); onOpenExternalPlayers() },
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_ACTION_EXTERNAL),
        )
    }
}
