@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import org.koin.androidx.compose.koinViewModel

@Composable
fun FeedbackScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: FeedbackViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshDiagnostics() }
    FeedbackScreenContent(
        uiState = uiState,
        onBack = navigator::navigateBack,
        onSelectCategory = viewModel::selectCategory,
        onTitleChange = viewModel::updateTitle,
        onBodyChange = viewModel::updateBody,
        onContactChange = viewModel::updateContact,
        onIncludeLogChange = viewModel::setIncludeLog,
        onVerboseChange = viewModel::setVerboseLogging,
        onSubmit = viewModel::submit,
        onOpenLogPreview = viewModel::openLogPreview,
        onDismissLogPreview = viewModel::dismissLogPreview,
        onStartNewFeedback = viewModel::startNewFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FeedbackScreenContent(
    uiState: FeedbackUiState,
    onBack: () -> Unit,
    onSelectCategory: (FeedbackCategory) -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onContactChange: (String) -> Unit,
    onIncludeLogChange: (Boolean) -> Unit,
    onVerboseChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLogPreview: () -> Unit = {},
    onDismissLogPreview: () -> Unit = {},
    onStartNewFeedback: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding()
            .testTag("feedback_screen"),
    ) {
        RavenTopBar(
            title = "反馈问题",
            subtitle = "发送到官网后台，可附带诊断日志",
            navigationIcon = {
                RavenIconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("feedback_back_button"),
                    contentDescription = "返回",
                ) {
                    Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary)
                }
            },
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imeNestedScroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("feedback_list"),
        ) {
            FeedbackIssueFields(uiState, onSelectCategory, onTitleChange, onBodyChange, onContactChange)
            DiagnosticLogOptions(uiState, onIncludeLogChange, onVerboseChange, onOpenLogPreview)
            FeedbackSubmit(colors, uiState, onSubmit, onStartNewFeedback)
        }
    }

    FeedbackLogPreview(colors, uiState, onDismissLogPreview)
}
