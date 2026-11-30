package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Core Playback Controls (Outlined & Filled Pairs)
// =============================================================================

private var _playArrowOutlined: ImageVector? = null
internal fun ravenIconPlayArrowOutlined(): ImageVector = _playArrowOutlined ?: ravenIcon("Outlined.PlayArrow") {
    strokePath {
        moveTo(7.4f, 5.4f)
        quadTo(7.4f, 4.4f, 8.3f, 4.9f)
        lineTo(18.6f, 11.2f)
        quadTo(19.5f, 12f, 18.6f, 12.8f)
        lineTo(8.3f, 19.1f)
        quadTo(7.4f, 19.6f, 7.4f, 18.6f)
        close()
    }
}.also { _playArrowOutlined = it }

private var _playArrowFilled: ImageVector? = null
internal fun ravenIconPlayArrowFilled(): ImageVector = _playArrowFilled ?: ravenIcon("Filled.PlayArrow") {
    fillPath {
        moveTo(7f, 5.1f)
        quadTo(7f, 3.8f, 8.2f, 4.5f)
        lineTo(19.1f, 11.1f)
        quadTo(20.1f, 12f, 19.1f, 12.9f)
        lineTo(8.2f, 19.5f)
        quadTo(7f, 20.2f, 7f, 18.9f)
        close()
    }
}.also { _playArrowFilled = it }

private var _playCircleOutlined: ImageVector? = null
internal fun ravenIconPlayCircleOutlined(): ImageVector = _playCircleOutlined ?: ravenIcon("Outlined.PlayCircle") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(10.1f, 8.6f)
        lineTo(15.7f, 12f)
        lineTo(10.1f, 15.4f)
        close()
    }
}.also { _playCircleOutlined = it }

private var _playCircleFilled: ImageVector? = null
internal fun ravenIconPlayCircleFilled(): ImageVector = _playCircleFilled ?: ravenIcon("Filled.PlayCircle") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        moveTo(9.8f, 8.2f)
        lineTo(16.1f, 12f)
        lineTo(9.8f, 15.8f)
        close()
    }
}.also { _playCircleFilled = it }

private var _pauseOutlined: ImageVector? = null
internal fun ravenIconPauseOutlined(): ImageVector = _pauseOutlined ?: ravenIcon("Outlined.Pause") {
    strokePath {
        roundRect(6.2f, 4.8f, 10.1f, 19.2f, 1.3f)
        roundRect(13.9f, 4.8f, 17.8f, 19.2f, 1.3f)
    }
}.also { _pauseOutlined = it }

private var _pauseFilled: ImageVector? = null
internal fun ravenIconPauseFilled(): ImageVector = _pauseFilled ?: ravenIcon("Filled.Pause") {
    fillPath {
        roundRect(6f, 4.4f, 10.3f, 19.6f, 1.5f)
        roundRect(13.7f, 4.4f, 18f, 19.6f, 1.5f)
    }
}.also { _pauseFilled = it }

private var _stopCircleOutlined: ImageVector? = null
internal fun ravenIconStopCircleOutlined(): ImageVector = _stopCircleOutlined ?: ravenIcon("Outlined.StopCircle") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        roundRect(8.9f, 8.9f, 15.1f, 15.1f, 1.2f)
    }
}.also { _stopCircleOutlined = it }

private var _stopCircleFilled: ImageVector? = null
internal fun ravenIconStopCircleFilled(): ImageVector = _stopCircleFilled ?: ravenIcon("Filled.StopCircle") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        roundRect(8.7f, 8.7f, 15.3f, 15.3f, 1.3f)
    }
}.also { _stopCircleFilled = it }

private var _skipNextOutlined: ImageVector? = null
internal fun ravenIconSkipNextOutlined(): ImageVector = _skipNextOutlined ?: ravenIcon("Outlined.SkipNext") {
    strokePath {
        moveTo(5.6f, 6.1f)
        lineTo(14.5f, 12f)
        lineTo(5.6f, 17.9f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(18.2f, 5.8f, 18.2f, 18.2f)
    }
}.also { _skipNextOutlined = it }

private var _skipNextFilled: ImageVector? = null
internal fun ravenIconSkipNextFilled(): ImageVector = _skipNextFilled ?: ravenIcon("Filled.SkipNext") {
    fillPath {
        moveTo(5.2f, 5.8f)
        quadTo(5.2f, 4.9f, 6f, 5.4f)
        lineTo(15f, 11.4f)
        quadTo(15.7f, 12f, 15f, 12.6f)
        lineTo(6f, 18.6f)
        quadTo(5.2f, 19.1f, 5.2f, 18.2f)
        close()
        roundRect(16.7f, 5.2f, 19.2f, 18.8f, 1.1f)
    }
}.also { _skipNextFilled = it }

private var _skipPreviousOutlined: ImageVector? = null
internal fun ravenIconSkipPreviousOutlined(): ImageVector = _skipPreviousOutlined ?: ravenIcon("Outlined.SkipPrevious") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(5.8f, 5.8f, 5.8f, 18.2f)
    }
    strokePath {
        moveTo(18.4f, 6.1f)
        lineTo(9.5f, 12f)
        lineTo(18.4f, 17.9f)
        close()
    }
}.also { _skipPreviousOutlined = it }

private var _skipPreviousFilled: ImageVector? = null
internal fun ravenIconSkipPreviousFilled(): ImageVector = _skipPreviousFilled ?: ravenIcon("Filled.SkipPrevious") {
    fillPath {
        roundRect(4.8f, 5.2f, 7.3f, 18.8f, 1.1f)
        moveTo(18.8f, 5.8f)
        quadTo(18.8f, 4.9f, 18f, 5.4f)
        lineTo(9f, 11.4f)
        quadTo(8.3f, 12f, 9f, 12.6f)
        lineTo(18f, 18.6f)
        quadTo(18.8f, 19.1f, 18.8f, 18.2f)
        close()
    }
}.also { _skipPreviousFilled = it }

private var _fastForwardOutlined: ImageVector? = null
internal fun ravenIconFastForwardOutlined(): ImageVector = _fastForwardOutlined ?: ravenIcon("Outlined.FastForward") {
    strokePath {
        moveTo(3.8f, 6.8f)
        lineTo(11.3f, 12f)
        lineTo(3.8f, 17.2f)
        close()
        moveTo(12.7f, 6.8f)
        lineTo(20.2f, 12f)
        lineTo(12.7f, 17.2f)
        close()
    }
}.also { _fastForwardOutlined = it }

private var _fastForwardFilled: ImageVector? = null
internal fun ravenIconFastForwardFilled(): ImageVector = _fastForwardFilled ?: ravenIcon("Filled.FastForward") {
    fillPath {
        moveTo(3.5f, 6.4f)
        lineTo(11.6f, 12f)
        lineTo(3.5f, 17.6f)
        close()
        moveTo(12.4f, 6.4f)
        lineTo(20.5f, 12f)
        lineTo(12.4f, 17.6f)
        close()
    }
}.also { _fastForwardFilled = it }

private var _fastRewindOutlined: ImageVector? = null
internal fun ravenIconFastRewindOutlined(): ImageVector = _fastRewindOutlined ?: ravenIcon("Outlined.FastRewind") {
    strokePath {
        moveTo(11.3f, 6.8f)
        lineTo(3.8f, 12f)
        lineTo(11.3f, 17.2f)
        close()
        moveTo(20.2f, 6.8f)
        lineTo(12.7f, 12f)
        lineTo(20.2f, 17.2f)
        close()
    }
}.also { _fastRewindOutlined = it }

private var _fastRewindFilled: ImageVector? = null
internal fun ravenIconFastRewindFilled(): ImageVector = _fastRewindFilled ?: ravenIcon("Filled.FastRewind") {
    fillPath {
        moveTo(11.6f, 6.4f)
        lineTo(3.5f, 12f)
        lineTo(11.6f, 17.6f)
        close()
        moveTo(20.5f, 6.4f)
        lineTo(12.4f, 12f)
        lineTo(20.5f, 17.6f)
        close()
    }
}.also { _fastRewindFilled = it }

private var _forward10Outlined: ImageVector? = null
internal fun ravenIconForward10Outlined(): ImageVector = _forward10Outlined ?: ravenIcon("Outlined.Forward10") {
    strokePath {
        moveTo(12f, 5.5f)
        arcTo(7.2f, 7.2f, 0f, isMoreThanHalf = true, isPositiveArc = false, 19.2f, 12.7f)
        moveTo(12f, 5.5f)
        lineTo(16.2f, 5.5f)
        moveTo(13.6f, 2.9f)
        lineTo(16.5f, 5.5f)
        lineTo(13.6f, 8.1f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        // Crisp optical "10"
        line(9.3f, 10.6f, 9.3f, 15.2f)
        roundRect(11.8f, 10.6f, 15.1f, 15.2f, 1.4f)
    }
}.also { _forward10Outlined = it }

private var _forward10Filled: ImageVector? = null
internal fun ravenIconForward10Filled(): ImageVector = _forward10Filled ?: ravenIcon("Filled.Forward10") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(12f, 5.5f)
        arcTo(7.2f, 7.2f, 0f, isMoreThanHalf = true, isPositiveArc = false, 19.2f, 12.7f)
        moveTo(12f, 5.5f)
        lineTo(16.3f, 5.5f)
    }
    fillPath {
        moveTo(13.4f, 2.5f)
        lineTo(17.4f, 5.5f)
        lineTo(13.4f, 8.5f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.3f, 10.6f, 9.3f, 15.2f)
        roundRect(11.8f, 10.6f, 15.1f, 15.2f, 1.4f)
    }
}.also { _forward10Filled = it }

private var _replay10Outlined: ImageVector? = null
internal fun ravenIconReplay10Outlined(): ImageVector = _replay10Outlined ?: ravenIcon("Outlined.Replay10") {
    strokePath {
        moveTo(12f, 5.5f)
        arcTo(7.2f, 7.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.8f, 12.7f)
        moveTo(12f, 5.5f)
        lineTo(7.8f, 5.5f)
        moveTo(10.4f, 2.9f)
        lineTo(7.5f, 5.5f)
        lineTo(10.4f, 8.1f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.3f, 10.6f, 9.3f, 15.2f)
        roundRect(11.8f, 10.6f, 15.1f, 15.2f, 1.4f)
    }
}.also { _replay10Outlined = it }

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

private var _playlistPlayAutoMirrored: ImageVector? = null
internal fun ravenIconPlaylistPlayAutoMirrored(): ImageVector = _playlistPlayAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.PlaylistPlay",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.5f, 17.5f, 6.5f)
        line(3.8f, 11.2f, 17.5f, 11.2f)
        line(3.8f, 15.9f, 11.8f, 15.9f)
    }
    fillPath {
        moveTo(15f, 13.6f)
        lineTo(20.5f, 16.8f)
        lineTo(15f, 20f)
        close()
    }
}.also { _playlistPlayAutoMirrored = it }

private var _queueMusicAutoMirrored: ImageVector? = null
internal fun ravenIconQueueMusicAutoMirrored(): ImageVector = _queueMusicAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.QueueMusic",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.5f, 15.5f, 6.5f)
        line(3.8f, 11f, 15.5f, 11f)
        line(3.8f, 15.5f, 10.5f, 15.5f)
        circle(14.5f, 17.6f, 2.2f)
        moveTo(16.7f, 17.6f)
        lineTo(16.7f, 10.8f)
        lineTo(20.5f, 10f)
    }
}.also { _queueMusicAutoMirrored = it }
