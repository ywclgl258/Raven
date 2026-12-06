package com.raven.app.core.designsystem.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Optional long-form paragraph style (detail synopsis, release notes) with generous `25sp` leading. */
val RavenBodyParagraphStyle: TextStyle = RavenTypography.bodyLarge.copy(lineHeight = 25.sp)

/**
 * Tabular `labelSmall` (`11sp / 14sp`, `tnum`) for compact HUD telemetry, page indices, and badges.
 * Replaces manual `RavenTabularTextStyle.copy(fontSize = 11.sp)` overrides that left a mismatched `16sp` lineHeight.
 */
val RavenTabularSmallTextStyle: TextStyle = RavenTypography.labelSmall.tabular()

/** Emphasized tabular `labelSmall` (`11sp / 14sp`, SemiBold, `tnum`) for mini pills and scrubbers. */
val RavenTabularSmallStrongTextStyle: TextStyle = RavenTypography.labelSmall.tabular().copy(
    fontWeight = FontWeight.SemiBold,
)

/** Tabular `labelMedium` (`12sp / 16sp`, `tnum`) for timestamps, durations, and secondary counters. */
val RavenTabularMediumTextStyle: TextStyle = RavenTabularTextStyle

/** Tabular `labelLarge` (`14sp / 18sp`, SemiBold, `tnum`) for prominent scrubbers and live totals. */
val RavenTabularLargeTextStyle: TextStyle = RavenTypography.labelLarge.tabular()

/** Returns a copy of this [TextStyle] with `tnum` numerals and an explicit [fontWeight]. */
fun TextStyle.tabular(fontWeight: FontWeight): TextStyle = copy(
    fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE,
    fontWeight = fontWeight,
)
