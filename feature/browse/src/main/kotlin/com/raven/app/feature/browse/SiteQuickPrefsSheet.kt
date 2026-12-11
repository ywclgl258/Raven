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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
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
 * 站点快捷偏好的无状态输入：状态 + 回调。ViewModel 只在 Screen 层持有，
 * 弹窗本身只消费状态与回调，既不持有也不接收 ViewModel。
 */
@Immutable
data class SiteQuickPrefsModel(
    val uiState: SiteFunctionsUiState,
    val onActivateSite: () -> Unit,
    val onSelectLanguage: (ComicLanguage) -> Unit,
    val onSelectReaderMode: (ReaderMode) -> Unit,
    val onToggleTranslateTags: (Boolean) -> Unit,
    val onSetStartupDefaultSite: () -> Unit,
    val onToggleSiteIncognito: (Boolean) -> Unit,
    val onOpenSiteAccount: () -> Unit,
    val onOpenDiagnostics: () -> Unit,
    val onOpenChannels: () -> Unit,
)

/**
 * Screen 层注入的站点快捷偏好模型工厂；只在弹窗真正打开时求值，
 * 因此 SiteFunctionsViewModel 仍然按需创建，首页进入速度不受影响。
 */
val LocalSiteQuickPrefsProvider = compositionLocalOf<(@Composable () -> SiteQuickPrefsModel?)?> { null }

/** 站点快捷偏好底部弹窗的独立宿主：只接收状态与回调。 */
@Composable
fun SiteQuickPrefsSheetHost(
    model: SiteQuickPrefsModel,
    onDismiss: () -> Unit,
) {
    SiteQuickPrefsSheet(
        uiState = model.uiState,
        onActivateSite = model.onActivateSite,
        onSelectLanguage = model.onSelectLanguage,
        onSelectReaderMode = model.onSelectReaderMode,
        onToggleTranslateTags = model.onToggleTranslateTags,
        onSetStartupDefaultSite = model.onSetStartupDefaultSite,
        onToggleSiteIncognito = model.onToggleSiteIncognito,
        onOpenSiteAccount = model.onOpenSiteAccount,
        onOpenDiagnostics = model.onOpenDiagnostics,
        onOpenChannels = model.onOpenChannels,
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
