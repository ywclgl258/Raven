@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.TagTranslationEntry
import org.koin.androidx.compose.koinViewModel

@Composable
fun TagDictionaryScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: TagDictionaryViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    TagDictionaryScreenContent(
        uiState = uiState,
        navigator = navigator,
        onToggleAutoSync = viewModel::setAutoSync,
        onSyncNow = viewModel::syncCommunityNow,
        onClearCommunityCache = viewModel::clearCommunityCache,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onSaveCustomTranslation = viewModel::saveCustomTranslation,
        onDeleteCustomTranslation = viewModel::deleteCustomTranslation,
        onDismissFeedback = viewModel::clearFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagDictionaryScreenContent(
    uiState: TagDictionaryUiState,
    navigator: SettingsNavigator,
    onToggleAutoSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onClearCommunityCache: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSaveCustomTranslation: (
        rawSlug: String,
        chineseName: String,
        namespace: String,
        originalEntry: TagTranslationEntry?,
    ) -> Unit,
    onDeleteCustomTranslation: (TagTranslationEntry) -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showClearCommunitySheet by rememberSaveable { mutableStateOf(false) }
    var showEditorSheet by rememberSaveable { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<TagTranslationEntry?>(null) }
    var pendingDeleteEntry by remember { mutableStateOf<TagTranslationEntry?>(null) }

    val stats = uiState.stats
    val summarySubtitle = "内置 ${stats.builtInCount} · 社区 ${stats.communityCount} · 自定义 ${stats.customCount}"
    val syncMetaSubtitle = uiState.communitySyncLabel()
    val onEdit: (TagTranslationEntry?) -> Unit = { entry ->
        editingEntry = entry
        showEditorSheet = true
    }
    val onDelete: (TagTranslationEntry) -> Unit = { pendingDeleteEntry = it }
    SettingsSearchList(
        state = SettingsSearchListState(
            title = "标签中文词典", subtitle = summarySubtitle,
            query = uiState.searchQuery, onQueryChange = onSearchQueryChange,
            placeholder = "筛选自定义英文标签或中文译名",
        ),
        onBack = navigator::navigateBack,
        modifier = modifier,
        appearance = SettingsSearchListAppearance(
            backTag = "tag_dictionary_back_button", spacing = 18.dp, bottomPadding = navBarBottom + 14.dp,
            containerModifier = Modifier.testTag("tag_dictionary_screen"),
            listModifier = Modifier.testTag("tag_dictionary_list"),
            searchModifier = Modifier.testTag("tag_dictionary_search_field"),
        ),
    ) {
        dictionaryFeedback(uiState, onDismissFeedback)
        // 1. 社区词库自动补充 (EhTagTranslation)
        communityDictionary(colors, uiState, onToggleAutoSync, onSyncNow, stats, syncMetaSubtitle) {
            showClearCommunitySheet = true
        }
        // 2. 自定义中文译名
        dictionaryEditorHeader(colors, uiState, onEdit)

        customTranslations(colors, uiState, onEdit, onDelete)
    }
    if (showClearCommunitySheet) {
        ConfirmDictionaryClear(onClearCommunityCache, stats) { showClearCommunitySheet = false }
    }

    pendingDeleteEntry?.let { target ->
        ConfirmTranslationDelete(onDeleteCustomTranslation, target, { pendingDeleteEntry = null })
    }

    if (showEditorSheet) {
        TranslationEditor(
            onSaveCustomTranslation, editingEntry,
            onCloseEditor = {
                showEditorSheet = false
                editingEntry = null
            },
            onDeleteEntry = onDelete,
        )
    }
}
