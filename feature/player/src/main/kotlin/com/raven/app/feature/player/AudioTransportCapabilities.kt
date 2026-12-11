package com.raven.app.feature.player

/** 音声播放条的可用能力（快进快退、音轨切换）。 */
internal data class AudioTransportCapabilities(
    val canSeekBack: Boolean,
    val canSeekForward: Boolean,
    val multiTrack: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
)
