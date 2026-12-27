package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.component.RavenRemoveDownloadButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.GalleryDetail

private val downloadQualityOptions = listOf(
    null to R.string.gallery_download_quality_reader,
    false to R.string.gallery_download_quality_standard,
    true to R.string.gallery_download_quality_original,
)

@Composable
internal fun GalleryDownloadRange(
    totalPages: Int,
    resumePage: Int?,
    sheetState: DownloadSheetState,
    onRangeChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (!sheetState.downloadAll) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenTextField(
                value = sheetState.rangeInput,
                onValueChange = onRangeChange,
                modifier = Modifier.fillMaxWidth(),
                options = RavenTextFieldOptions(
                    enabled = !sheetState.isSubmitting,
                    label = { Text("页码范围") },
                    placeholder = { Text("例如：1, 3, 5-8") },
                    singleLine = true,
                    isError = sheetState.validationError != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onConfirm() }),
                    supportingText = {
                        val err = sheetState.validationError
                        if (err != null) {
                            Text(text = err, color = colors.error)
                        } else {
                            Text(
                                text = "已解析 ${sheetState.parsedPages.size} 页（范围 1..$totalPages）",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = colors.success,
                            )
                        }
                    },
                    shape = RavenShapes.ControlShape,
                ),
            )

            // Quick range presets
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (totalPages > 20) {
                    RavenFilterChip(
                        label = "前 20 页",
                        selected = sheetState.rangeInput.trim() == "1-20",
                        onClick = { onRangeChange("1-20") },
                        enabled = !sheetState.isSubmitting,
                    )
                }
                if (resumePage != null && resumePage in 2..totalPages) {
                    val rangeText = "$resumePage-$totalPages"
                    RavenFilterChip(
                        label = "第 $resumePage 页至末尾",
                        selected = sheetState.rangeInput.trim() == rangeText,
                        onClick = { onRangeChange(rangeText) },
                        enabled = !sheetState.isSubmitting,
                    )
                }
                RavenFilterChip(
                    label = "全部 (1-$totalPages)",
                    selected = sheetState.rangeInput.trim() == "1-$totalPages",
                    onClick = { onRangeChange("1-$totalPages") },
                    enabled = !sheetState.isSubmitting,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SelectiveDownloadBottomSheet(
    totalPages: Int,
    resumePage: Int?,
    sheetState: DownloadSheetState,
    completedDownload: DownloadItem?,
    onDelete: (DownloadItem) -> Unit,
    supportsOriginal: Boolean,
    archiveDetail: GalleryDetail?,
    onDismiss: () -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onPreferOriginal: (Boolean?) -> Unit,
    onRangeChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalRavenColors.current

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (completedDownload == null) "选择下载页码" else "管理离线下载",
        subtitle = "共 $totalPages 页 · 支持整本或自定义页码范围",
        modifier = Modifier.testTag(ReaderTestTags.GALLERY_DOWNLOAD_SHEET),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (completedDownload != null) {
                RavenRemoveDownloadButton(completedDownload, onDelete, enabled = !sheetState.isSubmitting)
                if (totalPages <= 0) return@Column
            }
            GalleryDownloadPageSelection(totalPages, resumePage, sheetState, onSelectAll, onRangeChange, onConfirm)

            if (supportsOriginal) {
                GalleryDownloadQualityOptions(sheetState, onPreferOriginal)
            }
            OriginalArchiveDownloadAction(archiveDetail)
            sheetState.submitError?.let { error ->
                Text(text = error, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }

            RavenPrimaryButton(
                text = if (sheetState.downloadAll) {
                    "开始下载整本 ($totalPages 页)"
                } else {
                    "下载已选 ${sheetState.parsedPages.size} 页"
                },
                onClick = onConfirm,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
                enabled = !sheetState.isSubmitting &&
                    (sheetState.downloadAll || (sheetState.validationError == null && sheetState.parsedPages.isNotEmpty())),
                loading = sheetState.isSubmitting,
                variant = RavenPrimaryButtonVariant.Cta,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun GalleryDownloadPageSelection(
    totalPages: Int,
    resumePage: Int?,
    sheetState: DownloadSheetState,
    onSelectAll: (Boolean) -> Unit,
    onRangeChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    RavenGroupedSection {
        RavenGroupedRow(
            title = "下载整本",
            subtitle = "完整保存全部 $totalPages 页以便离线阅读",
            enabled = !sheetState.isSubmitting,
            onClick = { onSelectAll(true) },
            trailingContent = { RavenRadioButton(selected = sheetState.downloadAll, onClick = null) },
        )
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "自定义页码范围",
            subtitle = "输入如 1, 3, 5-8（自动去重并校验范围）",
            enabled = !sheetState.isSubmitting,
            onClick = { onSelectAll(false) },
            trailingContent = { RavenRadioButton(selected = !sheetState.downloadAll, onClick = null) },
        )
        GalleryDownloadRange(totalPages, resumePage, sheetState, onRangeChange, onConfirm)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GalleryDownloadQualityOptions(
    sheetState: DownloadSheetState,
    onPreferOriginal: (Boolean?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.gallery_download_quality), style = MaterialTheme.typography.titleSmall)
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((preferOriginal, label) in downloadQualityOptions) {
                RavenFilterChip(
                    label = stringResource(label),
                    selected = sheetState.preferOriginal == preferOriginal,
                    onClick = { onPreferOriginal(preferOriginal) },
                    enabled = !sheetState.qualityLocked && !sheetState.isSubmitting,
                )
            }
        }
        val hint = when {
            sheetState.qualityLocked -> R.string.gallery_download_quality_locked
            sheetState.preferOriginal == true -> R.string.gallery_download_quality_quota
            else -> null
        }
        if (hint != null) {
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalRavenColors.current.inkSecondary,
            )
        }
    }
}
