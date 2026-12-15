package com.raven.app.sites.comic

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun wnacgFeedHtml(items: List<Pair<Int, String>>, nextHref: String? = null): String = buildString {
    append("<html><body>")
    for ((aid, title) in items) {
        append(
            """
            <div class="gallary_item">
              <div class="pic_box"><img src="//t2.wnimg1.ru/data/t/00/$aid.jpg" /></div>
              <div class="info">
                <div class="title"><a href="/photos-index-aid-$aid.html">$title</a></div>
                <div class="info_col">24張圖片，創建於2026-01-01</div>
              </div>
            </div>
            """.trimIndent(),
        )
    }
    if (nextHref != null) {
        append("""<div class="paginator"><span class="thispage">1</span><a href="$nextHref">2</a></div>""")
    }
    append("</body></html>")
}

internal fun jmCatalogueHtml(host: String): String = """
    <html><body>
      <div class="list-col">
        <div class="thumb-overlay-albums">
          <a href="/album/500001/sample-comic">
            <img data-original="https://cdn-msp.18comic.ink/media/albums/500001_3x4.jpg" />
          </a>
        </div>
        <span class="video-title">JM Sample Album</span>
      </div>
      <ul class="pagination">
        <li><a href="https://$host/albums?o=mr&amp;page=2">2</a></li>
      </ul>
    </body></html>
""".trimIndent()

internal fun jmAlbumHtml(): String = """
    <html><head><meta name="description" content="Multi-chapter comic description" /></head><body>
      <h1 id="book-name">JM Multi-Chapter Title</h1>
      <img itemprop="image" data-original="https://cdn-msp.18comic.ink/media/albums/500001.jpg" />
      <a class="reading" href="/photo/500010">開始閱讀</a>
      <div id="episode-block">
        <ul class="episode">
          <li><a href="/photo/500010">第1話</a></li>
          <li><a href="/photo/500011">第2話</a></li>
        </ul>
      </div>
    </body></html>
""".trimIndent()

internal fun jmChapterHtml(chapterId: Long = 500010L, scrambleId: Long = 220980L): String = """
    <html><body>
      <h1 class="pull-left">JM Multi-Chapter Title 第1話</h1>
      <script>
        var scramble_id = $scrambleId;
        var aid = $chapterId;
        var speed = '0';
      </script>
      <div class="scramble-page" id="00001.webp">
        <img id="album_photo_0" data-page="0" data-original="https://cdn-msp.18comic.ink/media/photos/$chapterId/00001.webp" />
      </div>
      <div class="scramble-page" id="00002.gif">
        <img id="album_photo_1" data-page="1" data-original="https://cdn-msp2.18comic.ink/media/photos/$chapterId/00002.gif" />
      </div>
    </body></html>
""".trimIndent()

internal val sampleHashA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789ab012f"
// bucket for sampleHashA: last(1)='f' + last(3).take(2)='12' -> 0xf12 = 3858
internal val sampleHashB = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876540040"
// bucket for sampleHashB: last(1)='0' + last(3).take(2)='04' -> 0x004 = 4

internal val sampleGgJs = """
    'use strict';
    var gg = {
      m: function(g) {
        var o = 0;
        switch (g) {
          case 3858:
          case 100:
            o = 1;
            break;
        }
        return o;
      },
      b: '1740000000/'
    };
""".trimIndent()

internal fun packBigEndianInts(ids: List<Int>): ByteArray {
    val buf = ByteBuffer.allocate(ids.size * 4).order(ByteOrder.BIG_ENDIAN)
    ids.forEach { buf.putInt(it) }
    return buf.array()
}

internal fun galleryJs(id: Int, title: String = "Hitomi Book $id", blocked: Boolean = false): String = """
    var galleryinfo = {
      "id": "$id",
      "title": "$title",
      "japanese_title": "日本語タイトル $id",
      "language": "chinese",
      "language_localname": "中文",
      "type": "doujinshi",
      "date": "2026-02-01 12:00:00-05",
      "blocked": $blocked,
      "artists": [{"artist": "alpha artist"}],
      "groups": [{"group": "beta circle"}],
      "parodys": [{"parody": "original"}],
      "characters": [{"character": "heroine"}],
      "tags": [
        {"tag": "sole female", "female": "1", "male": ""},
        {"tag": "glasses", "female": "", "male": "1"}
      ],
      "files": [
        {"hash": "$sampleHashA", "width": 1200, "height": 1700, "name": "01.webp"},
        {"hash": "$sampleHashB", "width": 1200, "height": 1700, "name": "02.webp"}
      ]
    };
""".trimIndent()
