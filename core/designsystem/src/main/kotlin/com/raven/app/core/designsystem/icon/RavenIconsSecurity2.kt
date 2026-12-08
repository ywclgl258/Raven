package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _adminPanelSettingsOutlined: ImageVector? = null
internal fun ravenIconAdminPanelSettingsOutlined(): ImageVector = _adminPanelSettingsOutlined ?: ravenIcon("Outlined.AdminPanelSettings") {
    strokePath {
        circle(10f, 7.8f, 3.2f)
        moveTo(3.8f, 19.2f)
        curveTo(3.8f, 15.9f, 6.4f, 14f, 10f, 14f)
        curveTo(11f, 14f, 11.9f, 14.2f, 12.7f, 14.5f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(17.2f, 11.4f)
        lineTo(20.6f, 12.8f)
        lineTo(20.6f, 15.5f)
        curveTo(20.6f, 17.9f, 19.1f, 19.6f, 17.2f, 20.3f)
        curveTo(15.3f, 19.6f, 13.8f, 17.9f, 13.8f, 15.5f)
        lineTo(13.8f, 12.8f)
        close()
    }
}.also { _adminPanelSettingsOutlined = it }

private var _manageAccountsOutlined: ImageVector? = null
internal fun ravenIconManageAccountsOutlined(): ImageVector = _manageAccountsOutlined ?: ravenIcon("Outlined.ManageAccounts") {
    strokePath {
        circle(9.8f, 7.8f, 3.2f)
        moveTo(3.8f, 19.2f)
        curveTo(3.8f, 15.9f, 6.3f, 14f, 9.8f, 14f)
        curveTo(10.8f, 14f, 11.7f, 14.2f, 12.5f, 14.5f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        circle(17.2f, 16.2f, 2.3f)
        line(17.2f, 12.5f, 17.2f, 13.6f)
        line(17.2f, 18.8f, 17.2f, 19.9f)
        line(13.5f, 16.2f, 14.6f, 16.2f)
        line(19.8f, 16.2f, 20.9f, 16.2f)
    }
}.also { _manageAccountsOutlined = it }

private var _visibilityOutlined: ImageVector? = null
internal fun ravenIconVisibilityOutlined(): ImageVector = _visibilityOutlined ?: ravenIcon("Outlined.Visibility") {
    strokePath {
        moveTo(2.8f, 12f)
        curveTo(5.3f, 7.1f, 8.5f, 5.5f, 12f, 5.5f)
        curveTo(15.5f, 5.5f, 18.7f, 7.1f, 21.2f, 12f)
        curveTo(18.7f, 16.9f, 15.5f, 18.5f, 12f, 18.5f)
        curveTo(8.5f, 18.5f, 5.3f, 16.9f, 2.8f, 12f)
        close()
        circle(12f, 12f, 2.9f)
    }
}.also { _visibilityOutlined = it }

private var _visibilityFilled: ImageVector? = null
internal fun ravenIconVisibilityFilled(): ImageVector = _visibilityFilled ?: ravenIcon("Filled.Visibility") {
    evenOddFillPath {
        moveTo(2.4f, 12f)
        curveTo(5f, 6.8f, 8.3f, 5.1f, 12f, 5.1f)
        curveTo(15.7f, 5.1f, 19f, 6.8f, 21.6f, 12f)
        curveTo(19f, 17.2f, 15.7f, 18.9f, 12f, 18.9f)
        curveTo(8.3f, 18.9f, 5f, 17.2f, 2.4f, 12f)
        close()
        circle(12f, 12f, 3.6f)
    }
    opticalDot(12f, 12f, 1.8f)
}.also { _visibilityFilled = it }

private var _visibilityOffOutlined: ImageVector? = null
internal fun ravenIconVisibilityOffOutlined(): ImageVector = _visibilityOffOutlined ?: ravenIcon("Outlined.VisibilityOff") {
    strokePath {
        moveTo(10.1f, 5.8f)
        curveTo(10.7f, 5.6f, 11.4f, 5.5f, 12f, 5.5f)
        curveTo(15.5f, 5.5f, 18.7f, 7.1f, 21.2f, 12f)
        curveTo(20.4f, 13.6f, 19.4f, 14.9f, 18.3f, 15.9f)
        moveTo(14.8f, 17.9f)
        curveTo(13.9f, 18.3f, 13f, 18.5f, 12f, 18.5f)
        curveTo(8.5f, 18.5f, 5.3f, 16.9f, 2.8f, 12f)
        curveTo(3.9f, 9.8f, 5.3f, 8.2f, 7f, 7.1f)
        moveTo(9.9f, 9.9f)
        arcTo(2.9f, 2.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 14.1f, 14.1f)
        line(3.6f, 3.6f, 20.4f, 20.4f)
    }
}.also { _visibilityOffOutlined = it }

private var _visibilityOffFilled: ImageVector? = null
internal fun ravenIconVisibilityOffFilled(): ImageVector = _visibilityOffFilled ?: ravenIcon("Filled.VisibilityOff") {
    evenOddFillPath {
        moveTo(2.4f, 12f)
        curveTo(5f, 6.8f, 8.3f, 5.1f, 12f, 5.1f)
        curveTo(15.7f, 5.1f, 19f, 6.8f, 21.6f, 12f)
        curveTo(19f, 17.2f, 15.7f, 18.9f, 12f, 18.9f)
        curveTo(8.3f, 18.9f, 5f, 17.2f, 2.4f, 12f)
        close()
        circle(12f, 12f, 3.3f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(3.4f, 3.4f, 20.6f, 20.6f)
    }
}.also { _visibilityOffFilled = it }

private var _cookieOutlined: ImageVector? = null
internal fun ravenIconCookieOutlined(): ImageVector = _cookieOutlined ?: ravenIcon("Outlined.Cookie") {
    strokePath {
        moveTo(12f, 3.4f)
        arcTo(8.6f, 8.6f, 0f, isMoreThanHalf = true, isPositiveArc = false, 20.5f, 13.3f)
        arcTo(2.6f, 2.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.2f, 10.6f)
        arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.2f, 7.6f)
        arcTo(2.6f, 2.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12f, 3.4f)
        close()
    }
    opticalDot(8.8f, 9.6f, 1.1f)
    opticalDot(8.4f, 14.8f, 1.1f)
    opticalDot(13.6f, 15.4f, 1.1f)
    opticalDot(11.4f, 12.1f, 0.9f)
}.also { _cookieOutlined = it }
