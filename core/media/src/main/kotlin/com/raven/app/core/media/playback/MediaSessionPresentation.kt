@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import com.raven.app.core.media.R

/**
 * Pure Kotlin button specification shared between video & audio Media3 `MediaSession` builders.
 */
internal data class MediaSessionButtonSpec(
    val icon: Int,
    val playerCommand: Int,
    val labelResId: Int,
)

/**
 * Pure Kotlin media notification/lockscreen presentation summary used to enforce privacy redaction.
 */
internal data class MediaSessionPresentationSpec(
    val title: String,
    val artist: String?,
    val artworkUriString: String?,
    val isRedacted: Boolean,
)

private val seekIcons = mapOf(
    5L to (CommandButton.ICON_SKIP_BACK_5 to CommandButton.ICON_SKIP_FORWARD_5),
    10L to (CommandButton.ICON_SKIP_BACK_10 to CommandButton.ICON_SKIP_FORWARD_10),
    15L to (CommandButton.ICON_SKIP_BACK_15 to CommandButton.ICON_SKIP_FORWARD_15),
    30L to (CommandButton.ICON_SKIP_BACK_30 to CommandButton.ICON_SKIP_FORWARD_30),
)

/** Maps supported seek increments to the matching Media3 skip icon. */
internal fun resolveSeekButtonIcon(incrementMs: Long, forward: Boolean): Int {
    val icons = seekIcons[incrementMs / 1_000L]
    return if (forward) icons?.second ?: CommandButton.ICON_SKIP_FORWARD
    else icons?.first ?: CommandButton.ICON_SKIP_BACK
}

internal fun buildAudioMediaButtonSpecs(
    seekBackMs: Long = AudioPlaybackController.SEEK_BACK_MS,
    seekForwardMs: Long = AudioPlaybackController.SEEK_FORWARD_MS,
): List<MediaSessionButtonSpec> = listOf(
    MediaSessionButtonSpec(
        icon = resolveSeekButtonIcon(seekBackMs, forward = false),
        playerCommand = Player.COMMAND_SEEK_BACK,
        labelResId = R.string.raven_playback_seek_back,
    ),
    MediaSessionButtonSpec(
        icon = resolveSeekButtonIcon(seekForwardMs, forward = true),
        playerCommand = Player.COMMAND_SEEK_FORWARD,
        labelResId = R.string.raven_playback_seek_forward,
    ),
)

internal fun buildVideoMediaButtonSpecs(): List<MediaSessionButtonSpec> = listOf(
    MediaSessionButtonSpec(
        icon = CommandButton.ICON_SKIP_BACK_5,
        playerCommand = Player.COMMAND_SEEK_BACK,
        labelResId = R.string.raven_playback_seek_back,
    ),
    MediaSessionButtonSpec(
        icon = CommandButton.ICON_SKIP_FORWARD_15,
        playerCommand = Player.COMMAND_SEEK_FORWARD,
        labelResId = R.string.raven_playback_seek_forward,
    ),
)

internal fun List<MediaSessionButtonSpec>.toCommandButtons(context: Context): List<CommandButton> = map { spec ->
    CommandButton.Builder(spec.icon)
        .setPlayerCommand(spec.playerCommand)
        .setDisplayName(context.getString(spec.labelResId))
        .build()
}

/**
 * Resolves the exact metadata fields exposed to Android system media controls & lockscreen.
 * When [redacted] is `true`, strips title, artist, and artwork URI completely so neither
 * MediaSession metadata nor [RavenMediaBitmapLoader] can leak private media.
 */
internal fun resolveMediaSessionPresentation(
    title: String,
    artist: String?,
    artworkUrl: String,
    privatePlaceholderTitle: String,
    redacted: Boolean,
): MediaSessionPresentationSpec {
    if (redacted) {
        return MediaSessionPresentationSpec(
            title = privatePlaceholderTitle,
            artist = null,
            artworkUriString = null,
            isRedacted = true,
        )
    }
    val safeArtwork = when (resolveArtworkUriTarget(artworkUrl)) {
        is ArtworkUriTarget.Remote,
        is ArtworkUriTarget.LocalFile,
        -> artworkUrl.trim()
        is ArtworkUriTarget.Rejected -> null
    }
    return MediaSessionPresentationSpec(
        title = title.ifBlank { privatePlaceholderTitle },
        artist = artist?.takeIf { it.isNotBlank() },
        artworkUriString = safeArtwork,
        isRedacted = false,
    )
}
