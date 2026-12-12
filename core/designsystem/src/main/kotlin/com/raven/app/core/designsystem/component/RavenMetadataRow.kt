package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
 * @param icon optional leading glyph; defaults to the tone's dual-channel status icon.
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

/**
 * Shared detail-page metadata row: a single-line capsule row plus one compact text line.
 *
 * Budget (DESIGN_SYSTEM v3.2 §8.2): at most [maxPills] capsules and at most [maxDetails] compact
 * text segments, so gallery / video / audio detail pages share one restraint rule instead of
 * each growing its own "pill wall". Capsules beyond the budget are degraded into the compact
 * text line instead of being dropped.
 *
 * @param pills status capsules rendered by [RavenStatusPill]; only the first [maxPills] are
 * shown as capsules, the remaining ones are appended to the compact text line.
 * @param details compact text segments joined with " · " into a single line; only the first
 * [maxDetails] segments are shown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RavenMetadataRow(
    pills: List<RavenMetadataPill>,
    details: List<String>,
    modifier: Modifier = Modifier,
    maxPills: Int = RAVEN_METADATA_MAX_PILLS,
    maxDetails: Int = RAVEN_METADATA_MAX_DETAILS,
) {
    val colors = LocalRavenColors.current
    val visiblePills = selectMetadataPills(pills, maxPills)
    val detailText = buildMetadataDetailText(pills, details, maxPills, maxDetails)
    if (visiblePills.isEmpty() && detailText.isEmpty()) return

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (visiblePills.isNotEmpty()) {
            FlowRow(
                maxLines = 1,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                visiblePills.forEach { pill ->
                    RavenStatusPill(
                        text = pill.text,
                        tone = pill.tone,
                        icon = pill.icon,
                        tabular = pill.tabular,
                    )
                }
            }
        }
        if (detailText.isNotEmpty()) {
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
            )
        }
    }
}
