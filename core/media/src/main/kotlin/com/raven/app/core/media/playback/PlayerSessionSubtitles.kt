package com.raven.app.core.media.playback

import android.net.Uri
import com.raven.app.core.model.SiteId

/** Track selection and external-subtitle controls for [PlayerSessionController]. */
fun PlayerSessionController.selectAudioTrack(groupIndex: Int, trackIndex: Int) =
    engine.selectAudioTrack(groupIndex, trackIndex)

fun PlayerSessionController.selectSubtitleTrack(groupIndex: Int, trackIndex: Int) =
    subtitles.selectSubtitleTrack(groupIndex, trackIndex)

fun PlayerSessionController.disableSubtitles() = subtitles.disableSubtitles()

fun PlayerSessionController.selectExternalSubtitle() = subtitles.selectExternalSubtitle()

suspend fun PlayerSessionController.loadExternalSubtitle(
    siteId: SiteId,
    mediaId: String,
    uri: Uri? = null,
    remember: Boolean = true,
): ExternalSubtitleLoadResult = subtitles.load(siteId, mediaId, uri, remember)

suspend fun PlayerSessionController.removeExternalSubtitle(siteId: SiteId, mediaId: String, forget: Boolean) =
    subtitles.remove(siteId, mediaId, forget)

