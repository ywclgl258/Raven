//! JM page layout. MD5 here is the legacy layout selector, never an integrity check.
use crate::{put_int, wire::Reader};

pub fn strip_count(chapter: i64, start: i64, stem: &str) -> i32 {
    if chapter < start {
        return 0;
    }
    if chapter < 268_850 {
        return 10;
    }
    let digest = md5::compute(format!("{chapter}{stem}"));
    let digit = b"0123456789abcdef"[usize::from(digest[15] & 15)];
    i32::from(digit % if chapter < 421_926 { 10 } else { 8 }) * 2 + 2
}

#[derive(Debug, PartialEq, Eq)]
pub struct Slice {
    pub source_top: usize,
    pub destination_top: usize,
    pub height: usize,
}

pub fn layout(height: usize, count: usize) -> Option<Vec<Slice>> {
    if height == 0 || (count != 0 && !(2..=height.min(20)).contains(&count)) {
        return None;
    }
    let count = count.max(1);
    let step = height / count;
    let extra = height % count;
    Some(
        (0..count)
            .map(|i| Slice {
                source_top: (count - 1 - i) * step,
                destination_top: if i == 0 { 0 } else { i * step + extra },
                height: if i == 0 { step + extra } else { step },
            })
            .collect(),
    )
}

/// Reorder full scan lines, including any per-row padding.
pub fn reorder(pixels: &[u8], stride: usize, count: usize) -> Option<Vec<u8>> {
    if stride == 0 || !pixels.len().is_multiple_of(stride) {
        return None;
    }
    let plan = layout(pixels.len() / stride, count)?;
    let mut out = Vec::with_capacity(pixels.len());
    for slice in plan {
        let offset = slice.source_top * stride;
        out.extend_from_slice(&pixels[offset..offset + slice.height * stride]);
    }
    Some(out)
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.int()? {
        0 => put_int(&mut out, strip_count(r.long()?, r.long()?, r.text()?)),
        1 => {
            let slices = layout(r.int()?.try_into().ok()?, r.int()?.try_into().ok()?)?;
            put_int(&mut out, slices.len() as i32);
            for slice in slices {
                put_int(&mut out, slice.source_top as i32);
                put_int(&mut out, slice.destination_top as i32);
                put_int(&mut out, slice.height as i32);
            }
        }
        _ => return None,
    }
    Some(out)
}

#[test]
fn non_aligned_heights_preserve_every_pixel() {
    assert_eq!(reorder(b"aabbccddee", 2, 2).unwrap(), b"ccddeeaabb");
    assert!(reorder(b"123", 2, 2).is_none());
    assert_eq!(strip_count(123, 124, "x"), 0);
    assert_eq!(strip_count(268849, 124, "x"), 10);
    for n in [268850, 421925, 421926] {
        let count = strip_count(n, 124, "001");
        assert_eq!(count % 2, 0);
        assert!((2..=if n < 421926 { 20 } else { 16 }).contains(&count));
    }
}
