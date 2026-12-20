package com.raven.app.core.designsystem.component

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.theme.RavenMaterialTier

/**
 * [RavenBottomSheet] 的遮罩点击、返回键、最大宽度与材质层级参数。
 */
@OptIn(ExperimentalMaterial3Api::class)
data class RavenBottomSheetStyle(
    val dismissOnScrimClick: Boolean = true,
    val dismissOnBackPress: Boolean = dismissOnScrimClick,
    val confirmValueChange: (SheetValue) -> Boolean = { true },
    val secure: Boolean = false,
    val tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    val opaque: Boolean = false,
    /** Opt-in API 31+ cross-window backdrop blur; off by default (costly on draggable sheets). */
    val enableWindowBlur: Boolean = false,
    /** Optional custom scrim alpha overriding [resolveSheetScrimAlpha] (e.g., live-preview sheets). */
    val scrimAlpha: Float? = null,
    /** Optional custom sheet max width overriding [RavenLayout.SheetCenterMaxWidth]. */
    val maxWidth: Dp? = null,
)
