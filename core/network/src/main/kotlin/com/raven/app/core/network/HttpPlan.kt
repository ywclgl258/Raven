package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest

/** Only capability flags and numeric limits cross JNI. Session data stays in the Android transport. */
internal data class HttpPlan(
    val client: String,
    val noStore: Boolean,
    val singleExchange: Boolean,
    val hasBody: Boolean,
    val oneShot: Boolean,
    val maxBytes: Long,
    val timeoutMs: Long?,
)

internal fun SiteHttpRequest.plan(): HttpPlan =
    checkNotNull(nativePlan(false, false)) { "Rust HTTP request plan unavailable" }

internal fun SiteHttpRequest.writePolicy(packet: RustParsers.Packet, active: Boolean, challenge: Boolean) {
    with(packet) {
        text(kind.name)
        text(method.name)
        flag(sessionScope == RequestSessionScope.SITE)
        flag(allowCookies)
        flag(followRedirects)
        flag(allowRetry)
        flag(allowCache)
        flag(authEpoch != null)
        flag(active)
        flag(challenge)
        flag(maxResponseBytes != null)
        maxResponseBytes?.let { long(it) }
        long(timeoutMs ?: 0L)
    }
}

internal fun SiteHttpRequest.nativePlan(active: Boolean, challenge: Boolean): HttpPlan? =
    RustParsers.request(40, { writePolicy(this, active, challenge) }) {
        val result = HttpPlan(
            text(), flag(), flag(), flag(), flag(),
            long().also { require(it in 1L..(32L shl 20)) },
            long().takeIf { it > 0L },
        )
        require(result.noStore || (allowCache && authEpoch == null && !active && !challenge))
        require(result.hasBody == (method != SiteHttpMethod.GET && method != SiteHttpMethod.HEAD))
        require(result.oneShot || !result.hasBody || allowRetry)
        result
    }
