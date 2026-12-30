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
    checkNotNull(nativeResponsePlan(code, check, reporter)) { "Rust HTTP response plan unavailable" }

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
