package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SiteHttpRequest

internal data class BrowserPlan(
    val inspectBody: Boolean,
    val preferred: Boolean,
    val eligible: Boolean,
    val expandDom: Boolean,
)

internal fun SiteHttpRequest.browserPlan(
    permitted: Boolean, html: Boolean, api: Boolean, preferred: Boolean,
): BrowserPlan {
    return checkNotNull(RustParsers.request(602, {
        text(kind.name)
        text(method.name)
        flag(permitted)
        flag(allowRetry)
        flag(followRedirects)
        flag(html)
        flag(api)
        flag(preferred)
    }) {
        BrowserPlan(flag(), flag(), flag(), flag()).also {
            require(!it.eligible || (permitted && allowRetry && followRedirects))
            require(!it.preferred || (it.eligible && preferred))
        }
    }) { "Rust browser plan (op 602) unavailable" }
}

internal enum class BrowserSource { NATIVE, PREFERRED, FALLBACK }
internal enum class RecoveryAction { KEEP, CLEAR, NATIVE, BROWSER, PIN }

internal fun recoverChallenge(
    source: BrowserSource, received: Boolean, rejected: Boolean, retry: Boolean, current: Boolean,
): RecoveryAction = checkNotNull(RustParsers.request(603, {
    text(source.name)
    flag(received)
    flag(rejected)
    flag(retry)
    flag(current)
}) {
    RecoveryAction.valueOf(text()).also {
        if (it == RecoveryAction.BROWSER) require(current && retry && rejected && source == BrowserSource.NATIVE)
        if (it == RecoveryAction.NATIVE) require(!received && source == BrowserSource.PREFERRED)
        if (it == RecoveryAction.PIN) require(current && received && !rejected && source == BrowserSource.FALLBACK)
    }
}) { "Rust challenge recovery (op 603) unavailable" }

internal data class RedirectDecision(val invalidate: Boolean, val refresh: Boolean)

internal fun redirectDecision(
    status: Int, retry: Boolean, current: Boolean, cancelled: Boolean,
): RedirectDecision = checkNotNull(RustParsers.request(604, {
    int(status)
    flag(retry)
    flag(current)
    flag(cancelled)
}) {
    RedirectDecision(flag(), flag()).also {
        require(!it.refresh || (it.invalidate && retry && current && !cancelled))
    }
}) { "Rust redirect decision (op 604) unavailable" }
