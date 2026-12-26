package com.raven.app.v2.player

import android.graphics.Rect
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

/**
 * Embeds an Android [TextureView] bound to [playerPort], preserving PiP compatibility and
 * reporting optional window bounds for `PictureInPictureParams.Builder.setSourceRectHint`.
 */
@Composable
fun AndroidMedia3TextureSurface(
    playerPort: AndroidMedia3PlayerPort,
    modifier: Modifier = Modifier,
    onBoundsChanged: ((Rect) -> Unit)? = null,
) {
    val context = LocalContext.current
    val textureView = remember(context) { TextureView(context) }

    DisposableEffect(playerPort, textureView) {
        playerPort.attachTextureView(textureView)
        onDispose { playerPort.detachTextureView(textureView) }
    }

    val positionedModifier = if (onBoundsChanged != null) {
        modifier.onGloballyPositioned { coords ->
            val bounds = coords.boundsInWindow()
            onBoundsChanged(
                Rect(
                    bounds.left.roundToInt(),
                    bounds.top.roundToInt(),
                    bounds.right.roundToInt(),
                    bounds.bottom.roundToInt(),
                ),
            )
        }
    } else {
        modifier
    }

    AndroidView(
        factory = { textureView },
        modifier = positionedModifier,
    )
}
