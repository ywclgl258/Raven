package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSurfaceErrorOverlay(
    message: String,
    requiresAuth: Boolean,
    hasExternalPlayers: Boolean,
    onRetry: () -> Unit,
    onOpenLocalLibrary: (() -> Unit)?,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val isLocalVideoMissing = onOpenLocalLibrary != null
    val primaryLabel = when {
        isLocalVideoMissing -> stringResource(R.string.player_open_local_library)
        requiresAuth -> "前往登录"
        else -> "重试"
    }
    val primaryTag = when {
        isLocalVideoMissing -> Modifier.testTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY)
        requiresAuth -> Modifier
        else -> Modifier.testTag(PlayerTestTags.PLAYER_ERROR_RETRY)
    }

    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.rimHighlight,
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                textAlign = if (isLocalVideoMissing) TextAlign.Center else TextAlign.Start,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                RavenPrimaryButton(
                    text = primaryLabel,
                    onClick = onOpenLocalLibrary ?: if (requiresAuth) onOpenSiteAccount else onRetry,
                    modifier = primaryTag,
                    size = RavenButtonSize.Small,
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    leadingIcon = if (requiresAuth || isLocalVideoMissing) null else RavenIcons.Outlined.Refresh,
                    maxLines = 2,
                )

                if (isLocalVideoMissing || hasExternalPlayers) {
                    RavenSecondaryButton(
                        text = if (isLocalVideoMissing) stringResource(R.string.player_retry_restored_video) else "站外播放",
                        onClick = if (isLocalVideoMissing) onRetry else onOpenExternalPlayers,
                        modifier = if (isLocalVideoMissing) Modifier.testTag(PlayerTestTags.PLAYER_ERROR_RETRY) else Modifier,
                        size = RavenButtonSize.Small,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        maxLines = if (isLocalVideoMissing) 2 else 1,
                    )
                }
            }
        }
    }
}
