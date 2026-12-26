//! Instrumented builds only. No payload, identifier, URL, error text or persistent storage.
use std::sync::atomic::{AtomicU32, Ordering};

// 801..816 already mean HTTP/SQL bridge events in host acceptance reports.
// Use 901..940 for the LAN and cast operations. SQL mutations start at 1000.
pub fn record_operation(kind: i32, success: bool) {
    record(
        if (800..=839).contains(&kind) {
            kind + 101
        } else {
            kind
        },
        success,
    );
}

static COUNTS: [[AtomicU32; 2]; 2000] = [const { [AtomicU32::new(0), AtomicU32::new(0)] }; 2000];

pub fn record(kind: i32, success: bool) {
    if let Some(counts) = COUNTS.get(kind as usize) {
        counts[usize::from(!success)].fetch_add(1, Ordering::Relaxed);
    }
}

pub fn snapshot() -> Vec<u8> {
    let mut out = Vec::new();
    for (kind, counts) in COUNTS.iter().enumerate() {
        let [ok, missing] = counts.each_ref().map(|n| n.load(Ordering::Relaxed));
        if ok != 0 || missing != 0 {
            crate::put_int(&mut out, kind as i32);
            out.extend(ok.to_be_bytes());
            out.extend(missing.to_be_bytes());
        }
    }
    out
}
