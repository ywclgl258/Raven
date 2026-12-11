package com.raven.app

import com.raven.app.core.model.RavenRoute

/** [RavenAppShell] 待处理的导航与分享链接。 */
data class RavenAppShellPending(
    val route: RavenRoute?,
    val onConsumeRoute: () -> Unit,
    val sharedLink: SharedLinkPrompt?,
    val onDismissSharedLink: () -> Unit,
)

/** [RavenAppShell] 的隐私与显示模式开关。 */
data class RavenAppShellModes(
    val isIncognito: Boolean = false,
    val onExitIncognito: (() -> Unit)? = null,
    val safeCoverMode: Boolean = false,
    val onToggleSafeCoverMode: (() -> Unit)? = null,
    val railExtended: Boolean = false,
    val onToggleRailExtended: (() -> Unit)? = null,
)
