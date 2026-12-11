package com.raven.app.feature.settings

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions

/**
 * [SettingsTextField] 的输入约束与展示配置。
 *
 * `label` 保持必填语义；其余字段的默认值与迁移前 [SettingsTextField] 的形参默认值逐一对应。
 */
internal data class SettingsTextFieldOptions(
    val label: String,
    val placeholder: String? = null,
    val supportingText: String? = null,
    val isError: Boolean = false,
    val enabled: Boolean = true,
    val singleLine: Boolean = true,
    val minLines: Int = 1,
    val maxLines: Int = if (singleLine) 1 else 6,
    val isPassword: Boolean = false,
    val passwordVisible: Boolean = false,
    val onTogglePasswordVisibility: (() -> Unit)? = null,
    val keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    val keyboardActions: KeyboardActions = KeyboardActions.Default,
)
