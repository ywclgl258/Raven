package com.raven.app.sites.audio

import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import com.raven.app.core.sitespi.stringOrNull
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeDouble
import com.raven.app.core.sitespi.safeBoolOrNull
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeObject

/** Work category/language metadata and Chinese description formatting for ASMR Online. */
internal object Asmr100WorkMetadata {

    fun buildWorkCategories(workJson: JsonObject): List<TagRef> = buildList {
        val age = workJson.stringOrNull("age_category_string")?.lowercase(Locale.ROOT)
        when (age) {
            "general" -> add(
                TagRef(
                    slug = "\$age:general\$",
                    label = "全年龄",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:general\$"),
                ),
            )
            "r15" -> add(
                TagRef(
                    slug = "\$age:r15\$",
                    label = "R15",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:r15\$"),
                ),
            )
            "adult" -> add(
                TagRef(
                    slug = "\$age:adult\$",
                    label = "R18",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:adult\$"),
                ),
            )
        }
        if (workJson.safeBoolOrNull("has_subtitle") == true) {
            add(
                TagRef(
                    slug = Asmr100QueryBuilder.SECTION_SUBTITLED,
                    label = "带字幕",
                    namespace = "feature",
                    url = "${Asmr100QueryBuilder.BASE_URL}/works?subtitle=1",
                ),
            )
        }
        resolveLanguageCode(workJson)?.let { langCode ->
            val label = languageLabelForCode(langCode) ?: return@let
            add(
                TagRef(
                    slug = "\$lang:$langCode\$",
                    label = label,
                    namespace = "language",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$lang:$langCode\$"),
                ),
            )
        }
    }

    fun buildWorkDescription(
        workJson: JsonObject,
        workId: String,
        trackSummary: Asmr100TrackSummary,
    ): String {
        val lines = ArrayList<String>()

        val badges = buildList {
            add("作品号：$workId")
            when (workJson.stringOrNull("age_category_string")?.lowercase(Locale.ROOT)) {
                "general" -> add("全年龄")
                "r15" -> add("R15")
                "adult" -> add("R18")
            }
            resolveLanguageLabel(workJson)?.let { add(it) }
            if (workJson.safeBoolOrNull("has_subtitle") == true || trackSummary.subtitleCount > 0) {
                add("含字幕")
            }
        }
        lines.add(badges.joinToString(" · "))

        val circleName = (workJson.safeObject("circle")?.stringOrNull("name") ?: workJson.stringOrNull("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            ?.takeIf { it.isNotBlank() }
        val vas = Asmr100WorkParsers.voiceActorsFrom(workJson).map { it.name }
        val creatorParts = buildList {
            circleName?.let { add("社团：$it") }
            if (vas.isNotEmpty()) add("声优：${vas.joinToString(" / ")}")
        }
        if (creatorParts.isNotEmpty()) {
            lines.add(creatorParts.joinToString(" · "))
        }

        val release = workJson.stringOrNull("release")?.takeIf { it.isNotBlank() }
        val createDate = workJson.stringOrNull("create_date")?.takeIf { it.isNotBlank() && it != release }
        val durationSec = workJson.safeLong("duration")?.toInt()?.takeIf { it > 0 }
            ?: trackSummary.totalDurationSeconds.takeIf { it > 0 }
        val timeParts = buildList {
            release?.let { add("发售：$it") }
            createDate?.let { add("收录：$it") }
            durationSec?.let { add("时长：${formatChineseDuration(it)}") }
        }
        if (timeParts.isNotEmpty()) {
            lines.add(timeParts.joinToString(" · "))
        }

        buildDescriptionStatLine(workJson)?.let(lines::add)
        buildDescriptionAssetLine(trackSummary)?.let(lines::add)
        buildDescriptionEditionLine(workJson)?.let(lines::add)

        return lines.joinToString("\n")
    }

    internal fun resolveLanguageLabel(node: JsonObject): String? =
        resolveLanguageCode(node)?.let(::languageLabelForCode)

    fun formatChineseDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return buildString {
            if (hours > 0) append("${hours} 小时 ")
            if (mins > 0 || hours > 0) append("${mins} 分 ")
            append("${secs} 秒")
        }.trim()
    }

    private fun resolveLanguageCode(node: JsonObject): String? {
        val transLang = node.safeObject("translation_info")?.stringOrNull("lang")
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
        if (transLang != null) return transLang
        val attrs = node.stringOrNull("work_attributes").orEmpty()
        return when {
            attrs.contains("CHI_HANS") -> "CHI_HANS"
            attrs.contains("CHI_HANT") -> "CHI_HANT"
            attrs.contains("ENG") -> "ENG"
            attrs.contains("JPN") -> "JPN"
            else -> null
        }
    }

    private fun languageLabelForCode(code: String): String? = when (code.uppercase(Locale.ROOT)) {
        "CHI_HANS" -> "简体中文"
        "CHI_HANT" -> "繁体中文"
        "CHI" -> "中文"
        "JPN" -> "日本語"
        "ENG" -> "English"
        "KO_KR", "KOR" -> "한국어"
        else -> null
    }

    private fun buildDescriptionStatLine(workJson: JsonObject): String? {
        val dlCount = workJson.safeLong("dl_count")?.takeIf { it > 0L }
        val rate = workJson.safeDouble("rate_average_2dp")?.takeIf { it > 0.0 && it <= 5.0 }
        val rateCount = workJson.safeInt("rate_count")?.takeIf { it > 0 }
        val reviewCount = workJson.safeInt("review_count")?.takeIf { it > 0 }
        val price = workJson.safeInt("price")?.takeIf { it > 0 }
        val statParts = buildList {
            dlCount?.let { add("销量：$it") }
            if (rate != null) {
                val formattedRate = String.format(Locale.ROOT, "%.2f", rate)
                val suffix = if (rateCount != null) " ($rateCount 评)" else ""
                add("评分：$formattedRate ★$suffix")
            }
            reviewCount?.let { add("评论：$it") }
            price?.let { add("售价：¥$it") }
        }
        return statParts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun buildDescriptionAssetLine(trackSummary: Asmr100TrackSummary): String? {
        val assetParts = buildList {
            if (trackSummary.streams.isNotEmpty()) add("${trackSummary.streams.size} 条音轨")
            if (trackSummary.subtitleCount > 0) add("${trackSummary.subtitleCount} 份字幕")
            if (trackSummary.scriptCount > 0) add("${trackSummary.scriptCount} 份台本")
            if (trackSummary.imageCount > 0) add("${trackSummary.imageCount} 张特典图")
        }
        return assetParts.takeIf { it.isNotEmpty() }?.let { "内容：${it.joinToString(" · ")}" }
    }

    private fun buildDescriptionEditionLine(workJson: JsonObject): String? {
        val editions = workJson.safeArray("other_language_editions_in_db")
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { ed ->
                val edId = ed.stringOrNull("source_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val edLang = ed.stringOrNull("lang")?.takeIf { it.isNotBlank() } ?: "其他版本"
                "$edLang ($edId)"
            }
            .orEmpty()
        return editions.takeIf { it.isNotEmpty() }?.let { "关联语言版本：${it.joinToString(" / ")}" }
    }
}
