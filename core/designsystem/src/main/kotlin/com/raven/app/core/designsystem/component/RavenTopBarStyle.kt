package com.raven.app.core.designsystem.component

import androidx.compose.ui.graphics.Color

/**
 * [RavenTopBar] 的磨砂、层级与滚动联动外观参数。
 */
data class RavenTopBarStyle(
    val frosted: Boolean = false,
    val showBottomHairline: Boolean = true,
    val applyStatusBarsPadding: Boolean = true,
    val collapseFraction: Float = 0f,
    val frostedFraction: Float? = null,
    val ambientTint: Color? = null,
    val ambientGlowAlpha: Float = 0.12f,
    val titleAlpha: Float = 1f,
    val exposeTitleSemantics: Boolean = !titleAlpha.isFinite() || titleAlpha >= 0.5f,
    val frostedFractionProvider: (() -> Float)? = null,
    val titleAlphaProvider: (() -> Float)? = null,
)
