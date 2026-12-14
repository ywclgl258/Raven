package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.UpdateInboxItem
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun GlobalInboxScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: SubscriptionsViewModel = koinViewModel(
        key = "global_inbox",
        parameters = { parametersOf(SubscriptionsParams(null)) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { subscriptionsScreenActions(viewModel) }
    Column(modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
        SubscriptionTopBar(
            SubscriptionsUpdatesPane.INBOX, uiState, navigator::navigateBack,
            actions.groups.refreshAllUpdates, actions.inbox.markAllRead,
        )
        InboxContent(navigator, uiState, actions)
    }
}

@Composable
internal fun InboxContent(
    navigator: LibraryNavigator,
    uiState: SubscriptionsUiState,
    screenActions: SubscriptionsScreenActions,
) {
    var layout by rememberSaveable(saver = LibraryCollectionLayoutSaver) {
        mutableStateOf(LibraryCollectionLayout.WATERFALL)
    }
    var actionTarget by remember { mutableStateOf<UpdateInboxItem?>(null) }
    val actions = InboxActions(
        onClearMessage = screenActions.ui.clearMessage,
        onRefresh = screenActions.groups.refreshAllUpdates,
        filters = screenActions.inbox,
        onToggleLayout = {
            layout = if (layout == LibraryCollectionLayout.WATERFALL) {
                LibraryCollectionLayout.LIST
            } else LibraryCollectionLayout.WATERFALL
        },
        onItemClick = { entry ->
            if (!entry.isRead) screenActions.inbox.markRead(entry.id)
            navigator.openInboxItem(entry)
        },
        onItemMenuClick = { actionTarget = it },
    )
    Column(modifier = Modifier.fillMaxSize().testTag("global_inbox_screen")) {
        if (layout == LibraryCollectionLayout.WATERFALL) {
            SubscriptionUpdatesWaterfall(uiState, actions)
        } else {
            SubscriptionUpdatesList(uiState, actions)
        }
    }
    actionTarget?.let { target ->
        InboxItemMenu(navigator, uiState, screenActions, { actionTarget = null }, target)
    }
}
