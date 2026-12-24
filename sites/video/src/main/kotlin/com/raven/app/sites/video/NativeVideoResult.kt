package com.raven.app.sites.video

import com.raven.app.core.common.RustContract

// RustParsers counts a null decoder result as a rejected frame. Unwrap domain errors after decoding.
internal class NativeVideoResult<out T>(val value: T?) {
    companion object {
        fun invalid(operation: Int): NativeVideoResult<Nothing> {
            check(!RustContract.legacyViolation()) { "Legacy Kotlin execution of operation $operation while forbidden" }
            return NativeVideoResult(null)
        }
    }
}
