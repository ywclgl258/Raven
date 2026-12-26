//! DLNA cast SOAP envelopes, DLNA clock parsing and HLS media classification.
use crate::{put_int, put_text, wire::Reader};
use regex::Regex;
use std::sync::LazyLock;

const KNOWN_EXTENSIONS: [&str; 11] = [
    "m3u8", "ts", "m4s", "mp4", "m4v", "mkv", "webm", "mov", "aac", "vtt", "key",
];

pub fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.int()?;
    match mode {
        0 => set_transport_uri(r),
        1 => action_envelope(r),
        2 => seek(r),
        3 => set_volume(r),
        4 => parse_position_ms(r),
        5 => parse_duration_ms(r),
        6 => extension_and_mime(r),
        _ => None,
    }
}

fn escape_xml(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for c in raw.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            _ => out.push(c),
        }
    }
    out
}

fn envelope(service_urn: &str, action: &str, inner: &str) -> String {
    format!(
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\
         <s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">\
         <s:Body><u:{action} xmlns:u=\"{service_urn}\">{inner}</u:{action}></s:Body></s:Envelope>"
    )
}

fn text_result(xml: String) -> Vec<u8> {
    let mut out = Vec::new();
    put_text(&mut out, &xml);
    out
}

fn set_transport_uri(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let service = r.text()?;
    let stream_url = r.text()?;
    let title = r.text()?;
    let mime_type = r.text()?;
    let dlna_features = r.text()?;
    r.finish()?;

    let safe_url = escape_xml(stream_url);
    let safe_title = escape_xml(if title.trim().is_empty() {
        "Raven Video"
    } else {
        title
    });
    let protocol = escape_xml(&format!("http-get:*:{mime_type}:{dlna_features}"));
    let metadata = format!(
        "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" \
         xmlns:dc=\"http://purl.org/dc/elements/1.1/\" \
         xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">\
         <item id=\"0\" parentID=\"-1\" restricted=\"1\">\
         <dc:title>{safe_title}</dc:title>\
         <upnp:class>object.item.videoItem</upnp:class>\
         <res protocolInfo=\"{protocol}\">{safe_url}</res>\
         </item></DIDL-Lite>"
    );
    let inner = format!(
        "<InstanceID>0</InstanceID><CurrentURI>{safe_url}</CurrentURI>\
         <CurrentURIMetaData>{}</CurrentURIMetaData>",
        escape_xml(&metadata)
    );
    Some(text_result(envelope(service, "SetAVTransportURI", &inner)))
}

fn action_envelope(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let service = r.text()?;
    let action = r.text()?;
    let inner = r.text()?;
    r.finish()?;
    Some(text_result(envelope(service, action, inner)))
}

fn seek(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let service = r.text()?;
    let position_ms = r.long()?;
    r.finish()?;
    let total = position_ms.max(0) / 1_000;
    let hours = total / 3_600;
    let minutes = (total % 3_600) / 60;
    let seconds = total % 60;
    let inner = format!(
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>{hours:02}:{minutes:02}:{seconds:02}</Target>"
    );
    Some(text_result(envelope(service, "Seek", &inner)))
}

fn set_volume(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let service = r.text()?;
    let percent = r.int()?;
    r.finish()?;
    let clamped = percent.clamp(0, 100);
    let inner = format!(
        "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>{clamped}</DesiredVolume>"
    );
    Some(text_result(envelope(service, "SetVolume", &inner)))
}

static REL_TIME: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<RelTime>\s*([^<]+?)\s*</RelTime>").unwrap());
static TRACK_DURATION: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<TrackDuration>\s*([^<]+?)\s*</TrackDuration>").unwrap());

fn parse_time_result(xml: &str, tag: &LazyLock<Regex>) -> Vec<u8> {
    let ms = tag
        .captures(xml)
        .and_then(|caps| caps.get(1))
        .and_then(|value| parse_dlna_time(value.as_str()));
    let mut out = Vec::with_capacity(12);
    match ms {
        Some(value) => {
            put_int(&mut out, 1);
            out.extend(value.to_be_bytes());
        }
        None => {
            put_int(&mut out, 0);
            out.extend(0_i64.to_be_bytes());
        }
    }
    out
}

fn parse_dlna_time(raw: &str) -> Option<i64> {
    let text = raw.trim();
    if text.is_empty() {
        return None;
    }
    let mut parts = text.split(':');
    let hours: i64 = parts.next()?.parse().ok()?;
    let minutes: i64 = parts.next()?.parse().ok()?;
    let seconds: i64 = parts.next()?.split('.').next()?.parse().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some(
        hours
            .wrapping_mul(3_600)
            .wrapping_add(minutes.wrapping_mul(60))
            .wrapping_add(seconds)
            .wrapping_mul(1_000),
    )
}

fn parse_position_ms(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let xml = r.text()?;
    r.finish()?;
    Some(parse_time_result(xml, &REL_TIME))
}

fn parse_duration_ms(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let xml = r.text()?;
    r.finish()?;
    Some(parse_time_result(xml, &TRACK_DURATION))
}

pub(super) fn extension_for(uri: &str) -> Option<String> {
    let without_query = uri.split(['?', '#']).next().unwrap_or("");
    let segment = without_query.rsplit('/').next().unwrap_or("");
    let ext = match segment.rsplit_once('.') {
        Some((_, value)) => value,
        None => "",
    }
    .to_lowercase();
    KNOWN_EXTENSIONS.contains(&ext.as_str()).then_some(ext)
}

pub(super) fn mime_for(ext: Option<&str>) -> &'static str {
    match ext {
        Some("m3u8") => "application/vnd.apple.mpegurl",
        Some("ts") => "video/mp2t",
        Some("m4s" | "mp4" | "m4v") => "video/mp4",
        Some("mkv") => "video/x-matroska",
        Some("webm") => "video/webm",
        Some("mov") => "video/quicktime",
        Some("aac") => "audio/aac",
        Some("vtt") => "text/vtt",
        _ => "application/octet-stream",
    }
}

fn extension_and_mime(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let uri = r.text()?;
    r.finish()?;
    let ext = extension_for(uri);
    let mime = mime_for(ext.as_deref());
    let mut out = Vec::new();
    put_int(&mut out, i32::from(ext.is_some()));
    put_text(&mut out, ext.as_deref().unwrap_or(""));
    put_text(&mut out, mime);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(mode: i32, write: impl FnOnce(&mut Vec<u8>)) -> Vec<u8> {
        let mut data = Vec::new();
        put_int(&mut data, mode);
        write(&mut data);
        run(Reader(&data)).unwrap()
    }

    fn call_text(mode: i32, write: impl FnOnce(&mut Vec<u8>)) -> String {
        let output = call(mode, write);
        let mut r = Reader(&output);
        let text = r.text().unwrap().to_owned();
        r.finish().unwrap();
        text
    }

    fn call_time(mode: i32, xml: &str) -> (i32, i64) {
        let output = call(mode, |data| put_text(data, xml));
        let mut r = Reader(&output);
        let present = r.int().unwrap();
        let ms = r.long().unwrap();
        r.finish().unwrap();
        (present, ms)
    }

    #[test]
    fn transport_uri_escapes_xml_and_didl_metadata_twice() {
        let xml = call_text(0, |data| {
            put_text(data, "urn:schemas-upnp-org:service:AVTransport:1");
            put_text(data, "https://host/video.m3u8?a=1&b=2");
            put_text(data, "Tom & Jerry <1> \"quoted\" 'x'");
            put_text(data, "application/x-mpegURL");
            put_text(data, "DLNA.ORG_OP=01;DLNA.ORG_CI=0");
        });
        assert!(xml.contains(
            "<u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"
        ));
        assert!(xml.contains("<CurrentURI>https://host/video.m3u8?a=1&amp;b=2</CurrentURI>"));
        assert!(xml.contains("&lt;DIDL-Lite"));
        // The DIDL metadata is escaped once as its own XML document, then escaped again inside CurrentURIMetaData.
        assert!(xml.contains(
            "&lt;dc:title&gt;Tom &amp;amp; Jerry &amp;lt;1&amp;gt; &amp;quot;quoted&amp;quot; &amp;apos;x&amp;apos;&lt;/dc:title&gt;"
        ));
        assert!(xml.contains("a=1&amp;amp;b=2"));
        assert!(xml.contains("http-get:*:application/x-mpegURL:DLNA.ORG_OP=01;DLNA.ORG_CI=0"));
    }

    #[test]
    fn transport_uri_defaults_blank_title() {
        for title in ["", "   "] {
            let xml = call_text(0, |data| {
                put_text(data, "svc");
                put_text(data, "https://host/video.mp4");
                put_text(data, title);
                put_text(data, "video/mp4");
                put_text(data, "features");
            });
            assert!(xml.contains("&lt;dc:title&gt;Raven Video&lt;/dc:title&gt;"));
        }
    }

    #[test]
    fn seek_formats_negative_and_multi_hour_positions() {
        for (position, expected) in [
            (-5_000_i64, "00:00:00"),
            (0, "00:00:00"),
            (3_725_000, "01:02:05"),
            (360_000_000, "100:00:00"),
        ] {
            let xml = call_text(2, |data| {
                put_text(data, "urn:av");
                data.extend(position.to_be_bytes());
            });
            assert!(
                xml.contains(&format!("<Target>{expected}</Target>")),
                "{xml}"
            );
            assert!(xml.contains("<Unit>REL_TIME</Unit>"));
        }
    }

    #[test]
    fn volume_is_clamped_to_zero_through_hundred() {
        for (percent, expected) in [(-5, 0), (0, 0), (42, 42), (100, 100), (150, 100)] {
            let xml = call_text(3, |data| {
                put_text(data, "urn:rc");
                put_int(data, percent);
            });
            assert!(xml.contains(&format!("<DesiredVolume>{expected}</DesiredVolume>")));
            assert!(xml.contains("<u:SetVolume xmlns:u=\"urn:rc\">"));
        }
    }

    #[test]
    fn parses_relative_and_track_duration_case_insensitively_with_fractions() {
        assert_eq!(
            call_time(4, "<s:Envelope><RelTime>00:01:02</RelTime></s:Envelope>"),
            (1, 62_000)
        );
        assert_eq!(
            call_time(
                4,
                "<s:Envelope><reltime> 00:01:02.750 </reltime></s:Envelope>"
            ),
            (1, 62_000)
        );
        assert_eq!(call_time(4, "<RELTIME>01:02:03</RELTIME>"), (1, 3_723_000));
        assert_eq!(
            call_time(
                5,
                "<s:Envelope><trackduration>00:12:34</trackduration></s:Envelope>"
            ),
            (1, 754_000)
        );
        assert_eq!(
            call_time(5, "<TrackDuration>00:12:34.999</TrackDuration>"),
            (1, 754_000)
        );
    }

    #[test]
    fn rejects_missing_or_malformed_times() {
        for (mode, xml) in [
            (4, "<xml/>"),
            (4, "<RelTime>NOT_IMPLEMENTED</RelTime>"),
            (4, "<RelTime>1:2</RelTime>"),
            (4, "<RelTime>1:2:3:4</RelTime>"),
            (4, "<RelTime>a:b:c</RelTime>"),
            (5, "<TrackDuration></TrackDuration>"),
            (5, "<TrackDuration>  </TrackDuration>"),
        ] {
            assert_eq!(call_time(mode, xml), (0, 0), "{xml}");
        }
    }

    #[test]
    fn extension_and_mime_match_known_types_and_fallbacks() {
        for (uri, present, ext, mime) in [
            (
                "https://host/path/master.M3U8?token=1#frag",
                1,
                "m3u8",
                "application/vnd.apple.mpegurl",
            ),
            ("https://host/seg.ts", 1, "ts", "video/mp2t"),
            ("https://host/seg.m4s", 1, "m4s", "video/mp4"),
            ("https://host/a.mp4", 1, "mp4", "video/mp4"),
            ("https://host/a.m4v", 1, "m4v", "video/mp4"),
            ("https://host/a.mkv", 1, "mkv", "video/x-matroska"),
            ("https://host/a.webm", 1, "webm", "video/webm"),
            ("https://host/a.mov", 1, "mov", "video/quicktime"),
            ("https://host/a.aac", 1, "aac", "audio/aac"),
            ("https://host/a.vtt", 1, "vtt", "text/vtt"),
            ("https://host/a.key", 1, "key", "application/octet-stream"),
            (
                "https://host/a.bin?x=mp4",
                0,
                "",
                "application/octet-stream",
            ),
            (
                "https://host/name-without-dot",
                0,
                "",
                "application/octet-stream",
            ),
            ("https://host/a.mp4#ignored.ts", 1, "mp4", "video/mp4"),
        ] {
            let output = call(6, |data| put_text(data, uri));
            let mut r = Reader(&output);
            assert_eq!(r.int(), Some(present), "{uri}");
            assert_eq!(r.text(), Some(ext), "{uri}");
            assert_eq!(r.text(), Some(mime), "{uri}");
            r.finish().unwrap();
        }
    }
}
