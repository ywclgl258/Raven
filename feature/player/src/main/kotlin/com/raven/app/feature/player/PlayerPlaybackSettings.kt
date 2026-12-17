package com.raven.app.feature.player

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.sameSelectionAs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import com.raven.app.core.model.PlayerGestureLimits

internal class PlayerPlaybackSettings(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val preferencesRepository: PreferencesRepository,
) {
    private val activeTarget = session.activeTarget
    private val localState = session.localState
    private val effectivePlaybackPrefs = session.effectivePlaybackPrefs
    private val latestAppSettings = session.latestAppSettings

    fun setSessionSpeed(speed: Float) {
        val clamped = speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                ui = it.ui.copy(
                    sessionUserSpeed = clamped,
                    isTemporarySpeedActive = false,
                    isTemporarySpeedLocked = false,
                ),
            )
        }
        playback.setPlaybackSpeed(clamped)
    }

    fun resetSessionSpeedToDefault() {
        val fallback = effectivePlaybackPrefs.value.defaultSpeed
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                ui = it.ui.copy(
                    sessionUserSpeed = null,
                    isTemporarySpeedActive = false,
                    isTemporarySpeedLocked = false,
                ),
            )
        }
        playback.setPlaybackSpeed(fallback)
    }

    fun startTemporarySpeed() {
        val tempSpeed = effectivePlaybackPrefs.value.longPressSpeed
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                ui = it.ui.copy(
                    isTemporarySpeedActive = true,
                    isTemporarySpeedLocked = false,
                    temporarySpeedValue = tempSpeed,
                ),
            )
        }
        playback.setPlaybackSpeed(tempSpeed)
    }

    fun updateTemporarySpeed(speed: Float) {
        val local = localState.value
        if (!local.ui.isTemporarySpeedActive) return
        val clamped = speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        if (abs(local.ui.temporarySpeedValue - clamped) < 0.01f) return
        localState.update { it.copy(ui = it.ui.copy(temporarySpeedValue = clamped)) }
        playback.setPlaybackSpeed(clamped)
    }

    fun lockTemporarySpeed() {
        val local = localState.value
        if (!local.ui.isTemporarySpeedActive || local.ui.isTemporarySpeedLocked) return
        localState.update { it.copy(ui = it.ui.copy(isTemporarySpeedLocked = true)) }
    }

    fun unlockTemporarySpeed() {
        val local = localState.value
        if (!local.ui.isTemporarySpeedActive && !local.ui.isTemporarySpeedLocked) return
        val restored = (local.ui.sessionUserSpeed ?: effectivePlaybackPrefs.value.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                ui = it.ui.copy(
                    isTemporarySpeedActive = false,
                    isTemporarySpeedLocked = false,
                ),
            )
        }
        playback.setPlaybackSpeed(restored)
    }

    fun stopTemporarySpeed() {
        val local = localState.value
        if (!local.ui.isTemporarySpeedActive || local.ui.isTemporarySpeedLocked) return
        val restored = (local.ui.sessionUserSpeed ?: effectivePlaybackPrefs.value.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update { it.copy(ui = it.ui.copy(isTemporarySpeedActive = false)) }
        playback.setPlaybackSpeed(restored)
    }

    fun setVolumeBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT)
        latestAppSettings.update { it.copy(volumeBoostPercent = clamped) }
        playback.setVolumeBoostPercent(clamped)
        session.scope.launch { preferencesRepository.playback.setVolumeBoostPercent(clamped) }
    }

    fun updateSubtitleAppearance(sizePercent: Int, bottomPercent: Int, strokeAlpha: Float) {
        val fontScale = (sizePercent / 100f).coerceIn(
            AppSettings.MIN_SUBTITLE_FONT_SCALE,
            AppSettings.MAX_SUBTITLE_FONT_SCALE,
        )
        val bottomFraction = (bottomPercent / 100f).coerceIn(
            AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        )
        val alpha = strokeAlpha.coerceIn(
            AppSettings.MIN_SUBTITLE_STROKE_ALPHA,
            AppSettings.MAX_SUBTITLE_STROKE_ALPHA,
        )
        latestAppSettings.update {
            it.copy(subtitleFontScale = fontScale, subtitleBottomMarginFraction = bottomFraction, subtitleStrokeAlpha = alpha)
        }
        session.scope.launch {
            preferencesRepository.playback.setSubtitleFontScale(fontScale)
            preferencesRepository.playback.setSubtitleBottomMarginFraction(bottomFraction)
            preferencesRepository.playback.setSubtitleStrokeAlpha(alpha)
        }
    }

    fun updateDefaultResizeMode(mode: VideoResizeMode) {
        latestAppSettings.update { it.copy(defaultResizeMode = mode.name) }
        session.scope.launch { preferencesRepository.playback.setDefaultResizeMode(mode.name) }
    }

    fun selectStream(stream: VideoStream, saveAsSiteDefault: Boolean) {
        val current = playback.state.value.currentStream
        if (current?.sameSelectionAs(stream) == true) return
        val label = stream.label.ifBlank { stream.quality }
        playback.switchStream(stream, preservePosition = true, notice = "已切换至 $label")
        playback.clearPendingDowngrade()
        localState.update {
            it.copy(
                activeDowngradePrompt = null,
                downgradePromptStreamUrl = null,
                downgradePromptRecoveredAtElapsedMs = null,
            )
        }
        if (saveAsSiteDefault) {
            val qualityKey = stream.quality.ifBlank { stream.label }
            updateSitePlaybackPreferences { it.copy(preferredQuality = qualityKey) }
        }
    }

    fun updateDefaultSpeedPreference(speed: Float) {
        val snapped = snapFloatToStep(speed, 0.25f, AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED)
        updateSitePlaybackPreferences { it.copy(defaultSpeed = snapped) }
    }

    fun updateLongPressSpeedPreference(speed: Float) {
        val snapped = snapFloatToStep(speed, 0.5f, 1.5f, PlayerSessionController.MAX_SPEED)
        updateSitePlaybackPreferences { it.copy(longPressSpeed = snapped) }
    }

    fun updateSeekStepSecondsPreference(seconds: Int) {
        val clamped = seconds.coerceIn(5, 60)
        updateSitePlaybackPreferences { it.copy(seekStepSeconds = clamped) }
    }

    fun updateGestureSensitivitySecondsPreference(seconds: Int) {
        val clamped = PlayerGestureLimits.clamp(seconds)
        updateSitePlaybackPreferences { it.copy(gestureSensitivitySeconds = clamped) }
    }

    fun updateAutoFullscreenPreference(enabled: Boolean) {
        updateSitePlaybackPreferences { it.copy(autoFullscreen = enabled) }
    }

    /** Seeds new series follows with this site's auto-download default (per-series toggle still wins). */
    fun updateAutoDownloadPreference(enabled: Boolean) {
        updateSitePlaybackPreferences { it.copy(autoDownload = enabled) }
    }

    fun resetSitePlaybackPreferences() {
        val siteId = activeTarget.value?.siteId ?: return
        session.scope.launch {
            preferencesRepository.playback.resetSitePlaybackPreferences(siteId)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已恢复该站点默认播放设置"))
        }
    }

    fun observeAppSettingsSync() {
        session.scope.launch {
            preferencesRepository.settings.collect { settings ->
                latestAppSettings.value = settings
                playback.setVolumeBoostPercent(settings.volumeBoostPercent)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeEffectiveSpeedSync() {
        session.scope.launch {
            val prefsFlow = activeTarget.flatMapLatest { target ->
                if (target == null) {
                    flowOf<Pair<SiteId?, PlaybackPreferences>>(null to PlaybackPreferences())
                } else {
                    preferencesRepository.playback.observeEffectivePlaybackPreferences(target.siteId)
                        .map { prefs -> target.siteId to prefs }
                }
            }
            val controlFlow = localState.map {
                Triple(it.ui.sessionUserSpeed, it.ui.isTemporarySpeedActive, it.ui.temporarySpeedValue)
            }.distinctUntilChanged()

            combine(prefsFlow, controlFlow) { (siteId, prefs), (sessionSpeed, isTemp, tempSpeed) ->
                if (siteId == null || siteId == activeTarget.value?.siteId) {
                    effectivePlaybackPrefs.value = prefs
                }
                val raw = when {
                    isTemp -> tempSpeed
                    sessionSpeed != null -> sessionSpeed
                    else -> prefs.defaultSpeed
                }
                raw.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
            }.distinctUntilChanged().collect { desiredSpeed ->
                if (abs(playback.state.value.playbackSpeed - desiredSpeed) > 0.001f) {
                    playback.setPlaybackSpeed(desiredSpeed)
                }
            }
        }
    }

    private fun updateSitePlaybackPreferences(transform: (PlaybackPreferences) -> PlaybackPreferences) {
        val siteId = activeTarget.value?.siteId ?: return
        val current = effectivePlaybackPrefs.value.copy(siteId = siteId)
        val updated = transform(current).copy(siteId = siteId)
        effectivePlaybackPrefs.value = updated
        session.scope.launch { preferencesRepository.playback.savePlaybackPreferences(updated) }
    }
}
