package com.raven.app.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.tabular

/** Default capsule budget for [RavenMetadataRow] (DESIGN_SYSTEM v3.2 §8.2 information density). */
const val RAVEN_METADATA_MAX_PILLS: Int = 3

/** Default compact-text segment budget for [RavenMetadataRow] (DESIGN_SYSTEM v3.2 §8.2). */
const val RAVEN_METADATA_MAX_DETAILS: Int = 3

/** Compact separator between metadata segments (U+00B7 with surrounding spaces). */
private const val METADATA_SEPARATOR: String = " · "

/**
 * One semantic capsule for [RavenMetadataRow]: a short label plus an optional status tone.
 *
 * @param tone semantic tone rendered by [RavenStatusPill]; [RavenStatusTone.NEUTRAL] by default.
 * @param icon optional leading glyph; defaults to the tone's dual-channel status icon (`ACCENT` requires an explicit icon).
 * @param tabular enables tabular numerals for numeric labels (view counts, durations).
 */
@Immutable
data class RavenMetadataPill(
    val text: String,
    val tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    val icon: ImageVector? = null,
    val tabular: Boolean = true,
)

/** Keeps the first [maxPills] labelled capsules; the rest degrade into compact text. */
internal fun selectMetadataPills(
    pills: List<RavenMetadataPill>,
    maxPills: Int,
): List<RavenMetadataPill> = pills.filter { it.text.isNotBlank() }.take(maxPills.coerceAtLeast(0))

/**
 * Builds the single compact text line: up to [maxDetails] caller segments, followed by the
 * capsules that did not fit into the capsule budget (degraded, never silently dropped).
 */
internal fun buildMetadataDetailText(
    pills: List<RavenMetadataPill>,
    details: List<String>,
    maxPills: Int,
    maxDetails: Int,
): String {
    val compact = details.take(maxDetails.coerceAtLeast(0)).filter { it.isNotBlank() }
    val overflow = pills.filter { it.text.isNotBlank() }
        .drop(maxPills.coerceAtLeast(0))
        .map { it.text.trim() }
    return (compact + overflow).joinToString(METADATA_SEPARATOR)
}

/** Measure the real capsules first. Any that cannot fit the single row become wrapping text. */
@Composable
fun RavenMetadataRow(
    pills: List<RavenMetadataPill>,
    details: List<String>,
    modifier: Modifier = Modifier,
    maxPills: Int = RAVEN_METADATA_MAX_PILLS,
    maxDetails: Int = RAVEN_METADATA_MAX_DETAILS,
) {
    val candidates = selectMetadataPills(pills, maxPills)
    if (candidates.isEmpty() && buildMetadataDetailText(pills, details, maxPills, maxDetails).isEmpty()) return
    SubcomposeLayout(modifier) { constraints ->
        val gap = RavenSpacing.Inline.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val measured = subcompose("pills") {
            candidates.forEach { pill ->
                RavenStatusPill(text = pill.text, tone = pill.tone, icon = pill.icon, tabular = pill.tabular)
            }
        }.map { it.measure(Constraints()) }
        val count = measured.runningFold(0) { width, pill -> width + pill.width + gap }
            .drop(1).takeWhile { it - gap <= constraints.maxWidth }.size
        val row = measured.take(count)
        val rowWidth = row.sumOf { it.width } + gap * (count - 1).coerceAtLeast(0)
        val rowHeight = row.maxOfOrNull { it.height } ?: 0
        val detailText = buildMetadataDetailText(pills, details, count, maxDetails)
        val text = if (detailText.isEmpty()) null else subcompose("details") {
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = LocalRavenColors.current.inkSecondary,
            )
        }.single().measure(loose)
        val textY = rowHeight + if (row.isNotEmpty() && text != null) RavenSpacing.Inline.roundToPx() else 0
        val width = constraints.constrainWidth(maxOf(rowWidth, text?.width ?: 0))
        layout(width, constraints.constrainHeight(textY + (text?.height ?: 0))) {
            var x = 0
            row.forEach { pill ->
                pill.placeRelative(x, (rowHeight - pill.height) / 2)
                x += pill.width + gap
            }
            text?.placeRelative(0, textY)
        }
    }
}
