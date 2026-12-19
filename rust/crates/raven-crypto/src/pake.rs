use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use num_bigint::{BigInt, BigUint, RandBigInt};
use num_traits::{One, Zero};
use rand::rngs::OsRng;
use sha2::{Digest, Sha256};
use zeroize::Zeroizing;

use crate::error::CryptoError;
use crate::lan_sync::{derive_pairing_session_keys, is_pairing_pin, LanSyncSessionKeys};

pub const GROUP_BYTES: usize = 384;
pub const SCALAR_BYTES: usize = 32;
pub const ROUND1_WIDTHS: [usize; 6] = [
    GROUP_BYTES,
    GROUP_BYTES,
    GROUP_BYTES,
    SCALAR_BYTES,
    GROUP_BYTES,
    SCALAR_BYTES,
];
pub const ROUND2_WIDTHS: [usize; 3] = [GROUP_BYTES, GROUP_BYTES, SCALAR_BYTES];
pub const ROUND1_LEN: usize = GROUP_BYTES * 4 + SCALAR_BYTES * 2;
pub const ROUND2_LEN: usize = GROUP_BYTES * 2 + SCALAR_BYTES;

// Exact BouncyCastle 1.87 JPAKEPrimeOrderGroups.NIST_3072 parameters.
const NIST_3072_P_HEX: &str = "\
90066455b5cfc38f9caa4a48b4281f292c260feef01fd61037e56258a7795a1c\
7ad46076982ce6bb956936c6ab4dcfe05e6784586940ca544b9b2140e1eb523f\
009d20a7e7880e4e5bfa690f1b9004a27811cd9904af70420eefd6ea11ef7da1\
29f58835ff56b89faa637bc9ac2efaab903402229f491d8d3485261cd068699b\
6ba58a1ddbbef6db51e8fe34e8a78e542d7ba351c21ea8d8f1d29f5d5d159394\
87e27f4416b0ca632c59efd1b1eb66511a5a0fbf615b766c5862d0bd8a3fe7a0\
e0da0fb2fe1fcb19e8f9996a8ea0fccde538175238fc8b0ee6f29af7f642773e\
be8cd5402415a01451a840476b2fceb0e388d30d4b376c37fe401c2a2c2f941d\
ad179c540c1c8ce030d460c4d983be9ab0b20f69144c1ae13f9383ea1c08504f\
b0bf321503efe43488310dd8dc77ec5b8349b8bfe97c2c560ea878de87c11e3d\
597f1fea742d73eec7f37be43949ef1a0d15c3f3e3fc0a8335617055ac91328e\
c22b50fc15b941d3d1624cd88bc25f3e941fddc6200689581bfec416b4b2cb73";

const NIST_3072_Q_HEX: &str = "cfa0478a54717b08ce64805b76e5b14249a77a4838469df7f7dc987efccfb11d";

const NIST_3072_G_HEX: &str = "\
5e5cba992e0a680d885eb903aea78e4a45a469103d448ede3b7accc54d521e37\
f84a4bdd5b06b0970cc2d2bbb715f7b82846f9a0c393914c792e6a923e2117ab\
805276a975aadb5261d91673ea9aaffeecbfa6183dfcb5d3b7332aa19275afa1\
f8ec0b60fb6f66cc23ae4870791d5982aad1aa9485fd8f4a60126feb2cf05db8\
a7f0f09b3397f3937f2e90b9e5b9c9b6efef642bc48351c46fb171b9bfa9ef17\
a961ce96c7e7a7cc3d3d03dfad1078ba21da425198f07d2481622bce45969d9c\
4d6063d72ab7a0f08b2f49a7cc6af335e08c4720e31476b67299e231f8bd90b3\
9ac3ae3be0c6b6cacef8289a2e2873d58e51e029cafbd55e6841489ab66b5b4b\
9ba6e2f784660896aff387d92844ccb8b69475496de19da2e58259b090489ac8\
e62363cdf82cfd8ef2a427abcd65750b506f56dde3b988567a88126b914d7828\
e2b63a6d7ed0747ec59e0e0a23ce7d8a74c1d2c2a7afb6a29799620f00e11c33\
787f7ded3b30e1a22d09f1fbda1abbbfbf25cae05a13f812e34563f99410e73b";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PakeRole {
    Client,
    Server,
}

impl PakeRole {
    fn as_str(self) -> &'static str {
        match self {
            PakeRole::Client => "CLIENT",
            PakeRole::Server => "SERVER",
        }
    }

    fn peer(self) -> Self {
        match self {
            PakeRole::Client => PakeRole::Server,
            PakeRole::Server => PakeRole::Client,
        }
    }
}

struct GroupParams {
    p: BigUint,
    q: BigUint,
    g: BigUint,
}

impl GroupParams {
    fn nist_3072() -> Self {
        Self {
            p: BigUint::parse_bytes(NIST_3072_P_HEX.as_bytes(), 16).expect("valid p"),
            q: BigUint::parse_bytes(NIST_3072_Q_HEX.as_bytes(), 16).expect("valid q"),
            g: BigUint::parse_bytes(NIST_3072_G_HEX.as_bytes(), 16).expect("valid g"),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PakeState {
    Initialized,
    Round1Created,
    Round1Validated,
    Round2Created,
    Round2Validated,
}

/// BouncyCastle 1.87-compatible J-PAKE participant over `NIST_3072` with SHA-256.
pub struct LanSyncPake {
    role: PakeRole,
    participant_id: String,
    peer_id: Option<String>,
    group: GroupParams,
    s: BigUint,
    state: PakeState,
    x1: Option<BigUint>,
    x2: Option<BigUint>,
    gx1: Option<BigUint>,
    gx2: Option<BigUint>,
    gx3: Option<BigUint>,
    gx4: Option<BigUint>,
}

impl LanSyncPake {
    pub fn new(role: PakeRole, device_id: &str, nonce: &[u8], pin: &str) -> Result<Self, CryptoError> {
        if !is_pairing_pin(pin) {
            return Err(CryptoError::InvalidInput("Pairing PIN must be 6 digits".into()));
        }
        let group = GroupParams::nist_3072();
        let s = BigUint::from_bytes_be(pin.as_bytes()) % &group.q;
        if s.is_zero() {
            return Err(CryptoError::InvalidInput("PIN scalar must not be zero mod q".into()));
        }
        Ok(Self {
            role,
            participant_id: participant_id(role, device_id, nonce),
            peer_id: None,
            group,
            s,
            state: PakeState::Initialized,
            x1: None,
            x2: None,
            gx1: None,
            gx2: None,
            gx3: None,
            gx4: None,
        })
    }

    pub fn create_round1(&mut self) -> Result<Vec<u8>, CryptoError> {
        if self.state != PakeState::Initialized {
            return Err(CryptoError::PakeInvalid("Round 1 already created".into()));
        }
        let x1 = OsRng.gen_biguint_below(&self.group.q);
        let one = BigUint::one();
        let x2 = OsRng.gen_biguint_range(&one, &self.group.q);

        let gx1 = self.group.g.modpow(&x1, &self.group.p);
        let gx2 = self.group.g.modpow(&x2, &self.group.p);
        let (zkp1_gr, zkp1_b) = calculate_zkp(&self.group.p, &self.group.q, &self.group.g, &gx1, &x1, &self.participant_id);
        let (zkp2_gr, zkp2_b) = calculate_zkp(&self.group.p, &self.group.q, &self.group.g, &gx2, &x2, &self.participant_id);

        let out = encode_fields(&ROUND1_WIDTHS, &[&gx1, &gx2, &zkp1_gr, &zkp1_b, &zkp2_gr, &zkp2_b])?;
        self.x1 = Some(x1);
        self.x2 = Some(x2);
        self.gx1 = Some(gx1);
        self.gx2 = Some(gx2);
        self.state = PakeState::Round1Created;
        Ok(out)
    }

    pub fn accept_round1(
        &mut self,
        peer_device_id: &str,
        peer_nonce: &[u8],
        peer_round1: &[u8],
    ) -> Result<Vec<u8>, CryptoError> {
        if self.state != PakeState::Round1Created {
            return Err(CryptoError::PakeInvalid("Must create Round 1 before accepting peer Round 1".into()));
        }
        let peer_id = participant_id(self.role.peer(), peer_device_id, peer_nonce);
        if peer_id == self.participant_id {
            return Err(CryptoError::PakeInvalid("Participant IDs must differ".into()));
        }
        let values = decode_fields(peer_round1, &ROUND1_WIDTHS, &self.group)?;
        let (gx3, gx4) = (&values[0], &values[1]);
        if gx4.is_one() {
            return Err(CryptoError::PakeInvalid("gx4 must not be 1".into()));
        }
        validate_zkp(&self.group.p, &self.group.q, &self.group.g, gx3, &values[2], &values[3], &peer_id)?;
        validate_zkp(&self.group.p, &self.group.q, &self.group.g, gx4, &values[4], &values[5], &peer_id)?;

        let gx1 = self.gx1.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing gx1".into()))?;
        let x2 = self.x2.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing x2".into()))?;

        let g_a = (gx1 * gx3 * gx4) % &self.group.p;
        let x2s = (x2 * &self.s) % &self.group.q;
        let a = g_a.modpow(&x2s, &self.group.p);
        let (zkp_gr, zkp_b) = calculate_zkp(&self.group.p, &self.group.q, &g_a, &a, &x2s, &self.participant_id);

        let out = encode_fields(&ROUND2_WIDTHS, &[&a, &zkp_gr, &zkp_b])?;
        self.peer_id = Some(peer_id);
        self.gx3 = Some(gx3.clone());
        self.gx4 = Some(gx4.clone());
        self.state = PakeState::Round2Created;
        Ok(out)
    }

    pub fn calculate_keying_material(&mut self, peer_round2: &[u8]) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
        if self.state != PakeState::Round2Created && self.state != PakeState::Round1Validated {
            return Err(CryptoError::PakeInvalid("Invalid state for Round 2".into()));
        }
        let peer_id = self.peer_id.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing peer ID".into()))?;
        let gx1 = self.gx1.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing gx1".into()))?;
        let gx2 = self.gx2.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing gx2".into()))?;
        let gx3 = self.gx3.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing gx3".into()))?;
        let gx4 = self.gx4.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing gx4".into()))?;
        let x2 = self.x2.as_ref().ok_or_else(|| CryptoError::PakeInvalid("Missing x2".into()))?;

        let values = decode_fields(peer_round2, &ROUND2_WIDTHS, &self.group)?;
        let g_b = (gx3 * gx1 * gx2) % &self.group.p;
        if g_b.is_one() {
            return Err(CryptoError::PakeInvalid("gB must not be 1".into()));
        }
        validate_zkp(&self.group.p, &self.group.q, &g_b, &values[0], &values[1], &values[2], peer_id)?;

        // Match BouncyCastle: exp = (-x2 * s) mod q; K = (B * gx4^exp)^x2 mod p
        let neg_x2s = mod_neg(&((x2 * &self.s) % &self.group.q), &self.group.q);
        let factor = gx4.modpow(&neg_x2s, &self.group.p);
        let base = (&values[0] * factor) % &self.group.p;
        let k = base.modpow(x2, &self.group.p);

        self.state = PakeState::Round2Validated;
        Ok(Zeroizing::new(to_fixed_be(&k, GROUP_BYTES)?))
    }

    pub fn derive_session_keys(
        &mut self,
        peer_round2: &[u8],
        transcript_hash: &[u8],
    ) -> Result<LanSyncSessionKeys, CryptoError> {
        let secret = self.calculate_keying_material(peer_round2)?;
        derive_pairing_session_keys(&secret, transcript_hash)
    }
}

fn participant_id(role: PakeRole, device_id: &str, nonce: &[u8]) -> String {
    format!("raven-lan-sync/v2/{}/{device_id}/{}", role.as_str(), STANDARD.encode(nonce))
}

fn mod_neg(val: &BigUint, modulus: &BigUint) -> BigUint {
    if val.is_zero() {
        BigUint::zero()
    } else {
        modulus - (val % modulus)
    }
}

fn bc_unsigned_bytes(val: &BigUint) -> Vec<u8> {
    // Matches BouncyCastle BigIntegers.asUnsignedByteArray(BigInteger) (minimal BE, [0] for 0).
    val.to_bytes_be()
}

fn update_digest_with_size(hasher: &mut Sha256, bytes: &[u8]) {
    let len = bytes.len() as u32;
    hasher.update(len.to_be_bytes());
    hasher.update(bytes);
}

/// Exact BouncyCastle `calculateHashForZeroKnowledgeProof` (returns SIGNED `BigInt`!).
fn calculate_zkp_hash(
    generator: &BigUint,
    gr: &BigUint,
    gx: &BigUint,
    participant_id: &str,
) -> BigInt {
    let mut hasher = Sha256::new();
    update_digest_with_size(&mut hasher, &bc_unsigned_bytes(generator));
    update_digest_with_size(&mut hasher, &bc_unsigned_bytes(gr));
    update_digest_with_size(&mut hasher, &bc_unsigned_bytes(gx));
    update_digest_with_size(&mut hasher, participant_id.as_bytes());
    let digest = hasher.finalize();
    // Critical BouncyCastle quirk: `new BigInteger(digest)` interprets MSB>=0x80 as NEGATIVE!
    BigInt::from_signed_bytes_be(&digest)
}

fn calculate_zkp(
    p: &BigUint,
    q: &BigUint,
    generator: &BigUint,
    gx: &BigUint,
    x: &BigUint,
    participant_id: &str,
) -> (BigUint, BigUint) {
    let v = OsRng.gen_biguint_below(q);
    let gr = generator.modpow(&v, p);
    let h = calculate_zkp_hash(generator, &gr, gx, participant_id);
    let v_signed = BigInt::from(v);
    let x_signed = BigInt::from(x.clone());
    let q_signed = BigInt::from(q.clone());
    let mut b_signed = (v_signed - x_signed * h) % &q_signed;
    if b_signed < BigInt::zero() {
        b_signed += &q_signed;
    }
    let b = b_signed.to_biguint().expect("non-negative mod q");
    (gr, b)
}

fn modpow_signed(base: &BigUint, exp: &BigInt, modulus: &BigUint) -> Result<BigUint, CryptoError> {
    if exp >= &BigInt::zero() {
        let e = exp.to_biguint().expect("non-negative");
        Ok(base.modpow(&e, modulus))
    } else {
        let inv = base
            .modinv(modulus)
            .ok_or_else(|| CryptoError::PakeInvalid("Base not invertible mod p".into()))?;
        let e = (-exp).to_biguint().expect("positive");
        Ok(inv.modpow(&e, modulus))
    }
}

fn validate_zkp(
    p: &BigUint,
    q: &BigUint,
    generator: &BigUint,
    gx: &BigUint,
    gr: &BigUint,
    b: &BigUint,
    participant_id: &str,
) -> Result<(), CryptoError> {
    if gx.is_zero() || gx >= p {
        return Err(CryptoError::PakeInvalid("gx out of range".into()));
    }
    if !gx.modpow(q, p).is_one() {
        return Err(CryptoError::PakeInvalid("gx not in subgroup q".into()));
    }
    let h = calculate_zkp_hash(generator, gr, gx, participant_id);
    let left = generator.modpow(b, p);
    let right = modpow_signed(gx, &h, p)?;
    if (left * right) % p != *gr {
        return Err(CryptoError::PakeInvalid("Zero-knowledge proof rejected".into()));
    }
    Ok(())
}

fn to_fixed_be(val: &BigUint, width: usize) -> Result<Vec<u8>, CryptoError> {
    let raw = val.to_bytes_be();
    if raw.len() > width {
        return Err(CryptoError::PakeInvalid("J-PAKE integer exceeds field width".into()));
    }
    let mut out = vec![0u8; width];
    out[width - raw.len()..].copy_from_slice(&raw);
    Ok(out)
}

fn encode_fields(widths: &[usize], values: &[&BigUint]) -> Result<Vec<u8>, CryptoError> {
    let mut out = Vec::with_capacity(widths.iter().sum());
    for (width, value) in widths.iter().zip(values.iter()) {
        out.extend_from_slice(&to_fixed_be(value, *width)?);
    }
    Ok(out)
}

fn decode_fields(encoded: &[u8], widths: &[usize], group: &GroupParams) -> Result<Vec<BigUint>, CryptoError> {
    let expected: usize = widths.iter().sum();
    if encoded.len() != expected {
        return Err(CryptoError::PakeInvalid("Invalid J-PAKE payload length".into()));
    }
    let mut offset = 0usize;
    let mut out = Vec::with_capacity(widths.len());
    for &width in widths {
        let value = BigUint::from_bytes_be(&encoded[offset..offset + width]);
        offset += width;
        let valid = if width == SCALAR_BYTES {
            value < group.q
        } else {
            !value.is_zero() && value < group.p
        };
        if !valid {
            return Err(CryptoError::PakeInvalid("J-PAKE parameter out of range".into()));
        }
        out.push(value);
    }
    Ok(out)
}

#[cfg(test)]
pub(crate) fn verify_round1_and_round2_zkps(
    c_id: &str,
    c_r1: &[u8],
    c_r2: &[u8],
    s_id: &str,
    s_r1: &[u8],
    s_r2: &[u8],
) -> Result<(), CryptoError> {
    let group = GroupParams::nist_3072();
    let cv1 = decode_fields(c_r1, &ROUND1_WIDTHS, &group)?;
    let sv1 = decode_fields(s_r1, &ROUND1_WIDTHS, &group)?;
    let cv2 = decode_fields(c_r2, &ROUND2_WIDTHS, &group)?;
    let sv2 = decode_fields(s_r2, &ROUND2_WIDTHS, &group)?;

    validate_zkp(&group.p, &group.q, &group.g, &cv1[0], &cv1[2], &cv1[3], c_id)?;
    validate_zkp(&group.p, &group.q, &group.g, &cv1[1], &cv1[4], &cv1[5], c_id)?;
    validate_zkp(&group.p, &group.q, &group.g, &sv1[0], &sv1[2], &sv1[3], s_id)?;
    validate_zkp(&group.p, &group.q, &group.g, &sv1[1], &sv1[4], &sv1[5], s_id)?;

    let g_a = (&cv1[0] * &sv1[0] * &sv1[1]) % &group.p;
    let g_b = (&sv1[0] * &cv1[0] * &cv1[1]) % &group.p;
    validate_zkp(&group.p, &group.q, &g_a, &cv2[0], &cv2[1], &cv2[2], c_id)?;
    validate_zkp(&group.p, &group.q, &g_b, &sv2[0], &sv2[1], &sv2[2], s_id)?;
    Ok(())
}
