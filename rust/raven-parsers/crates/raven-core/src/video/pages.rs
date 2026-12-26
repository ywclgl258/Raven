use super::{LazyLock, Reader, Regex};

// Match site-specific markup before accepting a search or listing response. A challenge
// page may echo the requested URL, so the negative markers must always win.
pub(super) fn recognize(kind: i32, html: &str) -> Option<bool> {
    // Keep Java's special non-ASCII case folding on its compatibility path.
    if html.contains(['ı', 'İ', 'ſ', 'K']) {
        return None;
    }
    let lower = html.to_ascii_lowercase();
    let any = |markers: &[&str]| markers.iter().any(|s| lower.contains(s));
    if any(&["just a moment", "checking your browser", "cf-mitigated"]) {
        return Some(false);
    }
    let exact = |markers: &[&str]| markers.iter().any(|s| html.contains(s));
    let empty = || {
        any(&[
            "沒有找到",
            "没有找到",
            "找不到",
            "暫無",
            "暂无",
            "no results",
        ])
    };
    let no_matches = || empty() || any(&["nothing found", "無結果", "无结果"]);
    Some(match kind {
        113 => {
            any(&[
                "class=\"grid",
                "/watch/",
                "q=",
                "page=",
                "成人内容提示",
                "我已满 18 岁，进入",
            ]) || no_matches()
        }
        114 => {
            any(&[
                "video-item-container",
                "home-rows-videos-wrapper",
                "name=\"query\"",
                "name='query'",
                "/search?",
                "hanime1.me/search",
                "id=\"sharebtn-title\"",
                "video-details-wrapper",
            ]) || empty()
        }
        115 => {
            any(&[
                "video-item",
                "video-list",
                "main_ctg",
                "hh-person",
                "pagination",
                "video?id=",
                "changepage(",
            ]) || no_matches()
        }
        116 => {
            exact(&[
                "id=\"seo-main-video\"",
                "series-card-text",
                "page-content",
                "name=\"wd\"",
                "search?wd=",
                "display-5",
                "og:url",
            ]) || (html.contains("video-list-item") && exact(&["card-title", "rank-img-wrapper"]))
        }
        117 => {
            html.contains("id=\"ng-state\"")
                && (exact(&[
                    "<app-medias-album",
                    "<video",
                    "<app-search",
                    "<app-tag",
                    "<app-models-album",
                ]) || empty()
                    || any(&["no videos", "nothing found"]))
        }
        118 => {
            any(&[
                "data-video-card-id",
                "class=\"thumbs",
                "list-videos",
                "empty-content",
                "custom_list_videos",
                "list_categories_",
                "list_tags_",
                "list_models_",
                "list_channels_",
                "cs-row",
                "top artists",
                "fs-pager",
                "page-of",
                "/top-characters/",
                "/top-model/",
                "/models/",
                "no videos found",
                "nothing found",
            ]) || empty()
        }
        119 => {
            any(&[
                "list-videos",
                "thumb-holder",
                "video-item",
                "grid1",
                "inside-article",
                "<article",
                "entry-title",
                "wp-content",
                "no-results",
                "empty-content",
                "no videos",
                "nothing found",
                "nothing matched",
                "there is no data in this list",
            ]) || empty()
        }
        120 => {
            any(&[
                "thumbnail group",
                "missav_media-thumbnail",
                "window.searchquery",
                "/genres/",
                "<h1",
            ]) || exact(&["recombee.SearchItems", "videoSearchRecommend"])
                || empty()
        }
        121 => {
            !html.contains("系统安全验证")
                && (any(&[
                    "data-original",
                    "/anime/",
                    "/type/",
                    "playlist",
                    "player_aaaa",
                    "class=\"pagination",
                    "<h1",
                    "not found",
                ]) || no_matches())
        }
        122 => any(&[
            "pcvideolistitem",
            "data-video-vkey",
            "videoblock",
            "viewkey=",
            "videosearchresult",
            "novideos",
            "no results",
            "didn't match any",
            "/categories/",
            "/channels/",
            "/pornstar/",
            "category-wrapper",
            "channelcard",
            "performercard",
        ]),
        123 => {
            exact(&[
                "href=\"/v/",
                "href='/v/",
                "href=\"/t/",
                "href='/t/",
                "/s/",
                "/cat",
                "tag=",
                "rou.video/v/",
            ]) || pattern!(r"\b(?:latestVideos|videos|relatedVideos):\s*\$R\[[0-9]+\]=\[")
                .is_match(html)
                || any(&[
                    "沒有結果",
                    "没有结果",
                    "沒有找到",
                    "没有找到",
                    "找不到",
                    "暫無影片",
                    "暂无影片",
                    "no results",
                ])
        }
        _ => return None,
    })
}

pub(super) fn change_page(click: &str, href: &str) -> Option<i32> {
    let parse = |s: &str| {
        pattern!(r"^(?:javascript:\s*)?changePage\(\s*([0-9]+)\s*\)\s*;?$").captures(s.trim())?[1]
            .parse::<i32>()
            .ok()
    };
    parse(click).or_else(|| parse(href))
}

pub(super) fn last_page(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut last = -1;
    for _ in 0..reader.count()? {
        let click = reader.text()?;
        let href = reader.text()?;
        if let Some(n) = change_page(click, href) {
            last = last.max(n)
        }
    }
    reader.finish()?;
    Some(last.to_be_bytes().to_vec())
}

pub(super) fn cospie(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut current = None;
    let mut next = -1;
    for index in 0..r.count()? {
        let pages = r.strings()?;
        let queries = r.strings()?;
        let sorts = r.strings()?;
        let page = match pages.as_slice() {
            [] if index == 0 => 1,
            [s] if s.is_ascii() => s.parse::<i32>().unwrap_or_default(),
            [_] => return None, // Java also recognizes Unicode decimal digits.
            _ => continue,
        };
        if page <= 0 {
            continue;
        }
        let query = match queries.as_slice() {
            [] => "",
            [s] => *s,
            _ => continue,
        };
        let sort = match sorts.as_slice() {
            [] => "new".to_owned(),
            [s] if s.trim().is_empty() => "new".to_owned(),
            [s] => s.trim().to_lowercase(),
            _ => continue,
        };
        if index == 0 {
            current = page.checked_add(1).map(|n| (n, query, sort));
        } else if current.as_ref() == Some(&(page, query, sort)) {
            next = page;
        }
    }
    r.finish()?;
    Some(next.to_be_bytes().to_vec())
}

pub(super) fn javmenu(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let path = r.text()?;
    let query = r.strings()?;
    let mut last = -1;
    for _ in 0..r.count()? {
        let candidate = r.text()?;
        let search = r.strings()?;
        let raw = r.text()?;
        if path == candidate && query == search {
            if !raw.is_ascii() {
                return None;
            }
            if let Some(n) = raw.parse::<i32>().ok().filter(|n| *n > 0) {
                last = last.max(n)
            }
        }
    }
    r.finish()?;
    Some(last.to_be_bytes().to_vec())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text};
    #[test]
    fn valid_list_and_challenge_with_the_same_marker() {
        for (kind, sample) in [
            (113, "<div class=\"Grid\">"),
            (114, "<input name='query'>"),
            (115, "changePage(4)"),
            (116, "video-list-item card-title"),
            (117, "<video id=\"ng-state\">"),
            (118, "list_channels_"),
            (119, "There is NO data in this list"),
            (120, "recombee.SearchItems"),
            (121, "<h1>"),
            (122, "viewKey=1"),
            (123, "latestVideos: $R[11]=["),
        ] {
            assert_eq!(recognize(kind, sample), Some(true));
            assert_eq!(
                recognize(kind, &format!("{sample} CF-MITIGATED")),
                Some(false)
            );
            assert_eq!(recognize(kind, "<html>"), Some(false));
        }
        assert_eq!(recognize(117, "<video>"), Some(false));
        assert_eq!(recognize(116, "video-list-item"), Some(false));
        assert_eq!(recognize(121, "系统安全验证<h1>"), Some(false));
    }
    #[test]
    fn cospie_requires_matching_singleton_parameters() {
        fn request(query: &[&str]) -> Vec<u8> {
            let mut input = Vec::new();
            put_int(&mut input, 2);
            for values in [&[][..], &["A"], &[], &["2"], query, &[" NEW "]] {
                put_int(&mut input, values.len() as i32);
                for s in values {
                    put_text(&mut input, s);
                }
            }
            input
        }
        for (values, n) in [(&["A"][..], 2_i32), (&["A", "A"], -1), (&["a"], -1)] {
            assert_eq!(
                cospie(Reader(&request(values))),
                Some(n.to_be_bytes().to_vec())
            );
        }
    }

    #[test]
    fn javmenu_does_not_cross_searches() {
        let mut input = Vec::new();
        put_text(&mut input, "/search");
        put_int(&mut input, 0);
        put_int(&mut input, 3);
        for (path, search, page) in [
            ("/other", None, "60"),
            ("/search", None, "7"),
            ("/search", Some(""), "9"),
        ] {
            put_text(&mut input, path);
            put_int(&mut input, i32::from(search.is_some()));
            if let Some(text) = search {
                put_text(&mut input, text);
            }
            put_text(&mut input, page);
        }
        assert_eq!(javmenu(Reader(&input)), Some(7_i32.to_be_bytes().to_vec()));
    }

    #[test]
    fn pagination_accepts_only_whole_calls_and_prefers_onclick() {
        let mut input = Vec::new();
        put_int(&mut input, 2);
        for s in [
            "changePage(3)",
            "changePage(42)",
            "changePage(99);alert()",
            "javascript: changePage(8);",
        ] {
            put_text(&mut input, s);
        }
        assert_eq!(
            last_page(Reader(&input)),
            Some(8_i32.to_be_bytes().to_vec())
        );
    }
}
