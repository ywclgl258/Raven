package com.raven.app.shared.bridge

import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Pinned at build time from SiteManifest. Files alone never add entries to the browser. */
class BundledWasm private constructor(
    val id: String,
    val group: String,
    private val size: Int,
    private val digest: String,
) {
    val filename: String get() = "$id.wasm"

    fun matches(summary: PluginSummaryModel): Boolean = summary.id == id && summary.primaryKind == group

    /** Bound reads to the advertised size and return the exact bytes verified for this load. */
    fun readVerified(input: InputStream): ByteArray? = input.use { source ->
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = source.read(bytes, offset, size - offset)
            if (count <= 0) return null
            offset += count
        }
        if (source.read() != -1) return null
        bytes.takeIf { MessageDigest.getInstance("SHA-256").digest(it).toHexString() == digest }
    }

    suspend fun load(
        bridge: RavenCoreBridge,
        input: InputStream,
        fallback: (() -> InputStream)? = null,
    ): PluginSummaryModel {
        val bytes = readVerified(input) ?: fallback?.let { readVerified(it()) }
        requireNotNull(bytes) { "WASM digest mismatch for $id" }
        currentCoroutineContext().ensureActive()
        return bridge.loadWasmPlugin(bytes, expectedId = id, expectedKind = group)
    }

    companion object {
        fun readCatalog(input: InputStream): Map<String, BundledWasm> {
            val entries = input.bufferedReader().useLines { lines ->
                lines.map { line ->
                    val fields = line.split("  ")
                    require(fields.size == 4) { "Invalid WASM manifest row" }
                    val (digest, filename, length, group) = fields
                    val id = filename.removeSuffix(".wasm")
                    require(id.isNotEmpty() && id != filename && id.all { it in 'a'..'z' || it in '0'..'9' || it == '_' })
                    require(digest.length == 64 && digest.all { it in 'a'..'f' || it in '0'..'9' })
                    val size = length.toInt()
                    require(size in 1 until 256 * 1024)
                    BundledWasm(id, group, size, digest)
                }.toList()
            }
            require(entries.isNotEmpty()) { "Missing WASM plugins" }
            val catalog = entries.associateBy { it.id }
            require(catalog.size == entries.size) { "Duplicate WASM plugin ID" }
            return catalog
        }
    }
}
