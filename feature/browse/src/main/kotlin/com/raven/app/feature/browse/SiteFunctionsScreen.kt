package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

private enum class SiteFunctionsSheetKind {
    NONE,
    LANGUAGE,
    READER_MODE,
}

/**
 * `RavenRoute.SiteFunctions` 的路由兼容宿主：原整页「站点功能」已降级为轻量 [SiteQuickPrefsSheet]，
 * 旧入口（统计页站点行、外部深链）落到弹窗，关闭即返回上一页。
 */
@Composable
fun SiteFunctionsScreen(
    route: RavenRoute.SiteFunctions,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteFunctionsViewModel = koinViewModel(
        key = "site_functions_${route.siteId}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    androidx.compose.runtime.LaunchedEffect(route.siteId) {
        viewModel.refreshAuthState()
    }

    androidx.compose.runtime.LaunchedEffect(uiState.site) {
        if (uiState.site == null) {
            navigator.navigateBack()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("site_functions_screen"),
    )

    val resolvedSiteId = uiState.site?.id ?: return
    SiteQuickPrefsSheet(
        uiState = uiState,
        onActivateSite = viewModel::activateSite,
        onSelectLanguage = viewModel::setComicLanguage,
        onSelectReaderMode = viewModel::setReaderMode,
        onToggleTranslateTags = viewModel::setTranslateTags,
        onToggleSiteIncognito = viewModel::setSiteIncognito,
        onSetStartupDefaultSite = viewModel::setStartupDefaultSite,
        onOpenSiteAccount = {
            navigator.navigateBack()
            navigator.openSiteAccount(resolvedSiteId)
        },
        onOpenBlockedTerms = {
            navigator.navigateBack()
            navigator.openBlockedTerms(resolvedSiteId)
        },
        onOpenDiagnostics = {
            navigator.navigateBack()
            navigator.openNetworkDiagnostics(resolvedSiteId)
        },
        onDismiss = navigator::navigateBack,
    )
}
