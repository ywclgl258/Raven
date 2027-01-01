package com.raven.app.feature.settings.auth

import android.webkit.WebView

/** [SiteAuthContent] 的站点与验证进度状态。 */
internal data class SiteAuthContentState(
    val siteDisplayName: String,
    val verificationMode: VerificationMode,
    val phase: SiteAuthPhase,
    val phaseLabel: String,
    val statusMessage: String,
    val statusIsError: Boolean,
    val pageProgress: Int,
    val webSessionNonce: Int,
    val browserAvailable: Boolean,
    val manualImportOpen: Boolean = false,
    val availableChallengeHosts: List<String> = emptyList(),
    val selectedChallengeHost: String? = null,
    val webViewVersionInfo: WebViewVersionInfo? = null,
)

/** [SiteAuthContent] 的用户操作回调。 */
internal data class SiteAuthContentActions(
    val onClose: () -> Unit,
    val onPrimaryAction: () -> Unit,
    val onRestart: () -> Unit,
    val onOpenExternalBrowser: () -> Unit,
    val createWebView: () -> WebView?,
    val onReleaseWebView: (WebView) -> Unit,
    val onOpenManualImport: () -> Unit = {},
    val onDismissManualImport: () -> Unit = {},
    val onExtractManualImportFile: (String) -> String? = { null },
    val onSubmitManualImport: (rawCookie: String, rawUserAgent: String) -> String? = { _, _ -> null },
    val onSelectChallengeHost: (String) -> Unit = {},
)
