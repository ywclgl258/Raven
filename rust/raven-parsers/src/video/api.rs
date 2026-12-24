//! Public JSON feeds. Authenticated collections and API response validation stay
//! in their site-specific adapters. Only public fields are returned.
use crate::{put_int, put_text, MAX_BYTES};
use serde_json::Value;
use std::collections::HashSet;

fn number(v: &Value) -> Option<i64> {
    v.as_i64().or_else(|| v.as_str()?.parse().ok())
}
fn int(v: &Value) -> Option<i32> {
    i32::try_from(number(v)?).ok()
}
fn string(v: &Value) -> &str {
    v.as_str().unwrap_or_default()
}
fn clean(v: &Value) -> String {
    crate::sites::clean_text(string(v))
}

// Decode a single response row at a time. The API may add large unused
// properties; only the compact result frame survives each iteration.
#[derive(Default)]
struct Recommendations {
    raw_count: usize,
    frame: Vec<u8>,
}

impl Recommendations {
    fn push(&mut self, row: &Value) -> Option<()> {
        fn content<'a>(object: &'a Value, key: &str) -> Option<std::borrow::Cow<'a, str>> {
            match object.get(key) {
                None => Some("".into()),
                Some(Value::String(s)) => Some(s.as_str().into()),
                Some(v @ (Value::Bool(_) | Value::Number(_) | Value::Null)) => {
                    Some(v.to_string().into())
                }
                _ => None,
            }
        }
        fn marker(object: &Value, key: &str) -> Option<bool> {
            match object.get(key) {
                Some(Value::Bool(v)) => Some(*v),
                Some(Value::String(s)) if s == "true" || s == "false" => Some(s == "true"),
                None | Some(Value::Null | Value::Number(_)) => Some(false),
                _ => None,
            }
        }
        row.as_object()?;
        // The service paginates the raw array before validation by the host.
        self.raw_count += 1;
        let raw_id = content(row, "id")?;
        let id = raw_id.trim();
        if id.is_empty() {
            return Some(());
        }
        let values = &row["values"];
        let mut localized = content(values, "title_zh")?;
        if localized.trim().is_empty() {
            localized = content(values, "title")?;
        }
        let mut title = id.to_uppercase();
        for suffix in ["-UNCENSORED-LEAK", "-CHINESE-SUBTITLE", "-ENGLISH-SUBTITLE"] {
            if title.contains(suffix) {
                title = title.replace(suffix, "");
            }
        }
        if !localized.trim().is_empty() {
            if !title.is_empty() {
                title.push(' ');
            }
            title.push_str(&localized);
        }
        let badge = if marker(values, "has_chinese_subtitle")? {
            "中文字幕"
        } else if marker(values, "is_uncensored_leak")? {
            "无码流出"
        } else {
            ""
        };
        let duration = match &values["duration"] {
            Value::Object(_) | Value::Array(_) => return None,
            v => int(v),
        };
        let out = &mut self.frame;
        put_text(out, id);
        put_text(out, if title.is_empty() { id } else { &title });
        put_text(out, badge);
        put_int(out, i32::from(duration.is_some()));
        if let Some(seconds) = duration {
            put_int(out, seconds);
        }
        (out.len() <= MAX_BYTES).then_some(())
    }
}

impl<'de> serde::Deserialize<'de> for Recommendations {
    fn deserialize<D: serde::Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        struct Rows;
        impl<'de> serde::de::Visitor<'de> for Rows {
            type Value = Recommendations;
            fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                f.write_str("an array of recommendations")
            }
            fn visit_seq<A: serde::de::SeqAccess<'de>>(
                self,
                mut seq: A,
            ) -> Result<Self::Value, A::Error> {
                let mut batch = Recommendations::default();
                while let Some(row) = seq.next_element()? {
                    batch
                        .push(&row)
                        .ok_or_else(|| serde::de::Error::custom("invalid recommendation"))?;
                }
                Ok(batch)
            }
        }
        d.deserialize_seq(Rows)
    }
}

// Only public response data crosses this boundary. Request signing, origin
// checks and the cursor cache remain with the host site adapter.
pub(super) fn recombee(mut request: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    #[derive(serde::Deserialize)]
    struct Page<'a> {
        #[serde(default, borrow, rename = "recommId")]
        cursor: std::borrow::Cow<'a, str>,
        #[serde(default)]
        recomms: Recommendations,
    }
    let page_size = usize::try_from(request.int()?).ok().filter(|&s| s > 0)?;
    let json = request.text()?;
    request.finish()?;
    if !json.trim_start().starts_with('{') {
        return None;
    }
    let page: Page<'_> = serde_json::from_str(json).ok()?;
    let total = 8 + page.cursor.len() + page.recomms.frame.len();
    if total > MAX_BYTES {
        return None;
    }
    let mut out = Vec::with_capacity(total);
    put_text(&mut out, &page.cursor);
    put_int(&mut out, i32::from(page.recomms.raw_count >= page_size));
    out.extend(page.recomms.frame);
    Some(out)
}

fn huazi_response(input: &[u8]) -> Option<Value> {
    let data: Value = serde_json::from_slice(input).ok()?;
    // Unknown code encodings go through the original API validation, too.
    let code = int(&data["code"]);
    if !data.is_object()
        || code == Some(4001)
        || (!data["code"].is_null() && code.is_none())
        || string(&data["message"]).contains("验证码")
    {
        return None;
    }
    Some(data)
}

pub(super) fn huazi_playback_request(mut request: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    #[derive(serde::Serialize)]
    #[serde(rename_all = "camelCase")]
    struct Playback<'a> {
        vod_id: i32,
        source_code: &'a str,
        ep: i32,
    }
    let payload = Playback {
        vod_id: request.int().filter(|&n| n > 0)?,
        source_code: request.text().filter(|s| !s.trim().is_empty())?,
        ep: request.int().filter(|&n| n > 0)?,
    };
    request.finish()?;
    let mut out = Vec::new();
    put_text(&mut out, &serde_json::to_string(&payload).ok()?);
    Some(out)
}

pub(super) fn huazi_playback(input: &[u8]) -> Option<Vec<u8>> {
    // A valid but unavailable stream still carries both (empty) strings.
    Some(playback_fields(input).unwrap_or_default())
}

fn playback_fields(input: &[u8]) -> Option<Vec<u8>> {
    let data = huazi_response(input)?;
    let success = match &data["ok"] {
        Value::Bool(ok) => *ok,
        Value::Number(n) => n.as_i64() == Some(1),
        Value::String(s) => s.trim() == "1" || s.trim().eq_ignore_ascii_case("true"),
        _ => false,
    };
    let mut out = Vec::new();
    if success {
        let url = match &data["playUrl"] {
            Value::String(url) => url.trim(),
            Value::Number(_) | Value::Bool(_) => return None,
            _ => "",
        };
        let hint = match string(&data["kind"]).trim() {
            "mp4" => "video/mp4",
            "m3u8" => "application/vnd.apple.mpegurl",
            _ => "",
        };
        put_text(&mut out, url);
        put_text(&mut out, hint);
    } else {
        put_text(&mut out, "");
        put_text(&mut out, "");
    }
    Some(out)
}

#[test]
fn huazi_playback_preserves_payload_order_challenges_and_unavailable_status() {
    let mut frame = Vec::new();
    put_int(&mut frame, 21);
    put_text(&mut frame, "a\"b");
    put_int(&mut frame, 3);
    let body = super::run(422, &frame).unwrap();
    assert_eq!(
        crate::wire::Reader(&body).text(),
        Some(r#"{"vodId":21,"sourceCode":"a\"b","ep":3}"#)
    );
    frame.pop();
    assert!(super::run(422, &frame).is_none());
    let stream = super::run(423, br#"{"ok":" True ","kind":"m3u8","playUrl":" /test "}"#).unwrap();
    let mut r = crate::wire::Reader(&stream);
    assert_eq!(r.text(), Some("/test"));
    assert_eq!(r.text(), Some("application/vnd.apple.mpegurl"));
    r.finish().unwrap();
    assert_eq!(super::run(423, br#"{"ok":false}"#), Some(vec![0; 8]));
    assert_eq!(super::run(423, br#"{"code":4001,"ok":true}"#), Some(vec![]));
    assert_eq!(super::run(423, b"<title>challenge</title>"), Some(vec![]));
}

fn huazi_text(value: &Value) -> std::borrow::Cow<'_, str> {
    match value {
        Value::String(s) => s.trim().into(),
        Value::Number(_) | Value::Bool(_) => value.to_string().into(),
        _ => "".into(),
    }
}

fn huazi_item(row: &Value, id: i32, out: &mut Vec<u8>) -> Option<()> {
    let title = huazi_text(&row["vodName"]);
    if title.is_empty() {
        return None;
    }
    put_int(out, id);
    put_text(out, &title);
    let image = huazi_text(&row["vodPic"]);
    if let Some(suffix) = image.strip_prefix("http://") {
        put_text(out, &format!("https://{suffix}"))
    } else {
        put_text(out, &image)
    }
    put_text(out, &huazi_text(&row["vodRemarks"]));
    put_int(out, int(&row["vodBgmId"]).unwrap_or(0).max(0));
    Some(())
}

pub(super) fn huazi_series(input: &[u8], plain_text: bool) -> Option<Vec<u8>> {
    let response = huazi_response(input)?;
    let row = &response["data"];
    let id = int(&row["vodId"]).filter(|id| *id > 0)?;
    let mut out = Vec::new();
    huazi_item(row, id, &mut out)?;
    fn field(v: &Value) -> Option<&str> {
        match v {
            Value::Null => Some(""),
            Value::String(s) => Some(s.trim()),
            _ => None,
        }
    }
    let intro = field(&row["vodContent"])?;
    let intro = if intro.is_empty() {
        field(&row["vodBlurb"])?
    } else {
        intro
    };
    // Operation 186 returns raw markup to older hosts.
    if plain_text && !intro.is_empty() {
        let doc = crate::dom::document(intro)?;
        put_text(&mut out, &crate::dom::rich_text(doc.root_element())?);
    } else {
        put_text(&mut out, intro);
    }
    let mut seen = HashSet::new();
    for source in row["playSources"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|s| s.is_object())
    {
        let code = field(&source["sourceCode"])?;
        if code.is_empty() {
            continue;
        }
        let line = field(&source["sourceName"])?;
        let line = if line.is_empty() { code } else { line };
        for (index, ep) in source["episodes"]
            .as_array()
            .into_iter()
            .flatten()
            .enumerate()
        {
            if ep.is_object() && seen.insert((code, index)) {
                super::catalog::episode(
                    &mut out,
                    index as i32 + 1,
                    code,
                    line,
                    field(&ep["name"])?,
                )?;
            }
        }
    }
    Some(out)
}

pub(super) fn huazi(input: &[u8]) -> Option<Vec<u8>> {
    // Valid pages always start at one. Zero delegates error classification to the host.
    Some(huazi_page(input).unwrap_or_else(|| 0_i32.to_be_bytes().to_vec()))
}

fn huazi_page(input: &[u8]) -> Option<Vec<u8>> {
    let data = huazi_response(input)?;
    let total = int(&data["total"]);
    let rows = match data.get("list") {
        Some(Value::Array(rows)) => rows.as_slice(),
        Some(Value::Null) if total.unwrap_or_default() <= 0 => &[],
        None if total.is_some_and(|n| n <= 0)
            || (data.get("data") == Some(&Value::Null) && total.is_none()) =>
        {
            &[]
        }
        _ => return None,
    };
    let total = total.unwrap_or(rows.len() as i32);
    let size = int(&data["pageSize"])
        .filter(|&size| size > 0)
        .unwrap_or(24);
    let mut out = Vec::new();
    put_int(
        &mut out,
        if total <= 0 {
            1
        } else {
            (total - 1) / size + 1
        },
    );
    let mut ids = HashSet::new();
    for row in rows {
        let Some(id) = int(&row["vodId"]).filter(|id| *id > 0) else {
            continue;
        };
        if !ids.contains(&id) && huazi_item(row, id, &mut out).is_some() {
            ids.insert(id);
        }
    }
    (rows.is_empty() || !ids.is_empty()).then_some(out)
}

pub(super) fn iwara(input: &[u8], gallery: bool) -> Option<Vec<u8>> {
    iwara_page(input, gallery).or_else(|| (!gallery).then(Vec::new))
}

fn iwara_page(input: &[u8], gallery: bool) -> Option<Vec<u8>> {
    let data: Value = serde_json::from_slice(input).ok()?;
    let results = data["results"].as_array()?;
    let limit = number(&data["limit"]).unwrap_or(20).max(1);
    let count = number(&data["count"]).unwrap_or(0).max(0);
    let pages = count.checked_add(limit - 1)? / limit;
    let mut out = Vec::new();
    put_int(
        &mut out,
        match number(&data["page"]) {
            Some(page) => i32::try_from(page).ok()?.checked_add(1)?,
            None => -1,
        },
    );
    put_int(&mut out, pages.min(i32::MAX as i64) as i32);
    put_int(&mut out, count.min(i32::MAX as i64) as i32);
    let mut ids = HashSet::new();
    let nested = if gallery { "image" } else { "video" };
    for entry in results {
        let row = if entry[nested].is_object() {
            &entry[nested]
        } else {
            entry
        };
        iwara_item(row, gallery, &mut ids, &mut out)?;
    }
    Some(out)
}

fn iwara_item<'a>(
    row: &'a Value,
    gallery: bool,
    ids: &mut HashSet<&'a str>,
    out: &mut Vec<u8>,
) -> Option<bool> {
    let id = string(&row["id"]);
    if id.trim().is_empty()
        || gallery
            && !id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
    {
        return Some(false);
    }
    let mut title = clean(&row["title"]);
    if title.is_empty() {
        if !gallery {
            return Some(false);
        }
        title = format!("图库 {id}")
    }
    if !ids.insert(id) {
        return Some(false);
    }
    let file = &row["file"];
    let custom = &row["customThumbnail"];
    let thumb = &row["thumbnail"];
    let file_id = string(&file["id"]);
    let (thumbnail_id, thumbnail_name) = if gallery {
        let raw = string(&thumb["name"]);
        let name = if raw.trim().is_empty() {
            String::new()
        } else {
            format!("{}.jpg", raw.rsplit_once('.').map_or(raw, |(s, _)| s))
        };
        (string(&thumb["id"]), name)
    } else if !string(&custom["id"]).trim().is_empty() && !string(&custom["name"]).trim().is_empty()
    {
        (string(&custom["id"]), string(&custom["name"]).to_owned())
    } else {
        (
            file_id,
            format!("thumbnail-{:02}.jpg", number(thumb).unwrap_or(0)),
        )
    };
    let w = number(&thumb["width"]).unwrap_or(0) as i32;
    let h = number(&thumb["height"]).unwrap_or(0) as i32;
    let ratio = if gallery && w > 0 && h > 0 {
        w as f32 / h as f32
    } else {
        0.0
    };
    let size = if gallery {
        &row["numImages"]
    } else {
        &file["duration"]
    };
    let user = &row["user"];
    let avatar = &user["avatar"];
    for field in [
        id,
        &title,
        string(&row["slug"]),
        thumbnail_id,
        &thumbnail_name,
        if gallery { "" } else { file_id },
        string(&row["createdAt"]),
        string(&user["id"]),
        string(&user["username"]),
        string(&user["name"]),
        string(&avatar["id"]),
        string(&avatar["name"]),
    ] {
        put_text(out, field);
    }
    put_int(out, number(size).unwrap_or(0) as i32);
    put_int(out, ratio.to_bits() as i32);
    put_int(
        out,
        i32::from(!gallery && !string(&row["embedUrl"]).trim().is_empty()),
    );
    for key in ["numViews", "numLikes"] {
        out.extend_from_slice(&number(&row[key]).unwrap_or(0).to_be_bytes())
    }
    let tags: Vec<_> = row["tags"]
        .as_array()
        .into_iter()
        .flatten()
        .map(|entry| string(&entry["id"]))
        .filter(|tag| !tag.trim().is_empty())
        .collect();
    put_int(out, tags.len() as i32);
    for tag in tags {
        put_text(out, tag)
    }
    if out.len() > MAX_BYTES {
        return None;
    }
    Some(true)
}

fn write_iwara_comments(
    out: &mut Vec<u8>,
    comments: &[Value],
    start: i32,
    skip: usize,
) -> Option<()> {
    let mut count = 0_i32;
    let offset = out.len();
    put_int(out, 0);
    for (index, row) in comments.iter().enumerate().skip(skip) {
        let body = clean(&row["body"]);
        if body.is_empty() {
            continue;
        }
        let user = &row["user"];
        let author = [string(&user["name"]), string(&user["username"])]
            .into_iter()
            .find(|s| !s.trim().is_empty())
            .unwrap_or("用户");
        let avatar = &user["avatar"];
        put_int(out, start.checked_add(i32::try_from(index).ok()?)?);
        for value in [
            string(&row["id"]),
            author,
            &body,
            string(&row["createdAt"]).split('T').next()?,
            string(&avatar["id"]),
            string(&avatar["name"]),
        ] {
            put_text(out, value);
        }
        count += 1;
    }
    out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

pub(super) fn iwara_comments(mut r: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let offset = r.int()?;
    let size = r.int()?;
    if offset < 0 || size < 1 {
        return None;
    }
    let body = r.text()?;
    r.finish()?;
    Some(comment_page(body, offset, size).unwrap_or_default())
}

fn comment_page(body: &str, offset: i32, size: i32) -> Option<Vec<u8>> {
    let root: Value = serde_json::from_str(body).ok()?;
    let comments = root.get("results")?.as_array()?;
    let start = offset - offset % size;
    let count = i32::try_from(comments.len()).ok()?;
    let next = start.checked_add(count)?;
    let total = int(&root["count"]).filter(|v| *v >= next);
    let more = count == size && total.is_none_or(|n| next < n) && next > offset;
    let mut out = Vec::new();
    put_int(&mut out, if more { next } else { -1 });
    put_int(&mut out, total.unwrap_or(-1));
    write_iwara_comments(&mut out, comments, start, (offset - start) as usize)?;
    Some(out)
}

#[test]
fn iwara_discussion_uses_raw_row_offsets_and_validates_the_envelope() {
    let read = |body: &str| {
        let mut packet = Vec::new();
        put_int(&mut packet, 4);
        put_int(&mut packet, 3);
        put_text(&mut packet, body);
        iwara_comments(crate::wire::Reader(&packet))
    };
    let out = read(r#"{"count":"7","results":[{"body":"skip"},{},{"body":" ok ","createdAt":"2022Tfoo","user":{"username":"User"}}]}"#).unwrap();
    let mut r = crate::wire::Reader(&out);
    for n in [6, 7, 1, 5] {
        assert_eq!(r.int(), Some(n));
    }
    for text in ["", "User", "ok", "2022", "", ""] {
        assert_eq!(r.text(), Some(text));
    }
    assert!(r.finish().is_some());
    for bad in ["{}", "[]", "invalid", r#"{"results":{}}"#] {
        assert_eq!(read(bad), Some(vec![]));
    }
}

// Keep signed source URLs and all credentials in the transport adapter.
pub(super) fn iwara_detail(mut r: crate::wire::Reader<'_>, gallery: bool) -> Option<Vec<u8>> {
    let item: Value = serde_json::from_str(r.text()?).ok()?;
    let related: Vec<Value> = serde_json::from_str(r.text()?).ok()?;
    let comments: Vec<Value> = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    let mut out = Vec::new();
    let mut ids = HashSet::new();
    if !iwara_item(&item, gallery, &mut ids, &mut out)? {
        return None;
    }
    let body = string(&item["body"]);
    if gallery {
        let mut skipped = 0;
        let mut count = 0_i32;
        let offset = out.len();
        put_int(&mut out, 0);
        for file in item["files"].as_array().into_iter().flatten() {
            let name = string(&file["name"]);
            if string(&file["type"]).eq_ignore_ascii_case("video")
                || string(&file["mime"])
                    .get(..6)
                    .is_some_and(|prefix| prefix.eq_ignore_ascii_case("video/"))
                || name.rsplit_once('.').is_some_and(|(_, ext)| {
                    matches!(
                        ext.to_ascii_lowercase().as_str(),
                        "mp4" | "webm" | "mov" | "avi" | "mkv" | "flv" | "wmv" | "m4v"
                    )
                })
            {
                skipped += 1;
                continue;
            }
            let id = string(&file["id"]);
            if id.trim().is_empty() || name.trim().is_empty() {
                continue;
            }
            count += 1;
            put_text(&mut out, id);
            put_text(&mut out, name);
            for key in ["width", "height"] {
                put_int(&mut out, number(&file[key]).unwrap_or(0) as i32);
            }
        }
        out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
        let mut description = body.trim().to_owned();
        if skipped > 0 {
            if !description.is_empty() {
                description.push('\n');
            }
            description.push_str(&format!(
                "此图集另有 {skipped} 个视频文件，未计入图片阅读页数。"
            ));
        }
        put_text(&mut out, &description);
    } else {
        put_text(&mut out, body);
    }
    write_iwara_comments(&mut out, &comments, 0, 0)?;
    for row in &related {
        iwara_item(row, gallery, &mut ids, &mut out)?;
    }
    Some(out)
}

#[test]
fn huazi_description_matches_visible_text_and_preserves_legacy_markup() {
    let data = br#"{"data":{"vodId":3,"vodName":"Show","vodBlurb":"<p>A&nbsp;&amp; B</p><p>C<br>D<script>omit</script></p>"}}"#;
    for (kind, expected) in [
        (420, "A & B C D"),
        (
            186,
            "<p>A&nbsp;&amp; B</p><p>C<br>D<script>omit</script></p>",
        ),
    ] {
        let bytes = super::run(kind, data).unwrap();
        let mut r = crate::wire::Reader(&bytes);
        r.int().unwrap();
        for _ in 0..3 {
            r.text().unwrap();
        }
        r.int().unwrap();
        assert_eq!(r.text(), Some(expected));
        r.finish().unwrap();
    }
}

#[test]
fn huazi_series_preserves_missing_episode_positions_and_rejects_challenges() {
    let data=br#"{"data":{"vodId":3,"vodName":"Show","playSources":[{"sourceCode":"line","episodes":[null,{}]}]}}"#;
    let bytes = huazi_series(data, false).unwrap();
    let mut r = crate::wire::Reader(&bytes);
    assert_eq!(r.int(), Some(3));
    assert_eq!(r.text(), Some("Show"));
    assert_eq!(r.text(), Some(""));
    assert_eq!(r.text(), Some(""));
    assert_eq!(r.int(), Some(0));
    assert_eq!(r.text(), Some(""));
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.text(), Some("line"));
    assert_eq!(r.text(), Some("line"));
    assert_eq!(r.text(), Some("第2集"));
    assert!(r.finish().is_some());
    let challenge = br#"{"code":4001,"data":{"vodId":3,"vodName":"Show"}}"#;
    assert_eq!(super::run(186, challenge), None);
    assert_eq!(super::run(420, challenge), None);
}

#[test]
fn iwara_invalid_video_page_is_distinct_from_an_empty_list() {
    for body in ["<html>challenge</html>", "{}", r#"{"results":{}}"#] {
        assert_eq!(super::run(177, body.as_bytes()), Some(vec![]));
        assert_eq!(super::run(178, body.as_bytes()), None);
    }
    assert_eq!(super::run(177, br#"{"results":[]}"#).unwrap().len(), 12);
}

// DOM-only access checks run in the host before this batch. All identity and
// media URL resolution is against host-validated indices.
pub(super) fn validated_cards(kind: i32, mut request: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for row in 0..request.count()? {
        let id = request.text()?;
        let raw = request.text()?;
        let (title, seconds, quality) = if kind == 179 {
            let duration = request.text()?;
            let quality = request.text()?;
            let cleaned = raw
                .replace(['\u{200b}', '\u{feff}'], "")
                .split_whitespace()
                .collect::<Vec<_>>()
                .join(" ");
            let duration = duration.replace(['\u{200b}', '\u{feff}'], "");
            (
                cleaned,
                super::duration(duration.trim()).unwrap_or_default(),
                super::height(quality, true),
            )
        } else {
            let caption = request.text()?;
            let title = request.text()?;
            let value = [raw, caption, title]
                .into_iter()
                .map(|s| {
                    s.replace(['\u{200b}', '\u{feff}'], "")
                        .split_whitespace()
                        .collect::<Vec<_>>()
                        .join(" ")
                })
                .find(|s| !s.is_empty())
                .unwrap_or_default();
            (value, 0, 0)
        };
        if title.is_empty() || !seen.insert(id) {
            continue;
        }
        put_int(&mut out, row as i32);
        put_text(&mut out, &title);
        if kind == 179 {
            put_int(&mut out, seconds);
            put_int(&mut out, quality);
        }
    }
    request.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    fn search_response(size: i32, json: &str) -> Option<Vec<u8>> {
        let mut data = Vec::new();
        put_int(&mut data, size);
        put_text(&mut data, json);
        recombee(Reader(&data))
    }

    #[test]
    fn recombee_preserves_order_duration_and_paging_before_host_validation() {
        let rows = r#"{"recommId":"cursor","recomms":[
            {"id":"  sample-12-chinese-subtitle ","values":{"title":"fallback","title_zh":"本地化",
                "duration":"54","has_chinese_subtitle":true,"is_uncensored_leak":true}},
            {"id":"sample-13-uncensored-leak","values":{"title":"Original","title_zh":" ",
                "is_uncensored_leak":"true","duration":0}},
            {"id":"sample-14-english-subtitle","values":{"duration":"n/a"}},
            {"id":"sample-14-english-subtitle"},
            {"id":"  "}
        ]}"#;
        let bytes = search_response(5, rows).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.text(), r.int()), (Some("cursor"), Some(1)));
        for (id, title, badge, seconds) in [
            (
                "sample-12-chinese-subtitle",
                "SAMPLE-12 本地化",
                "中文字幕",
                Some(54),
            ),
            (
                "sample-13-uncensored-leak",
                "SAMPLE-13 Original",
                "无码流出",
                Some(0),
            ),
            ("sample-14-english-subtitle", "SAMPLE-14", "", None),
            ("sample-14-english-subtitle", "SAMPLE-14", "", None),
        ] {
            assert_eq!(
                (r.text(), r.text(), r.text()),
                (Some(id), Some(title), Some(badge))
            );
            assert_eq!(r.int(), Some(i32::from(seconds.is_some())));
            if seconds.is_some() {
                assert_eq!(r.int(), seconds);
            }
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn recombee_rejects_invalid_rows_without_returning_partial_data() {
        for source in [
            r#"{"recomms":[{"id":"ok-1"},null]}"#,
            r#"{"recomms":{}}"#,
            r#"{"recomms":[{"id":"ab-1","values":{"title":[]}}]}"#,
            "null",
            "bad",
        ] {
            assert!(search_response(24, source).is_none());
        }
        assert!(search_response(0, "{}").is_none());
        let empty = search_response(24, r#"{"recommId":"next"}"#).unwrap();
        let mut r = Reader(&empty);
        assert_eq!((r.text(), r.int()), (Some("next"), Some(0)));
        assert!(r.finish().is_some());
    }
    #[test]
    fn validated_cards_skip_missing_titles_before_deduplication() {
        for kind in [179, 180] {
            let mut input = Vec::new();
            put_int(&mut input, 3);
            for (title, a, b) in [
                ("", "", ""),
                ("Title", "01:12", "1080p"),
                ("Duplicate", "", ""),
            ] {
                for s in ["abc", title, a, b] {
                    put_text(&mut input, s);
                }
            }
            let data = validated_cards(kind, Reader(&input)).unwrap();
            let mut rows = Reader(&data);
            assert_eq!(rows.int(), Some(1));
            assert_eq!(rows.text(), Some("Title"));
            if kind == 179 {
                assert_eq!(rows.int(), Some(72));
                assert_eq!(rows.int(), Some(1080));
            }
            assert!(rows.finish().is_some());
        }
    }

    #[test]
    fn huazi_empty_pages_and_invalid_responses() {
        for json in [
            r#"{"list":null,"total":0}"#,
            r#"{"data":null}"#,
            r#"{"total":"0","pageSize":24}"#,
            r#"{"list":[]}"#,
        ] {
            assert_eq!(huazi(json.as_bytes()), Some(1_i32.to_be_bytes().to_vec()));
        }
        for invalid in [
            "<title>Just a moment...</title>",
            "[]",
            r#"{"code":4001,"list":[]}"#,
            r#"{"message":"验证码","list":null}"#,
            r#"{"list":null,"total":"5"}"#,
            r#"{"data":null,"total":1}"#,
            r#"{"data":{"vodId":1}}"#,
            "{}",
            r#"{"list":{}}"#,
            r#"{"list":[null,{}]}"#,
            r#"{"list":"#,
        ] {
            assert_eq!(huazi(invalid.as_bytes()).unwrap(), 0_i32.to_be_bytes());
        }
    }

    #[test]
    fn huazi_scalar_fields_keep_first_valid_card() {
        let bytes = huazi(
            br#"{"total":"3","pageSize":2,"list":[
            {"vodId":7,"vodName":null},
            {"vodId":"7","vodName":42,"vodPic":false,"vodRemarks":3.5,"vodBgmId":"8"},
            {"vodId":7,"vodName":"duplicate"}]}"#,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(7));
        for value in ["42", "false", "3.5"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(8));
        r.finish().unwrap();
    }

    #[test]
    fn huazi_validated_ids_and_public_poster() {
        let out=huazi(br#"{"total":"25","list":[{"vodId":1,"vodName":" Name ","vodPic":"http://a/i.jpg","vodBgmId":4},{"vodId":1,"vodName":"other"},{"vodId":-1}]}"#).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(1));
        for s in ["Name", "https://a/i.jpg", ""] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.int(), Some(4));
        assert!(r.finish().is_some());
    }
    #[test]
    fn iwara_nested_results_gallery_ratio_and_video_thumbnail() {
        for gallery in [true, false] {
            let input=br#"{"count":21,"page":2,"results":[{"video":{"id":"a","title":"clip","file":{"id":"f","duration":10},"thumbnail":2},"image":{"id":"b","thumbnail":{"id":"pic","name":"a.b.png","width":300,"height":200}}}]}"#;
            let out = iwara(input, gallery).unwrap();
            let mut r = Reader(&out);
            for n in [3, 2, 21] {
                assert_eq!(r.int(), Some(n));
            }
            for s in if gallery {
                ["b", "图库 b", "", "pic", "a.b.jpg", ""]
            } else {
                ["a", "clip", "", "f", "thumbnail-02.jpg", "f"]
            } {
                assert_eq!(r.text(), Some(s));
            }
            for _ in 0..6 {
                assert_eq!(r.text(), Some(""))
            }
            assert_eq!(r.int(), Some(if gallery { 0 } else { 10 }));
            assert_eq!(
                r.int(),
                Some(if gallery { 1.5f32.to_bits() as i32 } else { 0 })
            );
        }
    }
}
