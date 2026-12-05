package com.raven.app.sites.gallery

internal object CosersloveTestFixtures {
    const val BASE = "https://coserslove.com"
    const val ALBUM = "11111111-1111-4111-8111-111111111111"
    const val SECOND_ALBUM = "22222222-2222-4222-8222-222222222222"
    const val IMAGE = "33333333-3333-4333-8333-333333333333"
    const val COVER = "https://img.coserslove.com/pic/$ALBUM/$IMAGE/md.avif"

    val LISTING = """
        <!doctype html>
        <html><head><title>Sample landscape galleries</title></head><body>
          <main>
            <div class="masonry-grid">
              <article class="masonry-item">
                <a href="/album/$ALBUM?ref=sample">
                  <img src="$COVER" alt="Meadow thumbnail" width="600" height="800">
                  <h3>Meadow &amp; Sky</h3>
                </a>
              </article>
              <article class="masonry-item">
                <a href="/album/$SECOND_ALBUM">
                  <img src="$COVER" alt="River Walk">
                </a>
              </article>
              <article class="masonry-item">
                <a href="/album/$ALBUM"><h3>Duplicate card</h3></a>
              </article>
              <article class="masonry-item">
                <a href="/album/bad-id"><h3>Invalid album ID</h3></a>
              </article>
            </div>
            <nav aria-label="Pagination">
              <a href="/page/2">Next</a>
              <a href="$BASE/page/321">Last</a>
              <a href="https://example.invalid/page/900">Another site</a>
              <a href="/tag/forest/page/999">Another listing</a>
            </nav>
          </main>
          <nav><a href="/page/1000">Outside the pagination navigation</a></nav>
        </body></html>
    """.trimIndent()
}
