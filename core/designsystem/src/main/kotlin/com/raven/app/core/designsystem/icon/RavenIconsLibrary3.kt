package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _listAutoMirrored: ImageVector? = null
internal fun ravenIconListAutoMirrored(): ImageVector = _listAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.List",
    autoMirror = true,
) {
    opticalDot(5.2f, 7f, 1.15f)
    opticalDot(5.2f, 12f, 1.15f)
    opticalDot(5.2f, 17f, 1.15f)
    strokePath {
        line(9f, 7f, 19.8f, 7f)
        line(9f, 12f, 19.8f, 12f)
        line(9f, 17f, 19.8f, 17f)
    }
}.also { _listAutoMirrored = it }

private var _playlistAddAutoMirrored: ImageVector? = null
internal fun ravenIconPlaylistAddAutoMirrored(): ImageVector = _playlistAddAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.PlaylistAdd",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.8f, 16.5f, 6.8f)
        line(3.8f, 11.4f, 16.5f, 11.4f)
        line(3.8f, 16f, 11.5f, 16f)
        line(17.2f, 13.4f, 17.2f, 19.6f)
        line(14.1f, 16.5f, 20.3f, 16.5f)
    }
}.also { _playlistAddAutoMirrored = it }

private var _playlistAddCheckAutoMirrored: ImageVector? = null
internal fun ravenIconPlaylistAddCheckAutoMirrored(): ImageVector = _playlistAddCheckAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.PlaylistAddCheck",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.8f, 16.5f, 6.8f)
        line(3.8f, 11.4f, 16.5f, 11.4f)
        line(3.8f, 16f, 10.6f, 16f)
        moveTo(13.2f, 16.6f)
        lineTo(15.6f, 19f)
        lineTo(20.4f, 14f)
    }
}.also { _playlistAddCheckAutoMirrored = it }

private var _sortAutoMirrored: ImageVector? = null
internal fun ravenIconSortAutoMirrored(): ImageVector = _sortAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.Sort",
    autoMirror = true,
) {
    strokePath {
        line(4f, 6.8f, 20f, 6.8f)
        line(4f, 12f, 15.2f, 12f)
        line(4f, 17.2f, 10.4f, 17.2f)
    }
}.also { _sortAutoMirrored = it }
