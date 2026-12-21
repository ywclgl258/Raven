//! Instrumented builds only. No payload, identifier, URL, error text or persistent storage.
use std::sync::atomic::{AtomicU32, Ordering};

// 1..899 are JNI operation IDs, 1000 + mutation ID identifies a particular SQL action.
static COUNTS: [[AtomicU32; 2]; 2000] = [const { [AtomicU32::new(0), AtomicU32::new(0)] }; 2000];

pub(super) fn record(kind: i32, success: bool) {
    if let Some(counts) = COUNTS.get(kind as usize) {
        counts[usize::from(!success)].fetch_add(1, Ordering::Relaxed);
    }
}

pub(super) fn snapshot() -> Vec<u8> {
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
