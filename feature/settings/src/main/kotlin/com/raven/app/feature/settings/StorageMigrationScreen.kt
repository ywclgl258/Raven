package com.raven.app.feature.settings

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.StorageLocation
import org.koin.androidx.compose.koinViewModel
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun StorageMigrationToolbar(
    colors: RavenExtendedColors,
    uiState: StorageMigrationUiState,
    navigator: SettingsNavigator,
    onRefresh: () -> Unit,
) {
    RavenTopBar(
        title = "存储位置管理",
        subtitle = "私有沙盒与公共目录 SHA-256 校验迁移",
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("storage_migration_back_button"),
                contentDescription = "返回",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            RavenIconButton(
                onClick = onRefresh,
                enabled = !uiState.isMigrating,
                modifier = Modifier.testTag("storage_migration_refresh_button"),
                contentDescription = "刷新存储状态",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    )
}

@Composable
fun StorageMigrationScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: StorageMigrationViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
    }

    StorageMigrationScreenContent(
        uiState = uiState,
        navigator = navigator,
        onRefresh = viewModel::refreshStatus,
        onGrantPermission = {
            val intent = viewModel.permissionIntent()
            if (intent != null) {
                runCatching {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        },
        onStartMigration = viewModel::startMigrationToShared,
        onCancelMigration = viewModel::cancelMigration,
        onSwitchBackToPrivate = viewModel::requestSwitchToPrivateOnNextRestart,
        onCancelPendingSwitch = viewModel::cancelPendingSwitch,
        modifier = modifier,
    )
}

@Composable
fun StorageMigrationScreenContent(
    uiState: StorageMigrationUiState,
    navigator: SettingsNavigator,
    onRefresh: () -> Unit,
    onGrantPermission: () -> Unit,
    onStartMigration: () -> Unit,
    onCancelMigration: () -> Unit,
    onSwitchBackToPrivate: () -> Unit,
    modifier: Modifier = Modifier,
    onCancelPendingSwitch: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val status = uiState.status
    val activeLocation = status?.activeLocation ?: StorageLocation.PRIVATE
    val pendingLocation = uiState.effectivePendingLocation
    var confirmation by rememberSaveable(saver = nullableEnumStateSaver(StorageLocation.entries)) {
        mutableStateOf(null)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("storage_migration_screen"),
    ) {
        StorageMigrationToolbar(colors, uiState, navigator, onRefresh)

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // Hero Status Summary
            storageLocationSummary(colors, uiState, activeLocation, pendingLocation, status)

            // Deferred cold-start switch notice
            storageLocationNotices(uiState, onCancelPendingSwitch, pendingLocation, status)
            // Paths & Permissions Section
            storagePathsAndPermission(colors, uiState, onGrantPermission, activeLocation, status)

            // Active Migration Progress Card
            storageTransferProgress(colors, uiState, onCancelMigration)

            // Error / Info / Result Report
            storageMigrationResults(colors, uiState)

            // Primary Action Section
            storageSwitchActions(
                uiState, activeLocation,
                onRequestMigration = { confirmation = StorageLocation.SHARED },
                onRequestSwitch = { confirmation = StorageLocation.PRIVATE },
            )
        }
    }

    MigrationConfirmation(confirmation, { confirmation = null }, onStartMigration, onSwitchBackToPrivate)
}

@Composable
private fun MigrationConfirmation(
    confirmation: StorageLocation?,
    onDismiss: () -> Unit,
    onStartMigration: () -> Unit,
    onSwitchBackToPrivate: () -> Unit,
) {
    if (confirmation == StorageLocation.SHARED) {
        RavenConfirmDialog(
            onDismissRequest = { onDismiss() },
            title = "开始迁移到公共共享目录？",
            message = "迁移期间会自动暂停活跃下载，并将已有离线文件逐个复制并做 SHA-256 校验（需预留充足剩余空间）。原应用内文件会保留用于安全回退，完成后下次冷启动生效。",
            confirmLabel = "开始迁移",
            onConfirm = {
                onDismiss()
                onStartMigration()
            },
            modifier = Modifier.testTag("storage_start_migration_confirm_dialog"),
        )
    }

    if (confirmation == StorageLocation.PRIVATE) {
        RavenConfirmDialog(
            onDismissRequest = { onDismiss() },
            title = "预约切回应用内私有存储？",
            message = "预约后将在下次冷启动应用时切回应用内私有存储，重启前将暂缓新的下载任务（可随时取消预约）。公共目录已有文件不会被删除。",
            confirmLabel = "确认预约",
            onConfirm = {
                onDismiss()
                onSwitchBackToPrivate()
            },
            modifier = Modifier.testTag("storage_switch_private_confirm_dialog"),
        )
    }
}
