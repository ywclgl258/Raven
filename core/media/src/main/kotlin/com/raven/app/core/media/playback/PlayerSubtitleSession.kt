@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Owns the selected subtitle and rejects documents loaded for a superseded video. */
internal class PlayerSubtitleSession(
    private val documents: PlayerSubtitleDocuments,
    private val dispatchers: AppDispatchers,
    private val state: MutableStateFlow<PlayerEngineState>,
    private val player: () -> ExoPlayer?,
    private val generation: () -> Long,
    private val reloadVideo: () -> Boolean,
) {
    private var active: PlayerSubtitleDocument? = null
    private var mergeAllowed = true
    private val _externalSubtitle = MutableStateFlow<PlayerExternalSubtitle?>(null)
    val externalSubtitle = _externalSubtitle.asStateFlow()
    val documentForMerge: PlayerSubtitleDocument? get() = active.takeIf { mergeAllowed }

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        val exo = player() ?: return
        updateSelection(false)
        PlayerTrackSelectorBridge.select(exo, C.TRACK_TYPE_TEXT, groupIndex, trackIndex)
    }

    fun disableSubtitles() {
        updateSelection(false)
        player()?.let(PlayerTrackSelectorBridge::disableSubtitles)
    }

    fun selectExternalSubtitle() {
        val exo = player() ?: return
        if (active == null) return
        updateSelection(true)
        PlayerTrackSelectorBridge.clearSubtitleSelection(exo)
        PlayerTrackSelectorBridge.selectExternalSubtitle(exo, exo.currentTracks)
    }

    suspend fun load(siteId: SiteId, mediaId: String, uri: Uri?, remember: Boolean): ExternalSubtitleLoadResult {
        if (!hasCurrentMedia(siteId, mediaId) || (uri == null && active != null)) return ExternalSubtitleLoadResult.IGNORE
        val startGeneration = generation()
        val key = "${siteId.value}:$mediaId"
        val document = withContext(dispatchers.io) { readDocument(key, uri) } ?: return ExternalSubtitleLoadResult.IGNORE
        if (generation() != startGeneration || !hasCurrentMedia(siteId, mediaId)) return ExternalSubtitleLoadResult.IGNORE
        val loaded = document.getOrElse { error ->
            return if (error is UnsupportedSubtitleException && uri != null) {
                ExternalSubtitleLoadResult.UNSUPPORTED
            } else {
                ExternalSubtitleLoadResult.UNAVAILABLE
            }
        }
        active = loaded
        selectExternalSubtitle()
        if (uri == null || !remember) return ExternalSubtitleLoadResult.LOADED
        val saved = withContext(dispatchers.io) {
            tryMediaOperation("PlayerSubtitle", "Could not remember subtitle document") { documents.remember(key, uri) }
        } == true
        return if (saved) ExternalSubtitleLoadResult.LOADED else ExternalSubtitleLoadResult.SESSION_ONLY
    }

    private fun readDocument(key: String, uri: Uri?): Result<PlayerSubtitleDocument>? {
        val selected = uri ?: documents.rememberedUri(key) ?: return null
        return try {
            if (uri == null && !documents.hasReadGrant(selected)) throw SecurityException("Subtitle document grant has expired")
            Result.success(documents.read(selected))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (uri == null && (error is SecurityException || error is UnsupportedSubtitleException)) {
                documents.forget(key, selected)
            }
            if (error !is UnsupportedSubtitleException && error !is SecurityException) {
                RavenLog.w("PlayerSubtitle", "Could not read subtitle document", error)
            }
            Result.failure(error)
        }
    }

    suspend fun remove(siteId: SiteId, mediaId: String, forget: Boolean) {
        if (!hasCurrentMedia(siteId, mediaId) || active == null) return
        active = null
        clearPlayerSelection()
        updateSelection(false)
        if (forget) withContext(dispatchers.io) { documents.forget("${siteId.value}:$mediaId") }
    }

    fun allowMerge() {
        mergeAllowed = true
    }

    fun fallbackFromMerge(): Boolean {
        if (active == null || !mergeAllowed) return false
        mergeAllowed = false
        return reloadVideo()
    }

    fun reset() {
        clearPlayerSelection()
        active = null
        allowMerge()
        updateSelection(false)
    }

    fun release() {
        active = null
        _externalSubtitle.value = null
    }

    private fun hasCurrentMedia(siteId: SiteId, mediaId: String): Boolean {
        val snapshot = state.value
        return player() != null && snapshot.isInitialized && snapshot.siteId == siteId && snapshot.mediaId == mediaId
    }

    private fun clearPlayerSelection() {
        if (state.value.externalSubtitleSelected) player()?.let(PlayerTrackSelectorBridge::clearSubtitleSelection)
    }

    private fun updateSelection(selected: Boolean) {
        val exo = player()
        val textDisabled = exo?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        state.update {
            val updated = it.copy(externalSubtitleLabel = active?.subtitle?.label, externalSubtitleSelected = selected)
            if (exo == null) updated else PlayerTrackSelectorBridge.updateOptions(updated, exo.currentTracks, textDisabled)
        }
        _externalSubtitle.value = active?.subtitle?.takeIf { selected }
    }
}
