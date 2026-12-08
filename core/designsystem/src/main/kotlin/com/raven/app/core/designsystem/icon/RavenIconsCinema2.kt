package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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
