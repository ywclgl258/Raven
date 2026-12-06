package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Design System v3.1 Added Variants (4 icons completing the 193-base / 260-icon set)
// =============================================================================

private var _filterListFilled: ImageVector? = null
internal fun ravenIconFilterListFilled(): ImageVector = _filterListFilled ?: ravenIcon("Filled.FilterList") {
    fillPath {
        roundRect(3.4f, 5.4f, 20.6f, 8.2f, 1.4f)
        roundRect(6.2f, 10.6f, 17.8f, 13.4f, 1.4f)
        roundRect(9.2f, 15.8f, 14.8f, 18.6f, 1.4f)
    }
}.also { _filterListFilled = it }

private var _volumeUpFilled: ImageVector? = null
internal fun ravenIconVolumeUpFilled(): ImageVector = _volumeUpFilled ?: ravenIcon("Filled.VolumeUp") {
    fillPath {
        moveTo(3.5f, 9.0f)
        lineTo(7.8f, 9.0f)
        lineTo(12.6f, 4.8f)
        lineTo(12.6f, 19.2f)
        lineTo(7.8f, 15.0f)
        lineTo(3.5f, 15.0f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE) {
        moveTo(15.3f, 9.1f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.3f, 14.9f)
        moveTo(18.0f, 6.7f)
        arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 18.0f, 17.3f)
    }
}.also { _volumeUpFilled = it }

private var _radioButtonCheckedFilled: ImageVector? = null
internal fun ravenIconRadioButtonCheckedFilled(): ImageVector =
    _radioButtonCheckedFilled ?: ravenIcon("Filled.RadioButtonChecked") {
        strokePath {
            circle(12f, 12f, 8.5f)
        }
        fillPath {
            circle(12f, 12f, 4.6f)
        }
    }.also { _radioButtonCheckedFilled = it }

private var _downloadingOutlined: ImageVector? = null
internal fun ravenIconDownloadingOutlined(): ImageVector =
    _downloadingOutlined ?: ravenIcon("Outlined.Downloading") {
        strokePath {
            moveTo(16.25f, 4.64f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 7.75f, 4.64f)
            moveTo(10.6f, 3.62f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 13.4f, 3.62f)
        }
        strokePath(strokeWidth = RAVEN_STROKE_FINE) {
            line(12f, 7.8f, 12f, 15.6f)
            moveTo(8.8f, 12.6f)
            lineTo(12f, 15.8f)
            lineTo(15.2f, 12.6f)
        }
    }.also { _downloadingOutlined = it }
