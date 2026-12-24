//! Work data can arrive before the track tree. Return a compact set of
//! description lines so recommendations can start immediately.
use super::{clean, language, language_code, normalize, write_item, Work};
use crate::{put_int, put_text, wire::Reader};
use serde::Deserialize;
use std::collections::HashSet;

#[derive(Deserialize)]
struct Detail {
    #[serde(flatten)]
    work: Work,
    create_date: Option<String>,
    rate_count: Option<i32>,
    price: Option<i32>,
    other_language_editions_in_db: Option<Vec<Option<Edition>>>,
}

#[derive(Deserialize)]
struct Edition {
    id: Option<i32>,
    source_id: Option<String>,
    lang: Option<String>,
    title: Option<String>,
}

fn nonblank(value: &Option<String>) -> Option<&str> {
    value.as_deref().filter(|s| !s.trim().is_empty())
}

fn stats(d: &Detail) -> String {
    let mut parts = Vec::new();
    if let Some(n) = d.work.dl_count.filter(|&n| n > 0) {
        parts.push(format!("销量：{n}"));
    }
    if let Some(rate) = d.work.rate_average_2dp.filter(|&n| n > 0.0 && n <= 5.0) {
        let suffix = d
            .rate_count
            .filter(|&n| n > 0)
            .map(|n| format!(" ({n} 评)"))
            .unwrap_or_default();
        parts.push(format!("评分：{rate:.2} ★{suffix}"));
    }
    if let Some(n) = d
        .work
        .review_count
        .filter(|&n| n > 0 && n <= i32::MAX as i64)
    {
        parts.push(format!("评论：{n}"));
    }
    if let Some(n) = d.price.filter(|&n| n > 0) {
        parts.push(format!("售价：¥{n}"));
    }
    parts.join(" · ")
}

fn write_editions(out: &mut Vec<u8>, rows: Vec<Option<Edition>>, current: &str) -> Option<String> {
    let mut seen = HashSet::new();
    let mut labels = Vec::new();
    let start = out.len();
    put_int(out, 0);
    for e in rows.into_iter().flatten() {
        if let Some(id) = nonblank(&e.source_id) {
            let label = nonblank(&e.lang).unwrap_or("其他版本");
            labels.push(format!("{label} ({id})"));
        }
        let Some(numeric) = e.id else { continue };
        let id = normalize(e.source_id.as_deref(), numeric);
        let title = clean(e.title.as_deref().unwrap_or_default());
        if title.is_empty() || id.eq_ignore_ascii_case(current) || !seen.insert(id.clone()) {
            continue;
        }
        let lang = clean(e.lang.as_deref().unwrap_or_default());
        put_int(out, numeric);
        put_text(out, &id);
        if !lang.is_empty() && !title.contains(&lang) {
            put_text(out, &format!("[{lang}] {title}"));
        } else {
            put_text(out, &title);
        }
        put_text(out, &lang);
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    out[start..start + 4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
    Some(if labels.is_empty() {
        String::new()
    } else {
        format!("关联语言版本：{}", labels.join(" / "))
    })
}

pub fn detail(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let current = r.text()?;
    let json = r.text()?;
    r.finish()?;
    let Ok(d) = serde_json::from_str::<Detail>(json) else {
        return Some(crate::asmr100::response(false));
    };
    let Some(numeric) = d.work.id else {
        return Some(crate::asmr100::response(false));
    };
    let title = clean(d.work.title.as_deref().unwrap_or_default());
    if current.trim().is_empty() || title.is_empty() {
        return Some(crate::asmr100::response(false));
    }
    let stats = stats(&d);
    let w = d.work;
    let mut out = crate::asmr100::response(true);
    put_int(&mut out, numeric);
    put_text(&mut out, &normalize(w.source_id.as_deref(), numeric));
    let actors = w.actors();
    put_int(&mut out, actors.len() as i32);
    for actor in &actors {
        put_text(&mut out, actor);
    }
    let mut creators = Vec::new();
    let circle = w.circle_name();
    if !circle.is_empty() {
        creators.push(format!("社团：{circle}"));
    }
    if !actors.is_empty() {
        creators.push(format!("声优：{}", actors.join(" / ")));
    }
    let mut categories = Vec::new();
    let mut badges = vec![format!("作品号：{current}")];
    let age = w
        .age_category_string
        .as_deref()
        .unwrap_or("")
        .to_lowercase();
    let age_label = match age.as_str() {
        "general" => "全年龄",
        "r15" => "R15",
        "adult" => "R18",
        _ => "",
    };
    if !age_label.is_empty() {
        categories.push((format!("$age:{age}$"), age_label, "age"));
        badges.push(age_label.to_owned());
    }
    let subtitles = w.has_subtitle == Some(true);
    if subtitles {
        categories.push(("subtitled".to_owned(), "带字幕", "feature"));
    }
    let code = language_code(&w);
    let lang = language(&code);
    if !lang.is_empty() {
        categories.push((format!("$lang:{code}$"), lang, "language"));
        badges.push(lang.to_owned());
    }
    if subtitles {
        badges.push("含字幕".to_string());
    }
    put_int(&mut out, categories.len() as i32);
    for (slug, label, ns) in categories {
        put_text(&mut out, &slug);
        put_text(&mut out, label);
        put_text(&mut out, ns);
    }
    let mut dates = Vec::new();
    let release = nonblank(&w.release);
    if let Some(date) = release {
        dates.push(format!("发售：{date}"));
    }
    if let Some(date) = nonblank(&d.create_date).filter(|s| Some(*s) != release) {
        dates.push(format!("收录：{date}"));
    }
    write_item(&mut out, w, &title, &actors, true);
    let editions = write_editions(
        &mut out,
        d.other_language_editions_in_db.unwrap_or_default(),
        current,
    )?;
    for part in [
        badges.join(" · "),
        creators.join(" · "),
        dates.join(" · "),
        stats,
        editions,
    ] {
        put_text(&mut out, &part);
    }
    (out.len() <= crate::MAX_BYTES).then_some(out)
}

fn duration(seconds: i32) -> String {
    let (hours, minutes, secs) = (seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    if hours > 0 {
        format!("{hours} 小时 {minutes} 分 {secs} 秒")
    } else if minutes > 0 {
        format!("{minutes} 分 {secs} 秒")
    } else {
        format!("{secs} 秒")
    }
}

pub fn description(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let mut badges = r.text()?.to_owned();
    let creators = r.text()?;
    let mut dates = r.text()?.to_owned();
    let stats = r.text()?;
    let editions = r.text()?;
    let seconds = r.int()?;
    let tracks = r.int()?;
    let subtitles = r.int()?;
    let scripts = r.int()?;
    let images = r.int()?;
    r.finish()?;
    if badges.is_empty()
        || [seconds, tracks, subtitles, scripts, images]
            .iter()
            .any(|&n| n < 0)
    {
        return None;
    }
    if subtitles > 0 && !badges.ends_with(" · 含字幕") {
        badges.push_str(" · 含字幕");
    }
    if seconds > 0 {
        if !dates.is_empty() {
            dates.push_str(" · ");
        }
        dates.push_str(&format!("时长：{}", duration(seconds)));
    }
    let assets: Vec<_> = [
        (tracks, "条音轨"),
        (subtitles, "份字幕"),
        (scripts, "份台本"),
        (images, "张特典图"),
    ]
    .into_iter()
    .filter(|(n, _)| *n > 0)
    .map(|(n, label)| format!("{n} {label}"))
    .collect();
    let asset_line = if assets.is_empty() {
        String::new()
    } else {
        format!("内容：{}", assets.join(" · "))
    };
    let lines = [
        badges.as_str(),
        creators,
        dates.as_str(),
        stats,
        asset_line.as_str(),
        editions,
    ]
    .into_iter()
    .filter(|line| !line.is_empty())
    .collect::<Vec<_>>();
    let mut out = Vec::new();
    put_text(&mut out, &lines.join("\n"));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_detail_has_no_item_payload() {
        for json in ["{", "{}", r#"{"id":7,"title":" "}"#, r#"{"title":"A"}"#] {
            let mut request = Vec::new();
            put_text(&mut request, "RJ7");
            put_text(&mut request, json);
            assert_eq!(detail(&request), Some(vec![0; 4]));
            request.pop();
            assert_eq!(detail(&request), None);
        }
    }

    #[test]
    fn detail_selects_main_cover_and_matches_related_editions() {
        let mut request = Vec::new();
        put_text(&mut request, "BJ9");
        put_text(
            &mut request,
            r#"{"id":9,"source_id":"bj9","title":"A","mainCoverUrl":"full","thumbnailCoverUrl":"small","vas":[{"id":"x","name":"VA"}],"other_language_editions_in_db":[{"id":9,"source_id":"BJ9","title":"same"},{"id":8,"lang":"ENG","title":"Other"}]}"#,
        );
        let output = detail(&request).unwrap();
        let mut r = Reader(&output);
        assert_eq!(r.int(), Some(1));
        assert_eq!(
            (r.int(), r.text(), r.int(), r.text()),
            (Some(9), Some("BJ9"), Some(1), Some("VA"))
        );
        assert_eq!(
            (r.int(), r.text(), r.text(), r.text()),
            (Some(0), Some("A"), Some(""), Some(""))
        );
        assert_eq!(
            (r.int(), r.text(), r.text()),
            (Some(1), Some("full"), Some(""))
        );
        assert_eq!(
            (r.int(), r.int(), r.int(), r.long()),
            (Some(0), Some(0), Some(0), Some(0))
        );
        for _ in 0..r.count().unwrap() {
            r.text().unwrap();
            r.text().unwrap();
        }
        assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(0), Some(1)));
        assert_eq!(
            (r.int(), r.text(), r.text(), r.text()),
            (Some(8), Some("RJ8"), Some("[ENG] Other"), Some("ENG"))
        );
        let mut fields = Vec::new();
        for _ in 0..5 {
            put_text(&mut fields, r.text().unwrap());
        }
        assert!(r.finish().is_some());
        for n in [3605, 2, 1, 0, 3] {
            put_int(&mut fields, n);
        }
        let text = description(&fields).unwrap();
        assert_eq!(Reader(&text).text(),Some("作品号：BJ9 · 含字幕\n声优：VA\n时长：1 小时 0 分 5 秒\n内容：2 条音轨 · 1 份字幕 · 3 张特典图\n关联语言版本：其他版本 (BJ9)"));
        fields.pop();
        assert!(description(&fields).is_none());
    }
}
