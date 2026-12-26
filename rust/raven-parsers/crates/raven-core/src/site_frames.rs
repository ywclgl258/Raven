pub const MAX_BYTES: usize = 16 << 20;
pub const MAX_CRYPTO_FRAME: usize = 17 << 20;
pub const MAX_TEXT: usize = 2 << 20;

pub fn put_int(out: &mut Vec<u8>, n: i32) {
    out.extend_from_slice(&n.to_be_bytes());
}

pub fn put_text(out: &mut Vec<u8>, text: &str) {
    put_int(out, text.len() as i32);
    out.extend_from_slice(text.as_bytes());
}
