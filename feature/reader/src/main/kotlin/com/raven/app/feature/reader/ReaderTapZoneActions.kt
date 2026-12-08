package com.raven.app.feature.reader

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Tap regions addressable by a custom map. Left/right/top/bottom edges and the centre are the
 * five zones every preset can express; a custom map overrides the preset only for zones it
 * defines.
 */
enum class TapZoneRegion(val id: String, val label: String) {
    LEFT_EDGE("LEFT_EDGE", "左侧"),
    RIGHT_EDGE("RIGHT_EDGE", "右侧"),
    TOP_EDGE("TOP_EDGE", "顶部"),
    BOTTOM_EDGE("BOTTOM_EDGE", "底部"),
    CENTER("CENTER", "中央"),
    ;

    companion object {
        fun fromId(raw: String?): TapZoneRegion? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Action a custom tap region can trigger. [NONE] swallows the tap without side effects. */
enum class TapZoneMappedAction(val id: String, val label: String) {
    PREVIOUS("PREVIOUS", "上一页"),
    NEXT("NEXT", "下一页"),
    TOGGLE_CHROME("TOGGLE_CHROME", "切换界面"),
    NONE("NONE", "无"),
    ;

    companion object {
        fun fromId(raw: String?): TapZoneMappedAction? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Persisted JSON shape; a flat region→action map keeps the payload tiny and human-editable. */
@Serializable
private data class TapZoneActionsPayload(
    @SerialName("regions") val regions: Map<String, String> = emptyMap(),
)

/**
 * Custom tap-zone action map decoded from `reader_preferences.tap_zone_actions`.
 * `null` (the whole value or an unreadable payload) means "follow the built-in preset".
 */
data class TapZoneActionsMap(
    val actions: Map<TapZoneRegion, TapZoneMappedAction>,
) {
    val isEmpty: Boolean get() = actions.isEmpty()

    fun actionFor(region: TapZoneRegion): TapZoneMappedAction? = actions[region]

    fun encode(): String = json.encodeToString(
        TapZoneActionsPayload.serializer(),
        TapZoneActionsPayload(actions.mapKeys { it.key.id }.mapValues { it.value.id }),
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        val EMPTY = TapZoneActionsMap(emptyMap())

        /** Decodes a persisted payload, falling back to [EMPTY] for null/blank/corrupt input. */
        fun decode(raw: String?): TapZoneActionsMap {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return EMPTY
            val payload = runCatching { json.decodeFromString(TapZoneActionsPayload.serializer(), trimmed) }
                .getOrNull() ?: return EMPTY
            val mapped = payload.regions.mapNotNull { (regionKey, actionKey) ->
                val region = TapZoneRegion.fromId(regionKey) ?: return@mapNotNull null
                val action = TapZoneMappedAction.fromId(actionKey) ?: return@mapNotNull null
                region to action
            }.toMap()
            return if (mapped.isEmpty()) EMPTY else TapZoneActionsMap(mapped)
        }
    }
}

/** Outcome of consulting a custom map before the built-in preset. */
internal sealed interface CustomTapResolution {
    /** No custom mapping for this region: fall through to the preset hit-test. */
    data object Fallback : CustomTapResolution
    /** The tap is intentionally swallowed (mapped to 无). */
    data object Consumed : CustomTapResolution
    data class Action(val action: TapZoneAction) : CustomTapResolution
}

/**
 * Hit-test a normalized tap against a custom map. Edge zones win over centre; the map is only
 * consulted when it defines at least one region, so `null`/empty keeps the preset behavior.
 */
internal fun resolveCustomTapAction(
    xFraction: Float,
    yFraction: Float,
    map: TapZoneActionsMap?,
): CustomTapResolution {
    if (map == null || map.isEmpty) return CustomTapResolution.Fallback
    if (!xFraction.isFinite() || !yFraction.isFinite()) return CustomTapResolution.Fallback
    val x = xFraction.coerceIn(0f, 1f)
    val y = yFraction.coerceIn(0f, 1f)
    val region = when {
        x < 0.30f -> TapZoneRegion.LEFT_EDGE
        x > 0.70f -> TapZoneRegion.RIGHT_EDGE
        y < 0.22f -> TapZoneRegion.TOP_EDGE
        y > 0.78f -> TapZoneRegion.BOTTOM_EDGE
        else -> TapZoneRegion.CENTER
    }
    return when (val action = map.actionFor(region) ?: return CustomTapResolution.Fallback) {
        TapZoneMappedAction.PREVIOUS -> CustomTapResolution.Action(TapZoneAction.PREVIOUS)
        TapZoneMappedAction.NEXT -> CustomTapResolution.Action(TapZoneAction.NEXT)
        TapZoneMappedAction.TOGGLE_CHROME -> CustomTapResolution.Action(TapZoneAction.TOGGLE_CHROME)
        TapZoneMappedAction.NONE -> CustomTapResolution.Consumed
    }
}
