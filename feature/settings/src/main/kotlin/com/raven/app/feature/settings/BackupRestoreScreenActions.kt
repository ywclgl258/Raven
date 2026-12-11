package com.raven.app.feature.settings

/** [BackupRestoreScreenContent] 的备份、恢复与 WebDAV 动作集合。 */
internal data class BackupRestoreScreenActions(
    val onSelectTab: (BackupRestoreTab) -> Unit,
    val export: BackupExportActions,
    val import: BackupImportActions,
    val webDavConfig: WebDavBackupConfigActions,
    val webDavTransfer: WebDavBackupTransferActions,
)
