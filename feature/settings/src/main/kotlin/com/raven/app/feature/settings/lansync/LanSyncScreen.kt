@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.feature.settings.SecureWindowEffect
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.feature.settings.findActivity
import org.koin.androidx.compose.koinViewModel

@Composable
fun LanSyncScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: LanSyncViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activity = LocalContext.current.findActivity()

    LaunchedEffect(viewModel) {
        viewModel.startSession()
    }

    DisposableEffect(viewModel, activity) {
        onDispose {
            // Preserve live LAN session and transfers across screen rotations/configuration changes.
            if (activity?.isChangingConfigurations != true) {
                viewModel.stopSession()
            }
        }
    }

    LanSyncScreenContent(
        uiState = uiState,
        navigator = navigator,
        modifier = modifier,
        actions = lanSyncActions(viewModel),
    )
}

/** 归组设备发现、配对与传输回调，保持 [LanSyncScreenContent] 的参数预算。 */
private fun lanSyncActions(viewModel: LanSyncViewModel): LanSyncScreenActions = LanSyncScreenActions(
    onToggleDiscoverable = viewModel::setDiscoverable,
    onRefreshDiscovery = viewModel::refreshDiscovery,
    onRegeneratePin = viewModel::regeneratePairingPin,
    onUpdateDeviceName = viewModel::updateLocalDeviceName,
    onSelectSyncMode = viewModel::selectSyncMode,
    onSyncWithPeer = viewModel::syncWithPeer,
    onManualSync = viewModel::syncWithManualEndpoint,
    onQrPairSync = viewModel::syncWithQrPairingUri,
    onReportQrError = viewModel::reportQrDecodeError,
    onConfirmPullPreview = viewModel::confirmPullPreview,
    onCancelPullPreview = viewModel::cancelPullPreview,
    onRemoveTrustedPeer = viewModel::removeTrustedPeer,
    onConfirmMediaSelection = viewModel::confirmMediaSelection,
    onCancelMediaSelection = viewModel::cancelMediaSelection,
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LanSyncScreenContent(
    uiState: LanSyncUiState,
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    actions: LanSyncScreenActions,
) {
    SecureWindowEffect(enabled = true)
    val colors = LocalRavenColors.current
    var localDialog by rememberSaveable(saver = nullableEnumStateSaver(LanSyncDialog.entries)) { mutableStateOf(null) }
    var peerId by rememberSaveable { mutableStateOf<String?>(null) }
    var removalId by rememberSaveable { mutableStateOf<String?>(null) }
    val target = uiState.trustedPeers.firstOrNull { it.deviceId == removalId }
    val endpoint = rememberSaveable { mutableStateOf("") }
    val selection = rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val onDismiss: () -> Unit = { localDialog = null }
    val pinTargetPeer = uiState.discoveredPeers.firstOrNull { it.deviceId == peerId }
    val localQrUri = uiState.pairingQrUri
    val pullPreview = uiState.pullPreview
    LanSyncScreenLayout(
        uiState = uiState,
        navigator = navigator,
        onToggleDiscoverable = actions.onToggleDiscoverable,
        onRefreshDiscovery = actions.onRefreshDiscovery,
        onRegeneratePin = actions.onRegeneratePin,
        onSelectSyncMode = actions.onSelectSyncMode,
        onSyncWithPeer = actions.onSyncWithPeer,
        modifier = modifier,
        colors = colors,
        onOpen = { localDialog = it },
        onPair = {
            peerId = it.deviceId
            localDialog = LanSyncDialog.PEER_PIN
        },
        onRemove = {
            removalId = it.deviceId
            localDialog = LanSyncDialog.REMOVE
        },
    )
    val local = localDialog.takeUnless {
        (it == LanSyncDialog.PEER_PIN && pinTargetPeer == null) ||
            (it == LanSyncDialog.REMOVE && target == null) || (it == LanSyncDialog.QR_DISPLAY && localQrUri == null)
    }
    when (visibleLanSyncDialog(local, uiState.mediaSelectionPending, pullPreview != null)) {
        LanSyncDialog.PEER_PIN -> pinTargetPeer?.let { LanPeerPinSheet(uiState, actions.onSyncWithPeer, onDismiss, it) }
        LanSyncDialog.MANUAL -> LanManualConnectSheet(uiState, actions.onManualSync, onDismiss, endpoint)
        LanSyncDialog.RENAME -> LanRenameSheet(uiState, actions.onUpdateDeviceName, onDismiss)
        LanSyncDialog.MEDIA -> LanMediaSelectionSheet(uiState, actions.onConfirmMediaSelection, actions.onCancelMediaSelection, colors, selection)
        LanSyncDialog.PREVIEW -> pullPreview?.let { LanPullPreviewSheet(uiState, actions.onConfirmPullPreview, actions.onCancelPullPreview, it) }
        LanSyncDialog.QR_DISPLAY -> localQrUri?.let { LanQrDisplaySheet(uiState, actions.onRegeneratePin, colors, onDismiss, it) }
        LanSyncDialog.QR_IMPORT -> LanQrImportSheet(uiState, actions.onQrPairSync, actions.onReportQrError, onDismiss)
        LanSyncDialog.REMOVE -> target?.let { LanRemoveTrustedDialog(actions.onRemoveTrustedPeer, onDismiss, it) }
        null -> Unit
    }
}

internal enum class LanSyncDialog { PEER_PIN, MANUAL, RENAME, MEDIA, PREVIEW, QR_DISPLAY, QR_IMPORT, REMOVE }

internal fun visibleLanSyncDialog(local: LanSyncDialog?, mediaPending: Boolean, previewPending: Boolean): LanSyncDialog? =
    local ?: when {
        mediaPending -> LanSyncDialog.MEDIA
        previewPending -> LanSyncDialog.PREVIEW
        else -> null
    }
