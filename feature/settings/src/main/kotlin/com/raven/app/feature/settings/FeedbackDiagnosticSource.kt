package com.raven.app.feature.settings

import java.io.File

/**
 * Contract between the settings feedback screen and the platform diagnostic log installed by `:app`.
 *
 * Implemented by `RavenDiagnostics` in `:app`, which owns device fields and diagnostic storage.
 */
interface FeedbackDiagnosticSource {
    /** Returns an upload-ready temporary report. The caller deletes it after use. */
    fun snapshot(): File?

    /** Bytes currently held by the rolling log, shown in the toggle subtitle. */
    fun bytes(): Long

    fun isVerbose(): Boolean

    /** Enables DEBUG-level capture for the current process only (never persisted). */
    fun setVerbose(enabled: Boolean)

    /** Latest recorded error, so the user can see what will be attached. */
    fun lastErrorSummary(): String?

    /** True when a crash record from a previous run exists. */
    fun hasCrashRecord(): Boolean

    /** Summarizes recent OS process exit reasons (API 30+), without stack traces or URLs. */
    fun processExitSummary(): String? = null
}

/** Fallback used in JVM tests and previews where the Android log is not installed. */
class EmptyFeedbackDiagnosticSource : FeedbackDiagnosticSource {
    override fun snapshot(): File? = null
    override fun bytes(): Long = 0L
    override fun isVerbose(): Boolean = false
    override fun setVerbose(enabled: Boolean) = Unit
    override fun lastErrorSummary(): String? = null
    override fun hasCrashRecord(): Boolean = false
}
