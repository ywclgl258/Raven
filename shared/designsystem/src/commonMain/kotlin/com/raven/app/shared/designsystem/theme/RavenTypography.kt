package com.raven.app.shared.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.shared.designsystem.resources.Res
import com.raven.app.shared.designsystem.resources.harmonyos_sans_sc
import org.jetbrains.compose.resources.Font

/** Tabular numeral feature (`tnum`) preventing jitter on dynamic counts, timestamps, and HUD values. */
const val RAVEN_TABULAR_FONT_FEATURE: String = "tnum"

/** Max readable line width for long-form copy (approx. `65ch`). */
val RAVEN_LONGFORM_MAX_WIDTH: Dp = 640.dp

/** Optical vertical centering across mixed CJK/Latin glyphs without trimming ascenders/descenders. */
val RavenLineHeightStyle: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private val HARMONY_WEIGHTS: List<FontWeight> = listOf(
    FontWeight.Thin,
    FontWeight.ExtraLight,
    FontWeight.Light,
    FontWeight.Normal,
    FontWeight.Medium,
    FontWeight.SemiBold,
    FontWeight.Bold,
    FontWeight.ExtraBold,
    FontWeight.Black,
)

/**
 * Loads the unmodified bundled HarmonyOS Sans SC (鸿蒙黑体) variable font across all 9 weights.
 * License lives at `core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt` and is synced into
 * CMP `files/HarmonyOS-Sans-LICENSE.txt`.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
fun rememberRavenFontFamily(): FontFamily {
    val fonts = HARMONY_WEIGHTS.map { w ->
        Font(
            resource = Res.font.harmonyos_sans_sc,
            weight = w,
            variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)),
        )
    }
    return remember(fonts) { FontFamily(fonts) }
}

/**
 * HarmonyOS v5.0 typography scale (phone column):
 * Display 56/48/38 Light · Title 30/24/20 Bold · Subtitle 18/16/14 Medium ·
 * Body 16 Medium / 14·12 Regular · Caption 12/10 Medium, neutral tracking `0sp`.
 */
fun buildRavenTypography(fontFamily: FontFamily): Typography = Typography(
    displayLarge = harmonyTextStyle(fontFamily, FontWeight.Light, 56, 66),
    displayMedium = harmonyTextStyle(fontFamily, FontWeight.Light, 48, 57),
    displaySmall = harmonyTextStyle(fontFamily, FontWeight.Light, 38, 46),
    headlineLarge = harmonyTextStyle(fontFamily, FontWeight.Bold, 30, 38),
    headlineMedium = harmonyTextStyle(fontFamily, FontWeight.Bold, 24, 31),
    headlineSmall = harmonyTextStyle(fontFamily, FontWeight.Bold, 20, 26),
    titleLarge = harmonyTextStyle(fontFamily, FontWeight.Medium, 18, 24),
    titleMedium = harmonyTextStyle(fontFamily, FontWeight.Medium, 16, 22),
    titleSmall = harmonyTextStyle(fontFamily, FontWeight.Medium, 14, 20),
    bodyLarge = harmonyTextStyle(fontFamily, FontWeight.Medium, 16, 24),
    bodyMedium = harmonyTextStyle(fontFamily, FontWeight.Normal, 14, 20),
    bodySmall = harmonyTextStyle(fontFamily, FontWeight.Normal, 12, 17),
    labelLarge = harmonyTextStyle(fontFamily, FontWeight.Medium, 12, 16),
    labelMedium = harmonyTextStyle(fontFamily, FontWeight.Medium, 10, 14),
    labelSmall = harmonyTextStyle(fontFamily, FontWeight.Medium, 10, 14),
)

private fun harmonyTextStyle(
    fontFamily: FontFamily,
    weight: FontWeight,
    sizeSp: Int,
    lineHeightSp: Int,
): TextStyle = TextStyle(
    fontFamily = fontFamily,
    fontWeight = weight,
    fontSize = sizeSp.sp,
    lineHeight = lineHeightSp.sp,
    letterSpacing = 0.sp,
    lineHeightStyle = RavenLineHeightStyle,
)

@Composable
fun rememberRavenTypography(): Typography {
    val fontFamily = rememberRavenFontFamily()
    return remember(fontFamily) { buildRavenTypography(fontFamily) }
}

/** Returns an emphasised copy for optical pairing (Bold/SemiBold -> ExtraBold, else SemiBold). */
fun TextStyle.ravenEmphasized(): TextStyle = copy(
    fontWeight = when (fontWeight) {
        FontWeight.SemiBold, FontWeight.Bold -> FontWeight.ExtraBold
        else -> FontWeight.SemiBold
    },
)

/** Returns a copy of this [TextStyle] with `fontFeatureSettings = "tnum"`. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE)
