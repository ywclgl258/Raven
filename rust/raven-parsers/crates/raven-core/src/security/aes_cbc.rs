//! Interop for existing media envelopes only. CBC provides no authentication.
//! Keep access controls and final image/URL validation at the caller.
use crate::{put_int, wire::Reader};
use aes::cipher::{
    block_padding::{NoPadding, Pkcs7},
    BlockModeDecrypt, KeyIvInit,
};

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let padded = crate::media::flag(&mut r)?;
    let key = r.bytes()?;
    let iv = r.bytes()?;
    let mut bytes = r.bytes()?.to_owned();
    r.finish()?;
    macro_rules! decrypt {
        ($ty:ty) => {{
            let cipher = cbc::Decryptor::<$ty>::new_from_slices(key, iv).ok()?;
            if padded {
                cipher.decrypt_padded::<Pkcs7>(&mut bytes)
            } else {
                cipher.decrypt_padded::<NoPadding>(&mut bytes)
            }
        }};
    }
    let plain = match key.len() {
        16 => decrypt!(aes::Aes128),
        24 => decrypt!(aes::Aes192),
        32 => decrypt!(aes::Aes256),
        _ => return None,
    }
    .unwrap_or_default();
    let mut out = Vec::with_capacity(4 + plain.len());
    put_int(&mut out, plain.len() as i32);
    out.extend_from_slice(plain);
    super::zeroize_bytes(&mut bytes);
    Some(out)
}

pub(crate) struct ImageStream<'a> {
    key: &'a [u8],
    pending: Vec<u8>,
    cipher: Option<cbc::Decryptor<aes::Aes256>>,
    plain: bool,
}

fn image(bytes: &[u8]) -> bool {
    bytes.starts_with(b"\xff\xd8\xff")
        || bytes.starts_with(b"\x89PNG")
        || bytes.starts_with(b"GIF8")
        || (bytes.starts_with(b"RIFF") && bytes.get(8..12) == Some(b"WEBP"))
}

impl<'a> ImageStream<'a> {
    pub(crate) fn new(key: &'a [u8]) -> Self {
        Self {
            key,
            pending: Vec::new(),
            cipher: None,
            plain: false,
        }
    }

    /// Move or decrypt the current transport chunk. Retain at most one final
    /// block and an incomplete block until the next call.
    pub(crate) fn push(&mut self, mut chunk: Vec<u8>) -> Option<Vec<u8>> {
        if self.plain {
            return Some(chunk);
        }
        if !self.pending.is_empty() {
            self.pending.extend_from_slice(&chunk);
            chunk = std::mem::take(&mut self.pending);
        }
        if self.cipher.is_none() {
            if chunk.len() < 16 {
                self.pending = chunk;
                return Some(Vec::new());
            }
            if image(&chunk) {
                self.plain = true;
                return Some(chunk);
            }
            self.cipher = Some(cbc::Decryptor::new_from_slices(self.key, &chunk[..16]).ok()?);
            chunk.drain(..16);
        }
        let end = chunk.len().saturating_sub(1) / 16 * 16;
        self.pending.extend_from_slice(&chunk[end..]);
        chunk.truncate(end);
        let cipher = self.cipher.as_mut()?;
        for block in chunk.as_chunks_mut::<16>().0 {
            cipher.decrypt_block(block.into());
        }
        Some(chunk)
    }

    pub(crate) fn finish(mut self) -> Option<Vec<u8>> {
        if self.plain || (self.cipher.is_none() && image(&self.pending)) {
            return Some(self.pending);
        }
        if self.pending.len() != 16 {
            return None;
        }
        let len = self
            .cipher?
            .decrypt_padded::<Pkcs7>(&mut self.pending)
            .ok()?
            .len();
        self.pending.truncate(len);
        Some(self.pending)
    }
}

#[test]
fn every_chunk_split_is_equivalent() {
    use aes::cipher::BlockModeEncrypt;
    let key = [3; 32];
    let iv = [5; 16];
    let plain = [9; 97];
    let mut buf = [0; 112];
    buf[..97].copy_from_slice(&plain);
    let mut encoded = iv.to_vec();
    encoded.extend_from_slice(
        cbc::Encryptor::<aes::Aes256>::new(&key.into(), &iv.into())
            .encrypt_padded::<Pkcs7>(&mut buf, 97)
            .unwrap(),
    );
    for step in 1..=encoded.len() {
        let mut stream = ImageStream::new(&key);
        let mut out = Vec::new();
        for chunk in encoded.chunks(step) {
            out.extend(stream.push(chunk.to_vec()).unwrap());
        }
        out.extend(stream.finish().unwrap());
        assert_eq!(out, plain);
    }
}
