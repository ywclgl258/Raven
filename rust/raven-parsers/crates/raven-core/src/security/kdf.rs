//! PIN PBKDF2 (op 760) and RFC 9106 Argon2id v1.3 built on RFC 7693 Blake2b.
use super::zeroize_bytes;
use crate::put_int;
use crate::wire::Reader;
use core::num::NonZeroU32;
use ring::pbkdf2;

const BLAKE2B_IV: [u64; 8] = [
    0x6a09_e667_f3bc_c908,
    0xbb67_ae85_84ca_a73b,
    0x3c6e_f372_fe94_f82b,
    0xa54f_f53a_5f1d_36f1,
    0x510e_527f_ade6_82d1,
    0x9b05_688c_2b3e_6c1f,
    0x1f83_d9ab_fb41_bd6b,
    0x5be0_cd19_137e_2179,
];

const BLAKE2B_SIGMA: [[usize; 16]; 12] = [
    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
    [14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3],
    [11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4],
    [7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8],
    [9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13],
    [2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9],
    [12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11],
    [13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10],
    [6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5],
    [10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0],
    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
    [14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3],
];

const ARGON2_VERSION: u32 = 0x13;
const ARGON2_TYPE_ID: u32 = 2;
const SYNC_POINTS: u32 = 4;
const BLOCK_SIZE: usize = 1024;
const BLOCK_WORDS: usize = 128;
const ADDRESSES_IN_BLOCK: usize = 128;

type Block = [u64; BLOCK_WORDS];

/// PBKDF2 matching `PinKdf`: version >= 2 uses HMAC-SHA256, earlier records use HMAC-SHA1.
pub fn pbkdf2(
    version: i32,
    iterations: u32,
    out_len: usize,
    password: &[u8],
    salt: &[u8],
) -> Option<Vec<u8>> {
    if iterations == 0 || !(1..=64).contains(&out_len) || salt.is_empty() {
        return None;
    }
    let algorithm = if version >= 2 {
        pbkdf2::PBKDF2_HMAC_SHA256
    } else {
        pbkdf2::PBKDF2_HMAC_SHA1
    };
    let mut derived = vec![0u8; out_len];
    pbkdf2::derive(
        algorithm,
        NonZeroU32::new(iterations)?,
        salt,
        password,
        &mut derived,
    );
    Some(derived)
}

/// Op 760: `(version, iterations, out_len, password, salt) -> bytes(derived)`.
pub fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let version = r.int()?;
    let iterations = u32::try_from(r.int()?).ok()?;
    let out_len = usize::try_from(r.int()?).ok()?;
    let password = r.bytes()?;
    let salt = r.bytes()?;
    r.finish()?;
    let derived = pbkdf2(version, iterations, out_len, password, salt)?;
    let mut out = Vec::with_capacity(4 + derived.len());
    put_int(&mut out, derived.len() as i32);
    out.extend_from_slice(&derived);
    Some(out)
}

#[inline(always)]
fn blake2b_g(v: &mut [u64; 16], a: usize, b: usize, c: usize, d: usize, x: u64, y: u64) {
    let mut va = v[a];
    let mut vb = v[b];
    let mut vc = v[c];
    let mut vd = v[d];
    va = va.wrapping_add(vb).wrapping_add(x);
    vd = (vd ^ va).rotate_right(32);
    vc = vc.wrapping_add(vd);
    vb = (vb ^ vc).rotate_right(24);
    va = va.wrapping_add(vb).wrapping_add(y);
    vd = (vd ^ va).rotate_right(16);
    vc = vc.wrapping_add(vd);
    vb = (vb ^ vc).rotate_right(63);
    v[a] = va;
    v[b] = vb;
    v[c] = vc;
    v[d] = vd;
}

struct Blake2b {
    h: [u64; 8],
    t: u128,
    buf: [u8; 128],
    buf_len: usize,
    out_len: usize,
}

impl Blake2b {
    fn new(out_len: usize) -> Self {
        let mut h = BLAKE2B_IV;
        h[0] ^= 0x0101_0000 ^ out_len as u64;
        Self {
            h,
            t: 0,
            buf: [0; 128],
            buf_len: 0,
            out_len,
        }
    }

    fn update(&mut self, mut data: &[u8]) {
        while !data.is_empty() {
            if self.buf_len == 128 {
                let mut block = self.buf;
                self.t += 128;
                self.compress(&block, false);
                zeroize_bytes(&mut block);
                self.buf_len = 0;
            }
            let take = (128 - self.buf_len).min(data.len());
            self.buf[self.buf_len..self.buf_len + take].copy_from_slice(&data[..take]);
            self.buf_len += take;
            data = &data[take..];
        }
    }

    fn finalize(mut self) -> Vec<u8> {
        self.t += self.buf_len as u128;
        for byte in &mut self.buf[self.buf_len..] {
            *byte = 0;
        }
        let mut block = self.buf;
        self.compress(&block, true);
        zeroize_bytes(&mut block);
        let mut out = Vec::with_capacity(self.out_len);
        for word in self.h {
            out.extend_from_slice(&word.to_le_bytes());
        }
        out.truncate(self.out_len);
        zeroize_bytes(bytemuck::cast_slice_mut(&mut self.h));
        zeroize_bytes(&mut self.buf);
        out
    }

    fn compress(&mut self, block: &[u8; 128], last: bool) {
        let mut m = [0u64; 16];
        for (word, chunk) in m.iter_mut().zip(block.as_chunks::<8>().0) {
            *word = u64::from_le_bytes(*chunk);
        }
        let mut v = [0u64; 16];
        v[..8].copy_from_slice(&self.h);
        v[8..].copy_from_slice(&BLAKE2B_IV);
        v[12] ^= self.t as u64;
        v[13] ^= (self.t >> 64) as u64;
        if last {
            v[14] = !v[14];
        }
        for s in BLAKE2B_SIGMA {
            blake2b_g(&mut v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
            blake2b_g(&mut v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
            blake2b_g(&mut v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
            blake2b_g(&mut v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
            blake2b_g(&mut v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
            blake2b_g(&mut v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
            blake2b_g(&mut v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
            blake2b_g(&mut v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
        }
        for (word, (a, b)) in self.h.iter_mut().zip(v[..8].iter().zip(v[8..].iter())) {
            *word ^= a ^ b;
        }
        zeroize_bytes(bytemuck::cast_slice_mut(&mut m));
        zeroize_bytes(bytemuck::cast_slice_mut(&mut v));
    }
}

/// RFC 7693 Blake2b with variable output length `1..=64` and no key.
pub fn blake2b(out_len: usize, inputs: &[&[u8]]) -> Vec<u8> {
    assert!(
        (1..=64).contains(&out_len),
        "Blake2b output length must be 1..=64"
    );
    let mut state = Blake2b::new(out_len);
    for input in inputs {
        state.update(input);
    }
    state.finalize()
}

/// RFC 9106 Section 3.3 variable-length hash H'.
fn h_prime(out_len: usize, inputs: &[&[u8]]) -> Vec<u8> {
    let len_le = (out_len as u32).to_le_bytes();
    let mut with_len = Vec::with_capacity(inputs.len() + 1);
    with_len.push(&len_le[..]);
    with_len.extend_from_slice(inputs);
    if out_len <= 64 {
        return blake2b(out_len, &with_len);
    }
    let r = out_len.div_ceil(32) - 2;
    let mut out = Vec::with_capacity(out_len);
    let mut previous = blake2b(64, &with_len);
    out.extend_from_slice(&previous[..32]);
    for _ in 1..r {
        let next = blake2b(64, &[&previous[..]]);
        zeroize_bytes(&mut previous);
        previous = next;
        out.extend_from_slice(&previous[..32]);
    }
    let last_len = out_len - 32 * r;
    let mut last = blake2b(last_len, &[&previous[..]]);
    out.extend_from_slice(&last);
    zeroize_bytes(&mut previous);
    zeroize_bytes(&mut last);
    out
}

#[inline(always)]
fn blamka(x: u64, y: u64) -> u64 {
    let xy = (x & 0xFFFF_FFFF) * (y & 0xFFFF_FFFF);
    x.wrapping_add(y).wrapping_add(xy << 1)
}

#[inline(always)]
fn gb(block: &mut Block, a: usize, b: usize, c: usize, d: usize) {
    let mut va = block[a];
    let mut vb = block[b];
    let mut vc = block[c];
    let mut vd = block[d];
    va = blamka(va, vb);
    vd = (vd ^ va).rotate_right(32);
    vc = blamka(vc, vd);
    vb = (vb ^ vc).rotate_right(24);
    va = blamka(va, vb);
    vd = (vd ^ va).rotate_right(16);
    vc = blamka(vc, vd);
    vb = (vb ^ vc).rotate_right(63);
    block[a] = va;
    block[b] = vb;
    block[c] = vc;
    block[d] = vd;
}

/// Argon2 permutation P: rows of 16-byte registers, then columns.
#[inline(always)]
fn permute(block: &mut Block) {
    for i in 0..8 {
        let base = 16 * i;
        gb(block, base, base + 4, base + 8, base + 12);
        gb(block, base + 1, base + 5, base + 9, base + 13);
        gb(block, base + 2, base + 6, base + 10, base + 14);
        gb(block, base + 3, base + 7, base + 11, base + 15);
        gb(block, base, base + 5, base + 10, base + 15);
        gb(block, base + 1, base + 6, base + 11, base + 12);
        gb(block, base + 2, base + 7, base + 8, base + 13);
        gb(block, base + 3, base + 4, base + 9, base + 14);
    }
    for i in 0..8 {
        let base = 2 * i;
        gb(block, base, base + 32, base + 64, base + 96);
        gb(block, base + 1, base + 33, base + 65, base + 97);
        gb(block, base + 16, base + 48, base + 80, base + 112);
        gb(block, base + 17, base + 49, base + 81, base + 113);
        gb(block, base, base + 33, base + 80, base + 113);
        gb(block, base + 1, base + 48, base + 81, base + 96);
        gb(block, base + 16, base + 49, base + 64, base + 97);
        gb(block, base + 17, base + 32, base + 65, base + 112);
    }
}

/// G(X, Y) for local blocks: R = X xor Y, Z = P(R), output Z xor R.
fn compress_local(prev: &Block, reference: &Block, current: &mut Block) {
    let mut block_r = [0u64; BLOCK_WORDS];
    for (dst, (a, b)) in block_r.iter_mut().zip(prev.iter().zip(reference.iter())) {
        *dst = a ^ b;
    }
    let mut block_tmp = block_r;
    permute(&mut block_r);
    for (dst, (a, b)) in current.iter_mut().zip(block_r.iter().zip(block_tmp.iter())) {
        *dst = a ^ b;
    }
    zeroize_bytes(bytemuck::cast_slice_mut(&mut block_r));
    zeroize_bytes(bytemuck::cast_slice_mut(&mut block_tmp));
}

/// Fill one memory block. Passes after the first XOR the old block over G(prev, ref).
fn fill_memory_block(
    memory: &mut [Block],
    prev_idx: usize,
    ref_idx: usize,
    curr_idx: usize,
    with_xor: bool,
) {
    let mut block_r = [0u64; BLOCK_WORDS];
    {
        let prev = &memory[prev_idx];
        let reference = &memory[ref_idx];
        for (dst, (a, b)) in block_r.iter_mut().zip(prev.iter().zip(reference.iter())) {
            *dst = a ^ b;
        }
    }
    let mut block_tmp = block_r;
    if with_xor {
        let old = &memory[curr_idx];
        for (tmp, value) in block_tmp.iter_mut().zip(old.iter()) {
            *tmp ^= *value;
        }
    }
    permute(&mut block_r);
    let current = &mut memory[curr_idx];
    for (dst, (a, b)) in current.iter_mut().zip(block_r.iter().zip(block_tmp.iter())) {
        *dst = a ^ b;
    }
    zeroize_bytes(bytemuck::cast_slice_mut(&mut block_r));
    zeroize_bytes(bytemuck::cast_slice_mut(&mut block_tmp));
}

fn next_addresses(address_block: &mut Block, input_block: &mut Block, zero_block: &Block) {
    input_block[6] += 1;
    compress_local(zero_block, input_block, address_block);
    let mut previous = *address_block;
    compress_local(zero_block, &previous, address_block);
    zeroize_bytes(bytemuck::cast_slice_mut(&mut previous));
}

struct Instance {
    lanes: usize,
    passes: u32,
    memory_blocks: u32,
    lane_length: usize,
    segment_length: usize,
}

fn index_alpha(
    instance: &Instance,
    pass: u32,
    slice: usize,
    index: usize,
    j1: u32,
    same_lane: bool,
) -> usize {
    let segment = instance.segment_length;
    let lane_length = instance.lane_length;
    let first_of_segment = usize::from(index == 0);
    let reference_area_size = if pass == 0 {
        if slice == 0 {
            index - 1
        } else if same_lane {
            slice * segment + index - 1
        } else {
            slice * segment - first_of_segment
        }
    } else if same_lane {
        lane_length - segment + index - 1
    } else {
        lane_length - segment - first_of_segment
    };
    let area = reference_area_size as u64;
    let j1 = u64::from(j1);
    let x = (j1 * j1) >> 32;
    let y = (area * x) >> 32;
    let relative = area - 1 - y;
    let start = if pass != 0 && slice != SYNC_POINTS as usize - 1 {
        (slice + 1) * segment
    } else {
        0
    };
    ((start as u64 + relative) % lane_length as u64) as usize
}

fn fill_segment(instance: &Instance, memory: &mut [Block], pass: u32, slice: usize, lane: usize) {
    let data_independent = pass == 0 && slice < SYNC_POINTS as usize / 2;
    let mut address_block = [0u64; BLOCK_WORDS];
    let mut input_block = [0u64; BLOCK_WORDS];
    let zero_block = [0u64; BLOCK_WORDS];
    if data_independent {
        input_block[0] = u64::from(pass);
        input_block[1] = lane as u64;
        input_block[2] = slice as u64;
        input_block[3] = u64::from(instance.memory_blocks);
        input_block[4] = u64::from(instance.passes);
        input_block[5] = u64::from(ARGON2_TYPE_ID);
    }
    let starting_index = if pass == 0 && slice == 0 {
        if data_independent {
            next_addresses(&mut address_block, &mut input_block, &zero_block);
        }
        2
    } else {
        0
    };
    let segment_start = slice * instance.segment_length;
    for i in starting_index..instance.segment_length {
        let column = segment_start + i;
        let curr_idx = lane * instance.lane_length + column;
        let prev_col = if column == 0 {
            instance.lane_length - 1
        } else {
            column - 1
        };
        let prev_idx = lane * instance.lane_length + prev_col;
        let pseudo_rand = if data_independent {
            if i % ADDRESSES_IN_BLOCK == 0 {
                next_addresses(&mut address_block, &mut input_block, &zero_block);
            }
            address_block[i % ADDRESSES_IN_BLOCK]
        } else {
            memory[prev_idx][0]
        };
        let j1 = pseudo_rand as u32;
        let j2 = (pseudo_rand >> 32) as u32;
        let ref_lane = if pass == 0 && slice == 0 {
            lane
        } else {
            (j2 as usize) % instance.lanes
        };
        let ref_col = index_alpha(instance, pass, slice, i, j1, ref_lane == lane);
        let ref_idx = ref_lane * instance.lane_length + ref_col;
        fill_memory_block(memory, prev_idx, ref_idx, curr_idx, pass > 0);
    }
    zeroize_bytes(bytemuck::cast_slice_mut(&mut address_block));
    zeroize_bytes(bytemuck::cast_slice_mut(&mut input_block));
}

struct Params<'a> {
    password: &'a [u8],
    salt: &'a [u8],
    secret: &'a [u8],
    ad: &'a [u8],
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
    out_len: u32,
}

fn initial_hash(params: &Params<'_>) -> [u8; 64] {
    let mut input = Vec::with_capacity(
        64 + params.password.len() + params.salt.len() + params.secret.len() + params.ad.len(),
    );
    for value in [
        params.parallelism,
        params.out_len,
        params.memory_kib,
        params.iterations,
        ARGON2_VERSION,
        ARGON2_TYPE_ID,
    ] {
        input.extend_from_slice(&value.to_le_bytes());
    }
    for field in [params.password, params.salt, params.secret, params.ad] {
        input.extend_from_slice(&(field.len() as u32).to_le_bytes());
        input.extend_from_slice(field);
    }
    let mut hash = blake2b(64, &[&input]);
    zeroize_bytes(&mut input);
    let mut out = [0u8; 64];
    out.copy_from_slice(&hash);
    zeroize_bytes(&mut hash);
    out
}

/// Argon2id v1.3 with optional secret and associated data, as specified by RFC 9106.
#[allow(clippy::too_many_arguments)]
pub fn argon2id_v13_full(
    password: &[u8],
    salt: &[u8],
    secret: &[u8],
    ad: &[u8],
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
    out_len: u32,
) -> Result<Vec<u8>, &'static str> {
    if parallelism == 0 || parallelism > 0xFF_FFFF {
        return Err("invalid parallelism");
    }
    if iterations == 0 {
        return Err("invalid iterations");
    }
    if out_len < 4 {
        return Err("invalid tag length");
    }
    if u64::from(memory_kib) < 8 * u64::from(parallelism) {
        return Err("memory must be at least 8 KiB per lane");
    }
    let max_len = u32::MAX as usize;
    if [password.len(), salt.len(), secret.len(), ad.len()]
        .iter()
        .any(|&len| len > max_len)
    {
        return Err("input too long");
    }
    let params = Params {
        password,
        salt,
        secret,
        ad,
        memory_kib,
        iterations,
        parallelism,
        out_len,
    };
    let lanes = parallelism as usize;
    let memory_blocks =
        (memory_kib as usize / (lanes * SYNC_POINTS as usize)) * lanes * SYNC_POINTS as usize;
    let lane_length = memory_blocks / lanes;
    let segment_length = lane_length / SYNC_POINTS as usize;
    if segment_length < 2 {
        return Err("memory too small for parallelism");
    }
    let instance = Instance {
        lanes,
        passes: iterations,
        memory_blocks: u32::try_from(memory_blocks).map_err(|_| "memory too large")?,
        lane_length,
        segment_length,
    };

    let mut h0 = initial_hash(&params);
    let mut memory = vec![[0u64; BLOCK_WORDS]; memory_blocks];
    for lane in 0..lanes {
        for column in 0..2u32 {
            let mut input = Vec::with_capacity(64 + 8);
            input.extend_from_slice(&h0);
            input.extend_from_slice(&column.to_le_bytes());
            input.extend_from_slice(&(lane as u32).to_le_bytes());
            let mut block_bytes = h_prime(BLOCK_SIZE, &[&input]);
            zeroize_bytes(&mut input);
            let block = &mut memory[lane * lane_length + column as usize];
            for (word, chunk) in block.iter_mut().zip(block_bytes.as_chunks::<8>().0) {
                *word = u64::from_le_bytes(*chunk);
            }
            zeroize_bytes(&mut block_bytes);
        }
    }
    zeroize_bytes(&mut h0);

    for pass in 0..iterations {
        for slice in 0..SYNC_POINTS as usize {
            for lane in 0..lanes {
                fill_segment(&instance, &mut memory, pass, slice, lane);
            }
        }
    }

    let mut final_block = [0u64; BLOCK_WORDS];
    for lane in 0..lanes {
        let last = &memory[lane * lane_length + lane_length - 1];
        for (dst, src) in final_block.iter_mut().zip(last.iter()) {
            *dst ^= *src;
        }
    }
    let mut final_bytes = Vec::with_capacity(BLOCK_SIZE);
    for word in final_block {
        final_bytes.extend_from_slice(&word.to_le_bytes());
    }
    let tag = h_prime(out_len as usize, &[&final_bytes]);
    zeroize_bytes(&mut final_bytes);
    zeroize_bytes(bytemuck::cast_slice_mut(&mut final_block));
    zeroize_bytes(bytemuck::cast_slice_mut(&mut memory));
    Ok(tag)
}

/// Argon2id v1.3 with no secret and no associated data.
pub fn argon2id_v13(
    password: &[u8],
    salt: &[u8],
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
    out_len: u32,
) -> Result<Vec<u8>, &'static str> {
    argon2id_v13_full(
        password,
        salt,
        &[],
        &[],
        memory_kib,
        iterations,
        parallelism,
        out_len,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hex(bytes: &[u8]) -> String {
        use std::fmt::Write as _;
        let mut out = String::with_capacity(bytes.len() * 2);
        for byte in bytes {
            let _ = write!(out, "{byte:02x}");
        }
        out
    }

    #[test]
    fn blake2b_matches_rfc_7693_abc_vector() {
        let digest = blake2b(64, &[b"abc"]);
        assert_eq!(
            hex(&digest),
            "ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d1\
             7d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923"
        );
    }

    #[test]
    fn blake2b_supports_short_output_lengths() {
        assert_eq!(hex(&blake2b(1, &[b"abc"])), "6b");
        assert_eq!(
            hex(&blake2b(32, &[b"abc"])),
            "bddd813c634239723171ef3fee98579b94964e3bb1cb3e427262c8c068d52319"
        );
        assert_eq!(blake2b(32, &[b"a", b"bc"]), blake2b(32, &[b"abc"]));
    }

    #[test]
    fn pbkdf2_matches_rfc_6070_sha1_vectors() {
        let vectors = [
            (1, "0c60c80f961f0e71f3a9b524af6012062fe037a6"),
            (2, "ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957"),
            (4096, "4b007901b765489abead49d926f721d065a429c1"),
        ];
        for (iterations, expected) in vectors {
            let derived = pbkdf2(1, iterations, 20, b"password", b"salt").unwrap();
            assert_eq!(hex(&derived), expected);
        }
    }

    #[test]
    fn pbkdf2_matches_rfc_7914_sha256_vector() {
        let derived = pbkdf2(2, 1, 64, b"passwd", b"salt").unwrap();
        assert_eq!(
            hex(&derived),
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc\
             49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"
        );
    }

    #[test]
    fn pbkdf2_rejects_invalid_parameters() {
        assert!(pbkdf2(1, 0, 32, b"password", b"salt").is_none());
        assert!(pbkdf2(1, 1, 0, b"password", b"salt").is_none());
        assert!(pbkdf2(1, 1, 65, b"password", b"salt").is_none());
        assert!(pbkdf2(1, 1, 32, b"password", b"").is_none());
    }

    #[test]
    fn argon2id_matches_rfc_9106_section_5_3_vector() {
        let password = [0x01u8; 32];
        let salt = [0x02u8; 16];
        let secret = [0x03u8; 8];
        let ad = [0x04u8; 12];
        let params = Params {
            password: &password,
            salt: &salt,
            secret: &secret,
            ad: &ad,
            memory_kib: 32,
            iterations: 3,
            parallelism: 4,
            out_len: 32,
        };
        let h0 = initial_hash(&params);
        assert_eq!(
            hex(&h0),
            "2889de487eb42ae500c0007ed9252f1069eadec40d5765b485de6dc2437a67b8\
             546a2f0acc1a0882db8fcf74714b472e94df421a5da1112ffa11434370a1e997"
        );
        let tag = argon2id_v13_full(&password, &salt, &secret, &ad, 32, 3, 4, 32).unwrap();
        assert_eq!(
            hex(&tag),
            "0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"
        );
    }

    #[test]
    fn argon2id_rejects_invalid_parameters() {
        assert!(argon2id_v13(b"password", b"salt", 32, 3, 0, 32).is_err());
        assert!(argon2id_v13(b"password", b"salt", 32, 0, 1, 32).is_err());
        assert!(argon2id_v13(b"password", b"salt", 32, 3, 1, 3).is_err());
        assert!(argon2id_v13(b"password", b"salt", 7, 3, 1, 32).is_err());
    }

    #[test]
    fn op_760_returns_length_prefixed_pbkdf2() {
        let mut input = Vec::new();
        put_int(&mut input, 2);
        put_int(&mut input, 1);
        put_int(&mut input, 32);
        put_int(&mut input, 6);
        input.extend_from_slice(b"passwd");
        put_int(&mut input, 4);
        input.extend_from_slice(b"salt");
        let output = run(Reader(&input)).unwrap();
        assert_eq!(i32::from_be_bytes(output[..4].try_into().unwrap()), 32);
        assert_eq!(
            hex(&output[4..]),
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
        );
    }
}
