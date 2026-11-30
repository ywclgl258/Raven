package com.raven.app.feature.player

import androidx.compose.runtime.Immutable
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

    // All literal `}` and `]` are explicitly escaped per AGENTS.md ART ICU regex redline.
    private val EPISODE_SUFFIX_REGEX = Regex(
        pattern = """(?i)[\s\-_]*(\[?(?:ep|episode|e|vol|part|pt)\.?\s*\d{1,4}\]?|第\s*\d{1,4}\s*[话話集期部卷回]|#\d{1,4}|\(\d{1,4}\)|\[\d{1,4}\]|\s+\d{1,3})\s*$""",
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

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
        if (explicitSeries != null) return explicitSeries.lowercase()

        val rawTitle = detail?.item?.title?.takeIf { it.isNotBlank() } ?: title
        val cleaned = rawTitle
            .replace(EPISODE_SUFFIX_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .lowercase()
        return if (cleaned.length >= 2 && cleaned != mediaId.trim().lowercase()) {
            cleaned.take(96)
        } else {
            mediaId.trim().ifEmpty { "default" }
        }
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
    ): ActiveSkipPrompt? {
        if (rule == null || positionMs < 0L) return null

        // 1. Intro window: [introStartMs, introEndMs)
        if (!introDismissed &&
            rule.introEndMs > rule.introStartMs &&
            positionMs >= rule.introStartMs &&
            positionMs < rule.introEndMs - 500L &&
            (durationMs <= 0L || rule.introEndMs < durationMs)
        ) {
            val remaining = (rule.introEndMs - positionMs).coerceAtLeast(0L)
            return ActiveSkipPrompt(
                kind = SkipPromptKind.INTRO,
                targetPositionMs = rule.introEndMs,
                remainingMs = remaining,
                autoSkip = rule.autoSkip,
            )
        }

        // 2. Outro window: last `outroStartMs` ms before the end (`outroStartMs` stores outro duration from end)
        if (!outroDismissed &&
            rule.outroStartMs > 0L &&
            durationMs > rule.outroStartMs + 5_000L
        ) {
            val outroTriggerMs = (durationMs - rule.outroStartMs).coerceAtLeast(0L)
            if (positionMs >= outroTriggerMs && positionMs < durationMs - 1_000L) {
                return ActiveSkipPrompt(
                    kind = SkipPromptKind.OUTRO,
                    targetPositionMs = (durationMs - 500L).coerceAtLeast(outroTriggerMs),
                    remainingMs = (durationMs - positionMs).coerceAtLeast(0L),
                    autoSkip = rule.autoSkip,
                )
            }
        }

        return null
    }
}
