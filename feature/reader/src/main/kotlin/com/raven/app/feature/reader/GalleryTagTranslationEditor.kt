package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun GalleryTagTranslationEditor(
    onSaveCustomTranslation: (String) -> Unit,
    isEditingTranslationState: MutableState<Boolean>,
    editedChineseNameState: MutableState<String>,
) {
    var editedChineseName by editedChineseNameState
    var isEditingTranslation by isEditingTranslationState
    if (isEditingTranslation) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenTextField(
                value = editedChineseName,
                onValueChange = { editedChineseName = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gallery_tag_edit_translation_field"),
                options = RavenTextFieldOptions(
                    label = { Text("中文译名") },
                    placeholder = { Text("输入该标签的中文译名") },
                    singleLine = true,
                    shape = RavenShapes.ControlShape,
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = { isEditingTranslation = false },
                    modifier = Modifier.weight(1f),
                    size = RavenButtonSize.Small,
                    variant = RavenSecondaryButtonVariant.Surface2,
                    maxLines = 2,
                )
                RavenPrimaryButton(
                    text = "保存译名",
                    onClick = {
                        onSaveCustomTranslation(editedChineseName)
                        isEditingTranslation = false
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gallery_tag_edit_translation_save"),
                    enabled = editedChineseName.trim().isNotEmpty(),
                    size = RavenButtonSize.Small,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}
