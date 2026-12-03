package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteCapability

@Composable
internal fun SiteActivationPreferences(
    uiState: SiteFunctionsUiState,
    onActivateSite: () -> Unit,
    onSetStartupDefaultSite: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!uiState.isActiveSite) {
        RavenGroupedRow(
            title = "切换为当前浏览站点",
            subtitle = "立即切换首页与发现的默认站点",
            icon = RavenIcons.Outlined.Public,
            showChevron = true,
            onClick = {
                onActivateSite()
                onDismiss()
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
    }
    RavenGroupedRow(
        title = "设为启动默认站点",
        subtitle = "每次冷启动进入首页时应用",
        icon = RavenIcons.Outlined.Home,
        showChevron = true,
        onClick = {
            onSetStartupDefaultSite()
            onDismiss()
        },
        modifier = Modifier.testTag("site_quick_prefs_default_site"),
    )
}

@Composable
internal fun SiteReaderPreferences(
    uiState: SiteFunctionsUiState,
    onSheetSelect: (SiteQuickPrefsSheetKind) -> Unit,
) {
    if (uiState.supportsLanguageFilter) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "漫画语言筛选",
            value = uiState.comicLanguage.displayLabel(),
            icon = RavenIcons.Outlined.Translate,
            showChevron = true,
            onClick = { onSheetSelect(SiteQuickPrefsSheetKind.LANGUAGE) },
        )
    }
    if (uiState.supportsGalleryReader) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "默认阅读模式",
            value = uiState.readerMode.displayLabel(),
            icon = RavenIcons.AutoMirrored.MenuBook,
            showChevron = true,
            onClick = { onSheetSelect(SiteQuickPrefsSheetKind.READER_MODE) },
        )
    }
}

@Composable
internal fun SiteAccessPreferences(
    uiState: SiteFunctionsUiState,
    onToggleTranslateTags: (Boolean) -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenBlockedTerms: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onToggleSiteIncognito: (Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "本站点始终无痕",
        subtitle = "开启后不记录该站的观看/阅读进度、搜索历史与标签缓存",
        icon = RavenIcons.Outlined.VisibilityOff,
        checked = uiState.isSiteIncognito,
        onCheckedChange = onToggleSiteIncognito,
        modifier = Modifier.testTag("site_quick_prefs_incognito"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "全局标签中文翻译",
        subtitle = "与主设置共用同一偏好，对所有站点生效",
        icon = RavenIcons.Outlined.Translate,
        checked = uiState.translateTags,
        onCheckedChange = onToggleTranslateTags,
    )
    val isAgeConfirmation = uiState.site?.hasCapability(SiteCapability.AGE_CONFIRMATION) == true
    if (uiState.supportsAuth || isAgeConfirmation) {
        val isAuthenticated = uiState.authState.isAuthenticated
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = if (isAgeConfirmation) stringResource(R.string.browse_age_confirmation_label) else "账号与会话管理",
            subtitle = when {
                isAgeConfirmation -> uiState.site?.defaultHost
                isAuthenticated -> uiState.authState.username ?: "已保持加密会话"
                else -> "登录账号或导入加密 Cookie"
            },
            value = siteAccessStatusLabel(isAuthenticated, isAgeConfirmation),
            icon = if (isAgeConfirmation) RavenIcons.Outlined.Lock else RavenIcons.Outlined.ManageAccounts,
            iconTint = if (isAuthenticated) colors.success else colors.crimson,
            showChevron = true,
            onClick = onOpenSiteAccount,
            modifier = Modifier.testTag("site_quick_prefs_account"),
        )
    }
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "本站屏蔽词",
        value = "${uiState.blockedTermCount} 条",
        icon = RavenIcons.Outlined.Block,
        showChevron = true,
        onClick = onOpenBlockedTerms,
        modifier = Modifier.testTag("site_quick_prefs_blocked_terms"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "网络诊断与镜像状态",
        showChevron = true,
        onClick = onOpenDiagnostics,
    )
}

@Composable
internal fun siteAccessStatusLabel(isAuthenticated: Boolean, isAgeConfirmation: Boolean): String {
    if (isAgeConfirmation) {
        val label = if (isAuthenticated) R.string.browse_age_confirmation_confirmed else R.string.browse_age_confirmation_required
        return stringResource(label)
    }
    return if (isAuthenticated) "已登录" else "未登录"
}

internal enum class SiteQuickPrefsSheetKind {
    NONE,
    LANGUAGE,
    READER_MODE,
}
