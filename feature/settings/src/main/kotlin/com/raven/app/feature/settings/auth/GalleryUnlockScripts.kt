package com.raven.app.feature.settings.auth

/**
 * Synchronous JavaScript driver for [GalleryUnlockActivity].
 *
 * Android's `evaluateJavascript` returns the expression value immediately and does **not** await a
 * Promise, so every script here returns a plain JSON string. The Activity polls [collect] on a timer
 * instead of resolving a Promise inside the page.
 *
 * It never solves, spoofs, or bypasses a challenge. It only clicks the site's own continue/expand
 * control, waits for the site's own code to append the remaining photos, and reports image URLs.
 */
internal object GalleryUnlockScripts {

    private const val EXPAND_BUTTON_PATTERN =
        "/(继续阅读|展开剩余|展开全文|加载更多|显示更多|continue reading|load more|show more|続きを読む)/i"

    private const val CHALLENGE_TITLE = "/just a moment|checking your browser|verify you are human|请稍候/i"

    /**
     * Returns `{"items":[{url,full}]}` for the whole page.
     *
     * Primary path reads `main article[data-photo-index]` wrappers. When a site instead renders a
     * plain `<img>` grid under a media CDN (CosersLove), it falls back to every image whose host is
     * one of [mediaHosts], deduplicated in DOM order.
     */
    private val expandProbe = """
        function visible(el) { return !!el && el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden'; }
        var btn = document.querySelector('[data-reading-button]');
        if (!visible(btn)) {
          var re = $EXPAND_BUTTON_PATTERN;
          btn = [].slice.call(document.querySelectorAll('button, a')).find(function(el){
            return visible(el) && re.test((el.textContent||'').trim());
          });
        }
        if (!btn && visible(window.ravenExpandControl)) btn = window.ravenExpandControl;
        var pendingLoad = !!(btn && (btn.disabled || btn.getAttribute('aria-busy') === 'true'));
    """

    fun collect(mediaHosts: List<String>): String {
        val hosts = mediaHosts
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",") { "\"" + it.replace("\\", "").replace("\"", "") + "\"" }
        return """
            (function(){
              try {
                if ($CHALLENGE_TITLE.test(document.title || '')) return JSON.stringify({challenge: true});
                var hosts = [$hosts];
                $expandProbe
                var pending = !!btn || pendingLoad;
                var arts = [].slice.call(document.querySelectorAll('main article[data-photo-index]'));
                var out = arts.map(function(a){
                  var idx = parseInt(a.getAttribute('data-photo-index')||'0', 10);
                  var wrap = a.querySelector('[data-image-url]');
                  var img = a.querySelector('img');
                  var full = wrap ? (wrap.getAttribute('data-image-url')||'') : '';
                  var src = img ? (img.currentSrc || img.getAttribute('src') || '') : '';
                  return {idx: idx, url: src, full: full || src};
                }).filter(function(o){ return o.url && o.url.indexOf('https://')===0; })
                  .sort(function(x,y){ return x.idx - y.idx; });
                if (out.length > 0) return JSON.stringify({items: out, pending: pending});
                var seen = {};
                out = [];
                var imgs = [].slice.call(document.querySelectorAll('img'));
                imgs.forEach(function(img){
                  var src = img.currentSrc || img.getAttribute('src') || '';
                  if (src.indexOf('https://') !== 0) return;
                  if (hosts.length > 0) {
                    var host = '';
                    try { host = (new URL(src)).host.toLowerCase(); } catch(e) { return; }
                    if (hosts.indexOf(host) < 0) return;
                  }
                  if (seen[src]) return;
                  seen[src] = 1;
                  out.push({idx: out.length, url: src, full: src});
                });
                return JSON.stringify({items: out, pending: pending});
              } catch(e) { return JSON.stringify({items: [], error: String(e)}); }
            })()
        """
    }

    /** Clicks the site's expand control once. Returns `'1'` when clicked, `'0'` when absent. */
    fun clickExpand(): String = """
        (function(){
          try {
            $expandProbe
            if (!btn || pendingLoad) return '0';
            window.ravenExpandControl = btn;
            btn.click();
            return '1';
          } catch(e) { return '0'; }
        })()
    """

    /** Discover challenge state, albumId, title and page count from the first page. */
    fun discoverPages(): String = """
        (function(){
          try {
            var title = document.title || '';
            var challenge = $CHALLENGE_TITLE.test(title);
            if (challenge) return JSON.stringify({challenge: true});
            var album = document.querySelector('[data-reading-gate]');
            var albumId = album ? album.getAttribute('data-album-id') : null;
            var name = title.split(' - ')[0].trim();
            if (!name) { var h1 = document.querySelector('h1'); if (h1) name = (h1.textContent||'').trim(); }
            var last = 1;
            var lastLink = document.querySelector("a[aria-label='Last page']");
            if (lastLink) {
              var lm = (lastLink.getAttribute('href')||'').match(/\/(\d+)\s*$/);
              if (!lm || !Number(lm[1])) return JSON.stringify({error: 'invalid pagination'});
              last = Number(lm[1]);
            } else if (!/\/album\/[^/]+\/\d+\/?$/.test(location.pathname) && document.querySelector("a[aria-label='Next page'], a[rel=next]")) {
              return JSON.stringify({error: 'missing pagination'});
            }
            return JSON.stringify({challenge: challenge, albumId: albumId, title: name, pages: last});
          } catch(e) { return JSON.stringify({error: String(e)}); }
        })()
    """
}

internal fun canCommitUnlockPage(
    collected: Set<String>,
    current: Set<String>,
    stable: Boolean,
    pending: Boolean,
): Boolean = stable && !pending && current.any { it !in collected }
