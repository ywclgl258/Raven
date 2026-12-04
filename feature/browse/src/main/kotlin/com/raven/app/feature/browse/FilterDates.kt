package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton

internal data class DateRangeValidation(
    val fromValid: Boolean,
    val toValid: Boolean,
    val isRangeInverted: Boolean,
    val normalizedFrom: String?,
    val normalizedTo: String?,
) {
    val canApply: Boolean get() = fromValid && toValid && !isRangeInverted
}

/**
 * Normalizes manual date input: preserves digits and `-` (max 10 chars) and automatically
 * expands 8 consecutive digits like `20260101` into ISO `2026-01-01`.
 */
internal fun normalizeDateRangeInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '-' }.take(10)
    return if (filtered.length == 8 && filtered.all(Char::isDigit)) {
        "${filtered.substring(0, 4)}-${filtered.substring(4, 6)}-${filtered.substring(6, 8)}"
    } else {
        filtered
    }
}

internal fun validateDateRangeInputs(
    fromInput: String,
    toInput: String,
): DateRangeValidation {
    val cleanFrom = normalizeDateRangeInput(fromInput.trim())
    val cleanTo = normalizeDateRangeInput(toInput.trim())
    val fromDay = if (cleanFrom.isBlank()) null else MediaDateParser.parseIsoDateToEpochDay(cleanFrom)
    val toDay = if (cleanTo.isBlank()) null else MediaDateParser.parseIsoDateToEpochDay(cleanTo)
    val fromValid = cleanFrom.isBlank() || fromDay != null
    val toValid = cleanTo.isBlank() || toDay != null
    val inverted = fromDay != null && toDay != null && fromDay > toDay
    return DateRangeValidation(
        fromValid = fromValid,
        toValid = toValid,
        isRangeInverted = inverted,
        normalizedFrom = cleanFrom.takeIf { it.isNotBlank() && fromDay != null },
        normalizedTo = cleanTo.takeIf { it.isNotBlank() && toDay != null },
    )
}

/**
 * Lightweight standalone [RavenBottomSheet] to filter search results by published date range.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchDateRangeSheet(
    initialFrom: String?,
    initialTo: String?,
    onApply: (String?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var fromInput by remember(initialFrom) { mutableStateOf(initialFrom.orEmpty()) }
    var toInput by remember(initialTo) { mutableStateOf(initialTo.orEmpty()) }
    val validation = validateDateRangeInputs(fromInput, toInput)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "按发布日期筛选",
        subtitle = "仅展示发布日期落在选定区间内的作品",
        trailingAction = {
            RavenTextButton(
                text = "清空",
                onClick = {
                    fromInput = ""
                    toInput = ""
                    onApply(null, null)
                    onDismiss()
                },
                modifier = Modifier.testTag("date_range_reset_button"),
                size = RavenButtonSize.Small,
            )
        },
        modifier = Modifier.testTag("search_date_range_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection(title = "选择发布时间段") {
                DateRangeFilterEditorBlock(
                    fromInput = fromInput,
                    toInput = toInput,
                    onFromChange = { fromInput = it },
                    onToChange = { toInput = it },
                    onPreset = { presetFrom, presetTo ->
                        fromInput = presetFrom
                        toInput = presetTo
                    },
                )
            }

            RavenButtonRow(
                modifier = Modifier.padding(bottom = 8.dp),
                secondary = { buttonModifier ->
                    RavenSecondaryButton(
                        text = "取消",
                        onClick = onDismiss,
                        modifier = buttonModifier,
                        variant = RavenSecondaryButtonVariant.Surface1,
                        maxLines = 2,
                    )
                },
                primary = { buttonModifier ->
                    RavenPrimaryButton(
                        text = "仅看该日期内作品",
                        enabled = validation.canApply,
                        onClick = {
                            onApply(validation.normalizedFrom, validation.normalizedTo)
                            onDismiss()
                        },
                        modifier = buttonModifier.testTag("date_range_apply_button"),
                        variant = RavenPrimaryButtonVariant.Cta,
                        maxLines = 2,
                    )
                },
            )
        }
    }
}
