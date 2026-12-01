package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons

@Stable
internal class ShelfPickerControls(
    creatingNew: MutableState<Boolean>,
    newName: MutableState<String>,
) {
    var creatingNew by creatingNew
    var newName by newName
}

@Composable
internal fun ShelfPickerInput(
    onCreateAndAdd: (name: String) -> Unit,
    onDismiss: () -> Unit,
    controls: ShelfPickerControls,
) {
    if (!controls.creatingNew) {
        RavenSecondaryButton(
            text = "新建片单并加入",
            onClick = { controls.creatingNew = true },
            modifier = Modifier.fillMaxWidth(),
            variant = RavenSecondaryButtonVariant.Surface1,
            leadingIcon = RavenIcons.Outlined.Add,
        )
    } else {
        RavenGroupedSection(title = "新建片单") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LibraryTextInputField(
                    value = controls.newName,
                    onValueChange = { controls.newName = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                    placeholder = "输入新片单名称",
                    onImeAction = {
                        if (controls.newName.trim().isNotEmpty()) {
                            onCreateAndAdd(controls.newName.trim())
                            onDismiss()
                        }
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    RavenTextButton(
                        text = "取消",
                        onClick = { controls.creatingNew = false },
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Neutral,
                    )
                    RavenPrimaryButton(
                        text = "创建并加入",
                        onClick = {
                            val trimmed = controls.newName.trim()
                            if (trimmed.isNotEmpty()) {
                                onCreateAndAdd(trimmed)
                                onDismiss()
                            }
                        },
                        enabled = controls.newName.trim().isNotEmpty(),
                        variant = RavenPrimaryButtonVariant.Cta,
                    )
                }
            }
        }
    }
}
