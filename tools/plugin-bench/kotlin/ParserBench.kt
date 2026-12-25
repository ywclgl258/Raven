@file:JvmName("ParserBench")

package bench

import android.database.sqlite.SQLiteDatabase
import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.sortedByNaturalName
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.WebVttSpriteParser
import com.raven.app.sites.audio.Asmr100DirectoryParsers
import com.raven.app.sites.audio.Asmr100Parsers
import com.raven.app.sites.audio.Asmr100QueryBuilder
import com.raven.app.sites.audio.Asmr100SitePlugin
import com.raven.app.sites.audio.nativeWorks
import com.raven.app.sites.audio.parseFeedResponse
import com.raven.app.sites.audio.parseJsonObject
import com.raven.app.sites.comic.kotlinWordPage
import com.raven.app.sites.comic.pageWordMatches
import com.raven.app.sites.comic.rustWordPage
import com.raven.app.sites.gallery.XxArchivePage
import com.raven.app.sites.gallery.XxCosplayParser
import com.raven.app.sites.novel.LinovelibDescriptor
import com.raven.app.sites.novel.LinovelibParsers
import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException
import java.nio.ByteBuffer
import java.util.Random
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.jsoup.Jsoup
import org.jsoup.select.Selector

private const val SAMPLES = 60

private fun catalogFixture(size: Int) = buildString {
    append("<div id='volume-list'>")
    repeat(size / 20) { volume ->
        append("<div class='volume'><h2 class='v-line'>卷 $volume</h2>")
        append("<a class='volume-cover'><img src='https://example.org/$volume.jpg'></a>")
        append("<ul class='chapter-list'>")
        repeat(20) {
            val id = volume * 20 + it
            append("<li><a href='/novel/1/$id.html#read'>第 $id 章 &amp; 序</a></li>")
        }
        append("<li><a href='/novel/2/0.html'>其他书</a></li></ul></div>")
    }
    append("</div>")
}.toByteArray()

private val benchChapterLink = Regex("^/novel/(\\d+)/(\\d+)\\.html$")

private fun benchKotlinCatalog(novelId: String, catalogHtml: String): List<NovelVolume> {
    val doc = Jsoup.parse(catalogHtml, LinovelibDescriptor.BASE_URL)
    val heading = Selector.evaluatorOf("h2.v-line")
    val cover = Selector.evaluatorOf("a.volume-cover img")
    val links = Selector.evaluatorOf("ul.chapter-list li a[href]")
    return doc.select("div#volume-list div.volume").mapNotNull { vol ->
        val volumeTitle = vol.select(heading).firstOrNull()?.text()?.trim().orEmpty()
        val img = vol.select(cover).firstOrNull()
        val rawCover = img?.let { el ->
            listOf("data-original", "data-src", "src").firstNotNullOfOrNull { attr ->
                el.attr(attr).trim().takeIf { it.isNotEmpty() }
            }
        }.orEmpty()
        val volumeCover = when {
            rawCover.startsWith("//") -> "https:$rawCover"
            rawCover.startsWith("/") -> "${LinovelibDescriptor.BASE_URL}$rawCover"
            else -> rawCover
        }
        val chapters = vol.select(links).mapNotNull { a ->
            val href = a.attr("href").trim().substringBefore('#').substringBefore('?')
            val path = href.removePrefix(LinovelibDescriptor.BASE_URL)
                .removePrefix("https://linovelib.com")
                .removePrefix("http://linovelib.com")
            val match = benchChapterLink.matchEntire(path) ?: return@mapNotNull null
            if (match.groupValues[1] != novelId) return@mapNotNull null
            val chapterId = match.groupValues[2]
            val chapterTitle = a.text().trim()
            if (chapterTitle.isEmpty()) return@mapNotNull null
            NovelChapterRef(
                id = chapterId,
                title = chapterTitle,
                url = "${LinovelibDescriptor.BASE_URL}$path",
                volumeTitle = volumeTitle,
            )
        }
        if (chapters.isEmpty()) null else NovelVolume(volumeTitle, volumeCover, chapters)
    }
}

private fun actorFixture(size: Int) = (1..size).joinToString(",", "[null,{},", "]") {
    val name = if (it % 5 == 0) "  声优   A$it " else "声优B$it"
    """{"id":$it,"name":"$name","count":${it * 31 % 73}}"""
}.toByteArray()

private fun indexFixture(size: Int, sorted: Boolean): ByteArray {
    val random = Random(42)
    val data = ByteBuffer.allocate((size + 1) * 4).putInt(size)
    repeat(size) { data.putInt(if (sorted) it + 1 else random.nextInt(3_000_000) + 1) }
    return data.array()
}

private suspend fun <T> compare(
    case: String,
    body: ByteArray,
    kotlin: suspend (ByteArray) -> T,
    rust: (ByteArray) -> T,
) {
    measure(case, body.size, { kotlin(body) }, { rust(body) })
}

private suspend fun <T> measure(case: String, bytes: Int, kotlin: suspend () -> T, rust: () -> T) {
    val expected = kotlin()
    val times = Array(2) { LongArray(SAMPLES) }
    // The sparse sort path needs its own ART warmup after the large bitmap cases.
    val warmup = if (bytes < 8192) 600 else 80
    for (round in -warmup until SAMPLES) {
        repeat(2) { slot ->
            val index = (round + slot) and 1
            val start = System.nanoTime()
            val result = if (index == 0) kotlin() else rust()
            val elapsed = System.nanoTime() - start
            val same = if (result is ByteArray && expected is ByteArray) result.contentEquals(expected) else result == expected
            check(same) { "$case result mismatch, round $round" }
            if (round >= 0) times[index][round] = elapsed
        }
    }
    listOf("kotlin", "rust-jni").forEachIndexed { index, label ->
        println("$case,$bytes,$label," + times[index].joinToString(","))
    }
}

/** Positive and negative controls run outside the timing loop on both ART and the JVM. */
private fun checkTransport() {
    val body = byteArrayOf(1, 2, 3)
    check(ResponseStreams.readHttpBody(body.inputStream(), -1, 4) {}.contentEquals(body))
    try {
        ResponseStreams.readHttpBody(body.inputStream(), 4, 4) {}
        error("Short response accepted")
    } catch (expected: ProtocolException) {
        check(expected.message?.isNotBlank() == true)
    }
    val reset = IOException("peer closed")
    val broken = object : InputStream() {
        override fun read(): Int = throw reset
    }
    try {
        ResponseStreams.readHttpBody(broken, -1, 4) {}
        error("Peer reset not propagated")
    } catch (expected: IOException) {
        check(expected === reset)
    }
    val abandoned = CancellationException("caller stopped")
    try {
        ResponseStreams.readHttpBody(broken, -1, 4) { throw abandoned }
        error("Cancellation not propagated")
    } catch (expected: CancellationException) {
        check(expected === abandoned)
    }
}

private fun checkReadingSql() {
    SQLiteDatabase.create(null).use { db ->
        db.execSQL("CREATE TABLE reading_sessions (id INTEGER PRIMARY KEY, site_id TEXT, media_id TEXT, " +
            "media_kind TEXT, started_at INTEGER, media_title TEXT, duration_ms INTEGER, pages_read INTEGER)")
        db.execSQL("INSERT INTO reading_sessions VALUES " +
            "(1,'a','b','COMIC',1,'old',12,2),(2,'a','b','COMIC',10,'new',42,3)," +
            "(3,'a','b','NOVEL',20,'other',999,4)")
        fun sql(op: Int, filtered: Boolean) = checkNotNull(RustParsers.request(op, { flag(filtered) }) { text() })
        db.rawQuery(sql(86, true), arrayOf("COMIC")).use { check(it.moveToFirst() && it.getLong(0) == 54L) }
        db.rawQuery(sql(87, true), arrayOf("COMIC", "5", "COMIC", "5", "1")).use {
            check(it.moveToFirst() && it.getLong(2) == 42L && it.getString(3) == "new")
        }
        db.rawQuery(sql(88, false), arrayOf("10", "10", "1")).use { check(it.count == 3) }
    }
}

private suspend fun measureAudioFeed() {
    val plugin = Asmr100SitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest) = error("Unexpected HTTP call")
    })
    val request = FeedRequest(SiteId.ASMR100, section = "latest")
    val works = (1..24).joinToString(",") {
        """{"id":$it,"title":"作品 $it","duration":240,"rate_average_2dp":4.7,"name":"社团 $it","has_subtitle":true,
           "tags":[{"name":"L","i18n":{"zh-cn":"标签","ja-jp":"名前"}}],"vas":[{"name":"声优 $it"}]}"""
    }
    val json = """{"pagination":{"totalCount":240,"pageSize":24},"works":[$works]}"""
    measure("works-24", json.toByteArray().size,
        { plugin.parseFeedResponse(plugin.parseJsonObject(json), request, 1, null, true) },
        { checkNotNull(plugin.nativeWorks(json, request, 1, null, true)) },
    )
}

fun main(args: Array<String>) {
    val sample = indexFixture(1000, false)
    check(rustWordPage(sample, 0, true) == null)
    if (args.singleOrNull() == "fallback") {
        check(!RustParsers.load())
        checkTransport()
        runBlocking { check(pageWordMatches(sample, 0, true) == kotlinWordPage(sample, 0, true)) }
        println("fallback-ok")
        return
    }
    check(RustParsers.load()) { "Native library missing" }
    checkTransport()
    if (args.singleOrNull() != "desktop") checkReadingSql()
    check(RustParsers.request(50, { int(12) }) {
        check(int() == 42)
        List(42) { text() }.all { it.contains("TRIGGER", ignoreCase = true) }
    } == true)
    check(RustParsers.request(40, {
        text("API")
        text("POST")
        repeat(9) { flag(false) }
        long(4000)
    }) {
        text() == "apiNoCookieNoRedirect" && flag() && flag() && flag() && flag() &&
            long() == (16L shl 20) && long() == 4000L
    } == true)
    runBlocking {
        measureAudioFeed()
        val body = ByteArray(262144) { (it * 73).toByte() }
        val guard = Runnable {}
        for ((name, length) in listOf("fixed" to body.size.toLong(), "stream" to -1L)) {
            measure("$name-262144", body.size,
                { ResponseStreams.kotlinBytes(body.inputStream(), length, 16L shl 20, guard) },
                { ResponseStreams.readHttpBody(body.inputStream(), length, 16L shl 20, guard) },
            )
        }
        val albums = (1..60).joinToString("", "<main>", "</main>") {
            "<a href='/albums/test-$it' class='break-inside-avoid'>" +
                "<img src='https://media.xxcosplay.com/test-$it.webp' width='600' height='800'>" +
                "<span aria-label='20 images'></span><h3>Album $it</h3></a>"
        }
        val source = XxArchivePage(albums, "https://xxcosplay.com/", false)
        val request = FeedRequest(SiteId.XXCOSPLAY, section = "latest")
        check(XxCosplayParser.feed(Jsoup.parse(source.html, source.location), request, false).items.size == 60)
        measure("albums-60", albums.length,
            { XxCosplayParser.feed(Jsoup.parse(source.html, source.location), request, false) },
            { checkNotNull(XxCosplayParser.rustFeed(source, request)) },
        )
        val cues = buildString {
            append("WEBVTT\n\n")
            repeat(1000) {
                val seconds = (it % 59).toString().padStart(2, '0')
                append("00:$seconds.000 --> 00:$seconds.900\nimage$it.jpg#xywh=0,0,12,14\n\n")
            }
        }
        check(WebVttSpriteParser.kotlinTimeline(cues).cues.size == 1000)
        measure("cues-1000", cues.length,
            { WebVttSpriteParser.kotlinTimeline(cues).cues },
            { checkNotNull(WebVttSpriteParser.rustTimeline(cues)).cues },
        )
        val tags = (1..1000).joinToString(",", "[", "]") {
            """{"name":"Tag +$it","i18n":{"zh-cn":{"name":"标签$it"},"ja-jp":{"name":"タグ$it"}},"count":$it}"""
        }.toByteArray()
        compare("tags-1000", tags, {
            Asmr100Parsers.parseTagsDirectory(Json.parseToJsonElement(String(it, Charsets.UTF_8)).jsonArray)
        }, { checkNotNull(Asmr100DirectoryParsers.rustTags(String(it, Charsets.UTF_8))) })
        val tricky = listOf("a!", "A1", "A01", "a", "a0000", "a00", "1", "", "2", "A1", "第2卷", "第10卷")
        check(checkNotNull(RustParsers.naturalOrder(tricky)).toList() == NaturalSortComparator.kotlinOrder(tricky))
        check(RustParsers.naturalOrder(listOf("page１", "page2")) == null)
        val symbols = "abAc_!0.00123456章节 "
        val corpus = Random(135)
        val varied = List(1024) {
            buildString { repeat(corpus.nextInt(26)) { append(symbols[corpus.nextInt(symbols.length)]) } }
        }
        check(checkNotNull(RustParsers.naturalOrder(varied)).toList() == NaturalSortComparator.kotlinOrder(varied))
        val random = Random(42)
        val names = List(1000) { "第${random.nextInt(50)}卷/Page${random.nextInt(300)}.jpg" }
        check(names.sortedByNaturalName { it } == names.sortedWith(NaturalSortComparator))
        measure("names-1000", names.sumOf { (it.length + 1) * 4 },
            { NaturalSortComparator.kotlinOrder(names).map(names::get) },
            { checkNotNull(RustParsers.naturalOrder(names)).map(names::get) },
        )
        for (asc in listOf(true, false)) {
            for (offset in listOf(0, 12, 996, Int.MAX_VALUE)) {
                check(rustWordPage(sample, offset, asc) == kotlinWordPage(sample, offset, asc))
            }
            val dense = indexFixture(4096, true)
            for (offset in listOf(0, 63, 64, 127, 3001, 4094, 4096, Int.MAX_VALUE)) {
                check(rustWordPage(dense, offset, asc) == kotlinWordPage(dense, offset, asc))
            }
        }
        check(rustWordPage(ByteArray(8), 0, false) == null)
        val circles = """[{"name":"日+ 🎧 *~","count":3},{"name":" a "},{"name":"A","count":-1}]"""
        check(Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_CIRCLES, circles) ==
            Asmr100Parsers.parseCirclesDirectory(Json.parseToJsonElement(circles).jsonArray))
        check(Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_VAS, """[{"name":"A","count":"2"}]""") == null)
        val mixed = String(catalogFixture(40), Charsets.UTF_8).replace("第 0 章", "<b>第 0 章</b>")
        check(checkNotNull(LinovelibParsers.rustCatalog("1", mixed)) == benchKotlinCatalog("1", mixed))
        check(LinovelibParsers.parseCatalog("1", mixed) == benchKotlinCatalog("1", mixed))
        val book = String(catalogFixture(40), Charsets.UTF_8)
            .replace("/novel/1/", "https://linovelib.com/novel/239/")
            .replace("img src=", "img data-src='//covers.example.org/book.jpg' src=")
        check(LinovelibParsers.rustCatalog("239", book) == benchKotlinCatalog("239", book))
        for (size in listOf(1000, 40)) {
            compare("html-$size", catalogFixture(size), {
                benchKotlinCatalog("1", String(it, Charsets.UTF_8))
            }, { checkNotNull(LinovelibParsers.rustCatalog("1", String(it, Charsets.UTF_8))) })
        }
        for (size in listOf(3000, 50)) {
            compare("json-$size", actorFixture(size), {
                Asmr100Parsers.parseVasDirectory(Json.parseToJsonElement(String(it, Charsets.UTF_8)).jsonArray)
            }, {
                checkNotNull(Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_VAS, String(it, Charsets.UTF_8)))
            })
        }
        for ((name, bytes) in listOf(
            "sorted-510000" to indexFixture(510000, true),
            "random-510000" to indexFixture(510000, false),
            "random-1000" to indexFixture(1000, false),
        )) {
            compare(name, bytes, { kotlinWordPage(it, 12, false) }, { checkNotNull(rustWordPage(it, 12, false)) })
        }
    }
    println("bench-ok")
}
