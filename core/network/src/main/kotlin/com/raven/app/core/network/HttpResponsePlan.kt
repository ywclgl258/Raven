package com.raven.app.core.network

import com.raven.app.core.common.RustParsers

internal enum class HttpOutcome { OK, AUTH, FORBIDDEN, MISSING, RATE_LIMIT, QUOTA, NETWORK }

internal data class HttpResponsePlan(
    val outcome: HttpOutcome,
    val inspect: Boolean,
    val raise: Boolean,
    val report: Boolean,
    val penalize: Boolean,
)

/** A null check means a raw request: expose HTTP failures to the plugin without throwing. */
internal fun responsePlan(code: Int, check: Boolean?, reporter: Boolean): HttpResponsePlan =
    nativeResponsePlan(code, check, reporter) ?: kotlinResponsePlan(code, check, reporter)

internal fun nativeResponsePlan(code: Int, check: Boolean?, reporter: Boolean): HttpResponsePlan? =
    RustParsers.request(600, {
        int(code)
        flag(check != null)
        flag(check == true)
        flag(reporter)
    }) {
        HttpResponsePlan(HttpOutcome.valueOf(text()), flag(), flag(), flag(), flag()).also {
            require(!it.raise || check != null)
            require(!it.report || reporter)
            require(it.penalize == (code == 429))
        }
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
