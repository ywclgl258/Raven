package com.raven.app.shared.bridge

import uniffi.raven_core.RavenCoreEngine

actual class RavenCoreBridge private constructor(
    private val delegate: UniffiBridgeDelegate,
) : AutoCloseable {
    actual fun healthCheck(): CoreHealthSnapshot = delegate.healthCheck()
    actual fun kvPut(key: String, value: String) = delegate.kvPut(key, value)
    actual fun kvGet(key: String): String? = delegate.kvGet(key)
    actual fun listPlugins(): List<PluginSummaryModel> = delegate.listPlugins()
    actual suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel =
        delegate.loadWasmPlugin(wasmBytes)
    actual suspend fun pingPlugin(siteId: String, input: String): String =
        delegate.pingPlugin(siteId, input)
    actual override fun close() = delegate.close()

    actual companion object {
        actual fun open(dbPath: String): RavenCoreBridge =
            RavenCoreBridge(UniffiBridgeDelegate(RavenCoreEngine.open(dbPath)))
    }
}
