package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

private enum class SiteQuickPrefsSheetKind {
    NONE,
    LANGUAGE,
    READER_MODE,
}

/**
 * 站点快捷偏好底部弹窗的独立宿主：自带 [SiteFunctionsViewModel] 绑定，
 * 供首页 / 发现页顶栏按钮原位唤起，无需整页导航。
 */
@Composable
fun SiteQuickPrefsSheetHost(
    siteId: SiteId,
    navigator: BrowseNavigator,
    onDismiss: () -> Unit,
) {
    val viewModel: SiteFunctionsViewModel = koinViewModel(
        key = "site_functions_${siteId.value}",
        parameters = { parametersOf(RavenRoute.SiteFunctions(siteId.value)) },
    )
    LaunchedEffect(siteId) {
        viewModel.refreshAuthState()
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SiteQuickPrefsSheet(
        uiState = uiState,
        onActivateSite = viewModel::activateSite,
        onSelectLanguage = viewModel::setComicLanguage,
        onSelectReaderMode = viewModel::setReaderMode,
        onToggleTranslateTags = viewModel::setTranslateTags,
        onToggleSiteIncognito = viewModel::setSiteIncognito,
        onSetStartupDefaultSite = viewModel::setStartupDefaultSite,
        onOpenSiteAccount = {
            onDismiss()
            navigator.openSiteAccount(siteId)
        },
        onOpenDiagnostics = {
            onDismiss()
            navigator.openNetworkDiagnostics(siteId)
        },
        onOpenBlockedTerms = {
            onDismiss()
            navigator.openBlockedTerms(siteId)
        },
        onDismiss = onDismiss,
    )
}

/**
 * 轻量站点快捷偏好弹窗（原 `SiteFunctionsScreen` 降级版）：
 * 语言筛选 / 默认阅读模式 / 标签翻译 / 按站点无痕 / 账号直达 / 屏蔽词直达 / 镜像与访问状态 / 设为启动默认站点。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteQuickPrefsSheet(
    uiState: SiteFunctionsUiState,
    onActivateSite: () -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onSelectReaderMode: (ReaderMode) -> Unit,
    onToggleTranslateTags: (Boolean) -> Unit,
    onSetStartupDefaultSite: () -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenBlockedTerms: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onToggleSiteIncognito: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val site = uiState.site ?: return
    val colors = LocalRavenColors.current
    var activeSheet by rememberSaveable { mutableStateOf(SiteQuickPrefsSheetKind.NONE) }

    if (activeSheet == SiteQuickPrefsSheetKind.NONE) RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "${site.displayName} · 站点快捷偏好",
        subtitle = site.defaultHost,
        modifier = Modifier.testTag("site_quick_prefs_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SiteQuickStatus(site, uiState)

            RavenGroupedSection {
                if (!uiState.isActiveSite) {
                    RavenGroupedRow(
                        title = "切换为当前浏览站点",
                        subtitle = "立即切换首页与发现的默认站点",
                        icon = Icons.Rounded.Public,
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
                    icon = Icons.Outlined.Home,
                    showChevron = true,
                    onClick = {
                        onSetStartupDefaultSite()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("site_quick_prefs_default_site"),
                )
                if (uiState.supportsLanguageFilter) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "漫画语言筛选",
                        value = uiState.comicLanguage.displayLabel(),
                        icon = Icons.Outlined.Translate,
                        showChevron = true,
                        onClick = { activeSheet = SiteQuickPrefsSheetKind.LANGUAGE },
                    )
                }
                if (uiState.supportsGalleryReader) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "默认阅读模式",
                        value = uiState.readerMode.displayLabel(),
                        icon = Icons.AutoMirrored.Outlined.MenuBook,
                        showChevron = true,
                        onClick = { activeSheet = SiteQuickPrefsSheetKind.READER_MODE },
                    )
                }
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSwitchRow(
                    title = "本站点始终无痕",
                    subtitle = "开启后不记录该站的观看/阅读进度、搜索历史与标签缓存",
                    icon = Icons.Outlined.VisibilityOff,
                    checked = uiState.isSiteIncognito,
                    onCheckedChange = onToggleSiteIncognito,
                    modifier = Modifier.testTag("site_quick_prefs_incognito"),
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSwitchRow(
                    title = "全局标签中文翻译",
                    subtitle = "与主设置共用同一偏好，对所有站点生效",
                    icon = Icons.Outlined.Translate,
                    checked = uiState.translateTags,
                    onCheckedChange = onToggleTranslateTags,
                )
                if (uiState.supportsAuth) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "账号与会话管理",
                        subtitle = if (uiState.authState.isAuthenticated) {
                            uiState.authState.username ?: "已保持加密会话"
                        } else {
                            "登录账号或导入加密 Cookie"
                        },
                        value = if (uiState.authState.isAuthenticated) "已登录" else "未登录",
                        icon = Icons.Outlined.ManageAccounts,
                        iconTint = if (uiState.authState.isAuthenticated) colors.success else colors.crimson,
                        showChevron = true,
                        onClick = onOpenSiteAccount,
                        modifier = Modifier.testTag("site_quick_prefs_account"),
                    )
                }
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "本站屏蔽词",
                    value = "${uiState.blockedTermCount} 条",
                    icon = Icons.Outlined.Block,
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
        }
    }

    when (activeSheet) {
        SiteQuickPrefsSheetKind.LANGUAGE -> SitePreferencePicker(
            title = "漫画语言筛选",
            options = ComicLanguage.entries,
            selected = uiState.comicLanguage,
            label = { it.displayLabel() },
            onSelect = onSelectLanguage,
            onDismiss = { activeSheet = SiteQuickPrefsSheetKind.NONE },
        )
        SiteQuickPrefsSheetKind.READER_MODE -> SitePreferencePicker(
            title = "站点默认阅读模式",
            options = ReaderMode.entries,
            selected = uiState.readerMode,
            label = { it.displayLabel() },
            onSelect = onSelectReaderMode,
            onDismiss = { activeSheet = SiteQuickPrefsSheetKind.NONE },
        )
        SiteQuickPrefsSheetKind.NONE -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SitePreferencePicker(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(onDismissRequest = onDismiss, title = title) {
        RavenGroupedSection {
            options.forEachIndexed { index, option ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(
                    title = label(option),
                    trailingContent = if (selected == option) {
                        { Icon(Icons.Rounded.Check, contentDescription = "已选中", tint = colors.crimson) }
                    } else null,
                    onClick = {
                        onSelect(option)
                        onDismiss()
                    },
                )
            }
        }
    }
}


@Composable
private fun SiteQuickStatus(site: SiteDescriptor, uiState: SiteFunctionsUiState) {
    val colors = LocalRavenColors.current
    // 镜像 / 访问状态快捷态（RavenBottomSheet 已提供 16.dp 水平内边距）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Public,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = buildString {
                append(if (site.mirrorHosts.isNotEmpty()) "${site.mirrorHosts.size + 1} 镜像节点" else "直连")
                if (uiState.supportsAuth) {
                    append(" · ")
                    append(if (uiState.authState.isAuthenticated) "已登录" else "未登录")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        if (uiState.isActiveSite) {
            RavenStatusPill(text = "当前站点", tone = RavenStatusTone.ACCENT)
        }
    }

    val accessNote = site.accessNote
    if (!accessNote.isNullOrBlank()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = colors.warning,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = accessNote,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
}
