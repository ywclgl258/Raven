package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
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
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.flow.Flow
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun SubscriptionsScreen(
    navigator: LibraryNavigator,
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
    inbox: Flow<List<UpdateInboxItem>>,
    modifier: Modifier = Modifier,
    workbench: SeriesFollowWorkbenchViewModel = koinViewModel(),
) {
    val followActions = remember(workbench) { seriesFollowActions(workbench) }
    val followRows = remember(inbox, workbench) { workbench.observeRows(inbox) }
    val follows by followRows.collectAsStateWithLifecycle(initialValue = emptyList())
    val followMessage by workbench.message.collectAsStateWithLifecycle()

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

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("subscriptions_screen"),
        contentPadding = PaddingValues(bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (uiState.showSubscriptionsTutorial) {
            item(key = "sub_tutorial", contentType = "tutorial") { SubscriptionsTutorial(uiState, actions) }
        }
        subscriptionManagementItems(
            uiState = uiState,
            actions = actions,
            onAdd = { editingGroup = null; editorOpen = true },
            onEdit = { editingGroup = it; editorOpen = true },
            onDelete = { deleteTarget = it },
        )
        val filteredFollows = uiState.selectedSiteId?.let { siteId ->
            follows.filter { it.follow.siteId == siteId }
        } ?: follows
        seriesFollowWorkbench(filteredFollows, followMessage, navigator, followActions)

        savedSearchesManagementSection(
            savedSearches = uiState.savedSearchesForSelectedSite(),
            siteLabels = uiState.siteLabels,
            navigator = navigator,
            onDelete = { deleteSavedSearchTarget = it },
        )
    }

    SubscriptionEditorsHost(
        uiState, actions, editorOpen, editingGroup, deleteTarget, deleteSavedSearchTarget,
        onCloseEditor = closeEditor, onDismissDelete = { deleteTarget = null },
        onDismissDeleteSearch = { deleteSavedSearchTarget = null },
    )
}

@Composable
private fun SubscriptionEditorsHost(
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
    editorOpen: Boolean,
    editingGroup: SubscriptionGroup?,
    deleteTarget: SubscriptionGroup?,
    deleteSavedSearchTarget: SavedSearch?,
    onCloseEditor: () -> Unit,
    onDismissDelete: () -> Unit,
    onDismissDeleteSearch: () -> Unit,
) {
    if (editorOpen) {
        SubscriptionGroupEditor(uiState, actions, onCloseEditor, editingGroup)
    }
    deleteTarget?.let { group -> ConfirmGroupDelete(actions, group, onDismissDelete) }
    deleteSavedSearchTarget?.let { saved -> ConfirmSavedSearchDelete(actions, saved, onDismissDeleteSearch) }
}

private fun SubscriptionsUiState.savedSearchesForSelectedSite(): List<SavedSearch> =
    selectedSiteId?.let { site -> savedSearches.filter { site in it.siteIds } } ?: savedSearches
