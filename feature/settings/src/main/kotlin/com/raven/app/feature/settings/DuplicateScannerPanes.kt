package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.storage.DuplicateCopy
import com.raven.app.core.media.storage.DuplicateGroup
import com.raven.app.core.model.SiteId

@Composable
internal fun DuplicateScannerPanes(
    uiState: DuplicateScannerUiState,
    siteLabelProvider: (SiteId) -> String,
    onRescan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleGroup: (String) -> Unit,
    onRequestDeleteCopy: (DuplicateGroup, DuplicateCopy) -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val compactListState = rememberLazyListState()
    val groupListState = rememberLazyListState()
    val snackbarHost = remember { SnackbarHostState() }
    val dismissFeedback by rememberUpdatedState(onDismissFeedback)
    val feedback = uiState.feedbackMessage
    LaunchedEffect(feedback) {
        if (!feedback.isNullOrBlank()) {
            snackbarHost.showSnackbar(feedback, withDismissAction = true, duration = SnackbarDuration.Long)
            dismissFeedback()
        }
    }

    var selectedFingerprint by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = uiState.groups
    val selectedGroup = groups.firstOrNull { it.fingerprint == selectedFingerprint } ?: groups.firstOrNull()
    val padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)

    Box(modifier.fillMaxSize()) {
        RavenListDetailLayout(
            listPane = {
                LazyColumn(
                    state = groupListState,
                    contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize().selectableGroup().testTag("duplicate_group_list"),
                ) {
                    duplicateScanSummary(colors, uiState, onRescan, onCancelScan)
                    items(groups, key = { it.fingerprint }) { group ->
                        val title = group.copies.firstOrNull()?.title ?: "重复图集"
                        RavenListDetailItem(
                            label = "$title · ${group.copies.size} 份",
                            selected = group.fingerprint == selectedGroup?.fingerprint,
                            onClick = { selectedFingerprint = group.fingerprint },
                            modifier = Modifier.testTag("duplicate_group_${group.fingerprint.take(12)}"),
                        )
                    }
                }
            },
        ) { expanded ->
            if (expanded) {
                key(selectedGroup?.fingerprint) {
                    DuplicateGroupDetail(uiState, selectedGroup, siteLabelProvider, onRescan, onRequestDeleteCopy)
                }
            } else {
                LazyColumn(
                    state = compactListState,
                    contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    duplicateScanSummary(colors, uiState, onRescan, onCancelScan)
                    duplicateScanStatus(uiState, onRescan)
                    duplicateGroups(uiState, siteLabelProvider, onToggleGroup, onRequestDeleteCopy)
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun DuplicateGroupDetail(
    uiState: DuplicateScannerUiState,
    group: DuplicateGroup?,
    siteLabelProvider: (SiteId) -> String,
    onRescan: () -> Unit,
    onRequestDeleteCopy: (DuplicateGroup, DuplicateCopy) -> Unit,
) {
    val colors = LocalRavenColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("duplicate_group_detail"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        duplicateScanStatus(uiState, onRescan)
        if (group != null) {
            item(key = "duplicate_detail_heading") {
                Text(
                    text = group.copies.firstOrNull()?.title ?: "重复图集",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkPrimary,
                    modifier = Modifier.semantics { heading() },
                )
            }
            item(key = "duplicate_detail_summary") {
                Text(
                    text = "可释放 ${RavenFormatters.formatByteSize(group.reclaimableBytes)} · SHA-256: ${group.fingerprint.take(12)}…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            items(group.copies) { copy ->
                DuplicateCopyRow(
                    colors = colors,
                    siteLabelProvider = siteLabelProvider,
                    deletingIdentityKey = uiState.deletingIdentityKey,
                    onDeleteCopy = { onRequestDeleteCopy(group, it) },
                    copy = copy,
                )
            }
        }
    }
}
