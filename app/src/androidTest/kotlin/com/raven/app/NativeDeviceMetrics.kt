package com.raven.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.network.SiteBodyDiagnostics

/** Collect only aggregate operation counts from a build with the installed-base test flag. */
internal class NativeDeviceMetrics {
    private val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
    private val enabled = strict || InstrumentationRegistry.getArguments().getString("ravenMetrics").toBoolean()
    private val initialRejections = if (enabled) RustParsers.rejectedFrames() else emptyMap()
    private val initial = if (enabled) snapshot() else emptyMap()
    private val initialReads = if (enabled) SiteBodyDiagnostics.counts() else emptyMap()
    private val initialApi = if (enabled) SiteBodyDiagnostics.apiCounts() else emptyMap()

    private fun snapshot() = checkNotNull(RustParsers.operationCounts()) { "Expected the instrumented ARM64 library" }

    private fun siteOperation(id: Int): Boolean =
        id in 1..4 || id in 13..15 || id in 30..39 || id in 44..49 ||
            id in 100..339 || id in 350..399 || id in 420..429

    // A window can contain concurrent prefetches. Label the measurement, not the origin of the request.
    private var previous = initial
    private var previousRejections = initialRejections

    fun checkpoint(site: String, phase: String) {
        if (!enabled) return
        val current = snapshot()
        val rejections = RustParsers.rejectedFrames()
        current.forEach { (id, totals) ->
            if (!siteOperation(id)) return@forEach
            val missing = totals.second - (previous[id]?.second ?: 0)
            val rejected = (rejections[id] ?: 0) - (previousRejections[id] ?: 0)
            if (missing > 0 || rejected > 0) {
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("ravenWindow", "$site|$phase|$id|$missing|$rejected")
                })
            }
        }
        previous = current
        previousRejections = rejections
    }

    fun report(vararg requiredMutations: Int) {
        if (!enabled) return
        SiteBodyDiagnostics.apiCounts().forEach { (key, total) ->
            val delta = total - (initialApi[key] ?: 0)
            if (delta > 0) {
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("ravenApi", "$key|$delta")
                })
            }
        }
        SiteBodyDiagnostics.counts().forEach { (key, total) ->
            val delta = total - (initialReads[key] ?: 0)
            if (delta > 0) {
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("ravenRead", "$key|$delta")
                })
            }
        }
        val counts = snapshot().mapValues { (id, values) ->
            val before = initial[id]
            (values.first - (before?.first ?: 0)) to (values.second - (before?.second ?: 0))
        }.filterValues { (success, failure) -> success > 0 || failure > 0 }
        counts.forEach { (id, values) ->
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("ravenNative", "$id|${values.first}|${values.second}")
            })
        }
        val rejected = RustParsers.rejectedFrames().mapValues { (id, value) ->
            value - (initialRejections[id] ?: 0)
        }.filterValues { it > 0 }
        rejected.forEach { (id, count) ->
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("ravenRejected", "$id|$count")
            })
        }
        if (strict && requiredMutations.isEmpty()) {
            val sites = counts.filterKeys(::siteOperation)
            val failed = sites.filterValues { it.second > 0 }.keys + rejected.keys.filter(::siteOperation)
            check(sites.isNotEmpty()) { "No site parser executed" }
            check(failed.isEmpty()) { "Native site operations with missing or rejected results: $failed" }
        }
        requiredMutations.forEach { id ->
            check((counts[1000 + id]?.first ?: 0) > 0) { "Rust mutation $id was not exercised" }
        }
    }
}
