package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _syncOutlined: ImageVector? = null
internal fun ravenIconSyncOutlined(): ImageVector = _syncOutlined ?: ravenIcon("Outlined.Sync") {
    strokePath {
        moveTo(19.2f, 8.8f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.2f, 6.2f)
        moveTo(19.2f, 4.8f)
        lineTo(19.2f, 8.8f)
        lineTo(15.2f, 8.8f)
        moveTo(4.8f, 15.2f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.8f, 17.8f)
        moveTo(4.8f, 19.2f)
        lineTo(4.8f, 15.2f)
        lineTo(8.8f, 15.2f)
    }
}.also { _syncOutlined = it }

private var _syncProblemOutlined: ImageVector? = null
internal fun ravenIconSyncProblemOutlined(): ImageVector = _syncProblemOutlined ?: ravenIcon("Outlined.SyncProblem") {
    strokePath {
        moveTo(19.2f, 8.8f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.8f, 5.8f)
        moveTo(19.2f, 4.8f)
        lineTo(19.2f, 8.8f)
        lineTo(15.2f, 8.8f)
        moveTo(4.8f, 15.2f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.2f, 18.2f)
        moveTo(4.8f, 19.2f)
        lineTo(4.8f, 15.2f)
        lineTo(8.8f, 15.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 8.6f, 12f, 12.6f)
    }
    opticalDot(12f, 15.4f, 0.95f)
}.also { _syncProblemOutlined = it }

private var _autoAwesomeOutlined: ImageVector? = null
internal fun ravenIconAutoAwesomeOutlined(): ImageVector = _autoAwesomeOutlined ?: ravenIcon("Outlined.AutoAwesome") {
    strokePath {
        // Sharp 4-point Raven feather star
        moveTo(10f, 4f)
        quadTo(10.6f, 9.4f, 16f, 10f)
        quadTo(10.6f, 10.6f, 10f, 16f)
        quadTo(9.4f, 10.6f, 4f, 10f)
        quadTo(9.4f, 9.4f, 10f, 4f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(17.8f, 14f)
        quadTo(18.1f, 16.9f, 20.8f, 17.2f)
        quadTo(18.1f, 17.5f, 17.8f, 20.2f)
        quadTo(17.5f, 17.5f, 14.8f, 17.2f)
        quadTo(17.5f, 16.9f, 17.8f, 14f)
        close()
    }
}.also { _autoAwesomeOutlined = it }

private var _autoAwesomeFilled: ImageVector? = null
internal fun ravenIconAutoAwesomeFilled(): ImageVector = _autoAwesomeFilled ?: ravenIcon("Filled.AutoAwesome") {
    fillPath {
        moveTo(10f, 3.2f)
        quadTo(10.8f, 9.2f, 16.8f, 10f)
        quadTo(10.8f, 10.8f, 10f, 16.8f)
        quadTo(9.2f, 10.8f, 3.2f, 10f)
        quadTo(9.2f, 9.2f, 10f, 3.2f)
        close()
        moveTo(17.8f, 13.4f)
        quadTo(18.2f, 16.8f, 21.4f, 17.2f)
        quadTo(18.2f, 17.6f, 17.8f, 20.8f)
        quadTo(17.4f, 17.6f, 14.2f, 17.2f)
        quadTo(17.4f, 16.8f, 17.8f, 13.4f)
        close()
    }
}.also { _autoAwesomeFilled = it }
