package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.media.cast.LanCastManager
import com.raven.app.core.media.cast.LanCastSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Controls renderer discovery, playback handoff, and the lifetime of the active LAN relay. */
internal class PlayerCastController(
    private val castManager: LanCastManager?,
    private val scope: CoroutineScope,
    private val localState: MutableStateFlow<PlayerLocalState>,
    private val state: () -> PlayerUiState,
    private val currentStreamUrl: () -> String?,
    private val fallbackUrl: () -> String?,
    private val pausePlayback: () -> Unit,
    private val message: (String) -> Unit,
    private val currentSource: () -> LanCastSource?,
    private val onBeforeExternalLaunch: () -> Unit = {},
) {
    private var castJob: Job? = null
    private var stopJob: Job? = null
    private var activeCast: LanCastManager.Cast? = null

    fun discover() {
        val manager = castManager ?: return
        if (localState.value.ui.isScanningCast) return
        localState.update { it.copy(ui = it.ui.copy(isScanningCast = true)) }
        scope.launch {
            try {
                val found = manager.discoverDevices()
                localState.update { it.copy(ui = it.ui.copy(castDevices = found)) }
                if (found.isEmpty()) message("局域网内未发现 DLNA 投屏设备")
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                message("扫描投屏设备失败")
            } finally {
                localState.update { it.copy(ui = it.ui.copy(isScanningCast = false)) }
            }
        }
    }

    fun cast(device: LanCastDevice) {
        val manager = castManager ?: return
        val source = currentSource()
        if (source == null) {
            message("当前视频尚未就绪，暂时无法投屏")
            return
        }
        val title = state().title
        stop(showMessage = false)
        val pendingStop = stopJob
        val cast = manager.newCast(device, source, title)
        activeCast = cast
        castJob = scope.launch {
            pendingStop?.join()
            try {
                cast.play()
                pausePlayback()
                localState.update { it.copy(ui = it.ui.copy(activeCastDevice = device, castIsPlaying = true)) }
                message("已投屏至 ${device.friendlyName}")
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                cast.close()
                activeCast = null
                message("投屏至 ${device.friendlyName} 失败")
            }
        }
    }

    fun stop(showMessage: Boolean = true) {
        val cast = activeCast ?: return
        val pendingCast = castJob
        release()
        stopJob = scope.launch {
            pendingCast?.join()
            val notice = try {
                cast.stop()
                "已断开投屏"
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                RavenLog.w("PlayerCast", "Renderer did not confirm stop (${error.javaClass.simpleName})")
                "已关闭本地投屏，设备未确认停止播放"
            }
            if (showMessage) message(notice)
        }
    }

    fun release() {
        castJob?.cancel()
        castJob = null
        activeCast?.close()
        activeCast = null
        localState.update { it.copy(ui = it.ui.copy(activeCastDevice = null, castIsPlaying = false)) }
    }

    /** Pauses/resumes the renderer; the local player stays paused while casting. */
    fun toggleCastPlayback() {
        val cast = activeCast ?: return
        scope.launch {
            val notice = runCatching {
                if (localState.value.ui.castIsPlaying) cast.pause() else cast.resume()
            }.map { localState.update { it.copy(ui = it.ui.copy(castIsPlaying = !it.ui.castIsPlaying)) }; null }
                .getOrElse { it.message ?: "投屏控制失败" }
            if (notice != null) message(notice)
        }
    }

    fun seekCastTo(positionMs: Long) {
        val cast = activeCast ?: return
        scope.launch {
            runCatching { cast.seekTo(positionMs) }
                .onFailure { message(it.message ?: "投屏跳转失败") }
        }
    }

    fun setCastVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        localState.update { it.copy(ui = it.ui.copy(castVolumePercent = clamped)) }
        val cast = activeCast ?: return
        scope.launch {
            runCatching { cast.setVolume(clamped) }
                .onFailure { message(it.message ?: "投屏音量调整失败") }
        }
    }

    fun launchExternalPlayer(): Boolean {
        val manager = castManager ?: return false
        val streamUrl = currentStreamUrl()?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: fallbackUrl()?.takeIf { it.isNotBlank() }
            ?: return false
        // P1-V4: Pause in-app playback and suppress auto-PiP/background audio before handing off
        // to an external player so the two players never emit dual audio or pop PiP over each other.
        pausePlayback()
        onBeforeExternalLaunch()
        return manager.launchExternalPlayer(streamUrl)
    }
}
