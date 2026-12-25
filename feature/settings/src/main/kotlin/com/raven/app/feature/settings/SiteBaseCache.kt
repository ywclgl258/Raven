package com.raven.app.feature.settings

import com.raven.app.core.network.HostPacer
import java.io.File
import com.raven.app.core.network.RavenHttpClient
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.source

/** The pin comes from the signed APK, never from a mutable index or a network response. */
class SiteBaseCache(
    client: RavenHttpClient,
    pacer: HostPacer,
    private val folder: File,
    private val pin: String,
    siteRoot: String = GITHUB_SITE_ROOT,
    fallbackRoot: String? = VPS_SITE_ROOT.takeIf { siteRoot == GITHUB_SITE_ROOT },
) {
    private val sources = SiteSources(client, pacer, "$siteRoot/packages/$pin.dex",
        fallbackRoot?.let { "$it/packages/$pin.dex" })
    val file = folder.resolve("$pin.dex")

    init {
        require(pin.matches(Regex("[0-9a-f]{64}")))
    }

    /**
     * Returns the read-only base package after proving its SHA-256 equals the APK pin. The digest is
     * streamed, and callers load the file by path so ART can compile it like any secondary dex
     * instead of interpreting an in-memory copy on every launch.
     */
    suspend fun verifiedFile(bundled: (() -> ByteArray)? = null): File {
        if (file.isFile && file.length() in 1L..MAX_BYTES.toLong() && !file.canWrite() && file.sha256Hex() == pin) {
            return file
        }
        val bytes = bundled?.invoke()?.also {
            require(it.size in 1..MAX_BYTES && channelDigest(it) == pin) { "Invalid bundled site baseline" }
        } ?: requireNotNull(sources.firstAvailable { channel ->
            val download = channel.fetch(channel.manifestUrl.toString(), MAX_BYTES)
            if (download.code == 404) return@firstAvailable null
            require(download.code == 200 && channelDigest(download.bytes) == pin) { "Invalid site baseline" }
            download.bytes
        }) { "Missing site baseline" }
        check(folder.isDirectory || folder.mkdirs())
        val stage = File.createTempFile("base-", ".tmp", folder)
        try {
            stage.outputStream().use { stream ->
                check(stage.setReadOnly())
                stream.write(bytes)
                stream.fd.sync()
            }
            if (!stage.renameTo(file)) {
                // Some filesystems cannot overwrite a read-only corrupt entry with rename.
                check(file.isFile && file.delete() && stage.renameTo(file))
            }
        } finally {
            if (stage.exists()) check(stage.delete())
        }
        // The loader reads the file, not these bytes, so prove what actually landed on disk.
        check(file.sha256Hex() == pin) { "Stored site baseline does not match its pin" }
        return file
    }

    private fun File.sha256Hex(): String = HashingSink.sha256(blackholeSink()).use { sink ->
        source().buffer().use { it.readAll(sink) }
        sink.hash.hex()
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
