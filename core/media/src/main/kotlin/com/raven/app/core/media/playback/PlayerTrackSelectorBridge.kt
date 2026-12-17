@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter

data class MediaTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String?,
    val selected: Boolean,
)

internal class NonDowngradingVideoTrackSelectionFactory(
    private val delegate: ExoTrackSelection.Factory = AdaptiveTrackSelection.Factory(),
) : ExoTrackSelection.Factory {
    override fun createTrackSelections(
        definitions: Array<out ExoTrackSelection.Definition?>,
        bandwidthMeter: BandwidthMeter,
        mediaPeriodId: MediaSource.MediaPeriodId,
        timeline: Timeline,
    ): Array<ExoTrackSelection?> {
        val results = delegate.createTrackSelections(definitions, bandwidthMeter, mediaPeriodId, timeline)
        for (index in definitions.indices) {
            val def = definitions[index] ?: continue
            if (def.tracks.isEmpty() || def.group.type != C.TRACK_TYPE_VIDEO) continue
            val best = def.tracks.maxByOrNull { trackIndex ->
                val format = def.group.getFormat(trackIndex)
                (format.height.coerceAtLeast(0).toLong() shl 32) or format.bitrate.coerceAtLeast(0).toLong()
            } ?: def.tracks[0]
            results[index] = FixedTrackSelection(def.group, best, def.type)
        }
        return results
    }
}

internal object PlayerTrackSelectorBridge {
    fun createSelector(context: Context): DefaultTrackSelector =
        DefaultTrackSelector(context, NonDowngradingVideoTrackSelectionFactory()).apply {
            parameters = buildUponParameters()
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .build()
        }

    fun select(player: Player, trackType: Int, groupIndex: Int, trackIndex: Int) {
        val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (group.type != trackType || trackIndex !in 0 until group.length) return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
    }

    fun clearSubtitleSelection(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    fun selectExternalSubtitle(player: Player, tracks: Tracks) {
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            val trackIndex = (0 until group.length).firstOrNull {
                group.getTrackFormat(it).id == EXTERNAL_SUBTITLE_TRACK_ID && group.isTrackSupported(it)
            } ?: return@forEachIndexed
            if (!group.isTrackSelected(trackIndex)) select(player, C.TRACK_TYPE_TEXT, groupIndex, trackIndex)
            return
        }
    }

    fun disableSubtitles(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun updateOptions(state: PlayerEngineState, tracks: Tracks, textTrackDisabled: Boolean): PlayerEngineState {
        val audio = ArrayList<MediaTrackOption>()
        val subtitles = ArrayList<MediaTrackOption>()
        tracks.groups.forEachIndexed { groupIndex, group ->
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> addOptions(audio, groupIndex, group, label = "音轨", enabled = true)
                C.TRACK_TYPE_TEXT -> addOptions(subtitles, groupIndex, group, label = "字幕", enabled = !textTrackDisabled)
            }
        }
        return state.copy(
            audioTracks = audio,
            subtitleTracks = subtitles,
            subtitlesEnabled = state.externalSubtitleSelected ||
                (!textTrackDisabled && subtitles.any(MediaTrackOption::selected)),
        )
    }

    private fun addOptions(
        destination: MutableList<MediaTrackOption>,
        groupIndex: Int,
        group: Tracks.Group,
        label: String,
        enabled: Boolean,
    ) {
        for (trackIndex in 0 until group.length) {
            if (!group.isTrackSupported(trackIndex)) continue
            val format = group.getTrackFormat(trackIndex)
            if (group.type == C.TRACK_TYPE_TEXT && format.id == EXTERNAL_SUBTITLE_TRACK_ID) continue
            destination += MediaTrackOption(
                groupIndex = groupIndex,
                trackIndex = trackIndex,
                label = format.label?.takeIf(String::isNotBlank)
                    ?: format.language?.takeIf(String::isNotBlank)
                    ?: "$label ${destination.size + 1}",
                language = format.language,
                selected = enabled && group.isTrackSelected(trackIndex),
            )
        }
    }

    fun hasUnsupportedUnselectedVideoTrack(tracks: Tracks, videoTrackDisabled: Boolean): Boolean {
        if (videoTrackDisabled) return false
        var hasVideoTracks = false
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            if (group.isSelected) return false
            hasVideoTracks = true
        }
        return hasVideoTracks
    }
}
