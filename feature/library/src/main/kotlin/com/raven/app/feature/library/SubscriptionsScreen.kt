package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun SubscriptionsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    initialSiteId: SiteId? = null,
    workbench: SeriesFollowWorkbenchViewModel = koinViewModel(),
    viewModel: SubscriptionsViewModel = koinViewModel(
        key = "subscriptions_${initialSiteId?.value ?: "all"}",
        parameters = { parametersOf(SubscriptionsParams(initialSiteId)) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val followRows = remember(viewModel, workbench) { workbench.observeRows(viewModel.inbox) }
    val follows by followRows.collectAsStateWithLifecycle(initialValue = emptyList())
    val followMessage by workbench.message.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var editorOpen by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<SubscriptionGroup?>(null) }
    var deleteTarget by remember { mutableStateOf<SubscriptionGroup?>(null) }
    var deleteSavedSearchTarget by remember { mutableStateOf<SavedSearch?>(null) }
    // The sheet closes only after the write actually succeeded; failures stay editable.
    val closeEditor = {
        editorOpen = false
        editingGroup = null
    }
    LaunchedEffect(uiState.groupSaveToken) {
        if (uiState.groupSaveToken > 0) {
            closeEditor()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("subscriptions_screen"),
    ) {
        SubscriptionsToolbar(uiState, viewModel, onAdd = { editingGroup = null; editorOpen = true })

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            subscriptionManagementItems(
                uiState = uiState,
                viewModel = viewModel,
                onAdd = { editingGroup = null; editorOpen = true },
                onEdit = { editingGroup = it; editorOpen = true },
                onDelete = { deleteTarget = it },
            )
            val filteredFollows = uiState.selectedSiteId?.let { siteId ->
                follows.filter { it.follow.siteId == siteId }
            } ?: follows
            seriesFollowWorkbench(filteredFollows, followMessage, navigator, workbench)

            savedSearchesManagementSection(
                savedSearches = uiState.savedSearchesForSelectedSite(),
                siteLabels = uiState.siteLabels,
                navigator = navigator,
                onDelete = { deleteSavedSearchTarget = it },
            )
        }
    }

    if (editorOpen) {
        SubscriptionGroupEditor(uiState, viewModel, closeEditor, editingGroup)
    }

    deleteTarget?.let { group ->
        ConfirmGroupDelete(viewModel, group, { deleteTarget = null })
    }

    deleteSavedSearchTarget?.let { saved ->
        ConfirmSavedSearchDelete(viewModel, saved, { deleteSavedSearchTarget = null })
    }

    SubscriptionsTutorial(uiState, viewModel)
}

private fun SubscriptionsUiState.savedSearchesForSelectedSite(): List<SavedSearch> =
    selectedSiteId?.let { site -> savedSearches.filter { site in it.siteIds } } ?: savedSearches
