@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun BlockedTermsScreen(
    route: RavenRoute.BlockedTerms,
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: BlockedTermsViewModel = koinViewModel(
        key = "blocked_terms_${route.siteId}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BlockedTermsScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectScope = viewModel::selectScope,
        onToggleBlockedTermsEnabled = viewModel::setBlockedTermsEnabled,
        onToggleBlockTagsGlobally = viewModel::setBlockTagsGlobally,
        onQueryChange = viewModel::updateQuery,
        onAddCurrentInput = viewModel::addCurrentInput,
        onSelectSuggestion = viewModel::addSuggestion,
        onRemoveTerm = viewModel::removeTerm,
        onClearAll = viewModel::clearAll,
        onDismissFeedback = viewModel::clearFeedback,
        modifier = modifier,
    )
}

@Composable
fun BlockedTermsScreenContent(
    uiState: BlockedTermsUiState,
    navigator: SettingsNavigator,
    onSelectScope: (BlockedTermsScope) -> Unit,
    onToggleBlockTagsGlobally: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onAddCurrentInput: () -> Unit,
    onSelectSuggestion: (TagSuggestion) -> Unit,
    onRemoveTerm: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleBlockedTermsEnabled: (Boolean) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    var showClearConfirmSheet by rememberSaveable { mutableStateOf(false) }
    var filterQuery by rememberSaveable(uiState.selectedScope) { mutableStateOf("") }
    val isGlobalScope = uiState.selectedScope == BlockedTermsScope.GLOBAL
    val siteShortName = uiState.site?.shortName ?: uiState.siteId.value
    val siteDisplayName = uiState.site?.displayName ?: uiState.siteId.value
    val scopeTargetLabel = if (isGlobalScope) "全部站点" else siteDisplayName
    val filteredTerms = remember(uiState.terms, filterQuery) {
        filterBlockedTerms(uiState.terms, filterQuery)
    }
    SettingsSearchList(
        title = "屏蔽词管理",
        subtitle = if (isGlobalScope) "全局屏蔽 · 全站生效" else "$siteDisplayName · 单站规则",
        query = filterQuery, onQueryChange = { filterQuery = it }, placeholder = "筛选已添加屏蔽词…",
        onBack = navigator::navigateBack, backTag = "blocked_terms_back_button", modifier = modifier,
        containerModifier = Modifier.navigationBarsPadding().imePadding().testTag("blocked_terms_screen"),
        listModifier = Modifier.imeNestedScroll(), spacing = 16.dp, bottomPadding = 14.dp,
        actions = {
            if (uiState.terms.isNotEmpty()) {
                RavenIconButton(
                    onClick = { showClearConfirmSheet = true },
                    modifier = Modifier.testTag("blocked_terms_clear_all_button"),
                    contentDescription = "清空全部屏蔽词",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteSweep,
                        contentDescription = null,
                        tint = colors.error,
                    )
                }
            }
        },
    ) {
        blockedTermPreferences(
            uiState,
            onSelectScope,
            onToggleBlockTagsGlobally,
            onToggleBlockedTermsEnabled,
            siteShortName,
        )
        blockedTermInput(uiState, onQueryChange, onAddCurrentInput, onDismissFeedback)

        blockedTermSuggestions(colors, uiState, onSelectSuggestion, isGlobalScope, siteShortName)

        blockedTermResults(
            colors,
            uiState,
            onRemoveTerm,
            isGlobalScope,
            siteShortName,
            siteDisplayName,
            scopeTargetLabel,
            filterQuery,
            filteredTerms,
        )
    }
    if (showClearConfirmSheet) {
        ConfirmClearBlockedTerms(uiState, onClearAll, isGlobalScope, siteDisplayName, { showClearConfirmSheet = false })
    }
}
