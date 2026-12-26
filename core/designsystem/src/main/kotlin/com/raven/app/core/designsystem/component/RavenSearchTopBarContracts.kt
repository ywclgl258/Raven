package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** [RavenExpandableSearchTopBar] 的标题与搜索输入数据态。 */
data class RavenSearchTopBarState(
    val title: String?,
    val subtitle: String? = null,
    val searchQuery: String,
    val onSearchQueryChange: (String) -> Unit,
    val searchExpanded: Boolean,
    val onSearchExpandedChange: (Boolean) -> Unit,
    val searchPlaceholder: String = "搜索...",
    val searchButtonTestTag: String = "topbar_search_button",
    val onSearch: ((String) -> Unit)? = null,
)

/** [RavenExpandableSearchTopBar] 的磨砂、折叠与槽位外观参数。 */
data class RavenSearchTopBarStyle(
    val frosted: Boolean = false,
    val frostedFraction: Float? = null,
    val frostedFractionProvider: (() -> Float)? = null,
    val showBottomHairline: Boolean = true,
    val applyStatusBarsPadding: Boolean = true,
    val collapseFraction: Float = 0f,
    val ambientTint: Color? = null,
    val ambientGlowAlpha: Float = 0.12f,
    val titleAlpha: Float = 1f,
    val navigationIcon: (@Composable () -> Unit)? = null,
    val titleContent: (@Composable () -> Unit)? = null,
    val actions: @Composable RowScope.() -> Unit = {},
)
