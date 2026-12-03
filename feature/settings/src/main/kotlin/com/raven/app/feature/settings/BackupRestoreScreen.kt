@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenStatusTone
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
    if (!uiState.allowsOwnerAccess || !viewModel.allowsOwnerAccess) {
        BackupOwnerRequired(navigator, modifier)
        return
    }
    LaunchedEffect(route.showWebDav) {
        if (route.showWebDav) viewModel.selectTab(BackupRestoreTab.WEBDAV)
    }
    val documents = rememberBackupDocumentActions(viewModel, uiState.ownerSessionRevision)

    BackupRestoreScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = viewModel::selectTab,
        onExportPasswordChange = viewModel::updateExportPassword,
        onExportPasswordConfirmChange = viewModel::updateExportPasswordConfirm,
        onStartExportPicker = documents.startExport,
        onStartImportPicker = documents.startImport,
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

private class BackupDocumentActions(val startExport: () -> Unit, val startImport: () -> Unit)

@Composable
private fun rememberBackupDocumentActions(viewModel: BackupRestoreViewModel, revision: Long?): BackupDocumentActions {
    // A document picker can cause a relock. Keep the URI in the owner's saved screen state and
    // wait for owner access before reading it or asking for a new export password.
    var pendingExportUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingImportUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SettingsExportDefaults.BACKUP_MIME_TYPE),
    ) { uri ->
        if (uri != null && (!viewModel.allowsOwnerAccess || !viewModel.uiState.value.canStartExport)) {
            pendingExportUri = uri
        } else {
            viewModel.exportToUri(uri)
        }
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (viewModel.allowsOwnerAccess) viewModel.selectImportUri(uri) else pendingImportUri = uri
    }
    LaunchedEffect(revision, pendingImportUri) {
        val uri = pendingImportUri
        if (uri != null && viewModel.allowsOwnerAccess) {
            pendingImportUri = null
            viewModel.selectImportUri(uri)
        }
    }
    LaunchedEffect(revision, pendingExportUri) {
        if (pendingExportUri != null) viewModel.onExportPasswordRequired()
    }
    return BackupDocumentActions(
        startExport = {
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
        startImport = {
            try {
                openDocument.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                viewModel.onDocumentPickerUnavailable(BackupRestoreTab.IMPORT)
            }
        },
    )
}

@Composable
private fun BackupOwnerRequired(navigator: SettingsNavigator, modifier: Modifier) {
    val colors = LocalRavenColors.current
    Column(modifier.fillMaxSize().background(colors.canvas)) {
        BackupTopBar(navigator, colors)
        SettingsNoticeBanner(
            title = "需要主 PIN 解锁",
            message = "请以机主身份解锁后使用加密备份与 WebDAV 云同步。",
            tone = RavenStatusTone.WARNING,
            modifier = Modifier.padding(16.dp),
        )
    }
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
    val form = remember(uiState.ownerSessionRevision) { BackupFormState() }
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
