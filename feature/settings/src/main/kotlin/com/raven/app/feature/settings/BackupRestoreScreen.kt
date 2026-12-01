@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import org.koin.androidx.compose.koinViewModel

@Composable
fun BackupRestoreScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: BackupRestoreViewModel = koinViewModel(),
    route: RavenRoute.BackupRestore = RavenRoute.BackupRestore(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(route.showWebDav) {
        if (route.showWebDav) viewModel.selectTab(BackupRestoreTab.WEBDAV)
    }

    // Only the destination survives process death. The user re-enters the encryption password.
    var pendingExportUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SettingsExportDefaults.BACKUP_MIME_TYPE),
    ) { uri ->
        if (uri != null && !viewModel.uiState.value.canStartExport) {
            pendingExportUri = uri
            viewModel.onExportPasswordRequired()
        } else {
            viewModel.exportToUri(uri)
        }
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), viewModel::selectImportUri)

    BackupRestoreScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = viewModel::selectTab,
        onExportPasswordChange = viewModel::updateExportPassword,
        onExportPasswordConfirmChange = viewModel::updateExportPasswordConfirm,
        onStartExportPicker = {
            val destination = pendingExportUri
            if (destination != null) {
                pendingExportUri = null
                viewModel.exportToUri(destination)
            } else {
                try {
                    createDocument.launch(SettingsExportDefaults.defaultBackupFileName())
                } catch (_: ActivityNotFoundException) {
                    viewModel.onDocumentPickerUnavailable(BackupRestoreTab.EXPORT)
                }
            }
        },
        onStartImportPicker = {
            try {
                openDocument.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                viewModel.onDocumentPickerUnavailable(BackupRestoreTab.IMPORT)
            }
        },
        onImportPasswordChange = viewModel::updateImportPassword,
        onDecryptImport = viewModel::decryptAndPreviewImport,
        onConfirmRestore = viewModel::confirmAndRestoreImport,
        onCancelImport = viewModel::cancelStagedImport,
        onWebDavEndpointChange = viewModel::updateWebDavEndpointUrl,
        onWebDavUsernameChange = viewModel::updateWebDavUsername,
        onWebDavPasswordChange = viewModel::updateWebDavPassword,
        onWebDavPassphraseChange = viewModel::updateWebDavPassphrase,
        onWebDavFileNameChange = viewModel::updateWebDavRemoteFileName,
        onToggleWebDavAutoSync = viewModel::updateWebDavAutoSyncEnabled,
        onSaveWebDavConfig = viewModel::saveWebDavConfig,
        onClearWebDavConfig = viewModel::clearWebDavConfig,
        onTestWebDavConnection = viewModel::testWebDavConnection,
        onPushWebDavBackup = viewModel::pushWebDavBackup,
        onPullWebDavBackup = viewModel::pullAndPreviewWebDavBackup,
        onConfirmWebDavRestore = viewModel::confirmWebDavRestore,
        onCancelWebDavPreview = viewModel::cancelWebDavPullPreview,
        onSmartMergeWebDavConflict = viewModel::smartMergeWebDavConflict,
        onForceOverwriteWebDavBackup = viewModel::forceOverwriteWebDavBackup,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupRestoreScreenContent(
    uiState: BackupRestoreUiState,
    navigator: SettingsNavigator,
    onSelectTab: (BackupRestoreTab) -> Unit,
    modifier: Modifier = Modifier,
    onExportPasswordChange: (String) -> Unit,
    onExportPasswordConfirmChange: (String) -> Unit,
    onStartExportPicker: () -> Unit,
    onStartImportPicker: () -> Unit,
    onImportPasswordChange: (String) -> Unit,
    onDecryptImport: () -> Unit,
    onConfirmRestore: () -> Unit,
    onCancelImport: () -> Unit,
    onWebDavEndpointChange: (String) -> Unit = {},
    onWebDavUsernameChange: (String) -> Unit = {},
    onWebDavPasswordChange: (String) -> Unit = {},
    onWebDavPassphraseChange: (String) -> Unit = {},
    onWebDavFileNameChange: (String) -> Unit = {},
    onSaveWebDavConfig: () -> Unit = {},
    onClearWebDavConfig: () -> Unit = {},
    onTestWebDavConnection: () -> Unit = {},
    onPushWebDavBackup: () -> Unit = {},
    onPullWebDavBackup: () -> Unit = {},
    onConfirmWebDavRestore: () -> Unit = {},
    onCancelWebDavPreview: () -> Unit = {},
    onToggleWebDavAutoSync: (Boolean) -> Unit = {},
    onSmartMergeWebDavConflict: () -> Unit = {},
    onForceOverwriteWebDavBackup: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val form = rememberSaveable(saver = BackupFormState.Saver) { BackupFormState() }
    SecureWindowEffect(enabled = true)
    val exportActions = BackupExportActions(
        onExportPasswordChange, onExportPasswordConfirmChange, onStartExportPicker,
    )
    val importActions = BackupImportActions(
        onStartImportPicker, onImportPasswordChange, onDecryptImport,
        onConfirmRestore, onCancelImport,
    )
    val webDavActions = WebDavBackupActions(
        onWebDavEndpointChange, onWebDavUsernameChange, onWebDavPasswordChange,
        onWebDavPassphraseChange, onWebDavFileNameChange, onSaveWebDavConfig,
        onClearWebDavConfig, onTestWebDavConnection, onPushWebDavBackup,
        onPullWebDavBackup, onConfirmWebDavRestore, onCancelWebDavPreview,
        onToggleWebDavAutoSync, onSmartMergeWebDavConflict, onForceOverwriteWebDavBackup,
    )
    BackupRestoreLayout(uiState, navigator, onSelectTab, modifier, exportActions, importActions, webDavActions, form, colors)
    BackupConfirmations(webDavActions, form)
}
