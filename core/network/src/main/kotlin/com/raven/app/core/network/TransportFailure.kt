package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteAuthCancelledException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

internal enum class ProbeFailure { DNS, SSL, TIMEOUT, OTHER }

internal data class TransportFailure(
    val source: Throwable?,
    val tls: Boolean,
    val diagnostic: ProbeFailure,
)

internal fun classifyFailure(error: Throwable): TransportFailure {
    val causes = buildList<Throwable> {
        var node: Throwable? = error
        while (size < 12) {
            val cause = node ?: break
            if (any { it === cause }) break
            add(cause)
            node = cause.cause
        }
    }
    return checkNotNull(nativeFailure(causes)) { "Rust transport failure classification unavailable" }
}

internal fun nativeFailure(causes: List<Throwable>): TransportFailure? = RustParsers.request(601, {
    int(causes.size)
    causes.forEach {
        text(when (it) {
            is SiteException -> "SITE"
            is SiteAuthCancelledException -> "AUTH_CANCEL"
            is SSLException -> "SSL"
            is CertificateException -> "CERTIFICATE"
            is SocketTimeoutException -> "TIMEOUT"
            is UnknownHostException -> "DNS"
            else -> "OTHER"
        })
    }
}) {
    val source = int().takeUnless { it == -1 }?.let {
        require(it in causes.indices)
        causes[it].also { cause -> require(cause is SiteException || cause is SiteAuthCancelledException) }
    }
    TransportFailure(source, flag(), ProbeFailure.valueOf(text()))
}
