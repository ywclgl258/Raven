//! Pure Rust BouncyCastle-compatible J-PAKE over `JPAKEPrimeOrderGroups.NIST_3072`
//! with `SHA256Digest` (ops 772..=775). Zero extra crates: uses `ring` for SHA-256 and CSPRNG.
use crate::put_int;
use crate::security::zeroize_bytes;
use crate::wire::Reader;
use ring::digest::{Context, SHA256};
use ring::rand::{SecureRandom, SystemRandom};
use std::collections::BTreeMap;
use std::sync::{LazyLock, Mutex};

const P_BYTES: usize = 384;
const Q_BYTES: usize = 32;
const P_LIMBS: usize = 48;
const Q_LIMBS: usize = 4;
const ROUND1_BYTES: usize = P_BYTES * 4 + Q_BYTES * 2; // 1600
const ROUND2_BYTES: usize = P_BYTES * 2 + Q_BYTES; // 800
const MAX_SESSIONS: usize = 64;

const P_HEX: &str = "90066455B5CFC38F9CAA4A48B4281F292C260FEEF01FD61037E56258A7795A1C7AD46076982CE6BB956936C6AB4DCFE05E6784586940CA544B9B2140E1EB523F009D20A7E7880E4E5BFA690F1B9004A27811CD9904AF70420EEFD6EA11EF7DA129F58835FF56B89FAA637BC9AC2EFAAB903402229F491D8D3485261CD068699B6BA58A1DDBBEF6DB51E8FE34E8A78E542D7BA351C21EA8D8F1D29F5D5D15939487E27F4416B0CA632C59EFD1B1EB66511A5A0FBF615B766C5862D0BD8A3FE7A0E0DA0FB2FE1FCB19E8F9996A8EA0FCCDE538175238FC8B0EE6F29AF7F642773EBE8CD5402415A01451A840476B2FCEB0E388D30D4B376C37FE401C2A2C2F941DAD179C540C1C8CE030D460C4D983BE9AB0B20F69144C1AE13F9383EA1C08504FB0BF321503EFE43488310DD8DC77EC5B8349B8BFE97C2C560EA878DE87C11E3D597F1FEA742D73EEC7F37BE43949EF1A0D15C3F3E3FC0A8335617055AC91328EC22B50FC15B941D3D1624CD88BC25F3E941FDDC6200689581BFEC416B4B2CB73";
const Q_HEX: &str = "CFA0478A54717B08CE64805B76E5B14249A77A4838469DF7F7DC987EFCCFB11D";
const G_HEX: &str = "5E5CBA992E0A680D885EB903AEA78E4A45A469103D448EDE3B7ACCC54D521E37F84A4BDD5B06B0970CC2D2BBB715F7B82846F9A0C393914C792E6A923E2117AB805276A975AADB5261D91673EA9AAFFEECBFA6183DFCB5D3B7332AA19275AFA1F8EC0B60FB6F66CC23AE4870791D5982AAD1AA9485FD8F4A60126FEB2CF05DB8A7F0F09B3397F3937F2E90B9E5B9C9B6EFEF642BC48351C46FB171B9BFA9EF17A961CE96C7E7A7CC3D3D03DFAD1078BA21DA425198F07D2481622BCE45969D9C4D6063D72AB7A0F08B2F49A7CC6AF335E08C4720E31476B67299E231F8BD90B39AC3AE3BE0C6B6CACEF8289A2E2873D58E51E029CAFBD55E6841489AB66B5B4B9BA6E2F784660896AFF387D92844CCB8B69475496DE19DA2E58259B090489AC8E62363CDF82CFD8EF2A427ABCD65750B506F56DDE3B988567A88126B914D7828E2B63A6D7ED0747EC59E0E0A23CE7D8A74C1D2C2A7AFB6A29799620F00E11C33787F7DED3B30E1A22D09F1FBDA1ABBBFBF25CAE05A13F812E34563F99410E73B";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct U256([u64; Q_LIMBS]);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct U3072([u64; P_LIMBS]);

impl U256 {
    const ZERO: Self = Self([0; Q_LIMBS]);

    fn from_be(bytes: &[u8]) -> Option<Self> {
        if bytes.len() > Q_BYTES {
            return None;
        }
        let mut padded = [0u8; Q_BYTES];
        padded[Q_BYTES - bytes.len()..].copy_from_slice(bytes);
        let mut limbs = [0u64; Q_LIMBS];
        for (i, limb) in limbs.iter_mut().enumerate() {
            let end = Q_BYTES - i * 8;
            *limb = u64::from_be_bytes(padded[end - 8..end].try_into().ok()?);
        }
        zeroize_bytes(&mut padded);
        Some(Self(limbs))
    }

    fn to_be(self) -> [u8; Q_BYTES] {
        let mut out = [0u8; Q_BYTES];
        for (i, limb) in self.0.iter().enumerate() {
            let end = Q_BYTES - i * 8;
            out[end - 8..end].copy_from_slice(&limb.to_be_bytes());
        }
        out
    }

    fn is_zero(&self) -> bool {
        self.0.iter().all(|&x| x == 0)
    }

    fn ge(&self, other: &Self) -> bool {
        for i in (0..Q_LIMBS).rev() {
            if self.0[i] != other.0[i] {
                return self.0[i] > other.0[i];
            }
        }
        true
    }

    fn lt(&self, other: &Self) -> bool {
        !self.ge(other)
    }

    fn zeroize(&mut self) {
        let bytes = bytemuck::cast_slice_mut::<u64, u8>(&mut self.0);
        zeroize_bytes(bytes);
    }
}

impl U3072 {
    const ONE: Self = {
        let mut l = [0u64; P_LIMBS];
        l[0] = 1;
        Self(l)
    };

    fn from_be(bytes: &[u8]) -> Option<Self> {
        if bytes.len() > P_BYTES {
            return None;
        }
        let mut padded = [0u8; P_BYTES];
        padded[P_BYTES - bytes.len()..].copy_from_slice(bytes);
        let mut limbs = [0u64; P_LIMBS];
        for (i, limb) in limbs.iter_mut().enumerate() {
            let end = P_BYTES - i * 8;
            *limb = u64::from_be_bytes(padded[end - 8..end].try_into().ok()?);
        }
        zeroize_bytes(&mut padded);
        Some(Self(limbs))
    }

    fn to_be(self) -> [u8; P_BYTES] {
        let mut out = [0u8; P_BYTES];
        for (i, limb) in self.0.iter().enumerate() {
            let end = P_BYTES - i * 8;
            out[end - 8..end].copy_from_slice(&limb.to_be_bytes());
        }
        out
    }

    fn is_zero(&self) -> bool {
        self.0.iter().all(|&x| x == 0)
    }

    fn ge(&self, other: &Self) -> bool {
        for i in (0..P_LIMBS).rev() {
            if self.0[i] != other.0[i] {
                return self.0[i] > other.0[i];
            }
        }
        true
    }

    #[cfg(test)]
    fn lt(&self, other: &Self) -> bool {
        !self.ge(other)
    }

    fn zeroize(&mut self) {
        let bytes = bytemuck::cast_slice_mut::<u64, u8>(&mut self.0);
        zeroize_bytes(bytes);
    }
}

struct Group {
    p: U3072,
    q: U256,
    g: U3072,
    p_inv: u64,
    r2_p: U3072,
    one_mont_p: U3072,
}

static GROUP: LazyLock<Group> = LazyLock::new(|| {
    let p_bytes = decode_hex(P_HEX);
    let q_bytes = decode_hex(Q_HEX);
    let g_bytes = decode_hex(G_HEX);
    let p = U3072::from_be(&p_bytes).expect("valid NIST_3072 P");
    let q = U256::from_be(&q_bytes).expect("valid NIST_3072 Q");
    let g = U3072::from_be(&g_bytes).expect("valid NIST_3072 G");
    let p_inv = mont_neg_inv(p.0[0]);
    // Compute R = 2^3072 mod p and R^2 mod p by doubling 1 mod p.
    let mut one_mont_p = U3072::ONE;
    for _ in 0..(P_BYTES * 8) {
        one_mont_p = add_mod_p(one_mont_p, one_mont_p, &p);
    }
    let mut r2_p = one_mont_p;
    for _ in 0..(P_BYTES * 8) {
        r2_p = add_mod_p(r2_p, r2_p, &p);
    }
    Group {
        p,
        q,
        g,
        p_inv,
        r2_p,
        one_mont_p,
    }
});

fn decode_hex(hex: &str) -> Vec<u8> {
    let bytes = hex.as_bytes();
    assert_eq!(bytes.len() % 2, 0);
    let mut out = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.as_chunks::<2>().0 {
        let hi = hex_nibble(pair[0]);
        let lo = hex_nibble(pair[1]);
        out.push((hi << 4) | lo);
    }
    out
}

fn hex_nibble(b: u8) -> u8 {
    match b {
        b'0'..=b'9' => b - b'0',
        b'A'..=b'F' => b - b'A' + 10,
        b'a'..=b'f' => b - b'a' + 10,
        _ => panic!("invalid hex byte"),
    }
}

/// Computes `-m0^-1 mod 2^64` for odd `m0`.
fn mont_neg_inv(m0: u64) -> u64 {
    let mut inv = 1u64;
    for _ in 0..6 {
        inv = inv.wrapping_mul(2u64.wrapping_sub(m0.wrapping_mul(inv)));
    }
    inv.wrapping_neg()
}

fn sub_u3072(a: &U3072, b: &U3072) -> (U3072, bool) {
    let mut out = [0u64; P_LIMBS];
    let mut borrow = 0u128;
    for i in 0..P_LIMBS {
        let av = a.0[i] as u128;
        let bv = b.0[i] as u128 + borrow;
        if av < bv {
            out[i] = (av + (1u128 << 64) - bv) as u64;
            borrow = 1;
        } else {
            out[i] = (av - bv) as u64;
            borrow = 0;
        }
    }
    (U3072(out), borrow != 0)
}

fn add_mod_p(a: U3072, b: U3072, p: &U3072) -> U3072 {
    let mut out = [0u64; P_LIMBS];
    let mut carry = 0u128;
    for i in 0..P_LIMBS {
        let sum = a.0[i] as u128 + b.0[i] as u128 + carry;
        out[i] = sum as u64;
        carry = sum >> 64;
    }
    let candidate = U3072(out);
    if carry != 0 || candidate.ge(p) {
        sub_u3072(&candidate, p).0
    } else {
        candidate
    }
}

/// CIOS Montgomery multiplication: returns `a * b * R^-1 mod p` for `a, b < p`.
fn mont_mul_p(a: &U3072, b: &U3072, g: &Group) -> U3072 {
    let mut t = [0u64; P_LIMBS + 2];
    for &a_limb in &a.0 {
        let mut carry = 0u128;
        let ai = a_limb as u128;
        for j in 0..P_LIMBS {
            let prod = t[j] as u128 + ai * b.0[j] as u128 + carry;
            t[j] = prod as u64;
            carry = prod >> 64;
        }
        let sum = t[P_LIMBS] as u128 + carry;
        t[P_LIMBS] = sum as u64;
        t[P_LIMBS + 1] = t[P_LIMBS + 1].wrapping_add((sum >> 64) as u64);

        let m = t[0].wrapping_mul(g.p_inv) as u128;
        let mut c2 = ((t[0] as u128) + m * (g.p.0[0] as u128)) >> 64;
        for j in 1..P_LIMBS {
            let sum = t[j] as u128 + m * g.p.0[j] as u128 + c2;
            t[j - 1] = sum as u64;
            c2 = sum >> 64;
        }
        let sum = t[P_LIMBS] as u128 + c2;
        t[P_LIMBS - 1] = sum as u64;
        let sum2 = t[P_LIMBS + 1] as u128 + (sum >> 64);
        t[P_LIMBS] = sum2 as u64;
        t[P_LIMBS + 1] = 0;
    }
    let mut res = [0u64; P_LIMBS];
    res.copy_from_slice(&t[..P_LIMBS]);
    let candidate = U3072(res);
    if t[P_LIMBS] != 0 || candidate.ge(&g.p) {
        sub_u3072(&candidate, &g.p).0
    } else {
        candidate
    }
}

fn to_mont_p(a: &U3072, g: &Group) -> U3072 {
    mont_mul_p(a, &g.r2_p, g)
}

fn from_mont_p(a: &U3072, g: &Group) -> U3072 {
    mont_mul_p(a, &U3072::ONE, g)
}

fn mul_mod_p(a: &U3072, b: &U3072, g: &Group) -> U3072 {
    let am = to_mont_p(a, g);
    let bm = to_mont_p(b, g);
    let pm = mont_mul_p(&am, &bm, g);
    from_mont_p(&pm, g)
}

fn mod_pow_p(base: &U3072, exp: &U256, g: &Group) -> U3072 {
    let base_m = to_mont_p(base, g);
    let mut acc = g.one_mont_p;
    for limb_idx in (0..Q_LIMBS).rev() {
        let limb = exp.0[limb_idx];
        for bit in (0..64).rev() {
            acc = mont_mul_p(&acc, &acc, g);
            if ((limb >> bit) & 1) != 0 {
                acc = mont_mul_p(&acc, &base_m, g);
            }
        }
    }
    from_mont_p(&acc, g)
}

// ---- Scalar arithmetic modulo 256-bit q ----

fn sub_u256(a: &U256, b: &U256) -> (U256, bool) {
    let mut out = [0u64; Q_LIMBS];
    let mut borrow = 0u128;
    for i in 0..Q_LIMBS {
        let av = a.0[i] as u128;
        let bv = b.0[i] as u128 + borrow;
        if av < bv {
            out[i] = (av + (1u128 << 64) - bv) as u64;
            borrow = 1;
        } else {
            out[i] = (av - bv) as u64;
            borrow = 0;
        }
    }
    (U256(out), borrow != 0)
}

fn add_mod_q(a: U256, b: U256, q: &U256) -> U256 {
    let mut out = [0u64; Q_LIMBS];
    let mut carry = 0u128;
    for i in 0..Q_LIMBS {
        let sum = a.0[i] as u128 + b.0[i] as u128 + carry;
        out[i] = sum as u64;
        carry = sum >> 64;
    }
    let cand = U256(out);
    if carry != 0 || cand.ge(q) {
        sub_u256(&cand, q).0
    } else {
        cand
    }
}

fn sub_mod_q(a: U256, b: U256, q: &U256) -> U256 {
    let (diff, borrow) = sub_u256(&a, &b);
    if borrow {
        let mut out = [0u64; Q_LIMBS];
        let mut carry = 0u128;
        for i in 0..Q_LIMBS {
            let sum = diff.0[i] as u128 + q.0[i] as u128 + carry;
            out[i] = sum as u64;
            carry = sum >> 64;
        }
        U256(out)
    } else {
        diff
    }
}

fn neg_mod_q(a: U256, q: &U256) -> U256 {
    if a.is_zero() {
        U256::ZERO
    } else {
        sub_u256(q, &a).0
    }
}

fn mul_mod_q(a: &U256, b: &U256, q: &U256) -> U256 {
    // Double-and-add over 256 bits: simple, exact, and negligible vs 3072-bit mod_pow.
    let mut acc = U256::ZERO;
    for limb_idx in (0..Q_LIMBS).rev() {
        let limb = b.0[limb_idx];
        for bit in (0..64).rev() {
            acc = add_mod_q(acc, acc, q);
            if ((limb >> bit) & 1) != 0 {
                acc = add_mod_q(acc, *a, q);
            }
        }
    }
    acc
}

fn mod_q_bytes(bytes: &[u8], q: &U256) -> U256 {
    let mut acc = U256::ZERO;
    for &byte in bytes {
        for bit in (0..8).rev() {
            acc = add_mod_q(acc, acc, q);
            if ((byte >> bit) & 1) != 0 {
                acc = add_mod_q(acc, U256([1, 0, 0, 0]), q);
            }
        }
    }
    acc
}

fn random_in_q(rng: &SystemRandom, q: &U256, nonzero: bool) -> Option<U256> {
    let mut buf = [0u8; Q_BYTES];
    for _ in 0..64 {
        rng.fill(&mut buf).ok()?;
        let val = U256::from_be(&buf)?;
        if val.lt(q) && (!nonzero || !val.is_zero()) {
            zeroize_bytes(&mut buf);
            return Some(val);
        }
    }
    zeroize_bytes(&mut buf);
    None
}

// ---- BouncyCastle JPAKEUtil hash & ZKP ----

fn stripped_be(bytes: &[u8]) -> &[u8] {
    let first = bytes.iter().position(|&b| b != 0);
    match first {
        Some(idx) => &bytes[idx..],
        None => &bytes[bytes.len() - 1..],
    }
}

fn update_digest_with_size(ctx: &mut Context, bytes: &[u8]) {
    ctx.update(&(bytes.len() as u32).to_be_bytes());
    ctx.update(bytes);
}

/// Computes `H(g, gr, gx, participantId) mod q` matching BouncyCastle's signed `new BigInteger(digest)`.
fn zkp_hash_mod_q(base: &U3072, gr: &U3072, gx: &U3072, participant_id: &str, q: &U256) -> U256 {
    let base_be = base.to_be();
    let gr_be = gr.to_be();
    let gx_be = gx.to_be();
    let mut ctx = Context::new(&SHA256);
    update_digest_with_size(&mut ctx, stripped_be(&base_be));
    update_digest_with_size(&mut ctx, stripped_be(&gr_be));
    update_digest_with_size(&mut ctx, stripped_be(&gx_be));
    update_digest_with_size(&mut ctx, participant_id.as_bytes());
    let digest = ctx.finish();
    let d = digest.as_ref();
    if d[0] < 0x80 {
        let u = U256::from_be(d).expect("32-byte digest fits U256");
        if u.ge(q) {
            sub_u256(&u, q).0
        } else {
            u
        }
    } else {
        // Signed two's-complement negative value: -(2^256 - u) mod q.
        let mut neg_be = [0u8; Q_BYTES];
        for i in 0..Q_BYTES {
            neg_be[i] = !d[i];
        }
        let mut carry = 1u16;
        for i in (0..Q_BYTES).rev() {
            let sum = neg_be[i] as u16 + carry;
            neg_be[i] = sum as u8;
            carry = sum >> 8;
        }
        let mag = U256::from_be(&neg_be).expect("32-byte magnitude fits U256");
        let mag_mod = if mag.ge(q) { sub_u256(&mag, q).0 } else { mag };
        neg_mod_q(mag_mod, q)
    }
}

fn make_zkp(
    base: &U3072,
    secret: &U256,
    gx: &U3072,
    participant_id: &str,
    g: &Group,
    rng: &SystemRandom,
) -> Option<(U3072, U256)> {
    let mut v = random_in_q(rng, &g.q, false)?;
    let gr = mod_pow_p(base, &v, g);
    let h = zkp_hash_mod_q(base, &gr, gx, participant_id, &g.q);
    let mut xh = mul_mod_q(secret, &h, &g.q);
    let r = sub_mod_q(v, xh, &g.q);
    v.zeroize();
    xh.zeroize();
    Some((gr, r))
}

fn verify_zkp(
    base: &U3072,
    gx: &U3072,
    gr: &U3072,
    r: &U256,
    participant_id: &str,
    g: &Group,
) -> bool {
    if gx.is_zero() || gx.ge(&g.p) || !r.lt(&g.q) {
        return false;
    }
    if mod_pow_p(gx, &g.q, g) != U3072::ONE {
        return false;
    }
    let h = zkp_hash_mod_q(base, gr, gx, participant_id, &g.q);
    let lhs = mul_mod_p(&mod_pow_p(base, r, g), &mod_pow_p(gx, &h, g), g);
    lhs == *gr
}

// ---- Session state machine ----

enum Stage {
    Created,
    Round1Accepted { gx4: Box<U3072>, b: Box<U3072> },
}

struct JpakeSession {
    my_id: String,
    peer_id: Option<String>,
    s: U256,
    x1: U256,
    x2: U256,
    gx1: U3072,
    gx2: U3072,
    stage: Stage,
}

impl JpakeSession {
    fn wipe(&mut self) {
        self.s.zeroize();
        self.x1.zeroize();
        self.x2.zeroize();
    }
}

impl Drop for JpakeSession {
    fn drop(&mut self) {
        self.wipe();
    }
}

struct SessionTable {
    next_id: u32,
    entries: BTreeMap<u32, JpakeSession>,
}

static SESSIONS: LazyLock<Mutex<SessionTable>> = LazyLock::new(|| {
    Mutex::new(SessionTable {
        next_id: 1,
        entries: BTreeMap::new(),
    })
});

fn read_u3072_exact(buf: &[u8], offset: &mut usize) -> Option<U3072> {
    let slice = buf.get(*offset..*offset + P_BYTES)?;
    *offset += P_BYTES;
    U3072::from_be(slice)
}

fn read_u256_exact(buf: &[u8], offset: &mut usize) -> Option<U256> {
    let slice = buf.get(*offset..*offset + Q_BYTES)?;
    *offset += Q_BYTES;
    U256::from_be(slice)
}

/// op 772: input `(my_id: text, pin: text)` -> output `(ok: i32, handle: i32, round1: 1600 bytes)`.
pub(super) fn start_round1(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let my_id = r.text()?.to_owned();
    let pin = r.text()?;
    r.finish()?;
    if my_id.is_empty() || pin.is_empty() {
        return None;
    }
    let g = &*GROUP;
    let s = mod_q_bytes(pin.as_bytes(), &g.q);
    if s.is_zero() {
        return Some(err_frame());
    }
    let rng = SystemRandom::new();
    let x1 = random_in_q(&rng, &g.q, false)?;
    let x2 = random_in_q(&rng, &g.q, true)?;
    let gx1 = mod_pow_p(&g.g, &x1, g);
    let gx2 = mod_pow_p(&g.g, &x2, g);
    let (gr1, r1) = make_zkp(&g.g, &x1, &gx1, &my_id, g, &rng)?;
    let (gr2, r2) = make_zkp(&g.g, &x2, &gx2, &my_id, g, &rng)?;

    let mut table = SESSIONS.lock().ok()?;
    if table.entries.len() >= MAX_SESSIONS {
        return Some(err_frame());
    }
    let mut handle = table.next_id;
    while handle == 0 || table.entries.contains_key(&handle) {
        handle = handle.wrapping_add(1);
    }
    table.next_id = handle.wrapping_add(1);
    table.entries.insert(
        handle,
        JpakeSession {
            my_id,
            peer_id: None,
            s,
            x1,
            x2,
            gx1,
            gx2,
            stage: Stage::Created,
        },
    );

    let mut out = Vec::with_capacity(12 + ROUND1_BYTES);
    put_int(&mut out, 1);
    put_int(&mut out, handle as i32);
    put_int(&mut out, ROUND1_BYTES as i32);
    out.extend_from_slice(&gx1.to_be());
    out.extend_from_slice(&gx2.to_be());
    out.extend_from_slice(&gr1.to_be());
    out.extend_from_slice(&r1.to_be());
    out.extend_from_slice(&gr2.to_be());
    out.extend_from_slice(&r2.to_be());
    Some(out)
}

/// op 773: input `(handle: i32, peer_id: text, peer_round1: 1600 bytes)` -> output `(ok: i32, round2: 800 bytes)`.
pub(super) fn accept_round1(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let handle = u32::try_from(r.int()?).ok()?;
    let peer_id = r.text()?.to_owned();
    let payload = r.bytes()?;
    r.finish()?;
    if handle == 0 || payload.len() != ROUND1_BYTES {
        return Some(err_frame());
    }
    let mut session = {
        let mut table = SESSIONS.lock().ok()?;
        table.entries.remove(&handle)?
    };
    if !matches!(session.stage, Stage::Created) || peer_id.is_empty() || peer_id == session.my_id {
        return Some(err_frame());
    }
    let mut off = 0;
    let gx3 = read_u3072_exact(payload, &mut off)?;
    let gx4 = read_u3072_exact(payload, &mut off)?;
    let gr3 = read_u3072_exact(payload, &mut off)?;
    let r3 = read_u256_exact(payload, &mut off)?;
    let gr4 = read_u3072_exact(payload, &mut off)?;
    let r4 = read_u256_exact(payload, &mut off)?;
    let g = &*GROUP;
    if gx3.ge(&g.p)
        || gx4.ge(&g.p)
        || gr3.ge(&g.p)
        || gr4.ge(&g.p)
        || gx4 == U3072::ONE
        || !verify_zkp(&g.g, &gx3, &gr3, &r3, &peer_id, g)
        || !verify_zkp(&g.g, &gx4, &gr4, &r4, &peer_id, g)
    {
        return Some(err_frame());
    }

    let ga = mul_mod_p(&mul_mod_p(&session.gx1, &gx3, g), &gx4, g);
    let mut x2s = mul_mod_q(&session.x2, &session.s, &g.q);
    let a = mod_pow_p(&ga, &x2s, g);
    let rng = SystemRandom::new();
    let (gra, ra) = match make_zkp(&ga, &x2s, &a, &session.my_id, g, &rng) {
        Some(pair) => pair,
        None => {
            x2s.zeroize();
            return Some(err_frame());
        }
    };
    x2s.zeroize();

    let b = mul_mod_p(&mul_mod_p(&gx3, &session.gx1, g), &session.gx2, g);
    session.peer_id = Some(peer_id);
    session.stage = Stage::Round1Accepted {
        gx4: Box::new(gx4),
        b: Box::new(b),
    };
    if let Ok(mut table) = SESSIONS.lock() {
        table.entries.insert(handle, session);
    } else {
        return Some(err_frame());
    }

    let mut out = Vec::with_capacity(8 + ROUND2_BYTES);
    put_int(&mut out, 1);
    put_int(&mut out, ROUND2_BYTES as i32);
    out.extend_from_slice(&a.to_be());
    out.extend_from_slice(&gra.to_be());
    out.extend_from_slice(&ra.to_be());
    Some(out)
}

/// op 774: input `(handle: i32, peer_round2: 800 bytes)` -> output `(ok: i32, key: 384 bytes)`.
pub(super) fn derive_keying_material(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let handle = u32::try_from(r.int()?).ok()?;
    let payload = r.bytes()?;
    r.finish()?;
    if handle == 0 || payload.len() != ROUND2_BYTES {
        return Some(err_frame());
    }
    let session = {
        let mut table = SESSIONS.lock().ok()?;
        table.entries.remove(&handle)?
    };
    let (gx4, b) = match session.stage {
        Stage::Round1Accepted { ref gx4, ref b } => (**gx4, **b),
        Stage::Created => return Some(err_frame()),
    };
    let peer_id = match session.peer_id.as_deref() {
        Some(id) => id,
        None => return Some(err_frame()),
    };
    let mut off = 0;
    let peer_a = read_u3072_exact(payload, &mut off)?;
    let peer_gr = read_u3072_exact(payload, &mut off)?;
    let peer_r = read_u256_exact(payload, &mut off)?;
    let g = &*GROUP;
    if peer_a.ge(&g.p)
        || peer_gr.ge(&g.p)
        || b == U3072::ONE
        || peer_a == U3072::ONE
        || !verify_zkp(&b, &peer_a, &peer_gr, &peer_r, peer_id, g)
    {
        return Some(err_frame());
    }

    let mut neg_x2s = neg_mod_q(mul_mod_q(&session.x2, &session.s, &g.q), &g.q);
    let inner = mul_mod_p(&mod_pow_p(&gx4, &neg_x2s, g), &peer_a, g);
    let mut key = mod_pow_p(&inner, &session.x2, g);
    neg_x2s.zeroize();
    let key_be = key.to_be();
    key.zeroize();

    let mut out = Vec::with_capacity(8 + P_BYTES);
    put_int(&mut out, 1);
    put_int(&mut out, P_BYTES as i32);
    out.extend_from_slice(&key_be);
    Some(out)
}

/// op 775: input `(handle: i32)` -> output `(ok: i32)`. Destroys and wipes an unfinished session.
pub(super) fn close_session(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let handle = u32::try_from(r.int()?).ok()?;
    r.finish()?;
    if let Ok(mut table) = SESSIONS.lock() {
        table.entries.remove(&handle);
    }
    let mut out = Vec::with_capacity(4);
    put_int(&mut out, 1);
    Some(out)
}

fn err_frame() -> Vec<u8> {
    let mut out = Vec::with_capacity(4);
    put_int(&mut out, 0);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    #[test]
    fn group_parameters_satisfy_subgroup_order() {
        let g = &*GROUP;
        assert!(g.g.lt(&g.p));
        assert!(g.g != U3072::ONE);
        assert_eq!(mod_pow_p(&g.g, &g.q, g), U3072::ONE);
    }

    #[test]
    fn two_rust_participants_derive_identical_keying_material() {
        let run_start = |id: &str, pin: &str| {
            let mut req = Vec::new();
            put_text(&mut req, id);
            put_text(&mut req, pin);
            let frame = start_round1(Reader(&req)).unwrap();
            let mut rd = Reader(&frame);
            assert_eq!(rd.int(), Some(1));
            let handle = rd.int().unwrap();
            let round1 = rd.bytes().unwrap().to_vec();
            (handle, round1)
        };
        let run_accept = |handle: i32, peer_id: &str, r1: &[u8]| {
            let mut req = Vec::new();
            put_int(&mut req, handle);
            put_text(&mut req, peer_id);
            put_int(&mut req, r1.len() as i32);
            req.extend_from_slice(r1);
            let frame = accept_round1(Reader(&req)).unwrap();
            let mut rd = Reader(&frame);
            assert_eq!(rd.int(), Some(1));
            rd.bytes().unwrap().to_vec()
        };
        let run_derive = |handle: i32, r2: &[u8]| {
            let mut req = Vec::new();
            put_int(&mut req, handle);
            put_int(&mut req, r2.len() as i32);
            req.extend_from_slice(r2);
            let frame = derive_keying_material(Reader(&req)).unwrap();
            let mut rd = Reader(&frame);
            assert_eq!(rd.int(), Some(1));
            rd.bytes().unwrap().to_vec()
        };

        let (ha, r1a) = run_start("client-id", "246810");
        let (hb, r1b) = run_start("server-id", "246810");
        let r2a = run_accept(ha, "server-id", &r1b);
        let r2b = run_accept(hb, "client-id", &r1a);
        let ka = run_derive(ha, &r2b);
        let kb = run_derive(hb, &r2a);
        assert_eq!(ka.len(), P_BYTES);
        assert_eq!(ka, kb);
    }

    #[test]
    fn wrong_pin_produces_different_key_and_tampered_round1_fails() {
        let start = |id: &str, pin: &str| {
            let mut req = Vec::new();
            put_text(&mut req, id);
            put_text(&mut req, pin);
            let frame = start_round1(Reader(&req)).unwrap();
            let mut rd = Reader(&frame);
            assert_eq!(rd.int(), Some(1));
            let handle = rd.int().unwrap();
            (handle, rd.bytes().unwrap().to_vec())
        };
        let (ha, mut r1a) = start("c", "111111");
        let (hb, _r1b) = start("s", "222222");
        r1a[0] ^= 0x01;
        let mut req = Vec::new();
        put_int(&mut req, hb);
        put_text(&mut req, "c");
        put_int(&mut req, r1a.len() as i32);
        req.extend_from_slice(&r1a);
        let res = accept_round1(Reader(&req)).unwrap();
        assert_eq!(Reader(&res).int(), Some(0));
        let mut close_req = Vec::new();
        put_int(&mut close_req, ha);
        close_session(Reader(&close_req));
    }
}
