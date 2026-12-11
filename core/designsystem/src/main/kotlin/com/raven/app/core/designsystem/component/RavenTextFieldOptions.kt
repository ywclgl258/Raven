package com.raven.app.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * [RavenTextField] 的可选输入配置。`textStyle` / `containerColor` / `interactionSource` 为 null 时
 * 依次回落到主题正文样式、surface2 容器色与组件内部创建的交互源。
 */
data class RavenTextFieldOptions(
    val enabled: Boolean = true,
    val readOnly: Boolean = false,
    val textStyle: TextStyle? = null,
    val label: (@Composable () -> Unit)? = null,
    val placeholder: (@Composable () -> Unit)? = null,
    val leadingIcon: (@Composable () -> Unit)? = null,
    val trailingIcon: (@Composable () -> Unit)? = null,
    val supportingText: (@Composable () -> Unit)? = null,
    val isError: Boolean = false,
    val maskInput: Boolean = false,
    val keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    val keyboardActions: KeyboardActions = KeyboardActions.Default,
    val singleLine: Boolean = false,
    val maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    val minLines: Int = 1,
    val interactionSource: MutableInteractionSource? = null,
    val shape: Shape = RavenShapes.ControlShape,
    val containerColor: Color? = null,
)
