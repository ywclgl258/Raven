package com.raven.app.core.common

import com.raven.app.core.common.log.RavenLog

enum class FailureReason {
    MISSING_OR_UNLOADABLE_LIBRARY,
    ABI_OR_LINK_ERROR,
    PROTOCOL_VERSION_MISMATCH,
}

class RustCoreStartupException(
    val reason: FailureReason,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

object RustCoreStartupVerifier {
    fun requireReady(
        requirePlugins: Boolean,
        requireSqlite: Boolean = false,
        loadLibrary: () -> Boolean = { RustParsers.loadOrThrow(); true },
        readContractVersion: () -> Int? = RustContract::version,
        expectedVersion: Int = RustParsers.CONTRACT_VERSION,
    ) {
        if (!requirePlugins && !requireSqlite) return

        val actual = try {
            if (!loadLibrary()) {
                throw RustCoreStartupException(
                    FailureReason.MISSING_OR_UNLOADABLE_LIBRARY,
                    "${System.mapLibraryName(ravenJniLibraryName())} is missing, has an incompatible ABI, or could not be loaded",
                )
            }
            readContractVersion()
        } catch (error: UnsatisfiedLinkError) {
            throw RustCoreStartupException(
                FailureReason.ABI_OR_LINK_ERROR,
                "Failed to link ${System.mapLibraryName(ravenJniLibraryName())}: incompatible ABI or missing JNI symbol",
                error,
            )
        }

        if (actual != expectedVersion) {
            throw RustCoreStartupException(
                FailureReason.PROTOCOL_VERSION_MISMATCH,
                "Rust native contract version mismatch: expected $expectedVersion, actual $actual",
            )
        }
        RavenLog.i("RustCoreStartup", "Rust native contract version $actual verified")
    }
}
