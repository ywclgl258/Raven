package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ambientHeroGlow

/**
 * 音声详情页沉浸式流光背景：封面取色自上而下淡出至画布，叠一层低饱和环境光晕。
 * 减弱动效 / 降低透明度由 [ambientHeroGlow] 自行处理；无封面取色时仅保留画布底色。
 */
@Composable
internal fun AudioImmersiveBackdrop(tint: Color?, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    val backdropBrush = remember(tint, colors.canvas) {
        if (tint == null) {
            null
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    tint.copy(alpha = 0.32f),
                    tint.copy(alpha = 0.12f),
                    colors.canvas,
                ),
                endY = 1400f,
            )
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .then(if (backdropBrush != null) Modifier.background(backdropBrush) else Modifier)
            .then(
                if (tint != null) {
                    Modifier.ambientHeroGlow(tint = tint, alpha = 0.16f)
                } else {
                    Modifier
                },
            ),
    )
}
