package com.raven.app.shared.bridge.port

/** Seven-state isolated authentication browser lifecycle matching v1 `SiteAuthFsm`. */
enum class AuthBrowserPhase {
    RESETTING,
    FORUM,
    COPYING_IDENTITY,
    LOADING_TARGET,
    TARGET_READY,
    TARGET_FAILED,
    VERIFYING,
}

/** Main-frame navigation decision emitted by the authentication FSM policy. */
enum class AuthBrowserNavigation {
    ALLOW,
    BLOCK,
    FAIL_TARGET,
}

/** Request payload describing one isolated site sign-in flow. */
data class AuthBrowserRequest(
    val siteId: String,
    val loginUrl: String,
    val targetUrl: String,
    val allowedHosts: Set<String>,
    val requiredCookies: Set<String>,
    val optionalCookies: Set<String> = emptySet(),
)

/** Outcome returned by an [AuthBrowserPort] session after mandatory profile cleanup. */
sealed interface AuthBrowserResult {
    data class Succeeded(
        val cookies: Map<String, String>,
        val finalUrl: String,
    ) : AuthBrowserResult

    data object Cancelled : AuthBrowserResult

    data class Failed(
        val phase: AuthBrowserPhase,
        val reason: String,
    ) : AuthBrowserResult
}

/**
 * Platform port for isolated site authentication browsers
 * (Android `SiteAuthActivity` WebView ↔ Windows WebView2 temp `UserDataFolder`).
 */
interface AuthBrowserPort {
    suspend fun authenticate(request: AuthBrowserRequest): AuthBrowserResult
}
