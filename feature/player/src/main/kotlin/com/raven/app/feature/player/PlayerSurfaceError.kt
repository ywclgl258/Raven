package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
    ageConfirmation: Boolean = false,
    hasExternalPlayers: Boolean,
    onRetry: () -> Unit,
    onOpenLocalLibrary: (() -> Unit)?,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    modifier: Modifier = Modifier,
    challengeRequired: Boolean = false,
    supportsChallengeVerification: Boolean = false,
    onOpenSiteChallenge: () -> Unit = {},
    canSwitchQuality: Boolean = false,
    onOpenQualitySheet: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val isLocalVideoMissing = onOpenLocalLibrary != null
    val canVerifyChallenge = !isLocalVideoMissing && challengeRequired && supportsChallengeVerification
    val primaryLabel = when {
        isLocalVideoMissing -> stringResource(R.string.player_open_local_library)
        canVerifyChallenge -> "打开安全验证"
        requiresAuth -> if (ageConfirmation) "本站年龄确认" else "前往登录"
        else -> "重试"
    }
    val primaryTag = if (isLocalVideoMissing) {
        Modifier.testTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY)
    } else if (requiresAuth || canVerifyChallenge) {
        Modifier
    } else {
        Modifier.testTag(PlayerTestTags.PLAYER_ERROR_RETRY)
    }
    val primaryAction = onOpenLocalLibrary ?: when {
        canVerifyChallenge -> onOpenSiteChallenge
        requiresAuth -> onOpenSiteAccount
        else -> onRetry
    }
    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = LocalReduceTransparency.current,
        borderColor = colors.rimHighlight,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp).widthIn(max = 480.dp),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
            )
            PlayerErrorActionButtons(
                primaryLabel = primaryLabel,
                modifier = primaryTag,
                primaryAction = primaryAction,
                showRefreshIcon = !requiresAuth && !canVerifyChallenge && !isLocalVideoMissing,
                isLocalVideoMissing = isLocalVideoMissing,
                canVerifyChallenge = canVerifyChallenge,
                hasExternalPlayers = hasExternalPlayers,
                canSwitchQuality = canSwitchQuality && !isLocalVideoMissing,
                onRetry = onRetry,
                onOpenExternalPlayers = onOpenExternalPlayers,
                onOpenQualitySheet = onOpenQualitySheet,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerErrorActionButtons(
    primaryLabel: String,
    modifier: Modifier,
    primaryAction: () -> Unit,
    showRefreshIcon: Boolean,
    isLocalVideoMissing: Boolean,
    canVerifyChallenge: Boolean,
    hasExternalPlayers: Boolean,
    canSwitchQuality: Boolean,
    onRetry: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onOpenQualitySheet: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        RavenPrimaryButton(
            text = primaryLabel,
            onClick = primaryAction,
            modifier = modifier,
            size = RavenButtonSize.Small,
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            leadingIcon = if (showRefreshIcon) RavenIcons.Outlined.Refresh else null,
            maxLines = 2,
        )
        if (canSwitchQuality) {
            RavenSecondaryButton(
                text = "切换线路/画质",
                onClick = onOpenQualitySheet,
                size = RavenButtonSize.Small,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                maxLines = 1,
            )
        }
        if (isLocalVideoMissing || canVerifyChallenge || hasExternalPlayers) {
            val secondaryText = when {
                isLocalVideoMissing -> stringResource(R.string.player_retry_restored_video)
                canVerifyChallenge -> "重试"
                else -> "站外播放"
            }
            RavenSecondaryButton(
                text = secondaryText,
                onClick = if (isLocalVideoMissing || canVerifyChallenge) onRetry else onOpenExternalPlayers,
                modifier = if (isLocalVideoMissing || canVerifyChallenge) Modifier.testTag(PlayerTestTags.PLAYER_ERROR_RETRY) else Modifier,
                size = RavenButtonSize.Small,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                maxLines = if (isLocalVideoMissing) 2 else 1,
            )
        }
    }
}
