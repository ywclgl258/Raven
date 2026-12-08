package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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
