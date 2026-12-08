package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _folderFilled: ImageVector? = null
internal fun ravenIconFolderFilled(): ImageVector = _folderFilled ?: ravenIcon("Filled.Folder") {
    fillPath {
        moveTo(3.2f, 6.6f)
        quadTo(3.2f, 4.6f, 5.2f, 4.6f)
        lineTo(9.8f, 4.6f)
        lineTo(11.9f, 7.1f)
        lineTo(18.8f, 7.1f)
        quadTo(20.8f, 7.1f, 20.8f, 9.1f)
        lineTo(20.8f, 17.8f)
        quadTo(20.8f, 19.8f, 18.8f, 19.8f)
        lineTo(5.2f, 19.8f)
        quadTo(3.2f, 19.8f, 3.2f, 17.8f)
        close()
    }
}.also { _folderFilled = it }

private var _folderOpenOutlined: ImageVector? = null
internal fun ravenIconFolderOpenOutlined(): ImageVector = _folderOpenOutlined ?: ravenIcon("Outlined.FolderOpen") {
    strokePath {
        moveTo(3.6f, 17.4f)
        lineTo(3.6f, 6.8f)
        quadTo(3.6f, 5f, 5.4f, 5f)
        lineTo(9.6f, 5f)
        lineTo(11.5f, 7.4f)
        lineTo(18.2f, 7.4f)
        quadTo(19.6f, 7.4f, 19.6f, 8.8f)
        lineTo(19.6f, 10.6f)
        moveTo(3.6f, 17.6f)
        quadTo(3.6f, 19.4f, 5.4f, 19.4f)
        lineTo(17.8f, 19.4f)
        quadTo(19.2f, 19.4f, 19.6f, 18f)
        lineTo(21f, 12.2f)
        quadTo(21.3f, 10.8f, 19.9f, 10.8f)
        lineTo(6.4f, 10.8f)
        quadTo(5.2f, 10.8f, 4.8f, 12f)
        close()
    }
}.also { _folderOpenOutlined = it }

private var _folderSharedOutlined: ImageVector? = null
internal fun ravenIconFolderSharedOutlined(): ImageVector = _folderSharedOutlined ?: ravenIcon("Outlined.FolderShared") {
    strokePath {
        moveTo(3.6f, 6.8f)
        quadTo(3.6f, 5f, 5.4f, 5f)
        lineTo(9.8f, 5f)
        lineTo(11.8f, 7.4f)
        lineTo(18.6f, 7.4f)
        quadTo(20.4f, 7.4f, 20.4f, 9.2f)
        lineTo(20.4f, 17.6f)
        quadTo(20.4f, 19.4f, 18.6f, 19.4f)
        lineTo(5.4f, 19.4f)
        quadTo(3.6f, 19.4f, 3.6f, 17.6f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        circle(14.5f, 11.7f, 1.7f)
        moveTo(11.6f, 16.8f)
        curveTo(11.6f, 15.1f, 12.9f, 14.2f, 14.5f, 14.2f)
        curveTo(16.1f, 14.2f, 17.4f, 15.1f, 17.4f, 16.8f)
    }
}.also { _folderSharedOutlined = it }

private var _folderZipOutlined: ImageVector? = null
internal fun ravenIconFolderZipOutlined(): ImageVector = _folderZipOutlined ?: ravenIcon("Outlined.FolderZip") {
    strokePath {
        moveTo(3.6f, 6.8f)
        quadTo(3.6f, 5f, 5.4f, 5f)
        lineTo(9.8f, 5f)
        lineTo(11.8f, 7.4f)
        lineTo(18.6f, 7.4f)
        quadTo(20.4f, 7.4f, 20.4f, 9.2f)
        lineTo(20.4f, 17.6f)
        quadTo(20.4f, 19.4f, 18.6f, 19.4f)
        lineTo(5.4f, 19.4f)
        quadTo(3.6f, 19.4f, 3.6f, 17.6f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(14.5f, 8.6f, 16.1f, 8.6f)
        line(13.3f, 11.2f, 14.9f, 11.2f)
        line(14.5f, 13.8f, 16.1f, 13.8f)
        line(13.3f, 16.4f, 14.9f, 16.4f)
    }
}.also { _folderZipOutlined = it }

private var _folderZipFilled: ImageVector? = null
internal fun ravenIconFolderZipFilled(): ImageVector = _folderZipFilled ?: ravenIcon("Filled.FolderZip") {
    evenOddFillPath {
        moveTo(3.2f, 6.6f)
        quadTo(3.2f, 4.6f, 5.2f, 4.6f)
        lineTo(9.8f, 4.6f)
        lineTo(11.9f, 7.1f)
        lineTo(18.8f, 7.1f)
        quadTo(20.8f, 7.1f, 20.8f, 9.1f)
        lineTo(20.8f, 17.8f)
        quadTo(20.8f, 19.8f, 18.8f, 19.8f)
        lineTo(5.2f, 19.8f)
        quadTo(3.2f, 19.8f, 3.2f, 17.8f)
        close()
        roundRect(14.2f, 8.4f, 16.2f, 10.2f, 0.4f)
        roundRect(12.6f, 10.8f, 14.6f, 12.6f, 0.4f)
        roundRect(14.2f, 13.2f, 16.2f, 15f, 0.4f)
        roundRect(12.6f, 15.6f, 14.6f, 17.4f, 0.4f)
    }
}.also { _folderZipFilled = it }

private var _driveFileMoveAutoMirrored: ImageVector? = null
internal fun ravenIconDriveFileMoveAutoMirrored(): ImageVector = _driveFileMoveAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.DriveFileMove",
    autoMirror = true,
) {
    strokePath {
        moveTo(3.6f, 6.8f)
        quadTo(3.6f, 5f, 5.4f, 5f)
        lineTo(9.8f, 5f)
        lineTo(11.8f, 7.4f)
        lineTo(18.6f, 7.4f)
        quadTo(20.4f, 7.4f, 20.4f, 9.2f)
        lineTo(20.4f, 17.6f)
        quadTo(20.4f, 19.4f, 18.6f, 19.4f)
        lineTo(5.4f, 19.4f)
        quadTo(3.6f, 19.4f, 3.6f, 17.6f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(8.8f, 13.4f, 15.2f, 13.4f)
        moveTo(12.6f, 10.8f)
        lineTo(15.2f, 13.4f)
        lineTo(12.6f, 16f)
    }
}.also { _driveFileMoveAutoMirrored = it }

// =============================================================================
// Cloud & Backup
// =============================================================================

private fun androidx.compose.ui.graphics.vector.PathBuilder.ravenCloudSilhouette() {
    moveTo(7.4f, 18.4f)
    lineTo(17.2f, 18.4f)
    arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.6f, 11.2f)
    arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.7f, 10.3f)
    arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.4f, 18.4f)
    close()
}

private var _backupOutlined: ImageVector? = null
internal fun ravenIconBackupOutlined(): ImageVector = _backupOutlined ?: ravenIcon("Outlined.Backup") {
    strokePath {
        moveTo(7.4f, 18.4f)
        lineTo(9.2f, 18.4f)
        moveTo(14.8f, 18.4f)
        lineTo(17.2f, 18.4f)
        arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.6f, 11.2f)
        arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.7f, 10.3f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.4f, 18.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 19.6f, 12f, 12.2f)
        moveTo(9.3f, 14.8f)
        lineTo(12f, 12.1f)
        lineTo(14.7f, 14.8f)
    }
}.also { _backupOutlined = it }

private var _cloudDoneOutlined: ImageVector? = null
internal fun ravenIconCloudDoneOutlined(): ImageVector = _cloudDoneOutlined ?: ravenIcon("Outlined.CloudDone") {
    strokePath { ravenCloudSilhouette() }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(9.4f, 13.4f)
        lineTo(11.3f, 15.3f)
        lineTo(15.2f, 11.3f)
    }
}.also { _cloudDoneOutlined = it }

private var _cloudDoneFilled: ImageVector? = null
internal fun ravenIconCloudDoneFilled(): ImageVector = _cloudDoneFilled ?: ravenIcon("Filled.CloudDone") {
    evenOddFillPath {
        ravenCloudSilhouette()
        moveTo(9.1f, 13.4f)
        lineTo(10.2f, 12.3f)
        lineTo(11.4f, 13.5f)
        lineTo(14.6f, 10.3f)
        lineTo(15.7f, 11.4f)
        lineTo(11.4f, 15.7f)
        close()
    }
}.also { _cloudDoneFilled = it }

private var _cloudDownloadOutlined: ImageVector? = null
internal fun ravenIconCloudDownloadOutlined(): ImageVector = _cloudDownloadOutlined ?: ravenIcon("Outlined.CloudDownload") {
    strokePath {
        moveTo(7.4f, 18f)
        lineTo(8.8f, 18f)
        moveTo(15.2f, 18f)
        lineTo(17.2f, 18f)
        arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.6f, 10.8f)
        arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.7f, 9.9f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.4f, 18f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 11.6f, 12f, 19.2f)
        moveTo(9.3f, 16.6f)
        lineTo(12f, 19.3f)
        lineTo(14.7f, 16.6f)
    }
}.also { _cloudDownloadOutlined = it }

private var _cloudUploadOutlined: ImageVector? = null
internal fun ravenIconCloudUploadOutlined(): ImageVector = _cloudUploadOutlined ?: ravenIcon("Outlined.CloudUpload") {
    strokePath {
        moveTo(7.4f, 18.4f)
        lineTo(9.2f, 18.4f)
        moveTo(14.8f, 18.4f)
        lineTo(17.2f, 18.4f)
        arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.6f, 11.2f)
        arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.7f, 10.3f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.4f, 18.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 19.6f, 12f, 12.2f)
        moveTo(9.3f, 14.8f)
        lineTo(12f, 12.1f)
        lineTo(14.7f, 14.8f)
    }
}.also { _cloudUploadOutlined = it }

private var _cloudOffOutlined: ImageVector? = null
internal fun ravenIconCloudOffOutlined(): ImageVector = _cloudOffOutlined ?: ravenIcon("Outlined.CloudOff") {
    strokePath {
        moveTo(18.6f, 18.2f)
        lineTo(7.4f, 18.2f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.6f, 10.2f)
        moveTo(9.8f, 6.4f)
        arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.6f, 11.2f)
        arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.6f, 16.5f)
        line(3.6f, 3.6f, 20.4f, 20.4f)
    }
}.also { _cloudOffOutlined = it }

