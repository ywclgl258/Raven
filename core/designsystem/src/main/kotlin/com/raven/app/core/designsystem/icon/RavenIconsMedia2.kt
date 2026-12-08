package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _replay10Filled: ImageVector? = null
internal fun ravenIconReplay10Filled(): ImageVector = _replay10Filled ?: ravenIcon("Filled.Replay10") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(12f, 5.5f)
        arcTo(7.2f, 7.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.8f, 12.7f)
        moveTo(12f, 5.5f)
        lineTo(7.7f, 5.5f)
    }
    fillPath {
        moveTo(10.6f, 2.5f)
        lineTo(6.6f, 5.5f)
        lineTo(10.6f, 8.5f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.3f, 10.6f, 9.3f, 15.2f)
        roundRect(11.8f, 10.6f, 15.1f, 15.2f, 1.4f)
    }
}.also { _replay10Filled = it }

// =============================================================================
// Playback Modes, Speed & Audio
// =============================================================================

private var _repeatOutlined: ImageVector? = null
internal fun ravenIconRepeatOutlined(): ImageVector = _repeatOutlined ?: ravenIcon("Outlined.Repeat") {
    strokePath {
        moveTo(17f, 4.5f)
        lineTo(19.8f, 7.2f)
        lineTo(17f, 9.9f)
        moveTo(4.5f, 11.5f)
        lineTo(4.5f, 9.4f)
        quadTo(4.5f, 7.2f, 6.7f, 7.2f)
        lineTo(19.5f, 7.2f)
        moveTo(7f, 19.5f)
        lineTo(4.2f, 16.8f)
        lineTo(7f, 14.1f)
        moveTo(19.5f, 12.5f)
        lineTo(19.5f, 14.6f)
        quadTo(19.5f, 16.8f, 17.3f, 16.8f)
        lineTo(4.5f, 16.8f)
    }
}.also { _repeatOutlined = it }

private var _repeatOneOutlined: ImageVector? = null
internal fun ravenIconRepeatOneOutlined(): ImageVector = _repeatOneOutlined ?: ravenIcon("Outlined.RepeatOne") {
    strokePath {
        moveTo(17f, 4.5f)
        lineTo(19.8f, 7.2f)
        lineTo(17f, 9.9f)
        moveTo(4.5f, 11.5f)
        lineTo(4.5f, 9.4f)
        quadTo(4.5f, 7.2f, 6.7f, 7.2f)
        lineTo(19.5f, 7.2f)
        moveTo(7f, 19.5f)
        lineTo(4.2f, 16.8f)
        lineTo(7f, 14.1f)
        moveTo(19.5f, 12.5f)
        lineTo(19.5f, 14.6f)
        quadTo(19.5f, 16.8f, 17.3f, 16.8f)
        lineTo(4.5f, 16.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(11f, 10.6f)
        lineTo(12.2f, 9.8f)
        lineTo(12.2f, 14.2f)
    }
}.also { _repeatOneOutlined = it }

private var _shuffleOutlined: ImageVector? = null
internal fun ravenIconShuffleOutlined(): ImageVector = _shuffleOutlined ?: ravenIcon("Outlined.Shuffle") {
    strokePath {
        moveTo(16.6f, 4.8f)
        lineTo(19.8f, 7.4f)
        lineTo(16.6f, 10f)
        moveTo(4.2f, 16.6f)
        lineTo(7.4f, 16.6f)
        quadTo(9.2f, 16.6f, 10.4f, 14.8f)
        lineTo(13.6f, 9.2f)
        quadTo(14.8f, 7.4f, 16.6f, 7.4f)
        lineTo(19.5f, 7.4f)
        moveTo(16.6f, 14f)
        lineTo(19.8f, 16.6f)
        lineTo(16.6f, 19.2f)
        moveTo(4.2f, 7.4f)
        lineTo(7.4f, 7.4f)
        quadTo(9.2f, 7.4f, 10.3f, 9f)
        moveTo(13.7f, 15f)
        quadTo(14.8f, 16.6f, 16.6f, 16.6f)
        lineTo(19.5f, 16.6f)
    }
}.also { _shuffleOutlined = it }

private var _speedOutlined: ImageVector? = null
internal fun ravenIconSpeedOutlined(): ImageVector = _speedOutlined ?: ravenIcon("Outlined.Speed") {
    strokePath {
        moveTo(4.6f, 17.8f)
        arcTo(8.6f, 8.6f, 0f, isMoreThanHalf = true, isPositiveArc = true, 19.4f, 17.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 5.2f, 12f, 7f)
        line(6.4f, 8.2f, 7.6f, 9.4f)
    }
    strokePath {
        line(12f, 14.5f, 16.8f, 9.7f)
    }
    opticalDot(12f, 14.5f, 1.55f)
}.also { _speedOutlined = it }

private var _audiotrackOutlined: ImageVector? = null
internal fun ravenIconAudiotrackOutlined(): ImageVector = _audiotrackOutlined ?: ravenIcon("Outlined.Audiotrack") {
    strokePath {
        circle(9.2f, 17.2f, 2.8f)
        moveTo(12f, 17.2f)
        lineTo(12f, 5.2f)
        lineTo(18.5f, 4f)
        lineTo(18.5f, 7.8f)
        lineTo(12f, 9f)
    }
}.also { _audiotrackOutlined = it }

private var _audiotrackFilled: ImageVector? = null
internal fun ravenIconAudiotrackFilled(): ImageVector = _audiotrackFilled ?: ravenIcon("Filled.Audiotrack") {
    fillPath {
        circle(9.2f, 17.2f, 3.3f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(11.8f, 17.2f)
        lineTo(11.8f, 5.2f)
    }
    fillPath {
        moveTo(10.8f, 4.8f)
        lineTo(18.8f, 3.5f)
        lineTo(18.8f, 7.9f)
        lineTo(10.8f, 9.2f)
        close()
    }
}.also { _audiotrackFilled = it }

private var _headphonesOutlined: ImageVector? = null
internal fun ravenIconHeadphonesOutlined(): ImageVector = _headphonesOutlined ?: ravenIcon("Outlined.Headphones") {
    strokePath {
        moveTo(4.2f, 14.2f)
        lineTo(4.2f, 12f)
        arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19.8f, 12f)
        lineTo(19.8f, 14.2f)
        roundRect(3.8f, 13.4f, 7.6f, 19.6f, 1.8f)
        roundRect(16.4f, 13.4f, 20.2f, 19.6f, 1.8f)
    }
}.also { _headphonesOutlined = it }

private var _headphonesFilled: ImageVector? = null
internal fun ravenIconHeadphonesFilled(): ImageVector = _headphonesFilled ?: ravenIcon("Filled.Headphones") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(4.4f, 14.2f)
        lineTo(4.4f, 12f)
        arcTo(7.6f, 7.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19.6f, 12f)
        lineTo(19.6f, 14.2f)
    }
    fillPath {
        roundRect(3.4f, 13f, 8f, 20f, 2f)
        roundRect(16f, 13f, 20.6f, 20f, 2f)
    }
}.also { _headphonesFilled = it }

// =============================================================================
// AutoMirrored Volume & Playback Queues (autoMirror = true)
// =============================================================================

private var _volumeUpAutoMirrored: ImageVector? = null
internal fun ravenIconVolumeUpAutoMirrored(): ImageVector = _volumeUpAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.VolumeUp",
    autoMirror = true,
) {
    strokePath {
        moveTo(3.8f, 9.4f)
        lineTo(7.8f, 9.4f)
        lineTo(12.2f, 5.4f)
        lineTo(12.2f, 18.6f)
        lineTo(7.8f, 14.6f)
        lineTo(3.8f, 14.6f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(15.3f, 9.1f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.3f, 14.9f)
        moveTo(18f, 6.7f)
        arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 18f, 17.3f)
    }
}.also { _volumeUpAutoMirrored = it }

private var _volumeDownAutoMirrored: ImageVector? = null
internal fun ravenIconVolumeDownAutoMirrored(): ImageVector = _volumeDownAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.VolumeDown",
    autoMirror = true,
) {
    strokePath {
        moveTo(5.2f, 9.4f)
        lineTo(9.2f, 9.4f)
        lineTo(13.6f, 5.4f)
        lineTo(13.6f, 18.6f)
        lineTo(9.2f, 14.6f)
        lineTo(5.2f, 14.6f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(16.8f, 9.1f)
        arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.8f, 14.9f)
    }
}.also { _volumeDownAutoMirrored = it }

private var _volumeOffAutoMirrored: ImageVector? = null
internal fun ravenIconVolumeOffAutoMirrored(): ImageVector = _volumeOffAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.VolumeOff",
    autoMirror = true,
) {
    strokePath {
        moveTo(3.8f, 9.4f)
        lineTo(7.8f, 9.4f)
        lineTo(12.2f, 5.4f)
        lineTo(12.2f, 18.6f)
        lineTo(7.8f, 14.6f)
        lineTo(3.8f, 14.6f)
        close()
    }
    strokePath {
        line(15.6f, 9.4f, 20.4f, 14.6f)
        line(20.4f, 9.4f, 15.6f, 14.6f)
    }
}.also { _volumeOffAutoMirrored = it }

