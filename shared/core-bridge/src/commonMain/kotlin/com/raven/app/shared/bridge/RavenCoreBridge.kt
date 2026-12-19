package com.raven.app.shared.bridge

data class CoreHealthSnapshot(
    val coreVersion: String,
    val sqliteVersion: String,
    val dbUserVersion: Int,
    val loadedPluginCount: Int,
    val targetArch: String,
)

data class PluginSummaryModel(
    val id: String,
    val name: String,
    val primaryKind: String,
    val version: String,
)

expect class RavenCoreBridge : AutoCloseable {
    fun healthCheck(): CoreHealthSnapshot
    fun kvPut(key: String, value: String)
    fun kvGet(key: String): String?
    fun listPlugins(): List<PluginSummaryModel>
    suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel
    suspend fun pingPlugin(siteId: String, input: String): String
    override fun close()

    companion object {
        fun open(dbPath: String): RavenCoreBridge
    }
}
