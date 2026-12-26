package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.CancellationException

/**
 * Executes [attempt] across ordered [hosts], reporting successes and failures while always
 * rethrowing [CancellationException] and [SiteException.Cancelled].
 *
 * When [preferFirstError] is true (default), the first failure is preserved across subsequent
 * mirror fallbacks so downstream error classification reflects the primary host failure.
 */
suspend fun <T> retryAcrossHosts(
    hosts: List<String>,
    onSuccess: ((host: String) -> Unit)? = null,
    onFailure: ((host: String, error: Throwable) -> Unit)? = null,
    accept: (T) -> Boolean = { true },
    shouldReportFailure: (Throwable) -> Boolean = { true },
    shouldContinue: (Throwable) -> Boolean = { true },
    preferFirstError: Boolean = true,
    fallbackError: () -> Throwable,
    attempt: suspend (host: String) -> T,
): T {
    var chosenError: Throwable? = null
    for (host in hosts) {
        try {
            val result = attempt(host)
            if (accept(result)) {
                onSuccess?.invoke(host)
                return result
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (error is SiteException.Cancelled) throw error
            if (!shouldContinue(error)) throw error
            if (shouldReportFailure(error)) {
                onFailure?.invoke(host, error)
            }
            if (!preferFirstError || chosenError == null) {
                chosenError = error
            }
        }
    }
    throw chosenError ?: fallbackError()
}

/**
 * Convenience wrapper that reports host health back to this [HostRouter].
 */
suspend fun <T> HostRouter.retryWithLease(
    routeKey: String,
    hosts: List<String>,
    accept: (T) -> Boolean = { true },
    shouldReportFailure: (Throwable) -> Boolean = { true },
    shouldContinue: (Throwable) -> Boolean = { true },
    preferFirstError: Boolean = true,
    fallbackError: () -> Throwable,
    attempt: suspend (host: String) -> T,
): T = retryAcrossHosts(
    hosts = hosts,
    onSuccess = { host -> reportHostSuccess(host, routeKey) },
    onFailure = { host, error -> reportHostFailure(host, routeKey, error) },
    accept = accept,
    shouldReportFailure = shouldReportFailure,
    shouldContinue = shouldContinue,
    preferFirstError = preferFirstError,
    fallbackError = fallbackError,
    attempt = attempt,
)
