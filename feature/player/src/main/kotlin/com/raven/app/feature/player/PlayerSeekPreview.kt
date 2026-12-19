package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenMediaHudSurface

@Composable
internal fun SeekPreviewThumbnailCard(
    bitmap: Bitmap,
    timestampLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .width(160.dp)
            .height(90.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.canvas)
            .border(1.dp, colors.rimHighlight, RavenShapes.ControlShape),
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        SeekPreviewTimestampCapsule(
            timestampLabel = timestampLabel,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp),
        )
    }
}

@Composable
internal fun SeekPreviewTimestampCapsule(timestampLabel: String, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    Text(
        text = timestampLabel,
        style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
        color = colors.inkPrimary,
        maxLines = 1,
        modifier = modifier
            .ravenMediaHudSurface(brightBackdrop = true, shape = RavenShapes.BadgeShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
