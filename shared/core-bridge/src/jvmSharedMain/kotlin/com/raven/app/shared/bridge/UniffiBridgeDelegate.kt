package com.raven.app.shared.bridge

import uniffi.raven_core.FfiCoreHealth
import uniffi.raven_core.FfiPluginSummary
import uniffi.raven_core.RavenCoreEngine

internal fun FfiCoreHealth.toSnapshot(): CoreHealthSnapshot = CoreHealthSnapshot(
    coreVersion = coreVersion,
    sqliteVersion = sqliteVersion,
    dbUserVersion = dbUserVersion,
    loadedPluginCount = loadedPluginCount.toInt(),
    targetArch = targetArch,
)

internal fun FfiPluginSummary.toModel(): PluginSummaryModel = PluginSummaryModel(
    id = id,
    name = name,
    primaryKind = primaryKind,
    version = version,
)

internal class UniffiBridgeDelegate(
    private val engine: RavenCoreEngine,
) : AutoCloseable {
    fun healthCheck(): CoreHealthSnapshot = engine.healthCheck().toSnapshot()
    fun kvPut(key: String, value: String) = engine.kvPut(key, value)
    fun kvGet(key: String): String? = engine.kvGet(key)
    fun listPlugins(): List<PluginSummaryModel> = engine.listPlugins().map { it.toModel() }
    suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel =
        engine.loadWasmPlugin(wasmBytes).toModel()
    suspend fun pingPlugin(siteId: String, input: String): String =
        engine.pingPlugin(siteId, input)
    override fun close() = engine.close()
}
