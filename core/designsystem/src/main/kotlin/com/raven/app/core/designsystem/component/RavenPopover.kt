package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenMenuReveal
import com.raven.app.core.designsystem.theme.ravenMenuTransformOrigin

/** v4.0 anchored popover: expands from trigger TransformOrigin (0.94 -> 1.0) on Regular glass. */
@Composable
fun RavenPopover(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    origin: TransformOrigin = ravenMenuTransformOrigin(),
    properties: PopupProperties = PopupProperties(focusable = true),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    Popup(onDismissRequest = onDismissRequest, properties = properties) {
        RavenGlassSurface(
            modifier = modifier.then(if (motionReduced) Modifier else Modifier.ravenMenuReveal(origin)),
            variant = RavenGlassVariant.Regular,
            shape = RavenShapes.CardShape,
            borderColor = LocalRavenColors.current.lightRimTop,
            borderWidth = 0.65.dp,
            elevationLevel = RavenElevationLevel.Overlay,
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}
