package com.raven.app.core.network

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

/** Receives only allowlisted fields for anonymous site error aggregation. */
fun interface SiteErrorReporter {
    fun record(siteId: SiteId, type: SiteErrorType, mirrorHost: String?, httpStatus: Int?)
}

enum class SiteErrorType {
    NETWORK,
    RATE_LIMITED,
    AUTH_REQUIRED,
    FORBIDDEN,
    NOT_FOUND,
    QUOTA_EXCEEDED,
    PARSE_ERROR,
    TLS_ERROR,
    UNSUPPORTED,
}

fun SiteErrorReporter.recordSiteFailure(
    plugin: SitePlugin,
    error: SiteException,
    requestHost: String,
    responseHost: String? = null,
    httpStatus: Int? = null,
) {
    val type = when (error) {
        is SiteException.Network -> SiteErrorType.NETWORK
        is SiteException.RateLimited -> SiteErrorType.RATE_LIMITED
        is SiteException.AuthRequired -> SiteErrorType.AUTH_REQUIRED
        is SiteException.Forbidden -> SiteErrorType.FORBIDDEN
        is SiteException.NotFound -> SiteErrorType.NOT_FOUND
        is SiteException.QuotaExceeded -> SiteErrorType.QUOTA_EXCEEDED
        is SiteException.ParseError -> SiteErrorType.PARSE_ERROR
        is SiteException.TlsError -> SiteErrorType.TLS_ERROR
        is SiteException.Unsupported -> SiteErrorType.UNSUPPORTED
        is SiteException.Cancelled -> return
    }
    val mirrorHost = responseHost?.takeIf(plugin::isDiagnosticMirrorHost)
        ?: requestHost.takeIf(plugin::isDiagnosticMirrorHost)
    record(plugin.id, type, mirrorHost, httpStatus)
}

private fun SitePlugin.isDiagnosticMirrorHost(host: String): Boolean =
    descriptor.matchesRequestHost(host) || hostRouter.candidateHosts().any { it.equals(host, ignoreCase = true) }
