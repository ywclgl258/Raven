package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Settings, Tuning, System, Hardware & Network
// =============================================================================

private var _settingsOutlined: ImageVector? = null
internal fun ravenIconSettingsOutlined(): ImageVector = _settingsOutlined ?: ravenIcon("Outlined.Settings") {
    strokePath {
        // Sleek 6-lobe optical precision gear
        moveTo(10.3f, 3.3f)
        lineTo(13.7f, 3.3f)
        lineTo(14.4f, 5.6f)
        lineTo(16.6f, 6.5f)
        lineTo(18.7f, 5.3f)
        lineTo(20.7f, 7.3f)
        lineTo(19.5f, 9.4f)
        lineTo(20.4f, 11.6f)
        lineTo(20.7f, 13.7f)
        lineTo(18.7f, 16.7f)
        lineTo(16.6f, 17.5f)
        lineTo(14.4f, 18.4f)
        lineTo(13.7f, 20.7f)
        lineTo(10.3f, 20.7f)
        lineTo(9.6f, 18.4f)
        lineTo(7.4f, 17.5f)
        lineTo(5.3f, 18.7f)
        lineTo(3.3f, 16.7f)
        lineTo(4.5f, 14.6f)
        lineTo(3.6f, 12.4f)
        lineTo(3.3f, 10.3f)
        lineTo(5.3f, 7.3f)
        lineTo(7.4f, 6.5f)
        lineTo(9.6f, 5.6f)
        close()
        circle(12f, 12f, 3.1f)
    }
}.also { _settingsOutlined = it }

private var _settingsFilled: ImageVector? = null
internal fun ravenIconSettingsFilled(): ImageVector = _settingsFilled ?: ravenIcon("Filled.Settings") {
    evenOddFillPath {
        moveTo(10.1f, 3f)
        lineTo(13.9f, 3f)
        lineTo(14.6f, 5.4f)
        lineTo(16.7f, 6.3f)
        lineTo(18.9f, 5.1f)
        lineTo(21f, 7.2f)
        lineTo(19.8f, 9.4f)
        lineTo(20.7f, 11.5f)
        lineTo(21f, 13.9f)
        lineTo(18.9f, 17f)
        lineTo(16.7f, 17.8f)
        lineTo(14.6f, 18.6f)
        lineTo(13.9f, 21f)
        lineTo(10.1f, 21f)
        lineTo(9.4f, 18.6f)
        lineTo(7.3f, 17.8f)
        lineTo(5.1f, 18.9f)
        lineTo(3f, 16.8f)
        lineTo(4.2f, 14.6f)
        lineTo(3.3f, 12.5f)
        lineTo(3f, 10.1f)
        lineTo(5.1f, 7f)
        lineTo(7.3f, 6.2f)
        lineTo(9.4f, 5.4f)
        close()
        circle(12f, 12f, 3.4f)
    }
}.also { _settingsFilled = it }

private var _tuneOutlined: ImageVector? = null
internal fun ravenIconTuneOutlined(): ImageVector = _tuneOutlined ?: ravenIcon("Outlined.Tune") {
    strokePath {
        line(4f, 6.5f, 9f, 6.5f)
        line(13.4f, 6.5f, 20f, 6.5f)
        circle(11.2f, 6.5f, 2.1f)
        line(4f, 12f, 14.4f, 12f)
        line(18.8f, 12f, 20f, 12f)
        circle(16.6f, 12f, 2.1f)
        line(4f, 17.5f, 6.6f, 17.5f)
        line(11f, 17.5f, 20f, 17.5f)
        circle(8.8f, 17.5f, 2.1f)
    }
}.also { _tuneOutlined = it }

private var _systemUpdateOutlined: ImageVector? = null
internal fun ravenIconSystemUpdateOutlined(): ImageVector = _systemUpdateOutlined ?: ravenIcon("Outlined.SystemUpdate") {
    strokePath {
        roundRect(6f, 2.8f, 18f, 21.2f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 8.2f, 12f, 15.2f)
        moveTo(9.2f, 12.4f)
        lineTo(12f, 15.3f)
        lineTo(14.8f, 12.4f)
    }
    opticalDot(12f, 18.4f, 0.85f)
}.also { _systemUpdateOutlined = it }

private var _memoryOutlined: ImageVector? = null
internal fun ravenIconMemoryOutlined(): ImageVector = _memoryOutlined ?: ravenIcon("Outlined.Memory") {
    strokePath {
        roundRect(6.2f, 6.2f, 17.8f, 17.8f, 2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        roundRect(9.4f, 9.4f, 14.6f, 14.6f, 0.9f)
        // Pins
        line(9.5f, 3.2f, 9.5f, 6.2f)
        line(14.5f, 3.2f, 14.5f, 6.2f)
        line(9.5f, 17.8f, 9.5f, 20.8f)
        line(14.5f, 17.8f, 14.5f, 20.8f)
        line(3.2f, 9.5f, 6.2f, 9.5f)
        line(3.2f, 14.5f, 6.2f, 14.5f)
        line(17.8f, 9.5f, 20.8f, 9.5f)
        line(17.8f, 14.5f, 20.8f, 14.5f)
    }
}.also { _memoryOutlined = it }

private var _devicesOutlined: ImageVector? = null
internal fun ravenIconDevicesOutlined(): ImageVector = _devicesOutlined ?: ravenIcon("Outlined.Devices") {
    strokePath {
        moveTo(12f, 17.4f)
        lineTo(4.2f, 17.4f)
        quadTo(3.2f, 17.4f, 3.2f, 16.4f)
        lineTo(3.2f, 6.4f)
        quadTo(3.2f, 5f, 4.6f, 5f)
        lineTo(18.6f, 5f)
        quadTo(19.6f, 5f, 19.6f, 6f)
        lineTo(19.6f, 7.6f)
        line(2.5f, 17.4f, 12.6f, 17.4f)
        roundRect(14.8f, 9.4f, 20.8f, 19.4f, 1.5f)
    }
    opticalDot(17.8f, 17.2f, 0.75f)
}.also { _devicesOutlined = it }

private var _bugReportOutlined: ImageVector? = null
internal fun ravenIconBugReportOutlined(): ImageVector = _bugReportOutlined ?: ravenIcon("Outlined.BugReport") {
    strokePath {
        roundRect(7.4f, 8.2f, 16.6f, 19.4f, 4.5f)
        moveTo(9.2f, 8.2f)
        arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.8f, 8.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.8f, 12.2f, 14.2f, 12.2f)
        line(9.8f, 15.6f, 14.2f, 15.6f)
        line(4.4f, 9.4f, 7.4f, 10.6f)
        line(3.8f, 13.8f, 7.4f, 13.8f)
        line(4.4f, 18.2f, 7.4f, 17f)
        line(19.6f, 9.4f, 16.6f, 10.6f)
        line(20.2f, 13.8f, 16.6f, 13.8f)
        line(19.6f, 18.2f, 16.6f, 17f)
        line(8.2f, 4.4f, 9.8f, 6.2f)
        line(15.8f, 4.4f, 14.2f, 6.2f)
    }
}.also { _bugReportOutlined = it }

private var _wifiOutlined: ImageVector? = null
internal fun ravenIconWifiOutlined(): ImageVector = _wifiOutlined ?: ravenIcon("Outlined.Wifi") {
    strokePath {
        moveTo(3.4f, 9.6f)
        arcTo(12.6f, 12.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.6f, 9.6f)
        moveTo(6.5f, 12.8f)
        arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.5f, 12.8f)
        moveTo(9.6f, 15.9f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.4f, 15.9f)
    }
    opticalDot(12f, 18.7f, 1.35f)
}.also { _wifiOutlined = it }

private var _wifiTetheringOutlined: ImageVector? = null
internal fun ravenIconWifiTetheringOutlined(): ImageVector = _wifiTetheringOutlined ?: ravenIcon("Outlined.WifiTethering") {
    opticalDot(12f, 12.6f, 1.45f)
    strokePath {
        moveTo(8.4f, 16.2f)
        arcTo(5.1f, 5.1f, 0f, isMoreThanHalf = true, isPositiveArc = true, 15.6f, 16.2f)
        moveTo(5.5f, 19f)
        arcTo(9.1f, 9.1f, 0f, isMoreThanHalf = true, isPositiveArc = true, 18.5f, 19f)
    }
}.also { _wifiTetheringOutlined = it }

private var _networkCheckOutlined: ImageVector? = null
internal fun ravenIconNetworkCheckOutlined(): ImageVector = _networkCheckOutlined ?: ravenIcon("Outlined.NetworkCheck") {
    strokePath {
        moveTo(3.6f, 9.8f)
        arcTo(12.2f, 12.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.4f, 9.8f)
        moveTo(6.8f, 12.9f)
        arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.2f, 12.9f)
    }
    strokePath {
        line(12f, 18.8f, 15.6f, 14.2f)
    }
    opticalDot(12f, 18.8f, 1.35f)
}.also { _networkCheckOutlined = it }

private var _qrCode2Outlined: ImageVector? = null
internal fun ravenIconQrCode2Outlined(): ImageVector = _qrCode2Outlined ?: ravenIcon("Outlined.QrCode2") {
    strokePath {
        roundRect(4f, 4f, 10f, 10f, 1.1f)
        roundRect(14f, 4f, 20f, 10f, 1.1f)
        roundRect(4f, 14f, 10f, 20f, 1.1f)
    }
    opticalDot(7f, 7f, 1.1f)
    opticalDot(17f, 7f, 1.1f)
    opticalDot(7f, 17f, 1.1f)
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(14.2f, 14.2f)
        lineTo(16.6f, 14.2f)
        lineTo(16.6f, 16.6f)
        moveTo(19.8f, 14.2f)
        lineTo(19.8f, 19.8f)
        lineTo(14.2f, 19.8f)
        line(14.2f, 17.2f, 14.2f, 19.8f)
    }
}.also { _qrCode2Outlined = it }

private var _qrCodeScannerOutlined: ImageVector? = null
internal fun ravenIconQrCodeScannerOutlined(): ImageVector = _qrCodeScannerOutlined ?: ravenIcon("Outlined.QrCodeScanner") {
    strokePath {
        moveTo(3.8f, 8.2f)
        lineTo(3.8f, 5.2f)
        quadTo(3.8f, 3.8f, 5.2f, 3.8f)
        lineTo(8.2f, 3.8f)
        moveTo(15.8f, 3.8f)
        lineTo(18.8f, 3.8f)
        quadTo(20.2f, 3.8f, 20.2f, 5.2f)
        lineTo(20.2f, 8.2f)
        moveTo(20.2f, 15.8f)
        lineTo(20.2f, 18.8f)
        quadTo(20.2f, 20.2f, 18.8f, 20.2f)
        lineTo(15.8f, 20.2f)
        moveTo(8.2f, 20.2f)
        lineTo(5.2f, 20.2f)
        quadTo(3.8f, 20.2f, 3.8f, 18.8f)
        lineTo(3.8f, 15.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        roundRect(7.4f, 7.4f, 11f, 11f, 0.7f)
        roundRect(13f, 7.4f, 16.6f, 11f, 0.7f)
        roundRect(7.4f, 13f, 11f, 16.6f, 0.7f)
        line(13.2f, 13.2f, 16.6f, 16.6f)
        line(16.6f, 13.2f, 16.6f, 16.6f)
    }
}.also { _qrCodeScannerOutlined = it }

// =============================================================================
// Notifications & Status Feedback (Info / Warning / Error)
// =============================================================================

private fun androidx.compose.ui.graphics.vector.PathBuilder.ravenBellBody() {
    moveTo(6.4f, 14.6f)
    lineTo(6.4f, 10.2f)
    curveTo(6.4f, 6.7f, 8.8f, 4.4f, 12f, 4.4f)
    curveTo(15.2f, 4.4f, 17.6f, 6.7f, 17.6f, 10.2f)
    lineTo(17.6f, 14.6f)
    lineTo(19.6f, 17.2f)
    lineTo(4.4f, 17.2f)
    close()
}

private var _notificationsOutlined: ImageVector? = null
internal fun ravenIconNotificationsOutlined(): ImageVector = _notificationsOutlined ?: ravenIcon("Outlined.Notifications") {
    strokePath {
        ravenBellBody()
        moveTo(9.8f, 19.6f)
        quadTo(12f, 21.3f, 14.2f, 19.6f)
    }
}.also { _notificationsOutlined = it }

private var _notificationsFilled: ImageVector? = null
internal fun ravenIconNotificationsFilled(): ImageVector = _notificationsFilled ?: ravenIcon("Filled.Notifications") {
    fillPath { ravenBellBody() }
    strokePath {
        moveTo(9.7f, 19.5f)
        quadTo(12f, 21.4f, 14.3f, 19.5f)
    }
}.also { _notificationsFilled = it }

private var _notificationsActiveOutlined: ImageVector? = null
internal fun ravenIconNotificationsActiveOutlined(): ImageVector = _notificationsActiveOutlined ?: ravenIcon("Outlined.NotificationsActive") {
    strokePath {
        ravenBellBody()
        moveTo(9.8f, 19.6f)
        quadTo(12f, 21.3f, 14.2f, 19.6f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(4.2f, 7.6f)
        arcTo(7.4f, 7.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.8f, 4.2f)
        moveTo(19.8f, 7.6f)
        arcTo(7.4f, 7.4f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.2f, 4.2f)
    }
}.also { _notificationsActiveOutlined = it }

private var _notificationsActiveFilled: ImageVector? = null
internal fun ravenIconNotificationsActiveFilled(): ImageVector = _notificationsActiveFilled ?: ravenIcon("Filled.NotificationsActive") {
    fillPath { ravenBellBody() }
    strokePath {
        moveTo(9.7f, 19.5f)
        quadTo(12f, 21.4f, 14.3f, 19.5f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(3.9f, 7.6f)
        arcTo(7.6f, 7.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.6f, 4f)
        moveTo(20.1f, 7.6f)
        arcTo(7.6f, 7.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.4f, 4f)
    }
}.also { _notificationsActiveFilled = it }

private var _notificationsNoneOutlined: ImageVector? = null
internal fun ravenIconNotificationsNoneOutlined(): ImageVector = _notificationsNoneOutlined ?: ravenIcon("Outlined.NotificationsNone") {
    strokePath {
        ravenBellBody()
        moveTo(9.8f, 19.6f)
        quadTo(12f, 21.3f, 14.2f, 19.6f)
    }
}.also { _notificationsNoneOutlined = it }

private var _infoOutlined: ImageVector? = null
internal fun ravenIconInfoOutlined(): ImageVector = _infoOutlined ?: ravenIcon("Outlined.Info") {
    strokePath { circle(12f, 12f, 8.75f) }
    opticalDot(12f, 8.1f, 1.05f)
    strokePath {
        line(12f, 11.4f, 12f, 16.4f)
    }
}.also { _infoOutlined = it }

private var _infoFilled: ImageVector? = null
internal fun ravenIconInfoFilled(): ImageVector = _infoFilled ?: ravenIcon("Filled.Info") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        circle(12f, 8f, 1.15f)
        roundRect(11.1f, 11f, 12.9f, 16.8f, 0.8f)
    }
}.also { _infoFilled = it }

private var _warningAmberOutlined: ImageVector? = null
internal fun ravenIconWarningAmberOutlined(): ImageVector = _warningAmberOutlined ?: ravenIcon("Outlined.WarningAmber") {
    strokePath {
        moveTo(11f, 4.6f)
        quadTo(12f, 3f, 13f, 4.6f)
        lineTo(20.4f, 17.8f)
        quadTo(21.2f, 19.4f, 19.4f, 19.4f)
        lineTo(4.6f, 19.4f)
        quadTo(2.8f, 19.4f, 3.6f, 17.8f)
        close()
    }
    strokePath {
        line(12f, 9.4f, 12f, 13.6f)
    }
    opticalDot(12f, 16.4f, 1.05f)
}.also { _warningAmberOutlined = it }

private var _warningAmberFilled: ImageVector? = null
internal fun ravenIconWarningAmberFilled(): ImageVector = _warningAmberFilled ?: ravenIcon("Filled.WarningAmber") {
    evenOddFillPath {
        moveTo(10.8f, 4.1f)
        quadTo(12f, 2.2f, 13.2f, 4.1f)
        lineTo(20.8f, 17.9f)
        quadTo(21.8f, 19.8f, 19.6f, 19.8f)
        lineTo(4.4f, 19.8f)
        quadTo(2.2f, 19.8f, 3.2f, 17.9f)
        close()
        roundRect(11.1f, 9f, 12.9f, 14f, 0.8f)
        circle(12f, 16.6f, 1.1f)
    }
}.also { _warningAmberFilled = it }

private var _errorOutlineOutlined: ImageVector? = null
internal fun ravenIconErrorOutlineOutlined(): ImageVector = _errorOutlineOutlined ?: ravenIcon("Outlined.ErrorOutline") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath {
        line(12f, 7.6f, 12f, 12.8f)
    }
    opticalDot(12f, 16f, 1.1f)
}.also { _errorOutlineOutlined = it }

private var _errorOutlineFilled: ImageVector? = null
internal fun ravenIconErrorOutlineFilled(): ImageVector = _errorOutlineFilled ?: ravenIcon("Filled.ErrorOutline") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        roundRect(11.1f, 7.2f, 12.9f, 13.2f, 0.8f)
        circle(12f, 16.1f, 1.15f)
    }
}.also { _errorOutlineFilled = it }
