use super::{count, duration};
use crate::put_text;
use serde_json::Value;

fn primitive(v: &Value) -> Option<String> {
    match v {
        Value::Bool(b) => Some(b.to_string()),
        Value::Number(n) => Some(n.to_string()),
        Value::String(s) => Some(s.clone()),
        _ => None,
    }
}

fn video(v: &Value) -> Option<&Value> {
    match v {
        Value::Array(items) => items.iter().find_map(video),
        Value::Object(obj) => {
            let ty = obj.get("@type").unwrap_or(&Value::Null);
            let types = ty
                .as_array()
                .map(Vec::as_slice)
                .unwrap_or_else(|| std::slice::from_ref(ty));
            if types
                .iter()
                .filter_map(Value::as_str)
                .any(|s| s.to_ascii_lowercase().contains("videoobject"))
            {
                Some(v)
            } else {
                obj.get("@graph").and_then(video)
            }
        }
        _ => None,
    }
}

fn views(v: &Value) -> Option<i64> {
    let number = |val: &Value| {
        let text = primitive(val)?;
        text.parse::<i64>()
            .ok()
            .filter(|n| *n >= 0)
            .or_else(|| count(&text))
    };
    number(&v["interactionCount"]).or_else(|| {
        let stats = &v["interactionStatistic"];
        let entries = stats
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_else(|| std::slice::from_ref(stats));
        let item = entries
            .iter()
            .filter(|e| e.is_object())
            .find(|e| {
                e["interactionType"]
                    .to_string()
                    .to_ascii_lowercase()
                    .contains("watchaction")
            })
            .or_else(|| entries.iter().find(|e| e.is_object()))?;
        number(&item["userInteractionCount"])
    })
}

fn clean(s: &str) -> String {
    s.replace(['\u{feff}', '\u{200b}'], "")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

pub(super) fn parse(input: &[u8]) -> Option<Vec<u8>> {
    // Delegate lenient JavaScript literals to the reference implementation.
    let root: Value = serde_json::from_slice(input).ok()?;
    let mut bytes = Vec::new();
    let Some(v) = video(&root) else {
        return Some(bytes);
    };
    let field = |name: &str| primitive(&v[name]).unwrap_or_default();
    let first = |primary: &str, secondary: &str| {
        let text = field(primary);
        if text.trim().is_empty() {
            field(secondary)
        } else {
            text
        }
    };
    let thumbnail = &v["thumbnailUrl"];
    let thumb = thumbnail
        .as_array()
        .and_then(|items| items.first())
        .unwrap_or(thumbnail);
    put_text(&mut bytes, &first("url", "mainEntityOfPage"));
    put_text(&mut bytes, &field("contentUrl"));
    put_text(&mut bytes, &clean(&field("name")));
    put_text(&mut bytes, &clean(&field("description")));
    put_text(&mut bytes, &primitive(thumb).unwrap_or_default());
    put_text(&mut bytes, &first("uploadDate", "datePublished"));
    bytes.extend_from_slice(
        &duration(&clean(&field("duration")))
            .unwrap_or(0)
            .to_be_bytes(),
    );
    bytes.extend_from_slice(&views(v).unwrap_or(-1).to_be_bytes());
    Some(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;
    #[test]
    fn graph_and_watch_counts() {
        let input = br#"{"@graph":[{"@type":"Book"},{"@type":["Other","VideoObject"],"name":" A\n B","duration":"PT2M3S","mainEntityOfPage":"/p","thumbnailUrl":["/t"],"datePublished":"2026-12-15","interactionStatistic":[{"userInteractionCount":1},{"interactionType":{"@type":"WatchAction"},"userInteractionCount":"1.5K"}]}]}"#;
        let out = parse(input).unwrap();
        let mut reader = Reader(&out);
        for text in ["/p", "", "A B", "", "/t", "2026-12-15"] {
            assert_eq!(reader.text(), Some(text));
        }
        assert_eq!(reader.int(), Some(123));
        assert_eq!(reader.long(), Some(1500));
        assert!(reader.finish().is_some());
        assert!(parse(b"[{}]").unwrap().is_empty());
        assert!(parse(b"{invalid").is_none());
    }
}
