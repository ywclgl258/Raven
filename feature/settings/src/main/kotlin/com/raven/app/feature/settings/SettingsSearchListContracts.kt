package com.raven.app.feature.settings

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/** [SettingsSearchList] 的标题与搜索输入状态。 */
internal data class SettingsSearchListState(
    val title: String,
    val subtitle: String,
    val query: String,
    val onQueryChange: (String) -> Unit,
    val placeholder: String,
)

/** [SettingsSearchList] 的列表容器与间距外观参数。 */
internal data class SettingsSearchListAppearance(
    val backTag: String,
    val spacing: Dp,
    val bottomPadding: Dp,
    val containerModifier: Modifier = Modifier,
    val listModifier: Modifier = Modifier,
    val searchModifier: Modifier = Modifier,
)
