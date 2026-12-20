package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

/**
 * Cinema card with the original artwork proportions for anime and 16:9 for other videos.
 * Renders poster, optional top-left badge, bottom-right tabular duration pill, optional `2.5dp`
 * HarmonyOS Brand resume progress bar, crisp 2-line title, and metadata line.
 *
 * The metadata line never exceeds 2 segments (DESIGN_SYSTEM v3.2 §8.2), including when
 * [subtitleOverride] is supplied by a caller.
 */
@Composable
fun RavenVideoCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    progressFraction: Float? = null,
    badgeText: String? = null,
    subtitleOverride: String? = null,
    showMetadata: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val durationLabel = remember(item.durationSeconds) { RavenFormatters.formatDuration(item.durationSeconds) }
    val metadataLine = remember(subtitleOverride, item) {
        subtitleOverride?.let { buildBoundedMetadataLine(it) } ?: buildMediaMetadataLine(item)
    }

    Column(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .ravenFocusRing(focused = isFocused, shape = RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onLongClickLabel = onLongClick?.let { "更多操作" },
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
                onLongClick = onLongClick?.let { callback ->
                    {
                        feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                        callback()
                    }
                },
            )
            .testTag("raven_video_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RavenVideoCardPoster(
            item = item,
            durationLabel = durationLabel,
            badgeText = badgeText,
            progressFraction = progressFraction,
        )

        Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showMetadata && metadataLine.isNotEmpty()) {
                Text(
                    text = metadataLine,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkSecondary.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RavenVideoCardPoster(
    item: MediaItem,
    durationLabel: String,
    badgeText: String?,
    progressFraction: Float?,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val hasProgress = progressFraction != null && progressFraction > 0f
    val surfaceLayerMod = rememberPosterSurfaceLayer(darkTheme, reduceTransparency)
    RavenCoverFrame(
        siteId = item.siteId,
        url = item.coverUrl,
        coverAspectRatio = item.coverAspectRatio,
        modifier = Modifier
            .fillMaxWidth()
            .then(surfaceLayerMod)
            .background(colors.surface1)
            .posterForegroundFrame(
                darkTheme = darkTheme,
                reduceTransparency = reduceTransparency,
                showBottomVignette = false,
                hairline = colors.hairline,
                lightRimTop = colors.lightRimTop,
                outlineSubtle = colors.outlineSubtle,
            ),
    ) {
        // Subtle bottom contrast gradient behind duration pill / progress bar (cinema dark scrim across themes)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .background(brush = PosterBottomScrimBrush),
        )

        if (!badgeText.isNullOrBlank()) {
            OverlayMicroBadge(
                text = badgeText,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            )
        }

        if (durationLabel.isNotEmpty()) {
            OverlayMicroBadge(
                text = durationLabel,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = if (hasProgress) 13.dp else 7.5.dp),
            )
        }

        if (hasProgress && progressFraction != null) {
            RavenCrimsonProgressBar(
                fraction = progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
                    .fillMaxWidth()
                    .clip(RavenShapes.PillShape),
            )
        }
    }
}

/** Canonical metadata segment separator (U+00B7 surrounded by spaces). */
private const val METADATA_SEGMENT_SEPARATOR: String = " · "

/** Middle dot (U+00B7), the segment separator character used across the repo. */
private const val METADATA_SEGMENT_CHAR: Char = '·'

/**
 * Bounds a raw metadata line to at most [limit] segments (DESIGN_SYSTEM v3.2 §8.2).
 *
 * Segments are split on the literal middle-dot separator: the canonical " · " form used by every
 * `joinToString(" · ")` producer in this repo, together with the "· " / " ·" edge forms where
 * whitespace touches the dot. A dot embedded between two non-space characters (for example the
 * label "同人志·汉化") is content, not a separator, and is left untouched. The result is always
 * re-joined with the canonical " · " separator.
 *
 * @return `null` when [raw] is `null`, an empty string when [raw] carries no visible segment.
 */
internal fun buildBoundedMetadataLine(raw: String?, limit: Int = 2): String? {
    if (raw == null) return null
    val segments = splitMetadataSegments(raw)
    if (segments.isEmpty()) return ""
    return segments.take(limit.coerceAtLeast(0)).joinToString(METADATA_SEGMENT_SEPARATOR)
}

/** Splits a metadata line on middle-dot separators, dropping blank segments. */
private fun splitMetadataSegments(raw: String): List<String> {
    val segments = mutableListOf<String>()
    val current = StringBuilder()
    raw.forEachIndexed { index, char ->
        if (char == METADATA_SEGMENT_CHAR && isMetadataSegmentBreak(raw, index)) {
            segments += current.toString()
            current.clear()
        } else {
            current.append(char)
        }
    }
    segments += current.toString()
    return segments.map { it.trim() }.filter { it.isNotEmpty() }
}

/** A middle dot breaks a segment when whitespace touches it on either side (or it ends the line). */
private val PosterBottomScrimBrush: Brush = Brush.verticalGradient(
    colors = listOf(Color.Transparent, RavenColors.Canvas.copy(alpha = 0.72f)),
)

private fun isMetadataSegmentBreak(raw: String, index: Int): Boolean {
    val before = raw.getOrNull(index - 1)
    val after = raw.getOrNull(index + 1)
    return before == null || before == ' ' || after == null || after == ' '
}
