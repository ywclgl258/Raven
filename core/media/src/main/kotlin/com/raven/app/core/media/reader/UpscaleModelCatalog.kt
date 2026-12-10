package com.raven.app.core.media.reader

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class UpscaleModelCatalog(
    val version: Int = 1,
    val defaultModelId: String,
    val models: List<UpscaleModelEntry>,
    /** Native inference engines per ABI; never bundled with the APK, downloaded on first use. */
    val engines: List<UpscaleEngineEntry> = emptyList(),
) {
    fun defaultModel(): UpscaleModelEntry? =
        models.firstOrNull { it.id == defaultModelId } ?: models.firstOrNull()
}

/** Downloadable native engine artifact (e.g. `libncnn.so`) for one ABI. */
@Serializable
data class UpscaleEngineEntry(
    val abi: String,
    val libName: String,
    val sizeBytes: Long,
    val sha256: String,
    val url: String,
    val fallbackUrl: String = "",
    val license: String = "",
) {
    val urls: List<String> get() = listOf(url, fallbackUrl).filter { it.isNotBlank() }
}

/** Picks the engine artifact for the most preferred supported ABI. */
internal fun selectUpscaleEngine(
    engines: List<UpscaleEngineEntry>,
    supportedAbis: List<String>,
): UpscaleEngineEntry? = supportedAbis.firstNotNullOfOrNull { abi ->
    engines.firstOrNull { it.abi.equals(abi, ignoreCase = true) }
}

@Serializable
data class UpscaleModelEntry(
    val id: String,
    val displayName: String,
    val description: String,
    val scale: Int,
    val sizeBytes: Long,
    val sha256: String,
    val url: String,
    val fallbackUrl: String = "",
    val paramName: String,
    val binName: String,
    val inputName: String,
    val outputName: String,
    val prePad: Int,
    val internalCrop: Boolean,
    val license: String,
)

internal object UpscaleModelCatalogLoader {
    private const val TAG = "UpscaleModelCatalog"
    private const val CATALOG_ASSET = "raven_sr/model_catalog.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun load(context: Context): UpscaleModelCatalog? = try {
        context.assets.open(CATALOG_ASSET).bufferedReader().use { reader ->
            json.decodeFromString<UpscaleModelCatalog>(reader.readText())
        }.also { catalog ->
            if (catalog.models.isEmpty()) {
                RavenLog.w(TAG, "Model catalog is empty")
            }
        }
    } catch (error: Throwable) {
        RavenLog.w(TAG, "Unable to read $CATALOG_ASSET", error)
        null
    }
}
