package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Books, Reading Modes & Reader AutoMirrored Icons
// =============================================================================

private var _autoStoriesOutlined: ImageVector? = null
internal fun ravenIconAutoStoriesOutlined(): ImageVector = _autoStoriesOutlined ?: ravenIcon("Outlined.AutoStories") {
    strokePath {
        moveTo(12f, 6.2f)
        curveTo(9.8f, 4.7f, 6.6f, 4.4f, 3.6f, 5.2f)
        lineTo(3.6f, 18.2f)
        curveTo(6.6f, 17.4f, 9.8f, 17.8f, 12f, 19.4f)
        curveTo(14.2f, 17.8f, 17.4f, 17.4f, 20.4f, 18.2f)
        lineTo(20.4f, 5.2f)
        curveTo(17.4f, 4.4f, 14.2f, 4.7f, 12f, 6.2f)
        close()
        line(12f, 6.2f, 12f, 19.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(14.8f, 5.1f)
        lineTo(14.8f, 10.6f)
        lineTo(16.5f, 9.4f)
        lineTo(18.2f, 10.6f)
        lineTo(18.2f, 4.9f)
    }
}.also { _autoStoriesOutlined = it }

private var _autoStoriesFilled: ImageVector? = null
internal fun ravenIconAutoStoriesFilled(): ImageVector = _autoStoriesFilled ?: ravenIcon("Filled.AutoStories") {
    evenOddFillPath {
        moveTo(12f, 5.8f)
        curveTo(9.7f, 4.3f, 6.4f, 4f, 3.2f, 4.9f)
        lineTo(3.2f, 18.6f)
        curveTo(6.4f, 17.7f, 9.7f, 18.1f, 12f, 19.8f)
        curveTo(14.3f, 18.1f, 17.6f, 17.7f, 20.8f, 18.6f)
        lineTo(20.8f, 4.9f)
        curveTo(17.6f, 4f, 14.3f, 4.3f, 12f, 5.8f)
        close()
        // Spine negative slit + bookmark ribbon cutout
        roundRect(11.3f, 6.2f, 12.7f, 18.8f, 0.5f)
        moveTo(14.7f, 4.5f)
        lineTo(18.1f, 4.5f)
        lineTo(18.1f, 11.2f)
        lineTo(16.4f, 9.8f)
        lineTo(14.7f, 11.2f)
        close()
    }
}.also { _autoStoriesFilled = it }

private var _menuBookOutlined: ImageVector? = null
internal fun ravenIconMenuBookOutlined(): ImageVector = _menuBookOutlined ?: ravenIcon("Outlined.MenuBook") {
    strokePath {
        moveTo(12f, 6.4f)
        curveTo(9.8f, 4.9f, 6.6f, 4.6f, 3.5f, 5.4f)
        lineTo(3.5f, 18.4f)
        curveTo(6.6f, 17.6f, 9.8f, 18f, 12f, 19.6f)
        curveTo(14.2f, 18f, 17.4f, 17.6f, 20.5f, 18.4f)
        lineTo(20.5f, 5.4f)
        curveTo(17.4f, 4.6f, 14.2f, 4.9f, 12f, 6.4f)
        close()
        line(12f, 6.4f, 12f, 19.6f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(14.6f, 9.2f, 18.1f, 9.2f)
        line(14.6f, 12.2f, 18.1f, 12.2f)
        line(14.6f, 15.2f, 17.2f, 15.2f)
    }
}.also { _menuBookOutlined = it }

private var _menuBookFilled: ImageVector? = null
internal fun ravenIconMenuBookFilled(): ImageVector = _menuBookFilled ?: ravenIcon("Filled.MenuBook") {
    evenOddFillPath {
        moveTo(12f, 6f)
        curveTo(9.7f, 4.5f, 6.4f, 4.2f, 3.2f, 5.1f)
        lineTo(3.2f, 18.8f)
        curveTo(6.4f, 17.9f, 9.7f, 18.3f, 12f, 20f)
        curveTo(14.3f, 18.3f, 17.6f, 17.9f, 20.8f, 18.8f)
        lineTo(20.8f, 5.1f)
        curveTo(17.6f, 4.2f, 14.3f, 4.5f, 12f, 6f)
        close()
        roundRect(11.3f, 6.4f, 12.7f, 19f, 0.5f)
        roundRect(14.4f, 8.6f, 18.4f, 10f, 0.6f)
        roundRect(14.4f, 11.6f, 18.4f, 13f, 0.6f)
        roundRect(14.4f, 14.6f, 17.4f, 16f, 0.6f)
    }
}.also { _menuBookFilled = it }

private var _menuBookAutoMirrored: ImageVector? = null
internal fun ravenIconMenuBookAutoMirrored(): ImageVector = _menuBookAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.MenuBook",
    autoMirror = true,
) {
    strokePath {
        moveTo(12f, 6.4f)
        curveTo(9.8f, 4.9f, 6.6f, 4.6f, 3.5f, 5.4f)
        lineTo(3.5f, 18.4f)
        curveTo(6.6f, 17.6f, 9.8f, 18f, 12f, 19.6f)
        curveTo(14.2f, 18f, 17.4f, 17.6f, 20.5f, 18.4f)
        lineTo(20.5f, 5.4f)
        curveTo(17.4f, 4.6f, 14.2f, 4.9f, 12f, 6.4f)
        close()
        line(12f, 6.4f, 12f, 19.6f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(14.6f, 9.2f, 18.1f, 9.2f)
        line(14.6f, 12.2f, 18.1f, 12.2f)
        line(14.6f, 15.2f, 17.2f, 15.2f)
    }
}.also { _menuBookAutoMirrored = it }

private var _chromeReaderModeAutoMirrored: ImageVector? = null
internal fun ravenIconChromeReaderModeAutoMirrored(): ImageVector = _chromeReaderModeAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.ChromeReaderMode",
    autoMirror = true,
) {
    strokePath {
        roundRect(3.2f, 5f, 20.8f, 19f, 2.2f)
        line(11.6f, 5f, 11.6f, 19f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(14.4f, 9.2f, 18.2f, 9.2f)
        line(14.4f, 12.2f, 18.2f, 12.2f)
        line(14.4f, 15.2f, 17.2f, 15.2f)
    }
}.also { _chromeReaderModeAutoMirrored = it }

// =============================================================================
// Images, Gallery & Cropping
// =============================================================================

private var _imageOutlined: ImageVector? = null
internal fun ravenIconImageOutlined(): ImageVector = _imageOutlined ?: ravenIcon("Outlined.Image") {
    strokePath {
        roundRect(3.8f, 4.2f, 20.2f, 19.8f, 2.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(5f, 17.6f)
        lineTo(9.4f, 12.5f)
        lineTo(13f, 15.8f)
        lineTo(15.9f, 12.3f)
        lineTo(19.4f, 17.6f)
    }
    opticalDot(8.7f, 8.8f, 1.35f)
}.also { _imageOutlined = it }

private var _brokenImageOutlined: ImageVector? = null
internal fun ravenIconBrokenImageOutlined(): ImageVector = _brokenImageOutlined ?: ravenIcon("Outlined.BrokenImage") {
    strokePath {
        moveTo(3.8f, 13.4f)
        lineTo(3.8f, 6.4f)
        quadTo(3.8f, 4.2f, 6f, 4.2f)
        lineTo(18f, 4.2f)
        quadTo(20.2f, 4.2f, 20.2f, 6.4f)
        lineTo(20.2f, 11.8f)
        lineTo(16.6f, 10.2f)
        lineTo(13.2f, 13.8f)
        lineTo(9.8f, 10.4f)
        lineTo(6.6f, 13.6f)
        close()
        moveTo(3.8f, 16.2f)
        lineTo(6.6f, 16.2f)
        lineTo(9.8f, 13.2f)
        lineTo(13.2f, 16.6f)
        lineTo(16.6f, 13.2f)
        lineTo(20.2f, 14.8f)
        lineTo(20.2f, 17.6f)
        quadTo(20.2f, 19.8f, 18f, 19.8f)
        lineTo(6f, 19.8f)
        quadTo(3.8f, 19.8f, 3.8f, 17.6f)
        close()
    }
}.also { _brokenImageOutlined = it }

private var _imageSearchOutlined: ImageVector? = null
internal fun ravenIconImageSearchOutlined(): ImageVector = _imageSearchOutlined ?: ravenIcon("Outlined.ImageSearch") {
    strokePath {
        moveTo(19.6f, 13.2f)
        lineTo(19.6f, 17.6f)
        quadTo(19.6f, 19.8f, 17.4f, 19.8f)
        lineTo(6f, 19.8f)
        quadTo(3.8f, 19.8f, 3.8f, 17.6f)
        lineTo(3.8f, 6.4f)
        quadTo(3.8f, 4.2f, 6f, 4.2f)
        lineTo(11f, 4.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(5f, 17.6f)
        lineTo(9.2f, 13.2f)
        lineTo(12.4f, 16f)
        lineTo(14.8f, 13.6f)
        lineTo(18.2f, 17.6f)
    }
    strokePath {
        circle(16.2f, 7.6f, 3.1f)
        line(18.5f, 9.9f, 20.8f, 12.2f)
    }
}.also { _imageSearchOutlined = it }

private var _collectionsOutlined: ImageVector? = null
internal fun ravenIconCollectionsOutlined(): ImageVector = _collectionsOutlined ?: ravenIcon("Outlined.Collections") {
    strokePath {
        roundRect(7f, 3.8f, 20.2f, 17f, 2.2f)
        moveTo(3.8f, 7.8f)
        lineTo(3.8f, 18.2f)
        quadTo(3.8f, 20.2f, 5.8f, 20.2f)
        lineTo(16.4f, 20.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(8.4f, 14.8f)
        lineTo(11.6f, 11.2f)
        lineTo(14.3f, 13.6f)
        lineTo(16.4f, 11.2f)
        lineTo(19f, 14.8f)
    }
    opticalDot(11.2f, 7.8f, 1.15f)
}.also { _collectionsOutlined = it }

private var _photoLibraryOutlined: ImageVector? = null
internal fun ravenIconPhotoLibraryOutlined(): ImageVector = _photoLibraryOutlined ?: ravenIcon("Outlined.PhotoLibrary") {
    strokePath {
        roundRect(7.1f, 3.7f, 20.3f, 16.9f, 2.3f)
        moveTo(3.8f, 7.8f)
        lineTo(3.8f, 18.2f)
        quadTo(3.8f, 20.2f, 5.8f, 20.2f)
        lineTo(16.2f, 20.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(8.5f, 14.7f)
        lineTo(11.9f, 10.9f)
        lineTo(14.5f, 13.4f)
        lineTo(16.7f, 10.9f)
        lineTo(19.1f, 14.7f)
    }
    opticalDot(11.1f, 7.7f, 1.1f)
}.also { _photoLibraryOutlined = it }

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
