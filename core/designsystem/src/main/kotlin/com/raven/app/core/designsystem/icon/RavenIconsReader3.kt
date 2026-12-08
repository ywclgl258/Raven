package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _translateOutlined: ImageVector? = null
internal fun ravenIconTranslateOutlined(): ImageVector = _translateOutlined ?: ravenIcon("Outlined.Translate") {
    strokePath {
        line(4f, 6.8f, 13.8f, 6.8f)
        line(8.9f, 4.2f, 8.9f, 6.8f)
        moveTo(11.8f, 6.8f)
        curveTo(11.1f, 10.7f, 8.7f, 13.6f, 4.6f, 15.6f)
        moveTo(6.4f, 9.6f)
        curveTo(7.8f, 11.7f, 9.7f, 13.4f, 12.2f, 14.6f)
        // Latin "A"
        moveTo(13.2f, 19.8f)
        lineTo(16.4f, 11.2f)
        lineTo(19.6f, 19.8f)
        line(14.3f, 17.1f, 18.5f, 17.1f)
    }
}.also { _translateOutlined = it }

private var _screenLockPortraitOutlined: ImageVector? = null
internal fun ravenIconScreenLockPortraitOutlined(): ImageVector = _screenLockPortraitOutlined ?: ravenIcon("Outlined.ScreenLockPortrait") {
    strokePath {
        roundRect(6f, 2.8f, 18f, 21.2f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        roundRect(9.2f, 11.4f, 14.8f, 15.8f, 1.1f)
        moveTo(10.4f, 11.4f)
        lineTo(10.4f, 9.8f)
        arcTo(1.6f, 1.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 13.6f, 9.8f)
        lineTo(13.6f, 11.4f)
    }
    opticalDot(12f, 18.5f, 0.85f)
}.also { _screenLockPortraitOutlined = it }

private var _paletteOutlined: ImageVector? = null
internal fun ravenIconPaletteOutlined(): ImageVector = _paletteOutlined ?: ravenIcon("Outlined.Palette") {
    strokePath {
        moveTo(12f, 3.4f)
        curveTo(7.1f, 3.4f, 3.4f, 7.1f, 3.4f, 11.8f)
        curveTo(3.4f, 16.5f, 7.2f, 20.4f, 12.1f, 20.4f)
        curveTo(13.6f, 20.4f, 14.7f, 19.4f, 14.7f, 18.1f)
        curveTo(14.7f, 17.5f, 14.4f, 16.9f, 14.1f, 16.4f)
        curveTo(13.8f, 15.9f, 14.2f, 15.1f, 14.9f, 15.1f)
        lineTo(16.7f, 15.1f)
        curveTo(19.1f, 15.1f, 20.6f, 13.5f, 20.6f, 11.3f)
        curveTo(20.6f, 6.8f, 16.8f, 3.4f, 12f, 3.4f)
        close()
    }
    opticalDot(7.8f, 11.4f, 1.1f)
    opticalDot(9.6f, 7.9f, 1.1f)
    opticalDot(13.8f, 7.5f, 1.1f)
    opticalDot(16.8f, 10.4f, 1.1f)
}.also { _paletteOutlined = it }
