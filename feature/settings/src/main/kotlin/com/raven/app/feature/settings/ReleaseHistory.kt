package com.raven.app.feature.settings

data class ReleaseHighlights(val tag: String, val points: List<String>) {
    val summary = points.map { point ->
        val end = point.indexOf('。')
        when {
            end in 1..48 -> point.take(end + 1)
            point.length > 48 -> point.take(48).trimEnd { it.isHighSurrogate() || it.isWhitespace() } + "…"
            else -> point
        }
    }
}

data class ReleaseHistory(val versions: List<ReleaseHighlights>, val complete: Boolean)

/** Keeps the selected APK independent of any release descriptions returned by the list API. */
internal class ReleaseHistoryBuilder(
    currentVersion: String,
    targetVersion: String,
    initial: List<ReleaseHighlights> = emptyList(),
) {
    private val installed = requireNotNull(parseSemVer(currentVersion))
    private val target = requireNotNull(parseSemVer(targetVersion))
    private val versions = sortedMapOf<ParsedVersion, ReleaseHighlights>(reverseOrder())
    var includesInstalledVersion = false
        private set

    init {
        initial.forEach { entry -> parseSemVer(entry.tag)?.let { versions[it] = entry } }
    }

    fun add(release: GitHubReleaseDto) {
        add(listOf(ReleaseNotesDto(release.tagName, release.name, release.body, release.draft, release.prerelease)))
        add(release.history)
    }

    fun add(entries: List<ReleaseNotesDto>) {
        entries.filterNot { it.draft || it.prerelease }.forEach { entry ->
            val version = parseSemVer(entry.tagName) ?: return@forEach
            if (version.prerelease != null) return@forEach
            if (version.compareTo(installed) == 0) includesInstalledVersion = true
            if (version <= installed || version > target) return@forEach
            val existing = versions[version]
            if (existing != null && existing.points.isNotEmpty()) return@forEach
            versions[version] = entry.highlights()
        }
    }

    fun build(complete: Boolean = includesInstalledVersion) = ReleaseHistory(versions.values.toList(), complete)
}

private val listMarker = Regex("""^(?:[-*+•·]|\d+[.、)])\s*""")
private val changeBoundary = Regex("""；|(?<=。)\s*(?=新增|增加|支持|优化|改进|修复|解决)""")
private val sectionHeading = Regex("""^#+\s*(?:(?:渡鸦|Raven)\s*)?[vV]?\d+(?:\.\d+)+.*|^#+\s*(?:更新日志|本次更新|新增功能|功能优化|优化|修复|问题修复)$""")
private val technicalLine = Regex(
    """^(?:支持 Android [\d.]+ 及以上|安装说明|下载地址|完整更新日志|Full Changelog|https?://|SHA-?256|[a-f0-9]{64}\b)""",
    RegexOption.IGNORE_CASE,
)

internal fun ReleaseNotesDto.highlights(): ReleaseHighlights {
    val tag = tagName.trim()
    val points = body.orEmpty().take(RavenUpdater.MAX_RELEASE_NOTES_CHARS)
        .lineSequence()
        .map { cleanMarkdownText(it).replace("**", "").replace("`", "") }
        .filterNot { sectionHeading.matches(it) || it == "---" }
        .map { it.trimStart('#', ' ').replaceFirst(listMarker, "").trim() }
        .flatMap { changeBoundary.splitToSequence(it) }
        .map { it.trim() }
        .filterNot { it.isBlank() || technicalLine.containsMatchIn(it) }
        .distinct()
        .toList()
    val title = name.orEmpty().trim().takeUnless {
        it.isBlank() || it == tag || it == "Raven $tag" || it == "Raven ${tag.removePrefix("v")}"
    }
    return ReleaseHighlights(tag, points.ifEmpty { listOfNotNull(title) })
}
