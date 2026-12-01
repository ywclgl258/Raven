package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.Shelf

/** 片单选择/编辑与智能片单编辑 Sheet，含建议名称生成。 */

/**
 * Single-screen `RavenBottomSheet` for adding 1 or multiple works to any shelf (or creating one inline).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfPickerBottomSheet(
    shelves: List<ShelfWithSummary>,
    itemCount: Int,
    onSelectShelf: (shelfId: String) -> Unit,
    onCreateAndAdd: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val creatingNewState = rememberSaveable { mutableStateOf(false) }
    val newNameState = rememberSaveable { mutableStateOf("") }
    val controls = ShelfPickerControls(creatingNewState, newNameState)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "加入片单",
        subtitle = "将 $itemCount 项作品保存到指定片单",
        modifier = Modifier.testTag("shelf_picker_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection(title = "选择片单") {
                shelves.forEachIndexed { index, summary ->
                    if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = summary.shelf.name,
                        subtitle = summary.shelf.note.takeIf { it.isNotBlank() },
                        value = "${summary.itemCount} 项",
                        icon = if (summary.shelf.isPinned) RavenIcons.Filled.PushPin else RavenIcons.Outlined.BookmarkBorder,
                        iconTint = if (summary.shelf.id == Shelf.WATCH_LATER_ID) colors.crimson else colors.inkPrimary,
                        showChevron = true,
                        onClick = {
                            onSelectShelf(summary.shelf.id)
                            onDismiss()
                        },
                    )
                }
            }

            ShelfPickerInput(onCreateAndAdd, onDismiss, controls)
        }
    }
}
