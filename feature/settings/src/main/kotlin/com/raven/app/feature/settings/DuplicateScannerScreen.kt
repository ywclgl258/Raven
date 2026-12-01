@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.storage.DuplicateCopy
import com.raven.app.core.media.storage.DuplicateGroup
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun ConfirmDuplicateDeletion(
    uiState: DuplicateScannerUiState,
    siteLabelProvider: (SiteId) -> String,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
) {
    // Strong-interruption HarmonyOS modal confirmation before removing any copy
    val pendingCopy = uiState.pendingDeleteCopy
    if (pendingCopy != null) {
        val sourceLabel = if (pendingCopy.source == DuplicateSource.LOCAL) "本地导入库" else "站点下载"
        com.raven.app.core.designsystem.component.RavenConfirmDialog(
            onDismissRequest = onDismissDelete,
            title = "确认删除此副本？",
            message = "${pendingCopy.title} · ${RavenFormatters.formatByteSize(pendingCopy.sizeBytes)}",
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = onConfirmDelete,
            modifier = Modifier.testTag("duplicate_delete_confirm_sheet"),
            extraContent = {
                SettingsNoticeBanner(
                    title = if (uiState.pendingDeleteIsLastCopy) "注意：这是最后一份副本" else "副本详情",
                    message = buildString {
                        append("来源：$sourceLabel（${siteLabelProvider(pendingCopy.siteId)}）")
                        append("\n页数与体积：${RavenFormatters.formatPageCount(pendingCopy.pageCount)} · ${RavenFormatters.formatByteSize(pendingCopy.sizeBytes)}")
                        if (pendingCopy.sourceRoot.isNotBlank()) {
                            append("\n所在目录：${pendingCopy.sourceRoot}")
                        }
                        if (uiState.pendingDeleteIsLastCopy) {
                            append("\n删除后将不再保留任何离线副本。")
                        } else {
                            append("\n同组其余副本将保持完好无损。")
                        }
                    },
                    tone = if (uiState.pendingDeleteIsLastCopy) RavenStatusTone.ERROR else RavenStatusTone.WARNING,
                )
            },
        )
    }
}

@Composable
fun DuplicateScannerScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: DuplicateScannerViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    DuplicateScannerScreenContent(
        uiState = uiState,
        navigator = navigator,
        siteLabelProvider = viewModel::siteDisplayName,
        onRescan = viewModel::startScan,
        onCancelScan = viewModel::cancelScan,
        onToggleGroup = viewModel::toggleGroupExpanded,
        onRequestDeleteCopy = viewModel::requestDeleteCopy,
        onConfirmDelete = viewModel::confirmDeletePendingCopy,
        onDismissDelete = viewModel::dismissDeleteConfirmation,
        onDismissFeedback = viewModel::clearFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicateScannerScreenContent(
    uiState: DuplicateScannerUiState,
    navigator: SettingsNavigator,
    siteLabelProvider: (SiteId) -> String,
    onRescan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleGroup: (String) -> Unit,
    onRequestDeleteCopy: (DuplicateGroup, DuplicateCopy) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("duplicate_scanner_screen"),
    ) {
        RavenTopBar(
            title = "重复漫画检查",
            subtitle = "逐页 SHA-256 精确指纹比对",
            navigationIcon = {
                IconButton(
                    onClick = navigator::navigateBack,
                    modifier = Modifier.testTag("duplicate_scanner_back_button"),
                ) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = if (uiState.isScanning) onCancelScan else onRescan,
                    modifier = Modifier.testTag("duplicate_scanner_rescan_button"),
                ) {
                    Icon(
                        imageVector = if (uiState.isScanning) RavenIcons.Outlined.Close else RavenIcons.Outlined.Refresh,
                        contentDescription = if (uiState.isScanning) "停止扫描" else "重新扫描",
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // Hero Summary Card
            duplicateScanSummary(colors, uiState, onRescan, onCancelScan)

            duplicateScanStatus(uiState, onRescan, onDismissFeedback)

            duplicateGroups(uiState, siteLabelProvider, onToggleGroup, onRequestDeleteCopy)
        }
    }

    ConfirmDuplicateDeletion(uiState, siteLabelProvider, onConfirmDelete, onDismissDelete)
}
