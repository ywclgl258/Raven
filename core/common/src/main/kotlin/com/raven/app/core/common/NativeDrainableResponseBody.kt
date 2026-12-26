package com.raven.app.core.common

import java.io.File

/**
 * A streaming response body whose remaining bytes can be drained directly by the Rust
 * transport into a local file, with optional SHA-256 hashing inside Rust. No response body
 * byte ever crosses the JNI boundary or enters the JVM heap.
 */
interface NativeDrainableResponseBody {
    /** True while no byte has been read through the JVM stream and the native handle is live. */
    val canDrainDirectly: Boolean

    /**
     * Stream the remaining body straight into [tempFile], creating parent directories as needed.
     * The temp file is removed on any failure. Call only while [canDrainDirectly] is true and
     * before any other read.
     */
    fun drainToFile(
        tempFile: File,
        maxBytes: Long,
        expectedBytes: Long? = null,
        computeSha256: Boolean = false,
        allowEmpty: Boolean = true,
        imageKey: ByteArray? = null,
        offlineDownload: Boolean = false,
    ): NativeFileDrainResult

    /** Close the underlying native stream without blocking, aborting an active drain. */
    fun cancelNativeDrain()
}
