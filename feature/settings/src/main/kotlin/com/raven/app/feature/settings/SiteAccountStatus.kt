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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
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
                    expired = uiState.authState.sessionExpired,
                )
            }

            uiState.siteAccessStatus?.let { status ->
                val message = listOfNotNull(site.accessNote, status).joinToString("。")
                Text(message, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                if (uiState.authState.isAuthenticated) {
                    RavenSecondaryButton(
                        text = if (uiState.requiresAuthGate) "验证本站访问" else "验证登录状态",
                        onClick = onVerifyAccess,
                        enabled = !uiState.isSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("site_account_verify_access"),
                    )
                }
            }

            @Suppress("DEPRECATION")
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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

internal fun LazyListScope.accountLists(
    uiState: SiteAccountUiState,
    onOpen: (RavenRoute.SiteFeed) -> Unit,
    onFolders: (Int) -> Unit,
) {
    val sections = uiState.accountSections
    if (sections.isEmpty()) return
    val siteId = uiState.siteId
    item(key = "account_lists", contentType = "account_lists") {
        RavenGroupedSection(
            title = stringResource(R.string.site_account_lists),
            footer = stringResource(R.string.site_account_lists_note),
        ) {
            AccountFolderRows(uiState, onOpen, onFolders)
            sections.forEachIndexed { index, section ->
                AccountLinkRow(section.title, "account_list_${section.id}", uiState.folderSection != null || index > 0) {
                    onOpen(section.toSiteFeedRoute(siteId))
                }
            }
        }
    }
}

@Composable
private fun AccountFolderRows(
    state: SiteAccountUiState,
    onOpen: (RavenRoute.SiteFeed) -> Unit,
    onFolders: (Int) -> Unit,
) {
    val section = state.folderSection ?: return
    val page = state.folderPage
    val loadingPage = state.folderLoadingPage
    val errorPage = state.folderErrorPage
    val expanded = page != null || loadingPage != null || errorPage != null
    val title = if (expanded) "收起${section.title}" else section.title
    AccountLinkRow(title, "account_folders", divider = false) { onFolders(if (expanded) 0 else 1) }
    if (page != null) {
        page.folders.forEachIndexed { index, folder ->
            AccountLinkRow(folder.title, "account_folder_$index") {
                onOpen(section.copy(category = folder.id).toSiteFeedRoute(state.siteId))
            }
        }
        if (page.folders.isEmpty()) RavenGroupedRow(title = "暂无分组")
        if (loadingPage == null && page.page > 1 && errorPage != page.page - 1) {
            AccountLinkRow("上一页", "account_previous") { onFolders(page.page - 1) }
        }
        if (loadingPage == null && page.more && errorPage != page.page + 1) {
            AccountLinkRow("下一页", "account_next") { onFolders(page.page + 1) }
        }
    }
    if (loadingPage != null) {
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "正在加载第 ${loadingPage} 页…",
            modifier = Modifier.testTag("account_folder_loading"),
        )
    } else if (errorPage != null) {
        val reason = state.folderErrorMessage?.takeIf { it.isNotBlank() } ?: "未能读取原站分组，请稍后重试"
        RavenGroupedRow(
            title = "第 ${errorPage} 页加载失败，重试：$reason",
            showChevron = true,
            onClick = { onFolders(errorPage) },
            modifier = Modifier.testTag("account_folder_retry"),
        )
    }
}

@Composable
private fun AccountLinkRow(title: String, tag: String, divider: Boolean = true, onClick: () -> Unit) {
    if (divider) RavenGroupedDivider()
    RavenGroupedRow(title = title, showChevron = true, onClick = onClick, modifier = Modifier.testTag(tag))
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
    expired: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    if (expired && !loading) {
        RavenStatusPill(text = "已过期", tone = RavenStatusTone.WARNING, modifier = modifier)
        return
    }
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
