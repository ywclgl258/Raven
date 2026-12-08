package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun StorageHealthScreen(
    navigator: SettingsNavigator,
    clearDiagnosticLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel = koinViewModel<StorageHealthViewModel>(parameters = { parametersOf(clearDiagnosticLogs) })
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    var showOfflineCleanup by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<StorageClearConfirmation?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    Column(
        modifier = modifier.fillMaxSize().background(colors.canvas).testTag("storage_health_screen"),
    ) {
        RavenTopBar(
            title = "存储空间体检",
            navigationIcon = {
                RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                RavenIconButton(
                    onClick = viewModel::refresh,
                    enabled = !state.busy,
                    contentDescription = "刷新磁盘占用",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Refresh,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
        )
        if (state.busy) {
            RavenLinearProgress(
                color = colors.crimson,
                trackColor = colors.surface3,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            storageBreakdown(state, viewModel::clear) { confirmation = it }
            storageCleanupActions(
                state, onConfirm = { confirmation = it },
                onShowCleanup = { showOfflineCleanup = true }, onClearFinished = viewModel::clearFinishedCaches,
            )
            state.message?.let { message ->
                item(key = "storage_health_message") {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
                }
            }
        }
    }

    if (showOfflineCleanup) OfflineCleanupPreview { showOfflineCleanup = false }

    StorageClearConfirmDialog(
        request = confirmation,
        onDismiss = { confirmation = null },
    )
}

@Composable
private fun StorageClearConfirmDialog(
    request: StorageClearConfirmation?,
    onDismiss: () -> Unit,
) {
    if (request == null) return
    RavenConfirmDialog(
        onDismissRequest = onDismiss,
        title = request.title,
        message = request.message,
        confirmLabel = "清理",
        onConfirm = {
            request.onConfirm()
            onDismiss()
        },
        destructive = true,
    )
}
