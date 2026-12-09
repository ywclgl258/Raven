@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.R
import com.raven.app.core.media.download.DownloadNotifications
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Owns the audio notification session and its privacy settings subscription. */
internal class AudioMediaSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settingsDataStore: SettingsDataStore,
    private val privateLibrary: PrivateLibraryAccess?,
    private val artworkBitmapLoader: BitmapLoader?,
) {
    var currentSession: MediaSession? = null
        private set
    private var sessionPlayer: BackgroundSessionPlayer? = null
    private var settingsJob: Job? = null
    private var safeCoverMode = false
    private var presentationSettings: AppSettings? = null
    private var serviceStartPending = false

    fun setSafeCoverMode(enabled: Boolean): Boolean {
        if (safeCoverMode == enabled) return false
        safeCoverMode = enabled
        if (enabled) (artworkBitmapLoader as? RavenMediaBitmapLoader)?.clearCache()
        return true
    }

    fun attach(
        exo: ExoPlayer,
        currentWork: () -> AudioWorkPlayback?,
        allowsPlayback: (AudioWorkPlayback) -> Boolean,
        stop: () -> Unit,
        refreshPresentation: () -> Unit,
        seekStepMs: Long = AudioPlaybackController.DEFAULT_SEEK_STEP_MS,
    ) {
        val bridge = BackgroundSessionPlayer(exo, context.getString(R.string.raven_private_media_title))
        sessionPlayer = bridge
        val builder = MediaSession.Builder(context, bridge)
            .setId("raven_audio_${System.identityHashCode(this)}")
            .setSessionActivity(buildAudioSessionActivity(context))
            .setMediaButtonPreferences(buildAudioMediaButtonSpecs(seekStepMs).toCommandButtons(context))
        (artworkBitmapLoader ?: resolveSharedMediaBitmapLoader())?.let { loader ->
            builder.setBitmapLoader(CacheBitmapLoader(loader))
        }
        currentSession = builder.build()
        settingsJob?.cancel()
        settingsJob = scope.launch {
            val settingsFlow = privateLibrary?.let { access ->
                combine(settingsDataStore.settings, access.observe()) { settings, _ -> settings }
            } ?: settingsDataStore.settings
            settingsFlow.collect { settings ->
                presentationSettings = settings
                val work = currentWork() ?: return@collect
                if (allowsPlayback(work)) refreshPresentation() else stop()
            }
        }
    }

    fun present(work: AudioWorkPlayback, trackIndex: Int) {
        val bridge = sessionPlayer ?: return
        if (redactPresentation(work)) {
            bridge.setPresentation(MediaMetadata.EMPTY, privateMetadata = true)
            return
        }
        val index = trackIndex.coerceIn(0, work.streams.lastIndex.coerceAtLeast(0))
        val trackTitle = work.trackLabels.getOrNull(index)?.takeIf { it.isNotBlank() } ?: work.title
        val artist = if (trackTitle == work.title) work.siteId.value else work.title
        val presentation = resolveMediaSessionPresentation(
            title = trackTitle,
            artist = artist,
            artworkUrl = work.coverUrl,
            privatePlaceholderTitle = context.getString(R.string.raven_private_media_title),
            redacted = false,
        )
        bridge.setPresentation(
            MediaMetadata.Builder()
                .setTitle(presentation.title)
                .setArtist(presentation.artist)
                .setArtworkUri(presentation.artworkUriString?.let(::playbackArtworkUri))
                .build(),
            privateMetadata = false,
        )
    }

    private fun redactPresentation(work: AudioWorkPlayback): Boolean {
        val settings = presentationSettings ?: return true
        return settingsDataStore.privacy.isIncognitoForSite(work.siteId) || settings.shouldRedactPlaybackMetadata(
            siteId = work.siteId,
            safeCoverMode = safeCoverMode,
            mediaHiddenByPrivateLibrary = privateLibrary != null &&
                privateLibrary.snapshot(includeUnlocked = false)?.allowsMedia(work.siteId, work.mediaId) != true,
            launcherDisguised = DownloadNotifications.isLauncherDisguised(context),
        )
    }

    fun startService() {
        if (serviceStartPending) return
        serviceStartPending = true
        try {
            context.startService(
                Intent(context, AudioPlaybackService::class.java)
                    .setAction(AudioPlaybackService.ACTION_START_AUDIO),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalStateException) {
            RavenLog.w("AudioPlayback", "Could not start audio service", error)
        } catch (error: SecurityException) {
            RavenLog.w("AudioPlayback", "Could not start audio service", error)
        } finally {
            serviceStartPending = false
        }
    }

    fun release() {
        settingsJob?.cancel()
        settingsJob = null
        presentationSettings = null
        sessionPlayer = null
        currentSession?.release()
        currentSession = null
    }

    /** Rebuilds notification seek buttons when the user changes the configured seek step. */
    fun updateSeekStep(seekStepMs: Long) {
        currentSession?.setMediaButtonPreferences(buildAudioMediaButtonSpecs(seekStepMs).toCommandButtons(context))
    }

    fun stopService() {
        context.stopService(Intent(context, AudioPlaybackService::class.java))
    }
}

private fun buildAudioSessionActivity(context: Context): PendingIntent {
    val launch = Intent(Intent.ACTION_MAIN)
        .setClassName(context.packageName, "com.raven.app.MainActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, true)
    return PendingIntent.getActivity(
        context,
        AudioPlaybackController.AUDIO_SESSION_ACTIVITY_REQUEST_CODE,
        launch,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Determines when playback metadata is hidden from notifications and the lockscreen. */
fun shouldRedactAudioNotification(
    appLockEnabled: Boolean,
    incognitoMode: Boolean,
    privacyScreenSecure: Boolean,
    safeCoverMode: Boolean,
    mediaHiddenByPrivateLibrary: Boolean = false,
    launcherDisguised: Boolean = false,
): Boolean = appLockEnabled || incognitoMode || privacyScreenSecure || safeCoverMode ||
    mediaHiddenByPrivateLibrary || launcherDisguised

internal fun AppSettings.shouldRedactPlaybackMetadata(
    siteId: SiteId?,
    safeCoverMode: Boolean = false,
    mediaHiddenByPrivateLibrary: Boolean = false,
    launcherDisguised: Boolean = false,
): Boolean = shouldRedactAudioNotification(
    appLockEnabled = appLockEnabled,
    incognitoMode = isIncognitoForSite(siteId),
    privacyScreenSecure = privacyScreenSecure,
    safeCoverMode = safeCoverMode,
    mediaHiddenByPrivateLibrary = mediaHiddenByPrivateLibrary,
    launcherDisguised = launcherDisguised,
)
