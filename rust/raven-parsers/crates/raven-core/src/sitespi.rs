mod html;
mod js;
mod packer;

use crate::wire::Reader;
pub(crate) use html::{encoded, segment};
pub(crate) use js::{flight, unescape};

pub(crate) fn whitespace(c: char) -> bool {
    // Kotlin Char.isWhitespace combines Java isWhitespace and isSpaceChar.
    (c.is_whitespace() && c != '\u{85}') || matches!(c, '\u{1c}'..='\u{1f}')
}

/// Each reply is a sequence of length-prefixed UTF-8 fields. No field means
/// no match, distinct from a match that yielded an empty string.
pub(super) fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let mode = r.int()?;
    let mut out = Vec::new();
    match kind {
        847 => js::extract(mode, &mut r, &mut out)?,
        848 => packer::extract(mode, &mut r, &mut out)?,
        849 => html::extract(mode, &mut r, &mut out)?,
        _ => return None,
    }
    r.finish()?;
    Some(out)
}
