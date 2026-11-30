package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Cinema Display, Cast, Quality, Subtitles, Video & Microphone
// =============================================================================

private var _movieOutlined: ImageVector? = null
internal fun ravenIconMovieOutlined(): ImageVector = _movieOutlined ?: ravenIcon("Outlined.Movie") {
    strokePath {
        roundRect(3.5f, 5f, 20.5f, 19f, 2.2f)
        line(3.5f, 9.6f, 20.5f, 9.6f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(8.2f, 5f, 10.2f, 9.6f)
        line(13.8f, 5f, 15.8f, 9.6f)
    }
}.also { _movieOutlined = it }

private var _movieFilled: ImageVector? = null
internal fun ravenIconMovieFilled(): ImageVector = _movieFilled ?: ravenIcon("Filled.Movie") {
    evenOddFillPath {
        roundRect(3.2f, 4.8f, 20.8f, 19.2f, 2.4f)
        // Precision cinema clapperbar negative cut
        moveTo(4.6f, 9.2f)
        lineTo(19.4f, 9.2f)
        lineTo(19.4f, 10.6f)
        lineTo(4.6f, 10.6f)
        close()
        moveTo(7.4f, 5.2f)
        lineTo(9.2f, 5.2f)
        lineTo(10.8f, 9.2f)
        lineTo(9f, 9.2f)
        close()
        moveTo(13.2f, 5.2f)
        lineTo(15f, 5.2f)
        lineTo(16.6f, 9.2f)
        lineTo(14.8f, 9.2f)
        close()
    }
}.also { _movieFilled = it }

private var _graphicEqOutlined: ImageVector? = null
internal fun ravenIconGraphicEqOutlined(): ImageVector = _graphicEqOutlined ?: ravenIcon("Outlined.GraphicEq") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(4.5f, 10f, 4.5f, 14f)
        line(8.25f, 6.8f, 8.25f, 17.2f)
        line(12f, 4.2f, 12f, 19.8f)
        line(15.75f, 7.5f, 15.75f, 16.5f)
        line(19.5f, 10.2f, 19.5f, 13.8f)
    }
}.also { _graphicEqOutlined = it }

private var _micOutlined: ImageVector? = null
internal fun ravenIconMicOutlined(): ImageVector = _micOutlined ?: ravenIcon("Outlined.Mic") {
    strokePath {
        roundRect(8.8f, 3.6f, 15.2f, 13.4f, 3.2f)
        moveTo(6f, 11.4f)
        arcTo(6f, 6f, 0f, isMoreThanHalf = false, isPositiveArc = false, 18f, 11.4f)
        line(12f, 17.4f, 12f, 20.4f)
        line(8.8f, 20.4f, 15.2f, 20.4f)
    }
}.also { _micOutlined = it }

private var _micFilled: ImageVector? = null
internal fun ravenIconMicFilled(): ImageVector = _micFilled ?: ravenIcon("Filled.Mic") {
    fillPath {
        roundRect(8.4f, 3.2f, 15.6f, 13.8f, 3.6f)
    }
    strokePath {
        moveTo(5.8f, 11.4f)
        arcTo(6.2f, 6.2f, 0f, isMoreThanHalf = false, isPositiveArc = false, 18.2f, 11.4f)
        line(12f, 17.6f, 12f, 20.5f)
        line(8.8f, 20.5f, 15.2f, 20.5f)
    }
}.also { _micFilled = it }

private var _fullscreenOutlined: ImageVector? = null
internal fun ravenIconFullscreenOutlined(): ImageVector = _fullscreenOutlined ?: ravenIcon("Outlined.Fullscreen") {
    strokePath {
        moveTo(4.4f, 9.2f)
        lineTo(4.4f, 4.4f)
        lineTo(9.2f, 4.4f)
        moveTo(14.8f, 4.4f)
        lineTo(19.6f, 4.4f)
        lineTo(19.6f, 9.2f)
        moveTo(19.6f, 14.8f)
        lineTo(19.6f, 19.6f)
        lineTo(14.8f, 19.6f)
        moveTo(9.2f, 19.6f)
        lineTo(4.4f, 19.6f)
        lineTo(4.4f, 14.8f)
    }
}.also { _fullscreenOutlined = it }

private var _pictureInPictureAltOutlined: ImageVector? = null
internal fun ravenIconPictureInPictureAltOutlined(): ImageVector = _pictureInPictureAltOutlined ?: ravenIcon("Outlined.PictureInPictureAlt") {
    strokePath {
        roundRect(3.2f, 5f, 20.8f, 19f, 2.2f)
    }
    fillPath {
        roundRect(11.6f, 11.6f, 18.4f, 16.6f, 1.3f)
    }
}.also { _pictureInPictureAltOutlined = it }

private var _aspectRatioOutlined: ImageVector? = null
internal fun ravenIconAspectRatioOutlined(): ImageVector = _aspectRatioOutlined ?: ravenIcon("Outlined.AspectRatio") {
    strokePath {
        roundRect(3.2f, 5f, 20.8f, 19f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(6.6f, 11.5f)
        lineTo(6.6f, 8.2f)
        lineTo(9.9f, 8.2f)
        moveTo(17.4f, 12.5f)
        lineTo(17.4f, 15.8f)
        lineTo(14.1f, 15.8f)
    }
}.also { _aspectRatioOutlined = it }

private var _zoomOutMapOutlined: ImageVector? = null
internal fun ravenIconZoomOutMapOutlined(): ImageVector = _zoomOutMapOutlined ?: ravenIcon("Outlined.ZoomOutMap") {
    strokePath {
        // 4 diagonal expanding arrows
        line(4.5f, 4.5f, 9.5f, 9.5f)
        moveTo(4.5f, 8.5f)
        lineTo(4.5f, 4.5f)
        lineTo(8.5f, 4.5f)
        line(19.5f, 4.5f, 14.5f, 9.5f)
        moveTo(15.5f, 4.5f)
        lineTo(19.5f, 4.5f)
        lineTo(19.5f, 8.5f)
        line(4.5f, 19.5f, 9.5f, 14.5f)
        moveTo(8.5f, 19.5f)
        lineTo(4.5f, 19.5f)
        lineTo(4.5f, 15.5f)
        line(19.5f, 19.5f, 14.5f, 14.5f)
        moveTo(19.5f, 15.5f)
        lineTo(19.5f, 19.5f)
        lineTo(15.5f, 19.5f)
    }
}.also { _zoomOutMapOutlined = it }

private var _castOutlined: ImageVector? = null
internal fun ravenIconCastOutlined(): ImageVector = _castOutlined ?: ravenIcon("Outlined.Cast") {
    strokePath {
        moveTo(3.4f, 8.8f)
        lineTo(3.4f, 7f)
        quadTo(3.4f, 5.2f, 5.2f, 5.2f)
        lineTo(18.8f, 5.2f)
        quadTo(20.6f, 5.2f, 20.6f, 7f)
        lineTo(20.6f, 17f)
        quadTo(20.6f, 18.8f, 18.8f, 18.8f)
        lineTo(14.4f, 18.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(3.5f, 12.2f)
        arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 10.1f, 18.8f)
        moveTo(3.5f, 15.4f)
        arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.9f, 18.8f)
    }
    opticalDot(4f, 18.3f, 1f)
}.also { _castOutlined = it }

private var _castConnectedOutlined: ImageVector? = null
internal fun ravenIconCastConnectedOutlined(): ImageVector = _castConnectedOutlined ?: ravenIcon("Outlined.CastConnected") {
    strokePath {
        moveTo(3.4f, 8.8f)
        lineTo(3.4f, 7f)
        quadTo(3.4f, 5.2f, 5.2f, 5.2f)
        lineTo(18.8f, 5.2f)
        quadTo(20.6f, 5.2f, 20.6f, 7f)
        lineTo(20.6f, 17f)
        quadTo(20.6f, 18.8f, 18.8f, 18.8f)
        lineTo(14.4f, 18.8f)
    }
    fillPath {
        roundRect(6.5f, 8f, 17.5f, 15.6f, 1.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(3.5f, 12.2f)
        arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 10.1f, 18.8f)
        moveTo(3.5f, 15.4f)
        arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.9f, 18.8f)
    }
    opticalDot(4f, 18.3f, 1f)
}.also { _castConnectedOutlined = it }

private var _castConnectedFilled: ImageVector? = null
internal fun ravenIconCastConnectedFilled(): ImageVector = _castConnectedFilled ?: ravenIcon("Filled.CastConnected") {
    fillPath {
        moveTo(3.2f, 7f)
        quadTo(3.2f, 5f, 5.2f, 5f)
        lineTo(18.8f, 5f)
        quadTo(20.8f, 5f, 20.8f, 7f)
        lineTo(20.8f, 17f)
        quadTo(20.8f, 19f, 18.8f, 19f)
        lineTo(13.6f, 19f)
        arcTo(10.2f, 10.2f, 0f, isMoreThanHalf = false, isPositiveArc = false, 3.2f, 9f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(3.5f, 12.2f)
        arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 10.1f, 18.8f)
        moveTo(3.5f, 15.4f)
        arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.9f, 18.8f)
    }
    opticalDot(4f, 18.3f, 1.1f)
}.also { _castConnectedFilled = it }

private var _hdOutlined: ImageVector? = null
internal fun ravenIconHdOutlined(): ImageVector = _hdOutlined ?: ravenIcon("Outlined.Hd") {
    strokePath {
        roundRect(3.2f, 5.2f, 20.8f, 18.8f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        // H
        line(6.8f, 9.2f, 6.8f, 14.8f)
        line(10.4f, 9.2f, 10.4f, 14.8f)
        line(6.8f, 12f, 10.4f, 12f)
        // D
        moveTo(13.5f, 9.2f)
        lineTo(13.5f, 14.8f)
        lineTo(15.2f, 14.8f)
        arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 15.2f, 9.2f)
        close()
    }
}.also { _hdOutlined = it }

private var _hdFilled: ImageVector? = null
internal fun ravenIconHdFilled(): ImageVector = _hdFilled ?: ravenIcon("Filled.Hd") {
    evenOddFillPath {
        roundRect(3f, 5f, 21f, 19f, 2.4f)
        // Negative-space H cutout
        moveTo(6.4f, 8.8f)
        lineTo(7.9f, 8.8f)
        lineTo(7.9f, 11.2f)
        lineTo(9.9f, 11.2f)
        lineTo(9.9f, 8.8f)
        lineTo(11.4f, 8.8f)
        lineTo(11.4f, 15.2f)
        lineTo(9.9f, 15.2f)
        lineTo(9.9f, 12.6f)
        lineTo(7.9f, 12.6f)
        lineTo(7.9f, 15.2f)
        lineTo(6.4f, 15.2f)
        close()
        // Negative-space D cutout
        moveTo(13.2f, 8.8f)
        lineTo(15.6f, 8.8f)
        arcTo(3.2f, 3.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.6f, 15.2f)
        lineTo(13.2f, 15.2f)
        close()
        moveTo(14.7f, 10.2f)
        lineTo(14.7f, 13.8f)
        lineTo(15.6f, 13.8f)
        arcTo(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 15.6f, 10.2f)
        close()
    }
}.also { _hdFilled = it }

private var _highQualityOutlined: ImageVector? = null
internal fun ravenIconHighQualityOutlined(): ImageVector = _highQualityOutlined ?: ravenIcon("Outlined.HighQuality") {
    strokePath {
        roundRect(3.2f, 5.2f, 20.8f, 18.8f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        // H
        line(6.6f, 9.2f, 6.6f, 14.8f)
        line(10.2f, 9.2f, 10.2f, 14.8f)
        line(6.6f, 12f, 10.2f, 12f)
        // Q
        roundRect(13.1f, 9.2f, 17.3f, 14.6f, 1.9f)
        line(15.8f, 13.5f, 17.8f, 15.4f)
    }
}.also { _highQualityOutlined = it }

private var _highQualityFilled: ImageVector? = null
internal fun ravenIconHighQualityFilled(): ImageVector = _highQualityFilled ?: ravenIcon("Filled.HighQuality") {
    evenOddFillPath {
        roundRect(3f, 5f, 21f, 19f, 2.4f)
        moveTo(6.3f, 8.8f)
        lineTo(7.8f, 8.8f)
        lineTo(7.8f, 11.2f)
        lineTo(9.8f, 11.2f)
        lineTo(9.8f, 8.8f)
        lineTo(11.3f, 8.8f)
        lineTo(11.3f, 15.2f)
        lineTo(9.8f, 15.2f)
        lineTo(9.8f, 12.6f)
        lineTo(7.8f, 12.6f)
        lineTo(7.8f, 15.2f)
        lineTo(6.3f, 15.2f)
        close()
        roundRect(13f, 8.8f, 17.6f, 15.2f, 2f)
        roundRect(14.4f, 10.2f, 16.2f, 13.8f, 0.9f)
    }
}.also { _highQualityFilled = it }

private var _subtitlesOutlined: ImageVector? = null
internal fun ravenIconSubtitlesOutlined(): ImageVector = _subtitlesOutlined ?: ravenIcon("Outlined.Subtitles") {
    strokePath {
        roundRect(3.2f, 5.2f, 20.8f, 18.8f, 2.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(6.6f, 12.2f, 10f, 12.2f)
        line(12.8f, 12.2f, 17.4f, 12.2f)
        line(6.6f, 15.4f, 13.4f, 15.4f)
        line(15.8f, 15.4f, 17.4f, 15.4f)
    }
}.also { _subtitlesOutlined = it }

private var _subtitlesFilled: ImageVector? = null
internal fun ravenIconSubtitlesFilled(): ImageVector = _subtitlesFilled ?: ravenIcon("Filled.Subtitles") {
    evenOddFillPath {
        roundRect(3f, 5f, 21f, 19f, 2.4f)
        roundRect(6.2f, 11.4f, 10.2f, 13f, 0.7f)
        roundRect(12.2f, 11.4f, 17.8f, 13f, 0.7f)
        roundRect(6.2f, 14.6f, 13.6f, 16.2f, 0.7f)
        roundRect(15.4f, 14.6f, 17.8f, 16.2f, 0.7f)
    }
}.also { _subtitlesFilled = it }

private var _subtitlesOffOutlined: ImageVector? = null
internal fun ravenIconSubtitlesOffOutlined(): ImageVector = _subtitlesOffOutlined ?: ravenIcon("Outlined.SubtitlesOff") {
    strokePath {
        moveTo(8.5f, 5.2f)
        lineTo(18.6f, 5.2f)
        quadTo(20.8f, 5.2f, 20.8f, 7.4f)
        lineTo(20.8f, 16.4f)
        moveTo(17.5f, 18.8f)
        lineTo(5.4f, 18.8f)
        quadTo(3.2f, 18.8f, 3.2f, 16.6f)
        lineTo(3.2f, 7.4f)
        quadTo(3.2f, 6.2f, 4.1f, 5.6f)
        line(3.4f, 3.4f, 20.6f, 20.6f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(6.6f, 15.2f, 12.2f, 15.2f)
    }
}.also { _subtitlesOffOutlined = it }
