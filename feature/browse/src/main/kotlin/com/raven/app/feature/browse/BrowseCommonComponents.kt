package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorCategory
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun AccessGateActions(
    onOpenAccount: () -> Unit,
    onRefreshStatus: () -> Unit,
    isAgeConfirmation: Boolean,
    sharedGate: Boolean = false,
) {
    RavenButtonRow(
        secondary = { buttonModifier ->
            RavenSecondaryButton(
                text = "重新检测",
                onClick = onRefreshStatus,
                modifier = buttonModifier.testTag("auth_gate_refresh_button"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                leadingIcon = RavenIcons.Outlined.Refresh,
                maxLines = 2,
            )
        },
        primary = { buttonModifier ->
            val tag = if (isAgeConfirmation) "auth_gate_age_confirmation_button" else "auth_gate_login_button"
            RavenPrimaryButton(
                text = when {
                    isAgeConfirmation -> stringResource(R.string.browse_age_gate_action)
                    sharedGate -> "管理账号与权限"
                    else -> "前往登录"
                },
                onClick = onOpenAccount,
                modifier = buttonModifier.testTag(tag),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                maxLines = 2,
            )
        },
    )
}

/**
 * Clean Obsidian Auth Gate card displayed when a plugin requires authentication
 * (`plugin.authProvider.requiresAuthGate && !isAuthenticated`) or throws [SiteException.AuthRequired].
 */
@Composable
internal fun BrowseAuthGateCard(
    site: SiteDescriptor,
    onOpenAccount: () -> Unit,
    onRefreshStatus: () -> Unit,
    modifier: Modifier = Modifier,
    detailMessage: String? = null,
    channelTitle: String? = null,
) {
    val colors = LocalRavenColors.current
    val isAgeConfirmation = site.hasCapability(SiteCapability.AGE_CONFIRMATION)
    val sharedGate = site.networkProfile.requiresAuthGate && site.id.accountId != site.id
    val accountChannel = channelTitle?.takeIf { it.isNotBlank() && !site.networkProfile.requiresAuthGate && !isAgeConfirmation }
    val bodyText = if (isAgeConfirmation) {
        detailMessage?.takeIf { it.startsWith("本站年龄确认") } ?: stringResource(R.string.browse_age_gate_message)
    } else if (accountChannel != null) {
        detailMessage?.takeIf(String::isNotBlank) ?: stringResource(R.string.browse_channel_login_message, site.displayName)
    } else {
        detailMessage?.takeIf { it.isNotBlank() }
            ?: site.accessNote?.takeIf { it.isNotBlank() }?.let { if (sharedGate) "未登录共享账号。$it" else it }
            ?: "该站点需要有效登录会话后才能浏览内容，请前往账号管理完成登录或导入 Cookie。"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp)
            .ravenCardSurface()
            .padding(horizontal = 20.dp, vertical = 28.dp)
            .testTag("browse_auth_gate_card"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(colors.crimson.copy(alpha = 0.14f))
                .border(0.5.dp, colors.crimson.copy(alpha = 0.30f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Lock,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(26.dp),
            )
        }

        Text(
            text = if (isAgeConfirmation) {
                stringResource(R.string.browse_age_gate_title, site.displayName)
            } else if (accountChannel != null) {
                stringResource(R.string.browse_channel_login_title, accountChannel)
            } else {
                site.displayName + if (sharedGate) " 访问权限" else " 需要登录验证"
            },
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
        )

        Text(
            text = bodyText,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(4.dp))

        AccessGateActions(onOpenAccount, onRefreshStatus, isAgeConfirmation, sharedGate)
    }
}

@Composable
internal fun BrowseSiteErrorState(
    message: String,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    site: SiteDescriptor? = null,
    connectionIssue: Boolean = false,
    allowAccountFallback: Boolean = false,
) {
    val secondary: Pair<String, () -> Unit>? = when {
        connectionIssue -> stringResource(R.string.browse_offline_downloads_action) to { navigator.openDownloads(null) }
        site != null && site.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) ->
            stringResource(R.string.browse_security_verification_action) to { navigator.openSiteChallenge(site.id) }
        site != null && allowAccountFallback && site.networkProfile.requiresAuthGate -> {
            val label = if (site.hasCapability(SiteCapability.AGE_CONFIRMATION)) {
                stringResource(R.string.browse_age_gate_action)
            } else {
                stringResource(R.string.browse_site_login_action)
            }
            label to { navigator.openSiteAccount(site.id) }
        }
        else -> null
    }
    RavenErrorState(
        message = message,
        onRetry = onRetry,
        category = if (connectionIssue) RavenErrorCategory.NETWORK else null,
        secondaryActionLabel = secondary?.first,
        onSecondaryActionClick = secondary?.second,
        supportingAction = if (connectionIssue && site != null) {
            {
                RavenTextButton(
                    text = stringResource(R.string.browse_network_diagnostics_action),
                    onClick = { navigator.openNetworkDiagnostics(site.id) },
                )
            }
        } else null,
    )
}

@Composable
internal fun BrowseSiteAvailability(loading: Boolean, openSettings: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) {
            RavenCircularProgress()
        } else {
            RavenEmptyState(
                title = "暂无可见站点",
                message = "在「站点与网络」中查看站点可见性。",
                actionLabel = "打开设置",
                onActionClick = openSettings,
            )
        }
    }
}
