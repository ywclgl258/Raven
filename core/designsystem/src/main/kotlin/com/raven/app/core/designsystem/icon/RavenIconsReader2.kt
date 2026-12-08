package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _photoLibraryFilled: ImageVector? = null
internal fun ravenIconPhotoLibraryFilled(): ImageVector = _photoLibraryFilled ?: ravenIcon("Filled.PhotoLibrary") {
    evenOddFillPath {
        roundRect(6.7f, 3.2f, 20.8f, 17.3f, 2.5f)
        circle(11.2f, 7.7f, 1.35f)
        moveTo(8.6f, 15.2f)
        lineTo(12f, 11f)
        lineTo(14.5f, 13.5f)
        lineTo(16.8f, 10.9f)
        lineTo(19.2f, 15.2f)
        close()
    }
    strokePath(strokeWidth = 1.9f) {
        moveTo(3.7f, 7.6f)
        lineTo(3.7f, 18.3f)
        quadTo(3.7f, 20.3f, 5.7f, 20.3f)
        lineTo(16.4f, 20.3f)
    }
}.also { _photoLibraryFilled = it }

private var _cropOutlined: ImageVector? = null
internal fun ravenIconCropOutlined(): ImageVector = _cropOutlined ?: ravenIcon("Outlined.Crop") {
    strokePath {
        moveTo(7.2f, 3.5f)
        lineTo(7.2f, 15.4f)
        quadTo(7.2f, 16.8f, 8.6f, 16.8f)
        lineTo(20.5f, 16.8f)
        moveTo(3.5f, 7.2f)
        lineTo(15.4f, 7.2f)
        quadTo(16.8f, 7.2f, 16.8f, 8.6f)
        lineTo(16.8f, 20.5f)
    }
}.also { _cropOutlined = it }

// =============================================================================
// Brightness, Contrast, Bedtime, Blur & Appearance
// =============================================================================

private var _brightness6Outlined: ImageVector? = null
internal fun ravenIconBrightness6Outlined(): ImageVector = _brightness6Outlined ?: ravenIcon("Outlined.Brightness6") {
    strokePath {
        circle(12f, 12f, 5f)
    }
    fillPath {
        moveTo(12f, 7f)
        arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12f, 17f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 2.8f, 12f, 4.4f)
        line(12f, 19.6f, 12f, 21.2f)
        line(2.8f, 12f, 4.4f, 12f)
        line(19.6f, 12f, 21.2f, 12f)
        line(5.5f, 5.5f, 6.7f, 6.7f)
        line(17.3f, 17.3f, 18.5f, 18.5f)
        line(18.5f, 5.5f, 17.3f, 6.7f)
        line(6.7f, 17.3f, 5.5f, 18.5f)
    }
}.also { _brightness6Outlined = it }

private var _brightnessHighOutlined: ImageVector? = null
internal fun ravenIconBrightnessHighOutlined(): ImageVector = _brightnessHighOutlined ?: ravenIcon("Outlined.BrightnessHigh") {
    strokePath { circle(12f, 12f, 4.6f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 2.8f, 12f, 4.8f)
        line(12f, 19.2f, 12f, 21.2f)
        line(2.8f, 12f, 4.8f, 12f)
        line(19.2f, 12f, 21.2f, 12f)
        line(5.5f, 5.5f, 6.9f, 6.9f)
        line(17.1f, 17.1f, 18.5f, 18.5f)
        line(18.5f, 5.5f, 17.1f, 6.9f)
        line(6.9f, 17.1f, 5.5f, 18.5f)
    }
}.also { _brightnessHighOutlined = it }

private var _brightnessHighFilled: ImageVector? = null
internal fun ravenIconBrightnessHighFilled(): ImageVector = _brightnessHighFilled ?: ravenIcon("Filled.BrightnessHigh") {
    fillPath { circle(12f, 12f, 5f) }
    strokePath {
        line(12f, 2.8f, 12f, 4.8f)
        line(12f, 19.2f, 12f, 21.2f)
        line(2.8f, 12f, 4.8f, 12f)
        line(19.2f, 12f, 21.2f, 12f)
        line(5.5f, 5.5f, 6.9f, 6.9f)
        line(17.1f, 17.1f, 18.5f, 18.5f)
        line(18.5f, 5.5f, 17.1f, 6.9f)
        line(6.9f, 17.1f, 5.5f, 18.5f)
    }
}.also { _brightnessHighFilled = it }

private var _brightnessMediumOutlined: ImageVector? = null
internal fun ravenIconBrightnessMediumOutlined(): ImageVector = _brightnessMediumOutlined ?: ravenIcon("Outlined.BrightnessMedium") {
    strokePath { circle(12f, 12f, 4.4f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 3.6f, 12f, 5.1f)
        line(12f, 18.9f, 12f, 20.4f)
        line(3.6f, 12f, 5.1f, 12f)
        line(18.9f, 12f, 20.4f, 12f)
        line(6.2f, 6.2f, 7.2f, 7.2f)
        line(16.8f, 16.8f, 17.8f, 17.8f)
        line(17.8f, 6.2f, 16.8f, 7.2f)
        line(7.2f, 16.8f, 6.2f, 17.8f)
    }
}.also { _brightnessMediumOutlined = it }

private var _brightnessLowOutlined: ImageVector? = null
internal fun ravenIconBrightnessLowOutlined(): ImageVector = _brightnessLowOutlined ?: ravenIcon("Outlined.BrightnessLow") {
    strokePath { circle(12f, 12f, 4.2f) }
    opticalDot(12f, 4.4f, 1f)
    opticalDot(12f, 19.6f, 1f)
    opticalDot(4.4f, 12f, 1f)
    opticalDot(19.6f, 12f, 1f)
    opticalDot(6.6f, 6.6f, 0.95f)
    opticalDot(17.4f, 17.4f, 0.95f)
    opticalDot(17.4f, 6.6f, 0.95f)
    opticalDot(6.6f, 17.4f, 0.95f)
}.also { _brightnessLowOutlined = it }

private var _contrastOutlined: ImageVector? = null
internal fun ravenIconContrastOutlined(): ImageVector = _contrastOutlined ?: ravenIcon("Outlined.Contrast") {
    strokePath { circle(12f, 12f, 8.75f) }
    fillPath {
        moveTo(12f, 3.25f)
        arcTo(8.75f, 8.75f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12f, 20.75f)
        close()
    }
}.also { _contrastOutlined = it }

private var _bedtimeOutlined: ImageVector? = null
internal fun ravenIconBedtimeOutlined(): ImageVector = _bedtimeOutlined ?: ravenIcon("Outlined.Bedtime") {
    strokePath {
        moveTo(19.6f, 14.8f)
        arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, 9.2f, 4.4f)
        arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 19.6f, 14.8f)
        close()
    }
}.also { _bedtimeOutlined = it }

private var _bedtimeFilled: ImageVector? = null
internal fun ravenIconBedtimeFilled(): ImageVector = _bedtimeFilled ?: ravenIcon("Filled.Bedtime") {
    fillPath {
        moveTo(20.1f, 14.9f)
        arcTo(8.6f, 8.6f, 0f, isMoreThanHalf = true, isPositiveArc = true, 9.1f, 3.9f)
        arcTo(6.9f, 6.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 20.1f, 14.9f)
        close()
    }
}.also { _bedtimeFilled = it }

private var _blurOnOutlined: ImageVector? = null
internal fun ravenIconBlurOnOutlined(): ImageVector = _blurOnOutlined ?: ravenIcon("Outlined.BlurOn") {
    // Precision concentric optical bokeh dot matrix
    opticalDot(10f, 10f, 1.35f)
    opticalDot(14f, 10f, 1.35f)
    opticalDot(10f, 14f, 1.35f)
    opticalDot(14f, 14f, 1.35f)
    opticalDot(6f, 10f, 1f)
    opticalDot(6f, 14f, 1f)
    opticalDot(18f, 10f, 1f)
    opticalDot(18f, 14f, 1f)
    opticalDot(10f, 6f, 1f)
    opticalDot(14f, 6f, 1f)
    opticalDot(10f, 18f, 1f)
    opticalDot(14f, 18f, 1f)
    opticalDot(6f, 6f, 0.75f)
    opticalDot(18f, 6f, 0.75f)
    opticalDot(6f, 18f, 0.75f)
    opticalDot(18f, 18f, 0.75f)
}.also { _blurOnOutlined = it }

// =============================================================================
// Gestures, Auto-Scroll, Translation, Orientation & Palette
// =============================================================================

private var _swipeOutlined: ImageVector? = null
internal fun ravenIconSwipeOutlined(): ImageVector = _swipeOutlined ?: ravenIcon("Outlined.Swipe") {
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(4.2f, 6.8f)
        quadTo(12f, 4.2f, 19.8f, 6.8f)
        moveTo(16.6f, 4.1f)
        lineTo(19.8f, 6.8f)
        lineTo(16.3f, 8.7f)
    }
    strokePath {
        moveTo(9.8f, 16.4f)
        lineTo(9.8f, 10.6f)
        arcTo(1.4f, 1.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12.6f, 10.6f)
        lineTo(12.6f, 13.6f)
        lineTo(16.8f, 14.5f)
        quadTo(18.6f, 14.9f, 18.2f, 16.8f)
        lineTo(17.4f, 19.6f)
        quadTo(17f, 20.6f, 15.8f, 20.6f)
        lineTo(10.6f, 20.6f)
        quadTo(9.3f, 20.6f, 8.5f, 19.6f)
        lineTo(6.3f, 16.8f)
        quadTo(5.6f, 15.9f, 6.4f, 15.1f)
        quadTo(7.2f, 14.3f, 8.2f, 15f)
        lineTo(9.8f, 16.4f)
    }
}.also { _swipeOutlined = it }

private var _touchAppOutlined: ImageVector? = null
internal fun ravenIconTouchAppOutlined(): ImageVector = _touchAppOutlined ?: ravenIcon("Outlined.TouchApp") {
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(7.5f, 9.2f)
        arcTo(4.5f, 4.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.5f, 9.2f)
    }
    strokePath {
        moveTo(10.4f, 16.2f)
        lineTo(10.4f, 9.2f)
        arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 13.4f, 9.2f)
        lineTo(13.4f, 13.2f)
        lineTo(17.4f, 14.2f)
        quadTo(19f, 14.6f, 18.6f, 16.4f)
        lineTo(17.8f, 19.4f)
        quadTo(17.4f, 20.5f, 16.2f, 20.5f)
        lineTo(11f, 20.5f)
        quadTo(9.7f, 20.5f, 8.9f, 19.4f)
        lineTo(6.8f, 16.6f)
        quadTo(6.1f, 15.7f, 7f, 14.9f)
        quadTo(7.8f, 14.2f, 8.7f, 14.9f)
        lineTo(10.4f, 16.2f)
    }
}.also { _touchAppOutlined = it }

private var _autoModeOutlined: ImageVector? = null
internal fun ravenIconAutoModeOutlined(): ImageVector = _autoModeOutlined ?: ravenIcon("Outlined.AutoMode") {
    strokePath {
        moveTo(19.6f, 9.6f)
        arcTo(8.1f, 8.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.2f, 6.4f)
        moveTo(4.4f, 14.4f)
        arcTo(8.1f, 8.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.8f, 17.6f)
        moveTo(16.6f, 9.4f)
        lineTo(19.8f, 9.8f)
        lineTo(20.1f, 6.6f)
        moveTo(7.4f, 14.6f)
        lineTo(4.2f, 14.2f)
        lineTo(3.9f, 17.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(10.3f, 9.4f)
        lineTo(14.9f, 12f)
        lineTo(10.3f, 14.6f)
        close()
    }
}.also { _autoModeOutlined = it }

