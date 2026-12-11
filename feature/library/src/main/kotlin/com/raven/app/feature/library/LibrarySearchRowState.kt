package com.raven.app.feature.library

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.LayoutDirection

/** 搜索行的展开进度、动效降级与布局方向。 */
internal data class LibrarySearchRowState(
    val effectiveExpanded: Boolean,
    val expandProgress: Float,
    val motionReduced: Boolean,
    val layoutDirection: LayoutDirection,
    val isAnimating: Boolean,
)

/** 搜索行的焦点请求、软键盘与收起回调。 */
internal data class LibrarySearchRowFocus(
    val searchFocusRequester: FocusRequester,
    val keyboardController: SoftwareKeyboardController?,
    val collapseSearch: () -> Unit,
)
