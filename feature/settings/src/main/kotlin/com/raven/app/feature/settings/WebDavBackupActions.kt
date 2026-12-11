package com.raven.app.feature.settings

/** WebDAV 配置项编辑动作。 */
internal data class WebDavBackupConfigActions(
    val onWebDavEndpointChange: (String) -> Unit,
    val onWebDavUsernameChange: (String) -> Unit,
    val onWebDavPasswordChange: (String) -> Unit,
    val onWebDavPassphraseChange: (String) -> Unit,
    val onWebDavFileNameChange: (String) -> Unit,
    val onSaveWebDavConfig: () -> Unit,
    val onClearWebDavConfig: () -> Unit,
)

/** WebDAV 连接测试、上传下载与冲突处理动作。 */
internal data class WebDavBackupTransferActions(
    val onTestWebDavConnection: () -> Unit,
    val onPushWebDavBackup: () -> Unit,
    val onPullWebDavBackup: () -> Unit,
    val onConfirmWebDavRestore: () -> Unit,
    val onCancelWebDavPreview: () -> Unit,
    val onToggleWebDavAutoSync: (Boolean) -> Unit,
    val onSmartMergeWebDavConflict: () -> Unit,
    val onForceOverwriteWebDavBackup: () -> Unit,
)

/**
 * WebDAV 动作的过渡聚合。
 *
 * 仅用于尚未迁移到 [WebDavBackupConfigActions] / [WebDavBackupTransferActions] 的旧组件签名，
 * 全部成员都是同一批回调的转发，不引入任何新行为。
 */
internal data class WebDavBackupActions(
    val config: WebDavBackupConfigActions,
    val transfer: WebDavBackupTransferActions,
) {
    val onWebDavEndpointChange: (String) -> Unit get() = config.onWebDavEndpointChange
    val onWebDavUsernameChange: (String) -> Unit get() = config.onWebDavUsernameChange
    val onWebDavPasswordChange: (String) -> Unit get() = config.onWebDavPasswordChange
    val onWebDavPassphraseChange: (String) -> Unit get() = config.onWebDavPassphraseChange
    val onWebDavFileNameChange: (String) -> Unit get() = config.onWebDavFileNameChange
    val onSaveWebDavConfig: () -> Unit get() = config.onSaveWebDavConfig
    val onClearWebDavConfig: () -> Unit get() = config.onClearWebDavConfig
    val onTestWebDavConnection: () -> Unit get() = transfer.onTestWebDavConnection
    val onPushWebDavBackup: () -> Unit get() = transfer.onPushWebDavBackup
    val onPullWebDavBackup: () -> Unit get() = transfer.onPullWebDavBackup
    val onConfirmWebDavRestore: () -> Unit get() = transfer.onConfirmWebDavRestore
    val onCancelWebDavPreview: () -> Unit get() = transfer.onCancelWebDavPreview
    val onToggleWebDavAutoSync: (Boolean) -> Unit get() = transfer.onToggleWebDavAutoSync
    val onSmartMergeWebDavConflict: () -> Unit get() = transfer.onSmartMergeWebDavConflict
    val onForceOverwriteWebDavBackup: () -> Unit get() = transfer.onForceOverwriteWebDavBackup
}
