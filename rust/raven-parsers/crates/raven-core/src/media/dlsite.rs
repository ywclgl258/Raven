use crate::{dom, put_int, put_text, wire::Reader};
use regex::Regex;
use scraper::{ElementRef, Selector};
use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

macro_rules! css {
    ($s:literal) => {{
        static SELECTOR: LazyLock<Selector> =
            LazyLock::new(|| Selector::parse($s).expect("constant DLsite selector"));
        &*SELECTOR
    }};
}

fn first(root: ElementRef<'_>, selector: &Selector) -> Option<String> {
    root.select(selector).next().and_then(dom::rich_text)
}

fn distinct(values: impl IntoIterator<Item = String>) -> Vec<String> {
    let mut seen = HashSet::new();
    values
        .into_iter()
        .filter(|s| !s.is_empty() && seen.insert(s.clone()))
        .collect()
}

fn labels(root: ElementRef<'_>, selector: &Selector) -> Vec<String> {
    distinct(root.select(selector).filter_map(dom::rich_text))
}

fn languages(value: ElementRef<'_>) -> Vec<String> {
    let links = labels(value, css!("a"));
    if !links.is_empty() {
        return links;
    }
    let spans = labels(value, css!("span"));
    distinct(
        spans
            .iter()
            .flat_map(|s| s.split_inclusive(')'))
            .map(|s| s.trim().to_owned()),
    )
}

fn sample_images(root: ElementRef<'_>) -> Vec<String> {
    distinct(root.select(css!(".work_slider img")).filter_map(|img| {
        let raw = img
            .attr("data-src")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| img.attr("src"))?;
        if raw.trim().is_empty() || raw.contains("_100x100") || raw.contains("_240x240") {
            return None;
        }
        Some(if raw.starts_with("//") {
            format!("https:{raw}")
        } else {
            raw.to_owned()
        })
    }))
}

#[derive(Default)]
struct Stats {
    sales: String,
    rating: String,
    rating_count: String,
    favorites: String,
    reviews: String,
}

fn digits(text: &str) -> String {
    text.chars().filter(|c| c.is_numeric()).collect()
}

fn stats(root: ElementRef<'_>) -> Stats {
    static RATING: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"([\d.]+)\s*\(([\d,]+)\)").unwrap());
    let mut stats = Stats::default();
    for item in root.select(css!(".c-productStatsItemPc")) {
        let term = first(item, css!(".c-productStatsItemPc__term")).unwrap_or_default();
        let value = first(item, css!(".c-productStatsItemPc__value")).unwrap_or_default();
        if term.contains("販売数") {
            stats.sales = value;
        } else if term.contains("評価") {
            if let Some(m) = RATING.captures(&value) {
                stats.rating = m[1].to_owned();
                stats.rating_count = m[2].to_owned();
            } else {
                stats.rating = value;
                stats.rating_count.clear();
            }
        } else if term.contains("お気に入り") {
            stats.favorites = value;
        } else if term.contains("レビュー") {
            stats.reviews = digits(&value);
        }
    }
    if stats.rating.is_empty() {
        stats.rating = first(root, css!("[itemprop=ratingValue]")).unwrap_or_default();
    }
    if stats.rating_count.is_empty() {
        stats.rating_count = first(root, css!("[itemprop=ratingCount]")).unwrap_or_default();
    }
    if stats.reviews.is_empty() {
        stats.reviews =
            digits(&first(root, css!(".c-productReview__totalCount")).unwrap_or_default());
    }
    stats
}

fn paragraph(el: ElementRef<'_>) -> Option<String> {
    static BREAKS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\n{3,}").unwrap());
    let text = dom::whole_text(el)?
        .replace("\r\n", "\n")
        .split(['\r', '\n'])
        .map(str::trim)
        .collect::<Vec<_>>()
        .join("\n");
    let text = text.trim();
    (!text.is_empty()).then(|| BREAKS.replace_all(text, "\n\n").into_owned())
}

fn put_list(out: &mut Vec<u8>, values: &[String]) {
    put_int(out, values.len() as i32);
    for value in values {
        put_text(out, value);
    }
}

fn put_pairs(out: &mut Vec<u8>, pairs: Vec<(String, String)>) {
    put_int(out, pairs.len() as i32);
    for (a, b) in pairs {
        put_text(out, &a);
        put_text(out, &b);
    }
}

pub(super) fn detail(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let html = r.text()?;
    let code = r.text()?.to_ascii_uppercase();
    let section = if code.starts_with("VJ") {
        "pro"
    } else if code.starts_with("BJ") {
        "girls"
    } else {
        "maniax"
    };
    let url = format!("https://www.dlsite.com/{section}/work/=/product_id/{code}.html");
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let table = root.select(css!("table#work_outline")).next();
    let legacy: HashMap<_, _> = table
        .iter()
        .flat_map(|table| table.select(css!("tr")))
        .filter_map(|row| Some((first(row, css!("th"))?, first(row, css!("td"))?)))
        .collect();
    let rows: Vec<_> = root
        .select(css!("dl .c-productInfo__item"))
        .filter_map(|item| Some((first(item, css!(".c-productInfo__key"))?, item)))
        .collect();
    let info = |keys: &[&str]| {
        rows.iter()
            .find(|(key, _)| keys.iter().any(|part| key.contains(*part)))
            .and_then(|(_, item)| item.select(css!(".c-productInfo__value")).next())
    };
    let field = |keys: &[&str]| {
        info(keys)
            .and_then(dom::rich_text)
            .or_else(|| legacy.get(keys[0]).cloned())
            .unwrap_or_default()
    };
    let meta = |selector: &Selector| root.select(selector).next()?.attr("content");
    let title = first(root, css!("#work_name"))
        .filter(|s| !s.is_empty())
        .or_else(|| legacy.get("work_name").cloned())
        .unwrap_or_else(|| {
            let title = first(root, css!("title")).unwrap_or_default();
            title
                .split(" [")
                .next()
                .unwrap_or_default()
                .trim()
                .to_owned()
        });
    let maker = info(&["サークル名", "社团名", "社團名"]);
    let circle = maker
        .and_then(|el| first(el, css!(".c-productInfo__makerName")))
        .or_else(|| {
            let mut name = dom::rich_text(maker?)?;
            if let Some(pos) = name.find(" フォロー") {
                name.truncate(pos);
            }
            Some(name)
        })
        .or_else(|| legacy.get("サークル名").cloned())
        .unwrap_or_default();
    let followers = maker
        .and_then(|el| first(el, css!(".toolChip")))
        .unwrap_or_default();
    let images = sample_images(root);
    let cover = images
        .first()
        .map(String::as_str)
        .or_else(|| meta(css!(r#"meta[property="og:image"]"#)).filter(|s| s.starts_with("http")));
    let description = meta(css!(r#"meta[property="og:description"]"#))
        .unwrap_or_default()
        .trim();
    let stats = stats(root);
    let mut out = Vec::new();
    for value in [
        code.as_str(),
        &url,
        &title,
        &circle,
        &followers,
        &field(&["シリーズ名", "系列名"]),
        &field(&["販売日", "发售日"]),
        &field(&["年齢指定", "年龄指定"]),
        &field(&["作品形式"]),
        &field(&["ファイル形式", "文件格式"]),
        &field(&["ファイル容量", "文件容量"]),
        cover.unwrap_or_default(),
        &stats.sales,
        &stats.rating,
        &stats.rating_count,
        &stats.favorites,
        &stats.reviews,
        description,
    ] {
        put_text(&mut out, value);
    }

    let languages = info(&["対応言語", "支持语言"])
        .map(languages)
        .unwrap_or_default();
    let mut genres = Vec::new();
    if let Some(value) = info(&["ジャンル"]) {
        genres = labels(value, css!("a.tag_general"));
        if genres.is_empty() {
            genres = labels(value, css!("a"));
        }
    }
    if genres.is_empty() {
        genres = labels(root, css!("a.genre"));
    }
    put_list(&mut out, &languages);
    put_list(&mut out, &genres);
    put_list(&mut out, &images);

    let creators = ["作者", "シナリオ", "イラスト", "声優"]
        .iter()
        .filter_map(|&role| {
            let value = info(&[role]);
            let name = value
                .map(|el| labels(el, css!("a")).join(" / "))
                .filter(|s| !s.is_empty())
                .or_else(|| value.and_then(dom::rich_text))
                .filter(|s| !s.is_empty())
                .or_else(|| legacy.get(role).cloned())?;
            (!name.is_empty()).then(|| (role.to_owned(), name))
        })
        .collect();
    put_pairs(&mut out, creators);

    let editions = root
        .select(css!(".c-workEdition__item"))
        .filter_map(|item| {
            let label = first(item, css!(".c-workEdition__itemLabel")).unwrap_or_default();
            let price = first(item, css!(".app-price")).unwrap_or_default();
            (!label.is_empty() || !price.is_empty()).then_some((label, price))
        })
        .collect();
    put_pairs(&mut out, editions);

    let sections: Vec<_> = root
        .select(css!("section.c-productContent"))
        .filter_map(|section| {
            let paragraphs: Vec<_> = section
                .select(css!(".c-productContent__text"))
                .filter_map(paragraph)
                .collect();
            (!paragraphs.is_empty()).then(|| (first(section, css!("h3")), paragraphs))
        })
        .collect();
    put_int(&mut out, sections.len() as i32);
    for (title, paragraphs) in sections {
        put_text(&mut out, title.as_deref().unwrap_or_default());
        put_list(&mut out, &paragraphs);
    }

    let tracks = root
        .select(css!(".c-productContent__trackListItem"))
        .filter_map(|item| {
            let title = first(item, css!(".c-productContent__trackItemTitle"))?;
            let time = first(item, css!(".c-productContent__trackItemTime")).unwrap_or_default();
            (!title.is_empty()).then_some((title, time))
        })
        .collect();
    put_pairs(&mut out, tracks);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(html: &str, code: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, html);
        put_text(&mut data, code);
        crate::media::run(726, &data).unwrap()
    }

    fn fields<'a>(r: &mut Reader<'a>) -> [&'a str; 18] {
        std::array::from_fn(|_| r.text().unwrap())
    }

    #[test]
    fn bem_detail_preserves_inline_prices_and_line_breaks() {
        let result = parse(
            r#"<h1 id="work_name">新作</h1>
            <dl><div class="c-productInfo__item"><dt class="c-productInfo__key">対応言語</dt>
            <dd class="c-productInfo__value"><span>中国語(簡体字)日本語</span><span>日本語</span></dd></div></dl>
            <div class="c-productStatsItemPc"><b class="c-productStatsItemPc__term">評価</b>
            <span class="c-productStatsItemPc__value">4.5 (4,007)</span></div>
            <div class="work_slider"><img src="//a/1_100x100.jpg"><img data-src="//a/1.jpg"></div>
            <div class="c-workEdition__item"><b class="c-workEdition__itemLabel">完全版</b>
            <span class="app-price"><span class="app-price_base">847</span><span class="app-price_suffix">円</span></span></div>
            <section class="c-productContent"><h3>内容</h3>
            <p class="c-productContent__text"> A <br> B<br><br><br> C </p></section>
            <div class="c-productContent__trackListItem"><b class="c-productContent__trackItemTitle">曲</b></div>"#,
            "rj123456",
        );
        let mut r = Reader(&result);
        let values = fields(&mut r);
        assert_eq!(values[0], "RJ123456");
        assert_eq!(values[2], "新作");
        assert_eq!(values[11], "https://a/1.jpg");
        assert_eq!(&values[13..15], &["4.5", "4,007"]);
        assert_eq!(r.strings().unwrap(), ["中国語(簡体字)", "日本語"]);
        assert!(r.strings().unwrap().is_empty());
        assert_eq!(r.strings().unwrap(), ["https://a/1.jpg"]);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("完全版"));
        assert_eq!(r.text(), Some("847円"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("内容"));
        assert_eq!(r.strings().unwrap(), ["A\nB\n\nC"]);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("曲"));
        assert_eq!(r.text(), Some(""));
        r.finish().unwrap();
    }

    #[test]
    fn legacy_outline_and_stats() {
        let result = parse(
            r#"<table id="work_outline">
            <tr><th>work_name</th><td>旧作</td></tr>
            <tr><th>サークル名</th><td>工房</td></tr>
            <tr><th>声優</th><td>A / B</td></tr></table>
            <a class="genre">音声</a><a class="genre">音声</a>
            <b itemprop="ratingValue">4.6</b><b itemprop="ratingCount">128</b>
            <b class="c-productReview__totalCount">１２件</b>"#,
            "bj123456",
        );
        let mut r = Reader(&result);
        let values = fields(&mut r);
        assert!(values[1].contains("/girls/"));
        assert_eq!(&values[2..4], &["旧作", "工房"]);
        assert_eq!(&values[13..17], &["4.6", "128", "", "１２"]);
        assert!(r.strings().unwrap().is_empty());
        assert_eq!(r.strings().unwrap(), ["音声"]);
        assert!(r.strings().unwrap().is_empty());
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("声優"));
        assert_eq!(r.text(), Some("A / B"));
        for _ in 0..3 {
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }

    #[test]
    fn title_and_open_graph_only() {
        let result = parse(
            r#"<title>作品 [VJ123456] | DLsite</title>
            <meta property="og:image" content="https://a/cover.jpg">
            <meta property="og:description" content=" 説明 ">"#,
            "vj123456",
        );
        let mut r = Reader(&result);
        let mut expected = [""; 18];
        expected[0] = "VJ123456";
        expected[1] = "https://www.dlsite.com/pro/work/=/product_id/VJ123456.html";
        expected[2] = "作品";
        expected[11] = "https://a/cover.jpg";
        expected[17] = "説明";
        assert_eq!(fields(&mut r), expected);
        for _ in 0..7 {
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }
}
