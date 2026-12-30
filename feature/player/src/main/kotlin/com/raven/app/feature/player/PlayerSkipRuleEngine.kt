package com.raven.app.feature.player

import androidx.compose.runtime.Immutable
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.VideoDetail

/**
 * Kind of active local intro/outro skip prompt shown on the player viewport.
 */
enum class SkipPromptKind {
    INTRO,
    OUTRO,
}

/**
 * Active skip prompt evaluated from a local [SeriesSkipRule] against live playback position.
 */
@Immutable
data class ActiveSkipPrompt(
    val kind: SkipPromptKind,
    val targetPositionMs: Long,
    val remainingMs: Long,
    val autoSkip: Boolean,
) {
    val label: String
        get() = when (kind) {
            SkipPromptKind.INTRO -> {
                val secs = ((remainingMs.coerceAtLeast(0L) + 999L) / 1_000L).toInt()
                if (secs > 0) "跳过片头 (${secs}s)" else "跳过片头"
            }
            SkipPromptKind.OUTRO -> "跳过片尾"
        }
}

/**
 * Pure local offline intro/outro skip rule engine (zero network calls, never triggers fullscreen).
 *
 * Groups episodes of the same series by normalizing common episode suffixes from the video title,
 * falling back to `mediaId` for standalone clips.
 */
object PlayerSkipRuleEngine {

    /**
     * Resolves a stable local `seriesKey` for `(mediaId, title, detail)`.
     */
    fun resolveSeriesKey(
        mediaId: String,
        title: String,
        detail: VideoDetail? = null,
    ): String {
        val explicitSeries = detail?.item?.extra?.get("seriesId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: detail?.item?.extra?.get("seriesKey")?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val rawTitle = detail?.item?.title?.takeIf { it.isNotBlank() } ?: title
        return checkNotNull(RustParsers.request(731, {
            text("SERIES_KEY")
            text(mediaId)
            text(rawTitle)
            text(explicitSeries)
        }) { text() }) { "Rust player series key (op 731) unavailable" }
    }

    /**
     * Evaluates whether [positionMs] falls inside the intro or outro skip window of [rule].
     */
    fun evaluatePrompt(
        rule: SeriesSkipRule?,
        positionMs: Long,
        durationMs: Long,
        introDismissed: Boolean = false,
        outroDismissed: Boolean = false,
    ): ActiveSkipPrompt? = checkNotNull(RustParsers.request(731, {
        text("SKIP_PROMPT")
        flag(rule != null)
        long(rule?.introStartMs ?: 0L)
        long(rule?.introEndMs ?: 0L)
        long(rule?.outroStartMs ?: 0L)
        flag(rule?.autoSkip == true)
        long(positionMs)
        long(durationMs)
        flag(introDismissed)
        flag(outroDismissed)
    }) {
        when (int()) {
            0 -> SkipPromptDecision(null)
            1 -> SkipPromptDecision(ActiveSkipPrompt(SkipPromptKind.INTRO, long(), long(), flag()))
            2 -> SkipPromptDecision(ActiveSkipPrompt(SkipPromptKind.OUTRO, long(), long(), flag()))
            else -> throw IllegalArgumentException("Unknown skip prompt kind")
        }
    }) { "Rust player skip prompt (op 731) unavailable" }.prompt

    private class SkipPromptDecision(val prompt: ActiveSkipPrompt?)
}
