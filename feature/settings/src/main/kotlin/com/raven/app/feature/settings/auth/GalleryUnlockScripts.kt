package com.raven.app.feature.settings.auth

/**
 * JavaScript driver for [GalleryUnlockActivity].
 *
 * It never solves, spoofs, or bypasses a challenge. It only clicks the site's own
 * `[data-reading-button]` ("继续阅读") control on each reader page, waits for the site's own
 * code to append the remaining photos, and reports the collected image URLs back to Android.
 * When Cloudflare requires an interactive check, the site renders it inside the same visible
 * WebView and the user completes it as normal.
 */
internal object GalleryUnlockScripts {

    /**
     * Shared collector: returns ordered `{url, full}` pairs. `full` prefers the wrapper's
     * `data-image-url` (xl original) and falls back to the `<img>` src (md/lg).
     */
    private const val COLLECT = """
        function(){
          var arts = [].slice.call(document.querySelectorAll('main article[data-photo-index]'));
          return arts.map(function(a){
            var idx = parseInt(a.getAttribute('data-photo-index')||'0', 10);
            var wrap = a.querySelector('[data-image-url]');
            var img = a.querySelector('img');
            var full = wrap ? (wrap.getAttribute('data-image-url')||'') : '';
            var src = img ? (img.currentSrc || img.getAttribute('src') || '') : '';
            return {idx: idx, url: src, full: full || src};
          }).filter(function(o){ return o.url && o.url.indexOf('https://')===0; })
            .sort(function(x,y){ return x.idx - y.idx; });
        }
    """

    /** Discover albumId and the reader page count from the first page's own pagination. */
    const val DISCOVER_PAGES = """
        (function(){
          try {
            var album = document.querySelector('[data-reading-gate]');
            var albumId = album ? album.getAttribute('data-album-id') : null;
            var last = 1;
            document.querySelectorAll('a[href]').forEach(function(a){
              var m = (a.getAttribute('href')||'').match(/\/album\/[0-9a-fA-F-]+\/(\d+)\s*$/);
              if (m) last = Math.max(last, parseInt(m[1], 10));
            });
            return JSON.stringify({albumId: albumId, pages: last});
          } catch(e) { return JSON.stringify({error: String(e)}); }
        })()
    """

    /** Read the current page without clicking (already-revealed or first batch). */
    fun readCurrent(): String = "(function(){ return JSON.stringify({done:true, items:($COLLECT)()}); })()"

    /**
     * Click the site's continue button and wait until the grid stops growing. Resolves with the
     * ordered list of `{url, full}` for the whole page.
     */
    fun revealCurrent(maxWaitMs: Int = 20_000): String = """
        (function(){
          return new Promise(function(resolve){
            var collect = $COLLECT;
            var deadline = Date.now() + $maxWaitMs;
            var before = collect().length;
            var btn = document.querySelector('[data-reading-button]');
            if (!btn) { resolve(JSON.stringify({done:true, items:collect()})); return; }
            try { btn.click(); } catch(e) {}
            var stable = 0;
            var timer = setInterval(function(){
              var items = collect();
              if (items.length > before) {
                stable++;
                if (stable >= 3) { clearInterval(timer); resolve(JSON.stringify({done:true, items:items})); return; }
              } else if (Date.now() > deadline) {
                clearInterval(timer); resolve(JSON.stringify({done:false, items:items}));
              }
            }, 700);
          });
        })()
    """
}
