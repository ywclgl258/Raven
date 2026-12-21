package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind

internal data class BrowserPlan(
    val inspectBody: Boolean,
    val preferred: Boolean,
    val eligible: Boolean,
    val expandDom: Boolean,
)

internal fun SiteHttpRequest.browserPlan(
    permitted: Boolean, html: Boolean, api: Boolean, preferred: Boolean,
): BrowserPlan {
    val native = RustParsers.request(602, {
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
    }
    if (native != null) return native
    val eligible = permitted && allowRetry && followRedirects && when (kind) {
        SiteRequestKind.PAGE -> method == SiteHttpMethod.GET && html
        SiteRequestKind.API -> (method == SiteHttpMethod.GET || method == SiteHttpMethod.POST) && api
        else -> false
    }
    return BrowserPlan(
        kind == SiteRequestKind.PAGE || kind == SiteRequestKind.API,
        eligible && preferred,
        eligible,
        eligible && !api && kind == SiteRequestKind.PAGE,
    )
}

internal enum class BrowserSource { NATIVE, PREFERRED, FALLBACK }
internal enum class RecoveryAction { KEEP, CLEAR, NATIVE, BROWSER, PIN }

internal fun recoverChallenge(
    source: BrowserSource, received: Boolean, rejected: Boolean, retry: Boolean, current: Boolean,
): RecoveryAction = RustParsers.request(603, {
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
} ?: when {
    source == BrowserSource.PREFERRED && !received -> RecoveryAction.NATIVE
    !current -> RecoveryAction.KEEP
    source == BrowserSource.NATIVE && rejected && retry -> RecoveryAction.BROWSER
    rejected || !received -> RecoveryAction.CLEAR
    source == BrowserSource.FALLBACK -> RecoveryAction.PIN
    else -> RecoveryAction.KEEP
}

internal data class RedirectDecision(val invalidate: Boolean, val refresh: Boolean)

internal fun redirectDecision(
    status: Int, retry: Boolean, current: Boolean, cancelled: Boolean,
): RedirectDecision = RustParsers.request(604, {
    int(status)
    flag(retry)
    flag(current)
    flag(cancelled)
}) {
    RedirectDecision(flag(), flag()).also {
        require(!it.refresh || (it.invalidate && retry && current && !cancelled))
    }
} ?: (status in MediaRedirectCache.INVALIDATION_CODES).let { expired ->
    RedirectDecision(expired, expired && retry && current && !cancelled)
}
