package com.raven.app.shared.player.state

import androidx.compose.runtime.Immutable
import com.raven.app.shared.bridge.port.VideoPlayerSnapshot
import com.raven.app.shared.player.model.IntroOutroSkipRule
import com.raven.app.shared.player.model.SkipSegmentKind

/** Immutable UI state rendered by [com.raven.app.shared.player.ui.PlayerScreen]. */
@Immutable
data class PlayerUiState(
    val title: String = "",
    val proxyStreamUrl: String? = null,
    val activeStreamId: String? = null,
    val playback: VideoPlayerSnapshot = VideoPlayerSnapshot(),
    val skipRule: IntroOutroSkipRule = IntroOutroSkipRule(),
    val activeSkipSegment: SkipSegmentKind? = null,
    val pendingAbStartMs: Long? = null,
    val hudVisible: Boolean = true,
    val optionsSheetOpen: Boolean = false,
    val subtitleSheetOpen: Boolean = false,
    val errorMessage: String? = null,
)
