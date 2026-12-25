//! Signed mirror manifest verification (op 771): strict DER X.509 SubjectPublicKeyInfo
//! parsing for RSA keys, RSA-PKCS1-SHA256 verification and bounded JSON decoding.
use crate::put_int;
use crate::put_text;
use crate::wire::Reader;
use ring::signature::{UnparsedPublicKey, RSA_PKCS1_2048_8192_SHA256};
use serde_json::Value;

const MAX_MANIFEST_BYTES: usize = 64 * 1024;
const MIN_SIGNATURE_BYTES: usize = 256;
const MAX_SIGNATURE_BYTES: usize = 512;
const MAX_HOSTS_PER_FIELD: usize = 16;
const MAX_REASON_UTF16_UNITS: usize = 256;
const MIN_MODULUS_BITS: usize = 2048;
const MAX_MODULUS_BITS: usize = 4096;

const TAG_INTEGER: u8 = 0x02;
const TAG_BIT_STRING: u8 = 0x03;
const TAG_NULL: u8 = 0x05;
const TAG_OID: u8 = 0x06;
const TAG_SEQUENCE: u8 = 0x30;
const RSA_ENCRYPTION_OID: [u8; 9] = [0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x01];

const MODE_VERIFY_SIGNATURE_ONLY: i32 = 0;
const MODE_VERIFY_AND_PARSE: i32 = 1;

fn error(message: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 0);
    put_text(&mut out, message);
    out
}

/// Read one strict DER TLV with the expected single-byte tag, returning `(value, rest)`.
fn tlv(input: &[u8], tag: u8) -> Option<(&[u8], &[u8])> {
    let (&actual_tag, rest) = input.split_first()?;
    if actual_tag != tag {
        return None;
    }
    let (&first_length, rest) = rest.split_first()?;
    let (length, rest) = if first_length < 0x80 {
        (usize::from(first_length), rest)
    } else {
        let count = usize::from(first_length & 0x7f);
        if count == 0 || count > std::mem::size_of::<usize>() {
            return None;
        }
        let (length_bytes, rest) = rest.split_at_checked(count)?;
        if length_bytes[0] == 0 {
            return None;
        }
        let length = length_bytes.iter().try_fold(0usize, |acc, &byte| {
            acc.checked_mul(256)?.checked_add(usize::from(byte))
        })?;
        if length < 0x80 {
            return None;
        }
        (length, rest)
    };
    let (value, rest) = rest.split_at_checked(length)?;
    Some((value, rest))
}

/// Canonical DER positive INTEGER contents, stripping the sign byte when present.
fn positive_integer(bytes: &[u8]) -> Option<&[u8]> {
    if bytes.is_empty() || bytes[0] & 0x80 != 0 {
        return None;
    }
    if bytes[0] == 0 {
        if bytes.len() == 1 || bytes[1] & 0x80 == 0 {
            return None;
        }
        Some(&bytes[1..])
    } else {
        Some(bytes)
    }
}

/// Extract the DER PKCS#1 `RSAPublicKey` from an X.509 RSA `SubjectPublicKeyInfo`.
fn rsa_public_key_der(spki: &[u8]) -> Option<&[u8]> {
    let (spki_value, rest) = tlv(spki, TAG_SEQUENCE)?;
    if !rest.is_empty() {
        return None;
    }
    let (algorithm, rest) = tlv(spki_value, TAG_SEQUENCE)?;
    let (bit_string, rest) = tlv(rest, TAG_BIT_STRING)?;
    if !rest.is_empty() {
        return None;
    }
    let (oid, algorithm_rest) = tlv(algorithm, TAG_OID)?;
    if oid != RSA_ENCRYPTION_OID {
        return None;
    }
    let (null_value, algorithm_rest) = tlv(algorithm_rest, TAG_NULL)?;
    if !null_value.is_empty() || !algorithm_rest.is_empty() {
        return None;
    }

    let (&unused_bits, key_der) = bit_string.split_first()?;
    if unused_bits != 0 {
        return None;
    }
    let (rsa, trailing) = tlv(key_der, TAG_SEQUENCE)?;
    if !trailing.is_empty() {
        return None;
    }
    let (modulus, rest) = tlv(rsa, TAG_INTEGER)?;
    let (exponent, rest) = tlv(rest, TAG_INTEGER)?;
    if !rest.is_empty() {
        return None;
    }
    let modulus = positive_integer(modulus)?;
    positive_integer(exponent)?;
    let modulus_bits = (modulus.len() - 1) * 8 + (8 - modulus[0].leading_zeros() as usize);
    if !(MIN_MODULUS_BITS..=MAX_MODULUS_BITS).contains(&modulus_bits) {
        return None;
    }
    Some(key_der)
}

fn verify_rsa_sha256(
    payload: &[u8],
    signature: &[u8],
    public_key_der: &[u8],
) -> Result<(), &'static str> {
    if !(MIN_SIGNATURE_BYTES..=MAX_SIGNATURE_BYTES).contains(&signature.len()) {
        return Err("Invalid signature length");
    }
    let key_der = rsa_public_key_der(public_key_der).ok_or("Invalid signature or public key")?;
    UnparsedPublicKey::new(&RSA_PKCS1_2048_8192_SHA256, key_der)
        .verify(payload, signature)
        .map_err(|_| "Manifest signature rejected")
}

fn parse_hosts(field: Option<&Value>) -> Result<Vec<&str>, &'static str> {
    let Some(field) = field else {
        return Ok(Vec::new());
    };
    let array = field.as_array().ok_or("Expected host list")?;
    if array.len() > MAX_HOSTS_PER_FIELD {
        return Err("Too many mirror hosts");
    }
    let mut hosts: Vec<&str> = Vec::with_capacity(array.len());
    for item in array {
        let host = item.as_str().ok_or("Expected host string")?;
        if hosts.contains(&host) {
            return Err("Duplicate mirror host");
        }
        hosts.push(host);
    }
    Ok(hosts)
}

fn parse_reason(field: Option<&Value>) -> Result<Option<&str>, &'static str> {
    let Some(field) = field else {
        return Ok(None);
    };
    if field.is_null() {
        return Ok(None);
    }
    let reason = field.as_str().ok_or("Invalid disabledReason")?;
    let units = reason.encode_utf16().count();
    if !(1..=MAX_REASON_UTF16_UNITS).contains(&units)
        || reason.trim().is_empty()
        || reason.chars().any(char::is_control)
    {
        return Err("Invalid disabledReason");
    }
    Ok(Some(reason))
}

/// Parse a signed mirror manifest and encode the native result frame.
fn parse_manifest(payload: &[u8]) -> Result<Vec<u8>, &'static str> {
    let text = std::str::from_utf8(payload).map_err(|_| "Invalid signed mirror manifest")?;
    let root: Value = serde_json::from_str(text).map_err(|_| "Invalid signed mirror manifest")?;
    let root = root.as_object().ok_or("Invalid signed mirror manifest")?;
    if root.len() != 3
        || !root.contains_key("schemaVersion")
        || !root.contains_key("publishedAt")
        || !root.contains_key("entries")
    {
        return Err("Invalid signed mirror manifest");
    }
    match root.get("schemaVersion") {
        Some(Value::Number(number)) if number.as_i64() == Some(1) => {}
        _ => return Err("Invalid signed mirror manifest"),
    }
    let published_at = match root.get("publishedAt") {
        Some(Value::Number(number)) => number
            .as_i64()
            .filter(|value| *value > 0)
            .ok_or("Invalid signed mirror manifest")?,
        _ => return Err("Invalid signed mirror manifest"),
    };
    let entries = root
        .get("entries")
        .and_then(Value::as_object)
        .ok_or("Expected site map")?;

    let mut out = Vec::new();
    put_int(&mut out, 1);
    out.extend_from_slice(&published_at.to_be_bytes());
    put_int(&mut out, entries.len() as i32);
    for (name, value) in entries {
        let patch = value.as_object().ok_or("Expected mirror patch")?;
        if !patch
            .keys()
            .all(|key| matches!(key.as_str(), "hosts" | "apiHosts" | "disabledReason"))
        {
            return Err("Unknown mirror patch field");
        }
        let hosts = parse_hosts(patch.get("hosts"))?;
        let api_hosts = parse_hosts(patch.get("apiHosts"))?;
        let reason = parse_reason(patch.get("disabledReason"))?;

        put_text(&mut out, name);
        put_int(&mut out, hosts.len() as i32);
        for host in hosts {
            put_text(&mut out, host);
        }
        put_int(&mut out, api_hosts.len() as i32);
        for host in api_hosts {
            put_text(&mut out, host);
        }
        match reason {
            Some(reason) => {
                put_int(&mut out, 1);
                put_text(&mut out, reason);
            }
            None => {
                put_int(&mut out, 0);
                put_text(&mut out, "");
            }
        }
    }
    Ok(out)
}

/// Op 771: `(mode, payload_bytes, signature, public_key_der)`.
pub fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.int()?;
    let payload = r.bytes()?;
    let signature = r.bytes()?;
    let public_key_der = r.bytes()?;
    r.finish()?;

    match mode {
        MODE_VERIFY_SIGNATURE_ONLY => Some(
            match verify_rsa_sha256(payload, signature, public_key_der) {
                Ok(()) => {
                    let mut out = Vec::with_capacity(4);
                    put_int(&mut out, 1);
                    out
                }
                Err(message) => error(message),
            },
        ),
        MODE_VERIFY_AND_PARSE => {
            if payload.is_empty() || payload.len() > MAX_MANIFEST_BYTES {
                return Some(error("Invalid signed mirror manifest"));
            }
            if let Err(message) = verify_rsa_sha256(payload, signature, public_key_der) {
                return Some(error(message));
            }
            Some(match parse_manifest(payload) {
                Ok(encoded) => encoded,
                Err(message) => error(message),
            })
        }
        _ => Some(error("Unsupported manifest mode")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PUBLIC_2048: &[u8] = include_bytes!("testdata/pub2048.der");
    const PUBLIC_1024: &[u8] = include_bytes!("testdata/pub1024.der");
    const VALID_PAYLOAD: &[u8] = include_bytes!("testdata/valid.json");
    const VALID_SIGNATURE: &[u8] = include_bytes!("testdata/valid.sig");
    const UNKNOWN_PAYLOAD: &[u8] = include_bytes!("testdata/unknown.json");
    const UNKNOWN_SIGNATURE: &[u8] = include_bytes!("testdata/unknown.sig");
    const DUPLICATE_PAYLOAD: &[u8] = include_bytes!("testdata/duplicate.json");
    const DUPLICATE_SIGNATURE: &[u8] = include_bytes!("testdata/duplicate.sig");
    const CONTROL_PAYLOAD: &[u8] = include_bytes!("testdata/control.json");
    const CONTROL_SIGNATURE: &[u8] = include_bytes!("testdata/control.sig");

    fn call(mode: i32, payload: &[u8], signature: &[u8], public_key: &[u8]) -> Vec<u8> {
        let mut input = Vec::new();
        put_int(&mut input, mode);
        for bytes in [payload, signature, public_key] {
            put_int(&mut input, bytes.len() as i32);
            input.extend_from_slice(bytes);
        }
        run(Reader(&input)).unwrap()
    }

    fn parse_error(frame: &[u8]) -> Option<String> {
        let mut r = Reader(frame);
        if r.int().unwrap() == 1 {
            return None;
        }
        let message = r.text().unwrap().to_owned();
        r.finish().unwrap();
        Some(message)
    }

    #[test]
    fn verifies_valid_signature_and_parses_manifest() {
        let frame = call(0, VALID_PAYLOAD, VALID_SIGNATURE, PUBLIC_2048);
        let mut r = Reader(&frame);
        assert_eq!(r.int().unwrap(), 1);
        r.finish().unwrap();

        let frame = call(1, VALID_PAYLOAD, VALID_SIGNATURE, PUBLIC_2048);
        let mut r = Reader(&frame);
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.long().unwrap(), 123);
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.text().unwrap(), "missav");
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.text().unwrap(), "https://new.example");
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.text().unwrap(), "https://api.example");
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.text().unwrap(), "maintenance");
        r.finish().unwrap();
    }

    #[test]
    fn rejects_tampered_payload_and_signature() {
        let mut tampered = VALID_PAYLOAD.to_vec();
        tampered[0] ^= 1;
        assert!(parse_error(&call(0, &tampered, VALID_SIGNATURE, PUBLIC_2048)).is_some());
        assert!(parse_error(&call(1, &tampered, VALID_SIGNATURE, PUBLIC_2048)).is_some());

        let mut bad_signature = VALID_SIGNATURE.to_vec();
        *bad_signature.last_mut().unwrap() ^= 1;
        assert!(parse_error(&call(0, VALID_PAYLOAD, &bad_signature, PUBLIC_2048)).is_some());

        let short_signature = &VALID_SIGNATURE[..255];
        assert!(parse_error(&call(0, VALID_PAYLOAD, short_signature, PUBLIC_2048)).is_some());
    }

    #[test]
    fn rejects_bad_public_keys() {
        let mut wrong_oid = PUBLIC_2048.to_vec();
        let oid_offset = wrong_oid
            .windows(RSA_ENCRYPTION_OID.len())
            .position(|window| window == RSA_ENCRYPTION_OID)
            .unwrap();
        wrong_oid[oid_offset + 2] ^= 1;
        assert!(parse_error(&call(0, VALID_PAYLOAD, VALID_SIGNATURE, &wrong_oid)).is_some());

        let mut trailing = PUBLIC_2048.to_vec();
        trailing.push(0);
        assert!(parse_error(&call(0, VALID_PAYLOAD, VALID_SIGNATURE, &trailing)).is_some());

        assert!(parse_error(&call(0, VALID_PAYLOAD, VALID_SIGNATURE, PUBLIC_1024)).is_some());

        let mut truncated = PUBLIC_2048.to_vec();
        truncated.pop();
        assert!(parse_error(&call(0, VALID_PAYLOAD, VALID_SIGNATURE, &truncated)).is_some());
    }

    #[test]
    fn rejects_invalid_manifest_contents() {
        assert!(parse_error(&call(1, UNKNOWN_PAYLOAD, UNKNOWN_SIGNATURE, PUBLIC_2048)).is_some());
        assert!(parse_error(&call(
            1,
            DUPLICATE_PAYLOAD,
            DUPLICATE_SIGNATURE,
            PUBLIC_2048
        ))
        .is_some());
        assert!(parse_error(&call(1, CONTROL_PAYLOAD, CONTROL_SIGNATURE, PUBLIC_2048)).is_some());

        for invalid in [
            br#"{"schemaVersion":"1","publishedAt":1,"entries":{}}"#.as_slice(),
            br#"{"schemaVersion":1.0,"publishedAt":1,"entries":{}}"#.as_slice(),
            br#"{"schemaVersion":1,"publishedAt":0,"entries":{}}"#.as_slice(),
            br#"{"schemaVersion":1,"publishedAt":1,"entries":{},"extra":1}"#.as_slice(),
            br#"{"schemaVersion":1,"publishedAt":1,"entries":{"s":{"hosts":null}}}"#.as_slice(),
            br#"{"schemaVersion":1,"publishedAt":1,"entries":{"s":{"disabledReason":1}}}"#
                .as_slice(),
        ] {
            assert!(
                parse_manifest(invalid).is_err(),
                "{:?}",
                String::from_utf8_lossy(invalid)
            );
        }
        let null_reason =
            br#"{"schemaVersion":1,"publishedAt":1,"entries":{"s":{"disabledReason":null}}}"#;
        assert!(parse_manifest(null_reason).is_ok());
    }

    #[test]
    fn enforces_host_and_reason_limits() {
        let hosts = (0..17)
            .map(|index| format!("\"https://h{index}.example\""))
            .collect::<Vec<_>>()
            .join(",");
        let too_many = format!(
            r#"{{"schemaVersion":1,"publishedAt":1,"entries":{{"s":{{"hosts":[{hosts}]}}}}}}"#
        );
        assert!(parse_manifest(too_many.as_bytes()).is_err());

        let too_long_reason = format!(
            r#"{{"schemaVersion":1,"publishedAt":1,"entries":{{"s":{{"disabledReason":"{}"}}}}}}"#,
            "x".repeat(257)
        );
        assert!(parse_manifest(too_long_reason.as_bytes()).is_err());

        let blank_reason =
            br#"{"schemaVersion":1,"publishedAt":1,"entries":{"s":{"disabledReason":"   "}}}"#;
        assert!(parse_manifest(blank_reason).is_err());

        let absent_entries = br#"{"schemaVersion":1,"publishedAt":7,"entries":{}}"#;
        let encoded = parse_manifest(absent_entries).unwrap();
        let mut r = Reader(&encoded);
        assert_eq!(r.int().unwrap(), 1);
        assert_eq!(r.long().unwrap(), 7);
        assert_eq!(r.int().unwrap(), 0);
        r.finish().unwrap();
    }
}
