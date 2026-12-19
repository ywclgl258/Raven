package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes

/** HarmonyOS v5.0 button height tiers (`NORMAL = 48dp`, `SMALL = 40dp` with `48dp` hit target). */
enum class RavenButtonSize(val minHeight: Dp) {
    NORMAL(48.dp),
    SMALL(40.dp),
}

private val RAVEN_BUTTON_MAX_WIDTH: Dp = 448.dp

/** Canonical HarmonyOS v5.0 primary CTA button (sole wrapper for bare M3 `Button`). */
@Composable
fun RavenPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: RavenButtonSize = RavenButtonSize.NORMAL,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RavenShapes.ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.brandFill,
            contentColor = colors.onBrandFill,
        ),
        modifier = modifier
            .widthIn(max = RAVEN_BUTTON_MAX_WIDTH)
            .heightIn(min = size.minHeight)
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.ButtonShape, enabled = enabled),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleSmall)
    }
}

/** Canonical HarmonyOS v5.0 secondary button with `controlStroke` border. */
@Composable
fun RavenSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: RavenButtonSize = RavenButtonSize.NORMAL,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RavenShapes.ButtonShape,
        border = BorderStroke(1.dp, if (enabled) colors.controlStroke else colors.hairline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.secondaryCtaContainer,
            contentColor = colors.secondaryCtaInk,
        ),
        modifier = modifier
            .widthIn(max = RAVEN_BUTTON_MAX_WIDTH)
            .heightIn(min = size.minHeight)
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.ButtonShape, enabled = enabled),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleSmall)
    }
}

/** Canonical HarmonyOS v5.0 destructive button using AA-verified `errorFill`. */
@Composable
fun RavenDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: RavenButtonSize = RavenButtonSize.NORMAL,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RavenShapes.ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.errorFill,
            contentColor = colors.onErrorFill,
        ),
        modifier = modifier
            .widthIn(max = RAVEN_BUTTON_MAX_WIDTH)
            .heightIn(min = size.minHeight)
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.ButtonShape, enabled = enabled),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleSmall)
    }
}

/** Canonical HarmonyOS v5.0 text action button using AA-verified `brandText`. */
@Composable
fun RavenTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RavenShapes.ButtonShape,
        colors = ButtonDefaults.textButtonColors(contentColor = colors.brandText),
        modifier = modifier
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.ButtonShape, enabled = enabled),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleSmall)
    }
}
