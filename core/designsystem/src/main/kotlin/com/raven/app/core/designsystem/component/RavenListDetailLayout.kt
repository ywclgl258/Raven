package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp

@Composable
fun RavenListDetailLayout(
    listPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    detailPane: @Composable (expanded: Boolean) -> Unit,
) {
    val expanded = rememberRavenWindowWidthDp() >= RavenLayout.BREAKPOINT_LG_DP
    val colors = LocalRavenColors.current

    Row(modifier = modifier.fillMaxSize()) {
        if (expanded) {
            Box(Modifier.width(304.dp).fillMaxHeight().background(colors.surface1)) {
                listPane()
            }
            VerticalDivider(thickness = 0.5.dp, color = colors.hairline)
        }
        Box(Modifier.weight(1f).fillMaxSize()) {
            detailPane(expanded)
        }
    }
}

@Composable
fun RavenListDetailItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RavenSecondaryButton(
        text = label,
        onClick = onClick,
        modifier = modifier.fillMaxWidth().semantics { this.selected = selected },
        variant = if (selected) RavenSecondaryButtonVariant.CrimsonTint else RavenSecondaryButtonVariant.Surface1,
        content = { Text(text = label, modifier = Modifier.weight(1f)) },
    )
}
