package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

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
        onOpenChannels = {
            onDismiss()
            navigator.openSiteFunctions(siteId)
        },
        onOpenSiteAccount = {
            onDismiss()
            navigator.openSiteAccount(siteId)
        },
        onOpenDiagnostics = {
            onDismiss()
            navigator.openNetworkDiagnostics(siteId)
        },
        onDismiss = onDismiss,
    )
}

/**
 * 轻量站点快捷偏好弹窗。
 * 语言筛选 / 默认阅读模式 / 标签翻译 / 按站点无痕 / 账号直达 / 镜像与访问状态 / 设为启动默认站点。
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
    onOpenDiagnostics: () -> Unit = {},
    onToggleSiteIncognito: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
    onOpenChannels: (() -> Unit)? = null,
) {
    val site = uiState.site ?: return
    val colors = LocalRavenColors.current
    var activeSheet by rememberSaveable(saver = enumStateSaver(SiteQuickPrefsSheetKind.entries)) {
        mutableStateOf(SiteQuickPrefsSheetKind.NONE)
    }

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
                if (onOpenChannels != null) RavenGroupedRow("全部频道", onClick = onOpenChannels, showChevron = true)
                SiteActivationPreferences(uiState, onActivateSite, onSetStartupDefaultSite, onDismiss)
                SiteReaderPreferences(uiState, { activeSheet = it })
                SiteAccessPreferences(
                    uiState, onToggleTranslateTags, onOpenSiteAccount, onOpenDiagnostics, onToggleSiteIncognito,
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
