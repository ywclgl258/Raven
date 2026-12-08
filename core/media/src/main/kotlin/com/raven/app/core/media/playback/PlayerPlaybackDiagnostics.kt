package com.raven.app.core.media.playback

/**
 * Immutable on-demand decode statistics snapshot for the player diagnostics HUD.
 *
 * Sampled from the live [androidx.media3.exoplayer.ExoPlayer] (video format / decoder counters /
 * buffered window) plus the app's media link-speed estimate. Values are only meaningful while a
 * video is attached; callers poll roughly once per second while the HUD is visible.
 */
data class PlayerPlaybackDiagnostics(
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 0f,
    val mimeType: String? = null,
    val codecs: String? = null,
    val droppedFrames: Int = 0,
    val bandwidthKbps: Int = 0,
    val bufferedMs: Long = 0L,
)
