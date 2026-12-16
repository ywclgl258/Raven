package com.raven.app.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.toSiteFeedRoute

internal fun LazyListScope.accountStatus(
    colors: RavenExtendedColors,
    uiState: SiteAccountUiState,
    site: SiteDescriptor,
    authModeLabel: String,
    onVerifyAccess: () -> Unit,
) {
    item(key = "account_status_card") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ravenCardSurface()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = site.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = site.defaultHost,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
                AccountAuthStatusPill(
                    isAuthenticated = uiState.authState.isAuthenticated,
                    requiresAuthGate = uiState.requiresAuthGate,
                    // 首次读取会话前显示"未登录"会误导已登录用户，先呈现检查中。
                    loading = uiState.isLoading,
                )
            }

            uiState.siteAccessStatus?.let { status ->
                val message = listOfNotNull(site.accessNote, status).joinToString("。")
                Text(message, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                if (uiState.authState.isAuthenticated) {
                    RavenSecondaryButton(
                        text = "验证本站访问",
                        onClick = onVerifyAccess,
                        enabled = !uiState.isSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("site_account_verify_access"),
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RavenStatusPill(text = authModeLabel)
                if (uiState.authState.isAuthenticated && !uiState.authState.username.isNullOrBlank()) {
                    RavenStatusPill(
                        text = uiState.authState.username.orEmpty(),
                        tone = RavenStatusTone.ACCENT,
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.accountLists(uiState: SiteAccountUiState, onOpen: (RavenRoute.SiteFeed) -> Unit) {
    val sections = uiState.accountSections
    if (sections.isEmpty()) return
    val siteId = uiState.siteId
    item(key = "account_lists", contentType = "account_lists") {
        RavenGroupedSection(
            title = stringResource(R.string.site_account_lists),
            footer = stringResource(R.string.site_account_lists_note),
        ) {
            sections.forEachIndexed { index, section ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(
                    title = section.title,
                    showChevron = true,
                    onClick = { onOpen(section.toSiteFeedRoute(siteId)) },
                    modifier = Modifier.testTag("account_list_${section.id}"),
                )
            }
        }
    }
}

internal fun LazyListScope.accountFeedback(uiState: SiteAccountUiState) {
    val errorMsg = uiState.errorMessage
    if (!errorMsg.isNullOrBlank()) {
        item(key = "account_error_banner") {
            SettingsNoticeBanner(
                title = "认证未完成",
                message = errorMsg,
                tone = RavenStatusTone.ERROR,
                announceChanges = true,
            )
        }
    }
    val successMsg = uiState.successMessage
    if (!successMsg.isNullOrBlank()) {
        item(key = "account_success_banner") {
            SettingsNoticeBanner(
                title = "会话已更新",
                message = successMsg,
                tone = RavenStatusTone.SUCCESS,
                announceChanges = true,
            )
        }
    }
}

@Composable
internal fun AccountAuthStatusPill(
    isAuthenticated: Boolean,
    requiresAuthGate: Boolean,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    if (loading) {
        RavenStatusPill(text = "检查会话…", tone = RavenStatusTone.NEUTRAL, modifier = modifier)
        return
    }
    val tone = when {
        isAuthenticated -> RavenStatusTone.SUCCESS
        requiresAuthGate -> RavenStatusTone.WARNING
        else -> RavenStatusTone.NEUTRAL
    }
    val accent = when (tone) {
        RavenStatusTone.SUCCESS -> colors.success
        RavenStatusTone.WARNING -> colors.warning
        else -> colors.inkSecondary
    }
    val colorSpec = RavenMotion.chipColorTween(motionReduced)
    val container by animateColorAsState(
        targetValue = if (tone == RavenStatusTone.NEUTRAL) colors.surface2 else accent.copy(alpha = 0.14f),
        animationSpec = colorSpec,
        label = "accountAuthPillContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (tone == RavenStatusTone.NEUTRAL) colors.hairline else accent.copy(alpha = 0.30f),
        animationSpec = colorSpec,
        label = "accountAuthPillBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = if (tone == RavenStatusTone.NEUTRAL) colors.inkPrimary else accent,
        animationSpec = colorSpec,
        label = "accountAuthPillContent",
    )

    Row(
        modifier = modifier
            .ravenBurstFeedback(
                trigger = isAuthenticated,
                burstColor = colors.success,
            )
            .clip(RavenShapes.PillShape)
            .background(container)
            .border(0.5.dp, borderColor, RavenShapes.PillShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenMorphToggleIcon(
            active = isAuthenticated,
            activeGlyph = RavenMorphIcons.Verified,
            inactiveGlyph = RavenMorphIcons.LockClosed,
            activeTint = colors.success,
            inactiveTint = if (requiresAuthGate) colors.warning else colors.inkPrimary,
            size = 13.dp,
            strokeWidth = 1.6.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
        Text(
            text = if (isAuthenticated) "已登录" else "未登录",
            style = RavenTabularMediumTextStyle,
            color = contentColor,
            maxLines = 1,
        )
    }
}
