package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _cloudSyncOutlined: ImageVector? = null
internal fun ravenIconCloudSyncOutlined(): ImageVector = _cloudSyncOutlined ?: ravenIcon("Outlined.CloudSync") {
    strokePath {
        moveTo(7.2f, 16.4f)
        arcTo(3.9f, 3.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.7f, 8.8f)
        arcTo(5.6f, 5.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.6f, 9.7f)
        arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 18.4f, 16.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(10.2f, 14.8f)
        arcTo(2.9f, 2.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.6f, 14.2f)
        moveTo(14.8f, 12.2f)
        lineTo(14.8f, 14.4f)
        lineTo(12.6f, 14.4f)
        moveTo(14.2f, 18.6f)
        arcTo(2.9f, 2.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.8f, 19.2f)
        moveTo(9.6f, 21.2f)
        lineTo(9.6f, 19f)
        lineTo(11.8f, 19f)
    }
}.also { _cloudSyncOutlined = it }
