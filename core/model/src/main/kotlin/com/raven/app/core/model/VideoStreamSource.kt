package com.raven.app.core.model

// The pinned site DEX calls VideoStream's existing constructor and the v1 worker uses strict JSON.
// Reserve a readable label prefix so those two contracts stay unchanged. Never infer from a URL.
private val sourceIdPattern = Regex("""[A-Za-z0-9_-]+""")
private const val PREFIX = "线路["
private const val SEPARATOR = "] · "
private fun validSource(id: String) = id.length in 1..32 && sourceIdPattern.matches(id)

val VideoStream.sourceId: String?
    get() = if (label.startsWith(PREFIX)) {
        label.substringAfter(PREFIX).substringBefore(SEPARATOR, "").takeIf(::validSource)
    } else null

val VideoStream.qualityCaption: String
    get() = if (sourceId == null) label else label.substringAfter(SEPARATOR)

fun VideoStream.withSourceId(id: String): VideoStream {
    require(validSource(id))
    require(quality.isNotBlank()) { "A source needs an independent quality key" }
    val caption = qualityCaption.ifBlank { quality }
    return copy(label = "$PREFIX$id$SEPARATOR$caption")
}

fun VideoStream.sameSelectionAs(other: VideoStream): Boolean =
    url == other.url && quality == other.quality && sourceId == other.sourceId
