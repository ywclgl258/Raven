package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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

