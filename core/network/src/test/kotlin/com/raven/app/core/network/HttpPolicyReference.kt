package com.raven.app.core.network

import com.raven.app.core.model.SiteException
import com.raven.app.core.network.BrowserHeaders.Facts
import com.raven.app.core.network.BrowserHeaders.Plan
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

// Retain the pre-cutover results for differential tests without packaging a second execution path.
internal fun SiteHttpRequest.kotlinPlan(active: Boolean, challenge: Boolean): HttpPlan {
    val client = when (kind) {
        SiteRequestKind.PROBE -> if (followRedirects) "probeFollowRedirects" else "probe"
        SiteRequestKind.IMAGE -> when {
            !followRedirects -> "imageNoRedirect"
            !allowRetry -> "imageNoRetry"
            else -> "image"
        }
        else -> buildString {
            append(kind.name.lowercase())
            if (!allowCookies || sessionScope != RequestSessionScope.SITE) append("NoCookie")
            if (!followRedirects) append("NoRedirect")
            else if (!allowRetry) append("NoRetry")
        }
    }
    val body = method != SiteHttpMethod.GET && method != SiteHttpMethod.HEAD
    return HttpPlan(
        client = client,
        noStore = !allowCache || authEpoch != null || active || challenge,
        singleExchange = kind == SiteRequestKind.API && !followRedirects && !allowRetry,
        hasBody = body,
        oneShot = body && !allowRetry,
        maxBytes = maxResponseBytes?.coerceIn(1L, 32L shl 20) ?: SiteHttpClient.maxResponseBytesFor(kind),
        timeoutMs = timeoutMs?.takeIf { it > 0L },
    )
}

internal fun kotlinResponsePlan(code: Int, check: Boolean?, reporter: Boolean): HttpResponsePlan {
    val map = check != null || (code >= 400 && reporter)
    val outcome = if (!map) HttpOutcome.OK else when (code) {
        in 200..299 -> HttpOutcome.OK
        401 -> HttpOutcome.AUTH
        403 -> HttpOutcome.FORBIDDEN
        404 -> HttpOutcome.MISSING
        429 -> HttpOutcome.RATE_LIMIT
        509 -> HttpOutcome.QUOTA
        else -> HttpOutcome.NETWORK
    }
    val inspect = map && (code == 403 || code == 503 || (code in 200..299 && check == true))
    val possibleError = outcome != HttpOutcome.OK || inspect
    return HttpResponsePlan(outcome, inspect, possibleError && check != null, possibleError && reporter, code == 429)
}

internal fun kotlinFailure(causes: List<Throwable>): TransportFailure = TransportFailure(
    source = causes.take(9).firstOrNull { it is SiteException || it is SiteAuthCancelledException },
    tls = causes.any { it is SSLException || it is CertificateException },
    diagnostic = causes.take(8).firstNotNullOfOrNull {
        when (it) {
            is UnknownHostException -> ProbeFailure.DNS
            is SSLException -> ProbeFailure.SSL
            is SocketTimeoutException -> ProbeFailure.TIMEOUT
            else -> null
        }
    } ?: ProbeFailure.OTHER,
)

internal fun BrowserHeaders.kotlinPlan(input: Facts): Plan = with(input) {
    val media = kind == SiteRequestKind.MEDIA
    val hook = known && (media || kind == SiteRequestKind.IMAGE)
    val source = when {
        !known -> 0
        hook && mediaReferer -> 3
        pageReferer -> 2
        base -> 1
        else -> 0
    }
    val override = if (kind == SiteRequestKind.PAGE && timeout > readTimeout) {
        timeout.coerceAtMost(40_000L).toInt()
    } else 0
    fun shape(accept: String, dest: String, mode: String, site: String = relation) = Plan(
        known && customAgent, source, hook, override, known, media, dest == "document", accept, dest, mode, site,
    )
    when {
        media -> shape("*/*", "video", "no-cors", if (known) relation else "cross-site")
        !known -> shape("", "", "", "")
        kind == SiteRequestKind.API || apiHost -> shape(ACCEPT_API, "empty", "cors")
        kind == SiteRequestKind.IMAGE || imagePath -> shape(ACCEPT_IMAGE, "image", "no-cors")
        else -> shape(ACCEPT_DOCUMENT, "document", "navigate", "same-origin")
    }
}
