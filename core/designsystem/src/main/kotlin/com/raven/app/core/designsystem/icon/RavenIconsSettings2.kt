package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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
