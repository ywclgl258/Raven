package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers

/** Parses WebVTT thumbnail tracks whose cue payloads point to sprite regions. */
object WebVttSpriteParser {
    private val timing = Regex("""(\S+)[ \t]+-->[ \t]+(\S+)(?:[ \t]+.*)?""")
    private val timestamp = Regex("""(?:(\d\d+):)?([0-5]\d):([0-5]\d)\.(\d\d\d)""")
    private val coordinates = Regex("""xywh=(?:pixel:)?(\d+),(\d+),(\d+),(\d+)""")

    data class SpriteRect(val x: Int, val y: Int, val width: Int, val height: Int) {
        fun fitsWithin(sheetWidth: Int, sheetHeight: Int): Boolean =
            x in 0 until sheetWidth && y in 0 until sheetHeight &&
                width in 1..(sheetWidth - x) && height in 1..(sheetHeight - y)
    }

    data class Cue(
        val startMs: Long,
        val endMs: Long,
        val spriteUrl: String,
        val rect: SpriteRect,
    )

    class Timeline internal constructor(val cues: List<Cue>) {
        // Keep the greatest end time up to each cue so gaps and overlapping cues are handled.
        private val maxEndMs = LongArray(cues.size)

        init {
            var maxEnd = 0L
            for (index in cues.indices) {
                maxEnd = maxOf(maxEnd, cues[index].endMs)
                maxEndMs[index] = maxEnd
            }
        }

        /** Returns the last-starting active cue. Cue ends are exclusive. */
        fun cueAt(positionMs: Long): Cue? {
            var low = 0
            var high = cues.size
            while (low < high) {
                val middle = low + (high - low) / 2
                if (cues[middle].startMs <= positionMs) low = middle + 1 else high = middle
            }
            for (index in low - 1 downTo 0) {
                if (maxEndMs[index] <= positionMs) break
                val cue = cues[index]
                if (cue.endMs > positionMs) return cue
            }
            return null
        }
    }

    fun parse(text: String): Timeline = rustTimeline(text) ?: kotlinTimeline(text)

    internal fun rustTimeline(source: String): Timeline? = RustParsers.parseText(107, source) {
        Timeline(buildList {
            while (hasRemaining()) {
                val start = long()
                val end = long()
                val url = text()
                val rect = SpriteRect(int(), int(), int(), int())
                require(start in 0 until end && url.isNotEmpty() && rect.width > 0 && rect.height > 0)
                add(Cue(start, end, url, rect))
            }
        })
    }

    internal fun kotlinTimeline(text: String): Timeline {
        val lines = text.removePrefix("\uFEFF").lineSequence().iterator()
        val header = lines.next()
        if (header != "WEBVTT" && !header.startsWith("WEBVTT ") && !header.startsWith("WEBVTT\t")) {
            return Timeline(emptyList())
        }
        while (lines.hasNext() && lines.next().isNotBlank()) {
            // Header metadata ends at the first blank line.
        }

        val cues = ArrayList<Cue>()
        while (lines.hasNext()) {
            val firstLine = lines.next().trim()
            if (firstLine.isEmpty()) continue
            val metadataBlock = firstLine == "NOTE" || firstLine.startsWith("NOTE ") ||
                firstLine.startsWith("NOTE\t") || firstLine == "STYLE" || firstLine == "REGION"
            val timingLine = when {
                metadataBlock || "-->" in firstLine -> firstLine
                lines.hasNext() -> lines.next().trim()
                else -> break
            }
            if (timingLine.isEmpty()) continue
            val times = if (metadataBlock) null else timing.matchEntire(timingLine)
            var firstPayloadLine = true
            while (lines.hasNext()) {
                val line = lines.next().trim()
                if (line.isEmpty()) break
                if (firstPayloadLine && times != null) {
                    parseCue(times, line)?.let(cues::add)
                }
                firstPayloadLine = false
            }
        }
        cues.sortBy(Cue::startMs)
        return Timeline(cues)
    }

    private fun parseCue(times: MatchResult, payload: String): Cue? {
        val start = parseTimestamp(times.groupValues[1]) ?: return null
        val end = parseTimestamp(times.groupValues[2]) ?: return null
        if (start >= end) return null

        val fragmentIndex = payload.indexOf('#')
        if (fragmentIndex <= 0) return null
        val spriteUrl = payload.substring(0, fragmentIndex)
        val rect = coordinates.matchEntire(payload.substring(fragmentIndex + 1)) ?: return null
        val x = rect.groupValues[1].toIntOrNull() ?: return null
        val y = rect.groupValues[2].toIntOrNull() ?: return null
        val width = rect.groupValues[3].toIntOrNull() ?: return null
        val height = rect.groupValues[4].toIntOrNull() ?: return null
        if (width == 0 || height == 0) return null
        return Cue(start, end, spriteUrl, SpriteRect(x, y, width, height))
    }

    private fun parseTimestamp(value: String): Long? {
        val parts = timestamp.matchEntire(value)?.groupValues ?: return null
        val hours = if (parts[1].isEmpty()) 0L else parts[1].toLongOrNull() ?: return null
        val remainder = parts[2].toLong() * 60_000L + parts[3].toLong() * 1_000L + parts[4].toLong()
        if (hours > (Long.MAX_VALUE - remainder) / 3_600_000L) return null
        return hours * 3_600_000L + remainder
    }
}
