package com.raven.app.feature.settings.lansync

/** [LanSyncScreenContent] 的设备发现、配对与同步动作集合。 */
data class LanSyncScreenActions(
    val onToggleDiscoverable: (Boolean) -> Unit,
    val onRefreshDiscovery: () -> Unit,
    val onRegeneratePin: () -> Unit,
    val onUpdateDeviceName: (String) -> Unit,
    val onSelectSyncMode: (LanSyncMode) -> Unit,
    val onSyncWithPeer: (DiscoveredLanPeer, String?, Boolean) -> Unit,
    val onManualSync: (String, String, Boolean) -> Unit,
    val onQrPairSync: (String, Boolean) -> Boolean = { _, _ -> false },
    val onReportQrError: (String) -> Unit = {},
    val onConfirmPullPreview: () -> Unit,
    val onCancelPullPreview: () -> Unit,
    val onRemoveTrustedPeer: (String) -> Unit,
    val onConfirmMediaSelection: (Set<String>) -> Unit = {},
    val onCancelMediaSelection: () -> Unit = {},
)
