//! The VM projects throwable types only. Messages, stack traces and causes
//! remain with the caller so even wrapped site errors retain object identity.
use crate::{put_int, put_text, wire::Reader};

pub(super) fn classify(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    if !(1..=12).contains(&count) {
        return None;
    }
    let mut source = None;
    let mut tls = false;
    let mut diagnostic = None;
    for i in 0..count {
        let kind = r.text()?;
        if matches!(kind, "SITE" | "AUTH_CANCEL") && i <= 8 {
            source.get_or_insert(i as i32);
        }
        tls |= matches!(kind, "SSL" | "CERTIFICATE");
        if i < 8 && matches!(kind, "DNS" | "SSL" | "TIMEOUT") {
            diagnostic.get_or_insert(kind);
        }
        if !matches!(
            kind,
            "SITE" | "AUTH_CANCEL" | "DNS" | "SSL" | "CERTIFICATE" | "TIMEOUT" | "OTHER"
        ) {
            return None;
        }
    }
    r.finish()?;
    let mut out = Vec::new();
    put_int(&mut out, source.unwrap_or(-1));
    put_int(&mut out, tls.into());
    put_text(&mut out, diagnostic.unwrap_or("OTHER"));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn run(types: &[&str]) -> Option<Vec<u8>> {
        let mut packet = Vec::new();
        put_int(&mut packet, types.len() as i32);
        for kind in types {
            put_text(&mut packet, kind);
        }
        classify(Reader(&packet))
    }

    #[test]
    fn a_typed_site_error_survives_a_tls_wrapper() {
        let result = run(&["OTHER", "SSL", "SITE", "AUTH_CANCEL", "DNS"]).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("SSL"));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn diagnostic_uses_first_transport_cause_and_never_accepts_messages() {
        let result = run(&["TIMEOUT", "CERTIFICATE", "DNS"]).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("TIMEOUT"));
        assert!(run(&[]).is_none());
        assert!(run(&["trace"]).is_none());
        assert!(run(&["OTHER"; 13]).is_none());
    }
}
